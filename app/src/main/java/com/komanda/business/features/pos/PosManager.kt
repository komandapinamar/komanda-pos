package com.komanda.business.features.pos

import android.util.Log
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.orderTrackingUrl
import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CreateDirectOrderRequest
import com.komanda.business.core.network.DirectOrderCustomerRequest
import com.komanda.business.core.network.DirectOrderItemRequest
import com.komanda.business.core.network.DiscountPreviewItem
import com.komanda.business.core.network.DiscountPreviewRequest
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.hardware.printing.PrinterRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

sealed class DirectOrderResult {
    data class Success(val order: AdminDashboardOrder) : DirectOrderResult()
    data class Error(val message: String) : DirectOrderResult()
}

class PosManager(
    private val tenantId: String,
    private val api: KomandaApi,
    private val printerRouter: PrinterRouter? = null,
    private val tenantName: String = "Komanda",
    private val baseUrl: String = "",
    private val attemptStore: CheckoutAttemptStore? = null,
    val canPreviewDiscount: Boolean
) {

    private val tag = "PosManager"

    private val _categories = MutableStateFlow<List<CatalogCategoryDto>>(emptyList())
    val categories: StateFlow<List<CatalogCategoryDto>> = _categories.asStateFlow()

    private val _items = MutableStateFlow<List<CatalogItemDto>>(emptyList())
    val items: StateFlow<List<CatalogItemDto>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _quantities = MutableStateFlow<Map<String, Int>>(emptyMap())
    val quantities: StateFlow<Map<String, Int>> = _quantities.asStateFlow()

    private val _customerName = MutableStateFlow("")
    val customerName: StateFlow<String> = _customerName.asStateFlow()

    private val _promotion = MutableStateFlow(Promotion())
    val promotion: StateFlow<Promotion> = _promotion.asStateFlow()

    private val _notes = MutableStateFlow("")
    val notes: StateFlow<String> = _notes.asStateFlow()

    private val _submitting = MutableStateFlow(false)
    val submitting: StateFlow<Boolean> = _submitting.asStateFlow()

    suspend fun loadCatalog() {
        _isLoading.value = true
        try {
            val catRes = api.listCategories(tenantId)
            if (catRes.isSuccessful && catRes.body() != null) {
                _categories.value = catRes.body()!!.data
            }

            val previous = _items.value
            val itemRes = api.listItems(tenantId)
            if (itemRes.isSuccessful && itemRes.body() != null && _items.value === previous) {
                replaceCatalogItems(itemRes.body()!!.data.filter { it.status == "active" })
            }
        } catch (e: Exception) {
            Log.e(tag, "Failed to load catalog", e)
        } finally {
            _isLoading.value = false
        }
    }

    fun onProductSaved(item: CatalogItemDto) {
        if (item.status != "active") return
        replaceCatalogItems(_items.value.map { if (it.id == item.id) item else it })
    }

    private fun replaceCatalogItems(next: List<CatalogItemDto>) {
        val promotion = _promotion.value
        if (promotion.quote != null || promotion.checking) {
            val selected = _quantities.value
            fun discountInputs(items: List<CatalogItemDto>) = items.asSequence()
                .filter { it.id in selected }
                .associate { it.id to (it.categoryId to it.price.toBigDecimalOrNull()?.stripTrailingZeros()) }

            if (discountInputs(_items.value) != discountInputs(next)) invalidatePromotion()
        }
        _items.value = next
    }

    fun addUnit(itemId: String) = handleQuantityChange(itemId, (_quantities.value[itemId] ?: 0) + 1)

    fun removeUnit(itemId: String) = handleQuantityChange(itemId, (_quantities.value[itemId] ?: 0) - 1)

    fun handleQuantityChange(itemId: String, value: Int) {
        val next = _quantities.value.toMutableMap()
        if (value <= 0) {
            next.remove(itemId)
        } else {
            next[itemId] = value.coerceAtMost(50)
        }
        if (next == _quantities.value) return
        _quantities.value = next
        invalidatePromotion()
    }

    private fun invalidatePromotion() {
        val current = _promotion.value
        _promotion.value = when {
            _quantities.value.isEmpty() -> Promotion()
            current.quote != null || current.checking ->
                Promotion(current.input, error = "El pedido cambió. Volvé a aplicar el código.")
            else -> Promotion(current.input)
        }
    }

    fun setCustomerName(name: String) {
        _customerName.value = name
    }

    fun setDiscountCode(code: String) {
        _promotion.value = Promotion(code)
    }

    suspend fun applyDiscount() {
        val current = _promotion.value
        if (!canPreviewDiscount || !current.canApply || _submitting.value || selectedCount == 0) return

        val request = DiscountPreviewRequest(
            items = _quantities.value.map { (id, count) -> DiscountPreviewItem(id, count) },
            discountCode = current.code
        )
        val checking = Promotion(current.code, checking = true)
        _promotion.value = checking
        val result = try {
            val response = api.previewDiscount(tenantId, request)
            response.errorBody()?.close()
            response.body()?.toPromotion(current.code) ?: Promotion(current.code, error = PREVIEW_FAILED)
        } catch (e: CancellationException) {
            if (_promotion.value === checking) _promotion.value = current
            throw e
        } catch (_: Exception) {
            Promotion(current.code, error = PREVIEW_FAILED)
        }
        if (_promotion.value === checking) _promotion.value = result
    }

    fun setNotes(notes: String) {
        _notes.value = notes
    }

    fun clearForm() {
        _quantities.value = emptyMap()
        _customerName.value = ""
        _promotion.value = Promotion()
        _notes.value = ""
    }

    val selectedCount: Int
        get() = _quantities.value.values.sum()

    suspend fun submitDirectOrder(): DirectOrderResult {
        if (selectedCount == 0) {
            return DirectOrderResult.Error("Seleccioná al menos un producto.")
        }

        val promo = _promotion.value
        if (!promo.readyForCheckout(canPreviewDiscount)) {
            return DirectOrderResult.Error("Revisá el código promocional antes de crear el pedido.")
        }
        if (!_submitting.compareAndSet(false, true)) {
            return DirectOrderResult.Error("Ya se está creando el pedido.")
        }
        return try {
            createOrder(promo.code.ifEmpty { null })
        } finally {
            _submitting.value = false
        }
    }

    private suspend fun createOrder(discountCode: String?): DirectOrderResult {
        val requestItems = _quantities.value
            .filter { it.value > 0 }
            .map { (resourceId, quantity) ->
                DirectOrderItemRequest(
                    kind = "item",
                    resourceId = resourceId,
                    quantity = quantity
                )
            }

        val customerName = _customerName.value.trim().ifBlank { "NN" }
        val notes = _notes.value.trim().ifBlank { null }
        val body = CreateDirectOrderRequest(
            items = requestItems,
            customer = DirectOrderCustomerRequest(name = customerName),
            notes = notes,
            discountCode = discountCode
        )

        val itemsList = _quantities.value
            .filter { it.value > 0 }
            .map { it.key to it.value }
        val cartHash = CheckoutAttemptStore.computeCartHash(itemsList, customerName, notes, discountCode)
        val attempt = attemptStore?.getOrStartAttempt(tenantId, cartHash)
        val idempotencyKey = attempt?.idempotencyKey ?: UUID.randomUUID().toString()

        return try {
            val response = api.createDirectOrder(
                tenantId = tenantId,
                idempotencyKey = idempotencyKey,
                body = body
            )

            if (!response.isSuccessful || response.body() == null) {
                response.errorBody()?.close()
                attempt?.let { attemptStore?.markAttemptUnknown(tenantId, it) }
                if (discountCode != null && response.code() in listOf(409, 422)) {
                    _promotion.value = Promotion(_promotion.value.input)
                    return DirectOrderResult.Error("No se pudo crear el pedido. Revisá el código y los productos.")
                }
                return DirectOrderResult.Error("No se pudo crear el pedido. Volvé a intentarlo.")
            }

            val order = response.body()!!.toDashboardOrder()
            attempt?.let {
                attemptStore?.markAttemptConfirmed(tenantId, it, order.id)
                attemptStore?.clearConfirmedAttempt(tenantId)
            }

            // Dispatches automatic printing according to configured printer triggers
            printerRouter?.let { router ->
                try {
                    val ticketPayload = order.toTicketPayload(tenantName = tenantName).copy(
                        trackingUrl = orderTrackingUrl(baseUrl, tenantId, order.id)
                    )
                    router.handleDirectPosOrder(ticketPayload)
                } catch (e: Exception) {
                    Log.e(tag, "Print error after creating direct order", e)
                }
            }

            clearForm()
            DirectOrderResult.Success(order)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            attempt?.let { attemptStore?.markAttemptUnknown(tenantId, it) }
            DirectOrderResult.Error("No se pudo confirmar el pedido. Volvé a intentarlo.")
        }
    }
}
