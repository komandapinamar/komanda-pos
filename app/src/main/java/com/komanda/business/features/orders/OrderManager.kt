package com.komanda.business.features.orders

import android.util.Log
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
            trackingUrl = if (order.isPedidosYa) null else orderTrackingUrl(baseUrl, tenantId, order.id)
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

    private val _lastUpdatedAt = MutableStateFlow<String?>(null)
    val lastUpdatedAt: StateFlow<String?> = _lastUpdatedAt.asStateFlow()

    private val _transitioningOrderIds = MutableStateFlow<Set<String>>(emptySet())
    val transitioningOrderIds = _transitioningOrderIds.asStateFlow()

    private fun beginTransition(orderId: String): Boolean {
        while (true) {
            val current = _transitioningOrderIds.value
            if (orderId in current) return false
            if (_transitioningOrderIds.compareAndSet(current, current + orderId)) return true
        }
    }

    val connectionState: StateFlow<ConnectionState> = sseListener.connectionState

    val masterAutoPrintEnabled: StateFlow<Boolean> =
        printerRouter?.masterAutoPrintEnabled ?: MutableStateFlow(true)

    val configuredPrinters: StateFlow<List<PrinterConfig>> =
        printerRouter?.printers ?: MutableStateFlow(emptyList())

    // Track processed order IDs so existing orders on startup are not auto-printed
    private val seenOrderIds = mutableSetOf<String>()
    private val announcedDispatches = mutableSetOf<String>()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun dismissNotice() { _notice.value = null }

    init {
        sseListener.applyEvent = { event -> refreshSingleOrder(event.orderId) }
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
            // A resync may be the first confirmation of a pending dispatch. Never
            // replay tickets for historical orders on startup or after a reconnect.
            val pending = _orders.value.filter { it.awaitingAcceptance }.mapTo(mutableSetOf()) { it.id }
            for (order in active) {
                if (order.awaitingAcceptance) {
                    announceDispatch(order)
                } else {
                    if (order.isPedidosYa) {
                        announcedDispatches.add(order.id)
                        if (order.id in pending) printAcceptedDispatch(order)
                    }
                    seenOrderIds.add(order.id)
                }
            }
            _orders.value = active.sortedByDescending { it.updatedAt }
            _lastUpdatedAt.value = currentIsoDate()
            _snapshotState.value = SnapshotState.Ready
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(tag, "Unable to reconcile orders", e)
            _snapshotState.value = SnapshotState.Error
            false
        } }
    }

    private suspend fun refreshSingleOrder(orderId: String): Boolean {
        return try {
            // Serialize with the snapshot, including its HTTP fetch.
            val missing = orderMutex.withLock {
                val response = api.getOrder(tenantId, orderId)
                if (response.isSuccessful && response.body() != null) {
                    val dashboardOrder = response.body()!!.toDashboardOrder()
                    val previous = _orders.value.find { it.id == dashboardOrder.id }
                    if ((previous?.version ?: 0) > (dashboardOrder.version ?: 0)) return true
                    val rest = _orders.value.filter { it.id != dashboardOrder.id }
                    _orders.value = (if (dashboardOrder.isActive()) listOf(dashboardOrder) + rest else rest)
                        .sortedByDescending { it.updatedAt }
                    _lastUpdatedAt.value = currentIsoDate()
                    // Only a first live event after a successful snapshot may print, and only if not pending cash
                    if (running && _snapshotState.value == SnapshotState.Ready) {
                        if (dashboardOrder.isPedidosYa) {
                            if (dashboardOrder.status == OrderStatuses.CANCELLED && previous != null) {
                                _notice.value = "Pedido cancelado · PedidosYa #" + (dashboardOrder.pedidosYa?.reference ?: dashboardOrder.purchaseNumber)
                                announcer?.announcePedidosYaCancellation()
                            } else if (dashboardOrder.isActive()) {
                                announceDispatch(dashboardOrder)
                                printAcceptedDispatch(dashboardOrder)
                            }
                        } else if (dashboardOrder.status == OrderStatuses.APPROVED && !dashboardOrder.isCashPending &&
                            seenOrderIds.add(orderId)) onNewOrderArrived(dashboardOrder)
                    }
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

    private fun announceDispatch(order: AdminDashboardOrder) {
        if (running && announcedDispatches.add(order.id)) announcer?.announcePedidosYaOrder()
    }

    // Both the PATCH reply and SSE may arrive first. Caller holds orderMutex.
    private fun printAcceptedDispatch(order: AdminDashboardOrder) {
        if (running && order.pedidosYa?.printVia == "pos" && !order.pedidosYa.test && order.status == OrderStatuses.PREPARING &&
            seenOrderIds.add(order.id)) onNewOrderArrived(order)
    }

    private fun onNewOrderArrived(order: AdminDashboardOrder) {
        scope.launch {
            runCatching { autoPrint(order) }
                .onFailure { Log.w(tag, "Auto-print failed for order ${order.id}", it) }
        }
    }

    fun transitionOrder(order: AdminDashboardOrder) {
        val target = AdminDashboardOrder.nextStatus(order.status) ?: return
        submitTransition(order, target)
    }

    fun decidePedidosYa(order: AdminDashboardOrder, minutes: Int? = null, rejection: String? = null) {
        if (!order.awaitingAcceptance || order.pedidosYa == null) return
        if (minutes != null && (minutes !in 5..120 || rejection != null)) return
        submitTransition(order, if (rejection == null) OrderStatuses.PREPARING else OrderStatuses.CANCELLED,
            minutes, rejection)
    }

    private fun submitTransition(order: AdminDashboardOrder, targetStatus: String,
                                 minutes: Int? = null, rejection: String? = null) {
        if (order.isCashPending || order.pedidosYa?.pendingAction != null) return
        if (order.isPedidosYa && order.pedidosYa == null) return
        val version = order.version ?: return
        if (!beginTransition(order.id)) return

        scope.launch {
            try {
                val pinToSend = if (targetStatus == OrderStatuses.DELIVERED) order.pickupPin else null
                val response = api.transitionOrderStatus(
                    tenantId = tenantId,
                    orderId = order.id,
                    version = version.toString(),
                    body = TransitionOrderRequest(
                        fulfillmentStatus = targetStatus,
                        pickupPin = pinToSend,
                        preparationMinutes = minutes,
                        reason = rejection
                    )
                )

                if (response.isSuccessful && response.body() != null) {
                    val updated = response.body()!!.toDashboardOrder()
                    orderMutex.withLock {
                        val current = _orders.value.find { it.id == updated.id }
                        if (current != null && (current.version ?: 0) <= (updated.version ?: 0)) {
                            _orders.value = _orders.value.mapNotNull {
                                if (it.id != updated.id) it else updated.takeIf { it.isActive() }
                            }
                            if (updated.isPedidosYa) printAcceptedDispatch(updated)
                        }
                    }
                    _lastUpdatedAt.value = currentIsoDate()

                    if (targetStatus == OrderStatuses.DELIVERED && updated.status == OrderStatuses.DELIVERED) {
                        announcer?.announceOrderDelivered()
                    }
                } else {
                    if (order.isPedidosYa) {
                        _notice.value = if (response.code() == 409)
                            "Revisá el estado y el stock del pedido antes de volver a intentar."
                        else "No se pudo confirmar el cambio en PedidosYa."
                        refreshSingleOrder(order.id)
                    }
                    Log.e(tag, "Failed to transition order ${order.id}: ${response.code()}")
                }
            } catch (e: Exception) {
                if (order.isPedidosYa) {
                    _notice.value = "Se cortó la conexión. Verificá el pedido en PedidosYa."
                    refreshSingleOrder(order.id)
                }
                Log.e(tag, "Error transitioning order ${order.id}", e)
            } finally {
                _transitioningOrderIds.update { it - order.id }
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

        if (!beginTransition(order.id)) return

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
                _transitioningOrderIds.update { it - order.id }
            }
        }
    }

    suspend fun printOrderTicket(order: AdminDashboardOrder, targetPrinterId: String? = null) {
        if (order.awaitingAcceptance || order.pedidosYa?.test == true || order.status == OrderStatuses.CANCELLED) return
        val router = printerRouter ?: return
        val payload = order.toTicketPayload(tenantName = tenantName).copy(
            trackingUrl = if (order.isPedidosYa) null else orderTrackingUrl(baseUrl, tenantId, order.id)
        )
        router.printManual(payload, targetPrinterId = targetPrinterId)
    }

    suspend fun collectCash(
        order: AdminDashboardOrder,
        authMethod: String,
        authCode: String? = null
    ): CollectCashResult {
        if (order.isPedidosYa) return CollectCashResult.Error("El pago se gestiona en PedidosYa.")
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
        if (order.isPedidosYa) return RefundCashResult.Error("El pago se gestiona en PedidosYa.")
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
                    _orders.value = _orders.value.mapNotNull {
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
    OrderStatuses.AWAITING_ACCEPTANCE,
    OrderStatuses.APPROVED, OrderStatuses.PREPARING, OrderStatuses.READY
)

private const val MAX_SNAPSHOT_PAGES = 50
