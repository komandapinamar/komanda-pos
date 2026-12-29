package com.komanda.business.features.orders

import android.util.Log
import com.komanda.business.core.network.HistoryOrder
import com.komanda.business.core.network.OrderHistoryPage
import com.komanda.business.core.network.RevertOrderRequest
import com.komanda.business.core.audio.OrderAnnouncer
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.OrderStatuses
import com.komanda.business.core.model.orderTrackingUrl
import com.komanda.business.core.network.CollectCashRequest
import com.komanda.business.core.network.ConnectionState
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.SseOrderEventListener
import com.komanda.business.core.network.RefundCashRequest
import com.komanda.business.core.network.TransitionOrderRequest
import com.komanda.business.hardware.printing.model.PrinterConfig
import com.komanda.business.hardware.printing.PrinterRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class OrderManager(
    private val tenantId: String,
    private val api: KomandaApi,
    private val sseListener: SseOrderEventListener,
    private val announcer: OrderAnnouncer? = null,
    val printerRouter: PrinterRouter? = null,
    private val tenantName: String = "Komanda",
    private val baseUrl: String = "",
    private val autoPrint: suspend (AdminDashboardOrder) -> Unit = { order ->
        printerRouter?.handleNewOrder(order.toTicketPayload(tenantName = tenantName).copy(
            trackingUrl = orderTrackingUrl(baseUrl, tenantId, order.id)
        ))
    }
) {

    private val tag = "OrderManager"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val orderMutex = Mutex()
    private var running = false
    private var snapshotJob: Job? = null

    private val _snapshotState = MutableStateFlow<SnapshotState>(SnapshotState.Loading)
    val snapshotState: StateFlow<SnapshotState> = _snapshotState.asStateFlow()

    private val _orders = MutableStateFlow<List<AdminDashboardOrder>>(emptyList())
    val orders: StateFlow<List<AdminDashboardOrder>> = _orders.asStateFlow()

    private data class KitchenRemoval(val ticket: AdminDashboardOrder, val status: String?)
    private val kitchenRemovals = MutableSharedFlow<KitchenRemoval>(extraBufferCapacity = 64)
    internal val kitchenCancellations = kitchenRemovals.mapNotNull { (ticket, status) ->
        val confirmed = status ?: try {
            api.getOrder(tenantId, ticket.id).body()?.takeIf { it.id == ticket.id }?.fulfillmentStatus
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        ticket.takeIf { confirmed == OrderStatuses.CANCELLED }
    }

    private val _lastUpdatedAt = MutableStateFlow<String?>(null)
    val lastUpdatedAt: StateFlow<String?> = _lastUpdatedAt.asStateFlow()

    private val _transitioningOrderId = MutableStateFlow<String?>(null)
    val transitioningOrderId: StateFlow<String?> = _transitioningOrderId.asStateFlow()

    val connectionState: StateFlow<ConnectionState> = sseListener.connectionState

    val masterAutoPrintEnabled: StateFlow<Boolean> =
        printerRouter?.masterAutoPrintEnabled ?: MutableStateFlow(true)

    val configuredPrinters: StateFlow<List<PrinterConfig>> =
        printerRouter?.printers ?: MutableStateFlow(emptyList())

    // Track processed order IDs so existing orders on startup are not auto-printed
    private val seenOrderIds = mutableSetOf<String>()
    init {
        sseListener.applyEvent = { event ->
            val reopened = event.toStatus == OrderStatuses.APPROVED &&
                event.fromStatus in setOf(OrderStatuses.PREPARING, OrderStatuses.READY)
            refreshSingleOrder(event.orderId, reopened)
        }
        sseListener.reconcile = { loadSnapshot() }
    }

    fun startListening() {
        if (running) return
        running = true
        _snapshotState.value = SnapshotState.Loading
        sseListener.start()
        refreshOrders()
    }

    fun stopListening() {
        running = false
        snapshotJob?.cancel()
        sseListener.stop()
    }

    fun setMasterAutoPrint(enabled: Boolean) {
        printerRouter?.setMasterAutoPrint(enabled)
    }

    fun refreshOrders() {
        snapshotJob?.cancel()
        snapshotJob = scope.launch {
            _snapshotState.value = SnapshotState.Loading
            repeat(4) { attempt ->
                if (loadSnapshot()) return@launch
                if (attempt < 3) delay((1_000L shl attempt) + kotlin.random.Random.nextLong(500))
            }
        }
    }

    private suspend fun loadSnapshot(): Boolean {
        return orderMutex.withLock { try {
            // Fetch all pages so an active order outside the first 50 is not lost.
            val list = mutableListOf<AdminDashboardOrder>()
            var cursor: String? = null
            val cursors = mutableSetOf<String>()
            var pages = 0
            do {
                if (pages++ >= MAX_SNAPSHOT_PAGES) {
                    Log.w(tag, "Snapshot exceeded $MAX_SNAPSHOT_PAGES pages; aborting.")
                    _snapshotState.value = SnapshotState.Error
                    return false
                }
                val response = api.listOrders(tenantId, cursor = cursor)
                if (!response.isSuccessful || response.body() == null) {
                    _snapshotState.value = SnapshotState.Error
                    return false
                }
                val body = response.body()!!
                list.addAll(body.data.map { it.toDashboardOrder() })
                cursor = body.nextCursor
                if (cursor != null && !cursors.add(cursor)) {
                    _snapshotState.value = SnapshotState.Error
                    return false
                }
            } while (cursor != null)
            val active = list.filter { it.isActive() }.distinctBy { it.id }
            seenOrderIds.addAll(list.map { it.id })
            val previous = _orders.value
            _orders.value = active.sortedByDescending { it.updatedAt }
            _lastUpdatedAt.value = currentIsoDate()
            _snapshotState.value = SnapshotState.Ready
            if (kitchenRemovals.subscriptionCount.value > 0) {
                val byId = list.associateBy { it.id }
                for (ticket in previous) {
                    val current = byId[ticket.id]
                    if (ticket.paymentStatus == "paid" && current?.isActive() != true) {
                        kitchenRemovals.emit(KitchenRemoval(ticket, current?.status))
                    }
                }
            }
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(tag, "Unable to reconcile orders", e)
            _snapshotState.value = SnapshotState.Error
            false
        } }
    }

    private suspend fun refreshSingleOrder(orderId: String, reopened: Boolean = false): Boolean {
        return try {
            // Serialize with the snapshot, including its HTTP fetch.
            val missing = orderMutex.withLock {
                val response = api.getOrder(tenantId, orderId)
                if (response.isSuccessful && response.body() != null) {
                    val dashboardOrder = response.body()!!.toDashboardOrder()
                    if (reopened) seenOrderIds.add(orderId)
                    val previous = _orders.value
                    val rest = previous.filter { it.id != dashboardOrder.id }
                    _orders.value = (if (dashboardOrder.isActive()) listOf(dashboardOrder) + rest else rest)
                        .sortedByDescending { it.updatedAt }
                    notifyKitchenIfCancelled(previous, dashboardOrder)
                    _lastUpdatedAt.value = currentIsoDate()
                    // Only a first live event after a successful snapshot may print, and only if not pending cash
                    if (running && _snapshotState.value == SnapshotState.Ready &&
                        dashboardOrder.status == OrderStatuses.APPROVED && !dashboardOrder.isCashPending &&
                        seenOrderIds.add(orderId)) onNewOrderArrived(dashboardOrder)
                    return true
                }
                if (response.code() != 404) return false
                true
            }
            // A deleted/inaccessible detail can only be considered applied after
            // an authoritative snapshot has repaired the active list.
            if (missing) loadSnapshot() else false
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(tag, "Unable to apply order event", e)
            false
        }
    }

    private suspend fun notifyKitchenIfCancelled(previous: List<AdminDashboardOrder>, updated: AdminDashboardOrder) {
        if (updated.status != OrderStatuses.CANCELLED) return
        val ticket = previous.firstOrNull { it.id == updated.id && it.paymentStatus == "paid" } ?: return
        kitchenRemovals.emit(KitchenRemoval(ticket, updated.status))
    }

    private fun onNewOrderArrived(order: AdminDashboardOrder) {
        scope.launch {
            runCatching { autoPrint(order) }
                .onFailure { Log.w(tag, "Auto-print failed for order ${order.id}", it) }
        }
    }

    suspend fun orderHistory(query: String, status: String?, cursor: String?): OrderHistoryPage {
        val response = api.orderHistory(tenantId, query.trim().ifEmpty { null }, status, cursor)
        return response.body() ?: throw retrofit2.HttpException(response)
    }

    suspend fun revertOrder(order: HistoryOrder, reason: String): RevertResult {
        val target = order.revert ?: return RevertResult.Conflict
        if (reason.trim().length !in 1..200 || order.paymentStatus != "paid") return RevertResult.Conflict
        return try {
            val response = api.revertOrder(
                tenantId, order.id, order.version.toString(), RevertOrderRequest(target.sequence, reason.trim())
            )
            if (response.code() == 409 || response.code() == 404) {
                refreshOrders()
                return RevertResult.Conflict
            }
            val updated = response.body()?.toDashboardOrder()
            if (!response.isSuccessful || updated == null || updated.id != order.id ||
                updated.status != target.toStatus || updated.version != order.version + 1) {
                refreshOrders()
                return RevertResult.Unconfirmed
            }
            orderMutex.withLock {
                seenOrderIds.add(order.id)
                val existing = _orders.value.find { it.id == order.id }
                if ((existing?.version ?: 0) <= order.version) {
                    _orders.value = (_orders.value.filterNot { it.id == order.id } + updated)
                        .sortedByDescending { it.updatedAt }
                }
                _lastUpdatedAt.value = currentIsoDate()
            }
            RevertResult.Success
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            refreshOrders()
            RevertResult.Unconfirmed
        }
    }

    fun transitionOrder(order: AdminDashboardOrder) {
        if (order.isCashPending) return
        val version = order.version ?: return
        val targetStatus = AdminDashboardOrder.nextStatus(order.status) ?: return

        _transitioningOrderId.value = order.id

        scope.launch {
            try {
                val pinToSend = if (targetStatus == OrderStatuses.DELIVERED) order.pickupPin else null
                val response = api.transitionOrderStatus(
                    tenantId = tenantId,
                    orderId = order.id,
                    version = version.toString(),
                    body = TransitionOrderRequest(
                        fulfillmentStatus = targetStatus,
                        pickupPin = pinToSend
                    )
                )

                if (response.isSuccessful && response.body() != null) {
                    val updated = response.body()!!.toDashboardOrder()
                    orderMutex.withLock {
                        _orders.value = _orders.value.mapNotNull {
                            if (it.id != updated.id) it else updated.takeIf { it.isActive() }
                        }
                    }
                    _lastUpdatedAt.value = currentIsoDate()

                    if (targetStatus == OrderStatuses.DELIVERED && updated.status == OrderStatuses.DELIVERED) {
                        announcer?.announceOrderDelivered()
                    }
                } else {
                    Log.e(tag, "Failed to transition order ${order.id}: ${response.code()}")
                }
            } catch (e: Exception) {
                Log.e(tag, "Error transitioning order ${order.id}", e)
            } finally {
                _transitioningOrderId.value = null
            }
        }
    }

    fun voidUnpaidOrder(order: AdminDashboardOrder, reason: String) {
        if (order.status == OrderStatuses.CANCELLED) {
            scope.launch {
                orderMutex.withLock {
                    _orders.value = _orders.value.filter { it.id != order.id }
                }
            }
            return
        }
        if (!order.isCashPending) return
        val version = order.version ?: return

        _transitioningOrderId.value = order.id

        scope.launch {
            try {
                val response = api.transitionOrderStatus(
                    tenantId = tenantId,
                    orderId = order.id,
                    version = version.toString(),
                    body = TransitionOrderRequest(
                        fulfillmentStatus = OrderStatuses.CANCELLED,
                        reason = reason
                    )
                )

                if (response.isSuccessful && response.body() != null) {
                    val updated = response.body()!!.toDashboardOrder()
                    orderMutex.withLock {
                        _orders.value = _orders.value.mapNotNull {
                            if (it.id != updated.id) it else updated.takeIf { it.isActive() }
                        }
                    }
                    _lastUpdatedAt.value = currentIsoDate()
                } else {
                    Log.e(tag, "Failed to void unpaid order ${order.id}: ${response.code()}")
                }
            } catch (e: Exception) {
                Log.e(tag, "Error voiding unpaid order ${order.id}", e)
            } finally {
                _transitioningOrderId.value = null
            }
        }
    }

    suspend fun printOrderTicket(order: AdminDashboardOrder, targetPrinterId: String? = null) {
        val router = printerRouter ?: return
        val payload = order.toTicketPayload(tenantName = tenantName).copy(
            trackingUrl = orderTrackingUrl(baseUrl, tenantId, order.id)
        )
        router.printManual(payload, targetPrinterId = targetPrinterId)
    }

    suspend fun collectCash(
        order: AdminDashboardOrder,
        authMethod: String,
        authCode: String? = null
    ): CollectCashResult {
        return try {
            val idempotencyKey = java.util.UUID.randomUUID().toString()
            val request = CollectCashRequest(
                authMethod = authMethod,
                authCode = authCode
            )
            val response = api.collectCash(
                tenantId = tenantId,
                orderId = order.id,
                idempotencyKey = idempotencyKey,
                body = request
            )

            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                val paidAtIso = body.paidAt ?: currentIsoDate()
                val updatedOrder = orderMutex.withLock {
                    var target: AdminDashboardOrder? = null
                    val serverVersion = body.version
                    _orders.value = _orders.value.map {
                        if (it.id == order.id) {
                            val u = it.copy(
                                paymentStatus = body.paymentStatus.ifBlank { "paid" },
                                version = serverVersion ?: ((it.version ?: 1) + 1),
                                updatedAt = paidAtIso
                            )
                            target = u
                            u
                        } else it
                    }
                    target ?: order.copy(
                        paymentStatus = body.paymentStatus.ifBlank { "paid" },
                        version = serverVersion ?: ((order.version ?: 1) + 1),
                        updatedAt = paidAtIso
                    )
                }
                _lastUpdatedAt.value = currentIsoDate()
                if (updatedOrder.status == OrderStatuses.APPROVED && seenOrderIds.add(updatedOrder.id)) {
                    onNewOrderArrived(updatedOrder)
                }
                CollectCashResult.Success(updatedOrder)
            } else {
                val errorStr = response.errorBody()?.string().orEmpty()
                val message = when {
                    errorStr.contains("INVALID_PICKUP_PIN") -> "El PIN ingresado es incorrecto."
                    errorStr.contains("NO_OPEN_CASH_SHIFT") -> "No hay un turno de caja abierto."
                    else -> parseErrorMessage(errorStr).ifBlank { "Error al registrar el cobro en efectivo." }
                }
                CollectCashResult.Error(message)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(tag, "Error collecting cash for order ${order.id}", e)
            CollectCashResult.Error("Error de conexión. Intente nuevamente.")
        }
    }

    suspend fun refundCash(
        order: AdminDashboardOrder,
        reason: String,
        operatorNote: String? = null
    ): RefundCashResult {
        return try {
            val idempotencyKey = java.util.UUID.randomUUID().toString()
            val request = RefundCashRequest(
                reason = reason.trim(),
                operatorNote = operatorNote?.trim()?.takeIf { it.isNotEmpty() }
            )
            val response = api.refundCash(
                tenantId = tenantId,
                orderId = order.id,
                idempotencyKey = idempotencyKey,
                body = request
            )

            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                val refundedAtIso = body.refundedAt ?: currentIsoDate()
                val serverVersion = body.version
                val updatedOrder = orderMutex.withLock {
                    var target: AdminDashboardOrder? = null
                    val previous = _orders.value
                    _orders.value = previous.mapNotNull {
                        if (it.id != order.id) it else {
                            val u = it.copy(
                                paymentStatus = body.paymentStatus.ifBlank { "refunded" },
                                status = body.fulfillmentStatus.ifBlank { OrderStatuses.CANCELLED },
                                version = serverVersion ?: ((it.version ?: 1) + 1),
                                updatedAt = refundedAtIso
                            )
                            target = u
                            u.takeIf { it.isActive() }
                        }
                    }
                    target?.let { notifyKitchenIfCancelled(previous, it) }
                    target ?: order.copy(
                        paymentStatus = body.paymentStatus.ifBlank { "refunded" },
                        status = body.fulfillmentStatus.ifBlank { OrderStatuses.CANCELLED },
                        version = serverVersion ?: ((order.version ?: 1) + 1),
                        updatedAt = refundedAtIso
                    )
                }
                _lastUpdatedAt.value = currentIsoDate()
                RefundCashResult.Success(updatedOrder)
            } else {
                val errorStr = response.errorBody()?.string().orEmpty()
                val message = when {
                    errorStr.contains("NO_OPEN_CASH_SHIFT") -> "No hay un turno de caja abierto."
                    errorStr.contains("ORDER_CONFLICT") ->
                        parseErrorMessage(errorStr).ifBlank { "La orden no puede ser reembolsada en su estado actual." }
                    else -> parseErrorMessage(errorStr).ifBlank { "Error al procesar la devolución en efectivo." }
                }
                RefundCashResult.Error(message)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(tag, "Error refunding cash for order ${order.id}", e)
            RefundCashResult.Error("Error de conexión. Intente nuevamente.")
        }
    }

    private fun parseErrorMessage(jsonStr: String): String {
        val detailMatch = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(jsonStr)
        if (detailMatch != null) return detailMatch.groupValues[1]
        val messageMatch = Regex("\"message\"\\s*:\\s*\"([^\"]+)\"").find(jsonStr)
        if (messageMatch != null) return messageMatch.groupValues[1]
        return ""
    }

    private fun currentIsoDate(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return format.format(Date())
    }
}

sealed interface SnapshotState {
    data object Loading : SnapshotState
    data object Ready : SnapshotState
    data object Error : SnapshotState
}

sealed interface CollectCashResult {
    data class Success(val order: AdminDashboardOrder) : CollectCashResult
    data class Error(val message: String) : CollectCashResult
}

sealed interface RefundCashResult {
    data class Success(val order: AdminDashboardOrder) : RefundCashResult
    data class Error(val message: String) : RefundCashResult
}

private fun AdminDashboardOrder.isActive() = status in setOf(
    OrderStatuses.APPROVED, OrderStatuses.PREPARING, OrderStatuses.READY
)

enum class RevertResult { Success, Conflict, Unconfirmed }

private const val MAX_SNAPSHOT_PAGES = 50
