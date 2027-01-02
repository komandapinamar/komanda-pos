package com.komanda.business.features.pos

import com.komanda.business.core.auth.FakeKomandaApi
import com.komanda.business.core.network.*
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class PosManagerOptionsTest {
    private val sides = AddonGroupDto("side", "Guarnición", 1, 1, listOf(
        AddonOptionDto("fries", "Papas", "0.00"), AddonOptionDto("salad", "Ensalada", "10.25")
    ))
    private val extras = AddonGroupDto("extras", "Extras", 0, 2, listOf(
        AddonOptionDto("cheese", "Queso", "1.25"), AddonOptionDto("onion", "Cebolla", "0.00"),
        AddonOptionDto("bacon", "Panceta", "4.50")
    ))
    private val burger = CatalogItemDto("burger", "Hamburguesa", price = "100.00", addonGroups = listOf(sides, extras))
    private val soda = CatalogItemDto("soda", "Gaseosa", price = "20.00")
    private val withFries = CartSelection(burger.id, setOf("fries"))
    private val withSalad = CartSelection(burger.id, setOf("salad", "cheese"))
    private var menu = listOf(burger, soda)
    private val previews = mutableListOf<DiscountPreviewRequest>()
    private val orders = mutableListOf<CreateDirectOrderRequest>()
    private val storeCalls = mutableListOf<String>()
    private var storefront = StorefrontCatalogDto(
        StorefrontTenantDto("demo"),
        listOf(StorefrontCategoryDto(listOf(
            StorefrontItemDto("shop", burger.id, listOf(sides, extras)),
            StorefrontItemDto("other-shop", soda.id, listOf(sides)),
            StorefrontItemDto("shop", "not-in-pos", listOf(extras))
        )))
    )
    private var reject = false
    private val api = object : KomandaApi by FakeKomandaApi() {
        override suspend fun listItems(tenantId: String, include: String?): Response<CatalogResponse<CatalogItemDto>> {
            assertEquals("addonGroups", include)
            return Response.success(CatalogResponse(menu))
        }

        override suspend fun storefrontCatalog(tenantSlug: String): Response<StorefrontCatalogDto> {
            storeCalls += tenantSlug
            return Response.success(storefront)
        }

        override suspend fun previewDiscount(tenantId: String, body: DiscountPreviewRequest): Response<DiscountPreviewResponse> {
            previews += body
            if (reject) return Response.error(400, "Invalid options".toResponseBody())
            return Response.success(DiscountPreviewResponse(true, body.discountCode, "343.00", "34.30", "308.70"))
        }

        override suspend fun createDirectOrder(
            tenantId: String, idempotencyKey: String, body: CreateDirectOrderRequest
        ): Response<TenantOrderResponse> {
            orders += body
            if (reject) return Response.error(400, "Invalid options".toResponseBody())
            return Response.success(TenantOrderResponse("order", 1, "approved", createdAt = "", updatedAt = ""))
        }
    }
    private val pos = PosManager("shop", api, canPreviewDiscount = true, tenantSlug = "demo")

    @Test fun requiredOptionalAndUnavailableChoicesFollowCatalogBounds() {
        val empty = CartSelection(burger.id)
        assertFalse(empty.validFor(burger))
        assertFalse(empty.validFor(burger.copy(addonGroups = listOf(sides.copy(options = emptyList())))))
        assertFalse(CartSelection(burger.id, setOf("fries", "salad")).validFor(burger))
        assertFalse(CartSelection(burger.id, setOf("fries", "foreign")).validFor(burger))
        assertEquals(withFries, withFries.toggle(sides, "fries"))
        assertEquals(withSalad, withFries.toggle(sides, "salad").toggle(extras, "cheese"))
        val twoExtras = withSalad.toggle(extras, "onion")
        assertTrue(twoExtras.validFor(burger))
        assertEquals(twoExtras, twoExtras.toggle(extras, "bacon"))
        assertEquals(withSalad, twoExtras.toggle(extras, "onion"))
        assertEquals("111.50", withSalad.unitPrice(burger).toPlainString())
        assertEquals("soda", CartSelection(soda.id).key)
        assertNotEquals(withFries.key, withSalad.key)
    }

    @Test fun previewAndOrderKeepVariantsSeparateAndOmitEmptyOptionIds() = runTest {
        pos.loadCatalog()
        pos.addUnit(CartSelection(soda.id))
        pos.addUnit(withSalad)
        pos.addUnit(withFries)
        val reordered = CartSelection(burger.id, setOf("cheese", "salad"))
        assertEquals(withSalad.key, reordered.key)
        pos.addUnit(reordered)
        assertEquals(mapOf("burger" to 3, "soda" to 1), pos.quantities.first())
        pos.setDiscountCode("POS10")
        pos.applyDiscount()
        assertEquals("308.70", pos.promotion.value.quote?.total.toString())
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Success)
        val lines = orders.single().items
        assertEquals(listOf(
            DirectOrderItemRequest(resourceId = "soda", quantity = 1),
            DirectOrderItemRequest("item", "burger", 2, listOf("cheese", "salad")),
            DirectOrderItemRequest("item", "burger", 1, listOf("fries"))
        ), lines)
        assertEquals(lines.map { DiscountPreviewItem(it.resourceId, it.quantity, it.optionIds) }, previews.single().items)
        assertTrue(pos.cart.value.isEmpty())
        assertTrue(storeCalls.isEmpty())
    }

    @Test fun existingServerUsesOnlyMatchingStorefrontItemsAndValidatesCodeAtCheckout() = runTest {
        menu = listOf(burger.copy(addonGroups = null), soda)
        pos.loadCatalog()
        assertEquals(listOf("demo"), storeCalls)
        assertEquals(listOf(burger, soda), pos.items.value)
        pos.addUnit(CartSelection(soda.id))
        assertTrue(pos.canPreviewCartDiscount)
        pos.addUnit(withSalad)
        assertFalse(pos.canPreviewCartDiscount)
        pos.setDiscountCode("POS10")
        pos.applyDiscount()
        assertTrue(previews.isEmpty())
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Success)
        assertEquals("POS10", orders.single().discountCode)
        assertEquals(withSalad.requestOptions, orders.single().items.last().optionIds)
        assertTrue(pos.canPreviewCartDiscount)
    }

    @Test fun ignoresOtherStorefrontAndSkipsFallbackWithExplicitlyEmptyGroups() = runTest {
        menu = listOf(burger.copy(addonGroups = null))
        storefront = storefront.copy(tenant = StorefrontTenantDto("otro"))
        pos.loadCatalog()
        assertEquals(menu, pos.items.value)
        menu = listOf(burger.copy(addonGroups = emptyList()))
        pos.loadCatalog()
        assertEquals(menu, pos.items.value)
        assertEquals(listOf("demo"), storeCalls)
    }

    @Test fun editingMergesEqualVariantsAndInvalidatesQuoteEvenWhenCountDoesNotChange() = runTest {
        pos.loadCatalog()
        pos.addUnit(CartSelection(soda.id))
        repeat(2) { pos.addUnit(withSalad) }
        pos.addUnit(withFries)
        pos.setDiscountCode("POS10")
        pos.applyDiscount()
        pos.onProductSaved(burger.copy(name = "Doble", addonGroups = emptyList()))
        assertEquals(burger.addonGroups, pos.items.value.first().addonGroups)
        assertNotNull(pos.promotion.value.quote)
        pos.changeOptions(withSalad, withFries)
        assertEquals(mapOf(withFries to 3, CartSelection(soda.id) to 1), pos.cart.value)
        assertNull(pos.promotion.value.quote)
        assertEquals("POS10", pos.promotion.value.code)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
    }

    @Test fun staleOptionCanBeCorrectedAfterRejectionWithoutLosingOtherProducts() = runTest {
        pos.loadCatalog()
        pos.addUnit(CartSelection(soda.id))
        pos.addUnit(withSalad)
        pos.setNotes("Para llevar")
        menu = listOf(burger.copy(addonGroups = listOf(sides)), soda)
        reject = true
        val error = pos.submitDirectOrder() as DirectOrderResult.Error
        assertTrue(error.message.contains("Hamburguesa"))
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Error)
        assertEquals(1, orders.size)
        assertEquals(2, pos.selectedCount)
        reject = false
        pos.changeOptions(withSalad, withFries)
        assertTrue(pos.submitDirectOrder() is DirectOrderResult.Success)
        assertEquals("Para llevar", orders.last().notes)
        assertEquals(listOf(null, listOf("fries")), orders.last().items.map { it.optionIds })
    }

    @Test fun refreshAfterFailedPreviewKeepsUnavailableLineRemovable() = runTest {
        pos.loadCatalog()
        pos.addUnit(withFries)
        pos.addUnit(CartSelection(soda.id))
        pos.setDiscountCode("POS10")
        menu = listOf(soda.copy(addonGroups = emptyList()))
        reject = true
        pos.applyDiscount()
        assertFalse(pos.promotion.value.checking)
        assertNotNull(pos.cartError())
        pos.applyDiscount()
        assertEquals(1, previews.size)
        pos.removeLine(withFries)
        assertNull(pos.cartError())
        assertEquals(mapOf("soda" to 1), pos.quantities.first())
    }

    @Test fun olderCatalogAndSimpleOrderKeepTheirWireFormat() {
        val moshi = Moshi.Builder().build()
        val item = moshi.adapter(CatalogItemDto::class.java)
            .fromJson("""{"id":"soda","name":"Gaseosa","price":"20.00"}""")!!
        assertFalse(item.hasChoices)
        assertTrue(CartSelection(item.id).validFor(item))
        val adapter = moshi.adapter(DirectOrderItemRequest::class.java)
        assertFalse(adapter.toJson(DirectOrderItemRequest(resourceId = item.id, quantity = 1)).contains("optionIds"))
        assertTrue(adapter.toJson(DirectOrderItemRequest("item", burger.id, 1, withFries.requestOptions))
            .contains(""""optionIds":["fries"]"""))
    }
}
