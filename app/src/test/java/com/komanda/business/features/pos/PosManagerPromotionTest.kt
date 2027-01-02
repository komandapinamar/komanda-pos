package com.komanda.business.features.pos

import com.komanda.business.core.auth.FakeKomandaApi
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CatalogResponse
import com.komanda.business.core.network.CreateDirectOrderRequest
import com.komanda.business.core.network.DiscountPreviewItem
import com.komanda.business.core.network.DiscountPreviewRequest
import com.komanda.business.core.network.DiscountPreviewResponse
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.TenantOrderResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class PosManagerPromotionTest {
    private val coffee = CatalogItemDto("coffee", "Café", price = "50.00", categoryId = "drinks")
    private val cake = CatalogItemDto("cake", "Torta", price = "100.00", categoryId = "sweets")
    private var catalog: suspend () -> List<CatalogItemDto> = { listOf(coffee, cake) }
    private val eligible = DiscountPreviewResponse(true, "VERANO", "100.00", "25.50", "74.50")
    private val previews = mutableListOf<DiscountPreviewRequest>()
    private val orders = mutableListOf<CreateDirectOrderRequest>()
    private var preview: suspend () -> DiscountPreviewResponse = { eligible }
    private var result = Response.success(TenantOrderResponse(
        id = "order", purchaseNumber = 1, fulfillmentStatus = "approved",
        subtotal = "100.00", discountTotal = "25.50", total = "74.50", createdAt = "", updatedAt = ""
    ))
    private val api = object : KomandaApi by FakeKomandaApi() {
        override suspend fun listItems(tenantId: String, include: String?) = Response.success(CatalogResponse(catalog()))

        override suspend fun previewDiscount(tenantId: String, body: DiscountPreviewRequest): Response<DiscountPreviewResponse> {
            assertEquals("shop", tenantId)
            previews += body
            return Response.success(preview())
        }

        override suspend fun createDirectOrder(
            tenantId: String, idempotencyKey: String, body: CreateDirectOrderRequest
        ): Response<TenantOrderResponse> {
            orders += body
            return result
        }
    }

    private suspend fun cart(canPreview: Boolean = true) = PosManager("shop", api, canPreviewDiscount = canPreview).apply {
        loadCatalog()
        repeat(2) { addUnit(CartSelection("coffee")) }
        setDiscountCode("  verano  ")
    }

    @Test fun previewAndOrderUseSameCartAndCode() = runTest {
        val pos = cart()
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        pos.applyDiscount()
        assertEquals(DiscountPreviewRequest(listOf(DiscountPreviewItem("coffee", 2)), "VERANO", "cash"), previews.single())
        assertTrue(orders.isEmpty())
        assertEquals("74.50", pos.promotion.value.quote?.total.toString())
        assertEquals("25.50", pos.promotion.value.quote?.discount.toString())

        val success = pos.submitDirectOrder() as DirectOrderResult.Success
        assertEquals("74.50", success.order.total)
        assertEquals("VERANO", orders.single().discountCode)
        assertEquals("coffee", orders.single().items.single().resourceId)
        assertEquals(2, orders.single().items.single().quantity)
        assertEquals(Promotion(), pos.promotion.value)
        assertEquals(0, pos.selectedCount)
    }

    @Test fun employeeCanSubmitCodeWithoutCallingRestrictedPreview() = runTest {
        val pos = cart(canPreview = false)
        pos.applyDiscount()
        assertTrue(previews.isEmpty())
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Success)
        assertEquals("VERANO", orders.single().discountCode)
    }

    @Test fun fullyDiscountedOrderCanBeConfirmedWithoutApplyingTwice() = runTest {
        val pos = cart()
        preview = { eligible.copy(discountTotal = "100.00", total = "0.00") }
        result = Response.success(result.body()!!.copy(discountTotal = "100.00", total = "0.00"))
        pos.applyDiscount()
        pos.applyDiscount()
        assertEquals(1, previews.size)
        assertEquals("0.00", pos.promotion.value.quote?.total.toString())
        assertEquals("0.00", (pos.submitDirectOrder() as DirectOrderResult.Success).order.total)
        assertEquals("VERANO", orders.single().discountCode)
    }

    @Test fun rejectionOrConnectionFailureKeepsDraftAndNeverDropsTheCode() = runTest {
        val pos = cart()
        preview = { eligible.copy(eligible = false, reason = "MIN_ORDER_NOT_MET") }
        pos.applyDiscount()
        assertTrue(pos.promotion.value.error.orEmpty().contains("mínimo"))
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        preview = { throw IOException("Internal details") }
        pos.applyDiscount()
        assertEquals(PREVIEW_FAILED, pos.promotion.value.error)
        assertEquals("VERANO", pos.promotion.value.code)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        assertTrue(orders.isEmpty())

        pos.setDiscountCode(" ")
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Success)
        assertNull(orders.single().discountCode)
    }

    @Test fun changingQuantitiesOrCodeRequiresANewPreviewAndEmptyingClearsIt() = runTest {
        val pos = cart()
        pos.applyDiscount()
        pos.removeUnit(CartSelection("coffee"))
        assertNull(pos.promotion.value.quote)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        pos.applyDiscount()
        assertEquals(1, previews.last().items.single().quantity)
        pos.setDiscountCode("OTRO")
        assertNull(pos.promotion.value.quote)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        pos.removeUnit(CartSelection("coffee"))
        assertEquals(Promotion(), pos.promotion.value)
        assertTrue(orders.isEmpty())
    }

    @Test fun savingSelectedPriceUpdatesCartWithoutLosingCustomerNotesOrCode() = runTest {
        val pos = cart()
        pos.loadCatalog()
        pos.setCustomerName("Julia")
        pos.setNotes("Para llevar")
        pos.applyDiscount()
        val updated = coffee.copy(name = "Café doble", price = "60.00")
        pos.onProductSaved(updated)

        assertEquals(listOf(updated, cake), pos.items.value)
        assertEquals(mapOf("coffee" to 2), pos.quantities.first())
        assertEquals("Julia", pos.customerName.value)
        assertEquals("Para llevar", pos.notes.value)
        assertEquals("VERANO", pos.promotion.value.code)
        assertTrue(pos.promotion.value.error.orEmpty().contains("Volvé a aplicar"))
        assertNull(pos.promotion.value.quote)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        assertTrue(orders.isEmpty())
    }

    @Test fun movingSelectedItemDiscardsInFlightPreview() = runTest {
        val pos = cart()
        pos.loadCatalog()
        val slow = CompletableDeferred<DiscountPreviewResponse>()
        preview = { slow.await() }
        val request = launch(start = CoroutineStart.UNDISPATCHED) { pos.applyDiscount() }
        pos.onProductSaved(coffee.copy(categoryId = "breakfast"))
        slow.complete(eligible)
        request.join()

        assertFalse(pos.promotion.value.checking)
        assertNull(pos.promotion.value.quote)
        assertEquals("VERANO", pos.promotion.value.code)
        assertTrue(pos.promotion.value.error.orEmpty().contains("Volvé a aplicar"))
    }

    @Test fun unrelatedChangesAndRenamesKeepValidDiscountAndDoNotAddProducts() = runTest {
        val pos = cart()
        pos.loadCatalog()
        pos.applyDiscount()
        val renamed = coffee.copy(name = "Espresso", price = "50")
        val updatedCake = cake.copy(price = "150.00")
        pos.onProductSaved(renamed)
        pos.onProductSaved(updatedCake)
        pos.onProductSaved(coffee.copy(id = "new"))
        pos.onProductSaved(coffee.copy(status = "draft"))
        assertEquals(listOf(renamed, updatedCake), pos.items.value)
        assertNotNull(pos.promotion.value.quote)
    }

    @Test fun reloadingCatalogRechecksSelectedPricesAndCategoriesOnly() = runTest {
        val pos = cart()
        pos.loadCatalog()
        pos.applyDiscount()
        catalog = { listOf(cake.copy(price = "120.00"), coffee) }
        pos.loadCatalog()
        assertNotNull(pos.promotion.value.quote)
        catalog = { listOf(coffee.copy(categoryId = "breakfast")) }
        pos.loadCatalog()
        assertNull(pos.promotion.value.quote)
        pos.applyDiscount()
        assertNotNull(pos.promotion.value.quote)
        catalog = { listOf(coffee.copy(categoryId = "breakfast", price = "65.00")) }
        pos.loadCatalog()
        assertNull(pos.promotion.value.quote)
        assertEquals("VERANO", pos.promotion.value.code)
    }

    @Test fun catalogRequestStartedBeforeSaveCannotRestoreOldPrice() = runTest {
        val pos = cart()
        pos.loadCatalog()
        val slow = CompletableDeferred<List<CatalogItemDto>>()
        catalog = { slow.await() }
        val request = launch(start = CoroutineStart.UNDISPATCHED) { pos.loadCatalog() }
        val updated = coffee.copy(price = "60.00")
        pos.onProductSaved(updated)
        slow.complete(listOf(coffee, cake))
        request.join()
        assertEquals(listOf(updated, cake), pos.items.value)
    }

    @Test fun stalePreviewCannotOverwriteANewerRequestForTheSameCode() = runTest {
        val pos = cart()
        val slow = CompletableDeferred<DiscountPreviewResponse>()
        preview = { slow.await() }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { pos.applyDiscount() }
        assertTrue(pos.promotion.value.checking)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        pos.addUnit(CartSelection("coffee"))
        val latest = CompletableDeferred<DiscountPreviewResponse>()
        preview = { latest.await() }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { pos.applyDiscount() }
        slow.complete(eligible)
        first.join()
        assertTrue(pos.promotion.value.checking)
        latest.complete(eligible.copy(subtotal = "150.00", total = "124.50"))
        second.join()
        assertEquals("124.50", pos.promotion.value.quote?.total.toString())
    }

    @Test fun overlongCodesAreNeverTruncatedOrSent() = runTest {
        for (canPreview in listOf(true, false)) {
            val pos = cart(canPreview)
            pos.setDiscountCode("A".repeat(51))
            pos.applyDiscount()
            assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        }
        assertTrue(previews.isEmpty())
        assertTrue(orders.isEmpty())
    }

    @Test fun conflictingOrderInvalidatesQuoteAndLeavesCartForCorrection() = runTest {
        val pos = cart()
        pos.applyDiscount()
        result = Response.error(409, """{"code":"ORDER_CONFLICT"}""".toResponseBody())
        val error = pos.submitDirectOrder() as DirectOrderResult.Error
        assertFalse(error.message.contains("ORDER_CONFLICT"))
        assertEquals("VERANO", pos.promotion.value.code)
        assertNull(pos.promotion.value.quote)
        assertEquals(2, pos.selectedCount)
        assertFalse(pos.submitting.value)
    }

    @Test fun inconsistentPreviewCannotBeUsedToChargeTheCustomer() = runTest {
        val pos = cart()
        preview = { eligible.copy(total = "40.00") }
        pos.applyDiscount()
        assertEquals(PREVIEW_FAILED, pos.promotion.value.error)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        assertTrue(orders.isEmpty())
    }
}
