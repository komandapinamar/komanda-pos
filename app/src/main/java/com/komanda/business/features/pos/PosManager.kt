package com.komanda.business.features.pos

import android.util.Log
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.orderTrackingUrl
import com.komanda.business.core.network.AddonGroupDto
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
import kotlinx.coroutines.flow.map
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
    private val canPreviewDiscount: Boolean,
    private val tenantSlug: String? = null
) {

    private val tag = "PosManager"

    private val _categories = MutableStateFlow<List<CatalogCategoryDto>>(emptyList())
    val categories: StateFlow<List<CatalogCategoryDto>> = _categories.asStateFlow()

    private val _items = MutableStateFlow<List<CatalogItemDto>>(emptyList())
    val items: StateFlow<List<CatalogItemDto>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _cart = MutableStateFlow<Map<CartSelection, Int>>(emptyMap())
    val cart = _cart.asStateFlow()
    val quantities = cart.map { it.productCounts() }

    // En servidores anteriores, solo el alta del pedido calcula los adicionales del POS.
    private var previewSupportsOptions = false
    val canPreviewCartDiscount: Boolean
        get() = canPreviewDiscount && (previewSupportsOptions || _cart.value.keys.none { it.optionIds.isNotEmpty() })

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
            val itemRes = api.listItems(tenantId, include = "addonGroups")
            val active = itemRes.body()?.data?.filter { it.status == "active" } ?: return
            val includesGroups = active.any { it.addonGroups != null }
            val next = if (includesGroups || active.isEmpty() || tenantSlug.isNullOrBlank()) active else {
                val groups = storefrontOptions(tenantSlug) ?: previous.associate { it.id to it.addonGroups }
                active.map { it.copy(addonGroups = groups[it.id]) }
            }
            if (_items.value !== previous) return
            previewSupportsOptions = includesGroups
            replaceCatalogItems(next)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(tag, "Failed to load catalog", e)
        } finally {
            _isLoading.value = false
        }
    }

    private suspend fun storefrontOptions(slug: String): Map<String, List<AddonGroupDto>>? {
        return try {
            val response = api.storefrontCatalog(slug)
            response.errorBody()?.close()
            val catalog = response.body() ?: return null
            if (catalog.tenant.slug != slug) return null
            // Solo completar opciones. Productos y precios base siempre provienen del catálogo autenticado.
            catalog.categories.flatMap { it.items }
                .filter { it.tenantId == tenantId }
                .associate { it.id to it.addonGroups }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    fun onProductSaved(item: CatalogItemDto) {
        if (item.status != "active") return
        // El PATCH del editor no devuelve los adicionales de la consulta de mostrador.
        replaceCatalogItems(_items.value.map { if (it.id == item.id) item.copy(addonGroups = it.addonGroups) else it })
    }

    private fun replaceCatalogItems(next: List<CatalogItemDto>) {
        val promotion = _promotion.value
        if (promotion.quote != null || promotion.checking) {
            val selected = _cart.value.keys.mapTo(mutableSetOf()) { it.itemId }
            fun discountInputs(items: List<CatalogItemDto>) = items.asSequence()
                .filter { it.id in selected }
                .associate { it.id to Triple(it.categoryId, it.price.toBigDecimalOrNull()?.stripTrailingZeros(), it.addonGroups) }

            if (discountInputs(_items.value) != discountInputs(next)) invalidatePromotion()
        }
        _items.value = next
    }

    fun addUnit(selection: CartSelection) {
        val current = _cart.value
        if (current.entries.sumOf { if (it.key.itemId == selection.itemId) it.value else 0 } >= 50) return
        changeCart(current + (selection to (current.getOrDefault(selection, 0) + 1)))
    }

    fun removeUnit(selection: CartSelection) {
        val current = _cart.value
        val count = current[selection] ?: return
        changeCart(if (count == 1) current - selection else current + (selection to (count - 1)))
    }

    fun removeLine(selection: CartSelection) = changeCart(_cart.value - selection)

    fun changeOptions(previous: CartSelection, selection: CartSelection) {
        val current = _cart.value
        val count = current[previous] ?: return
        if (previous == selection || previous.itemId != selection.itemId) return
        changeCart(current - previous + (selection to (current.getOrDefault(selection, 0) + count)))
    }

    private fun changeCart(next: Map<CartSelection, Int>) {
        if (_submitting.value || next == _cart.value) return
        _cart.value = next
        invalidatePromotion()
    }

    private fun invalidatePromotion() {
        val current = _promotion.value
        _promotion.value = when {
            _cart.value.isEmpty() -> Promotion()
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
        if (!canPreviewCartDiscount || !current.canApply || _submitting.value || selectedCount == 0) return
        cartError()?.let {
            _promotion.value = Promotion(current.input, error = it)
            return
        }

        val request = DiscountPreviewRequest(
            items = _cart.value.map { (line, count) -> DiscountPreviewItem(line.itemId, count, line.requestOptions) },
            discountCode = current.code
        )
        val checking = Promotion(current.code, checking = true)
        _promotion.value = checking
        val result = try {
            val response = api.previewDiscount(tenantId, request)
            response.errorBody()?.close()
            if (response.code() == 400 && _promotion.value === checking) {
                loadCatalog()
                Promotion(current.code, error = cartError() ?: PREVIEW_FAILED)
            } else {
                response.body()?.toPromotion(current.code) ?: Promotion(current.code, error = PREVIEW_FAILED)
            }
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
        _cart.value = emptyMap()
        _customerName.value = ""
        _promotion.value = Promotion()
        _notes.value = ""
    }

    val selectedCount: Int
        get() = _cart.value.values.sum()

    internal fun cartError(): String? {
        if (_cart.value.size > 100) return "El pedido admite hasta 100 líneas. Revisá el carrito."
        val catalog = _items.value.associateBy { it.id }
        for (line in _cart.value.keys) {
            val item = catalog[line.itemId] ?: return "Quitá del carrito el producto que ya no está disponible."
            if (!line.validFor(item)) return "Revisá las opciones de «${item.name}» antes de continuar."
        }
        return null
    }

    suspend fun submitDirectOrder(): DirectOrderResult {
        if (selectedCount == 0) {
            return DirectOrderResult.Error("Seleccioná al menos un producto.")
        }
        cartError()?.let { return DirectOrderResult.Error(it) }

        val promo = _promotion.value
        if (!promo.readyForCheckout(canPreviewCartDiscount)) {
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
        val cart = _cart.value
        val requestItems = cart.map { (line, quantity) ->
            DirectOrderItemRequest(resourceId = line.itemId, quantity = quantity, optionIds = line.requestOptions)
        }

        val customerName = _customerName.value.trim().ifBlank { "NN" }
        val notes = _notes.value.trim().ifBlank { null }
        val body = CreateDirectOrderRequest(
            items = requestItems,
            customer = DirectOrderCustomerRequest(name = customerName),
            notes = notes,
            discountCode = discountCode
        )

        val itemsList = cart.map { (line, quantity) -> line.key to quantity }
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
                if (response.code() == 400 || response.code() == 409) {
                    loadCatalog()
                    cartError()?.let { return DirectOrderResult.Error(it) }
                }
                if (discountCode != null && response.code() in listOf(409, 422)) {
                    _promotion.value = Promotion(_promotion.value.input)
                    return DirectOrderResult.Error("No se pudo crear el pedido. Revisá el código y los productos.")
                }
                val message = when (response.code()) {
                    400 -> "Revisá los productos y sus opciones antes de volver a intentar."
                    409 -> "Revisá la disponibilidad y el stock de los productos."
                    422 -> "Revisá los productos, las cantidades y las notas del pedido."
                    else -> "No se pudo crear el pedido. Volvé a intentarlo."
                }
                return DirectOrderResult.Error(message)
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
