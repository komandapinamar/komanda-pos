package com.komanda.business.features.pos.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.komanda.business.core.network.*
import com.komanda.business.features.pos.PosManager
import com.komanda.business.ui.theme.KomandaTheme
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class PosPromotionTest {
    @get:Rule val compose = createComposeRule()
    private val orders = CopyOnWriteArrayList<CreateDirectOrderRequest>()
    private var confirmed = 0

    private fun reviewCart(canPreview: Boolean) {
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "listCategories" -> Response.success(CatalogResponse(emptyList<CatalogCategoryDto>()))
                "listItems" -> Response.success(CatalogResponse(listOf(CatalogItemDto("coffee", "Café", price = "100"))))
                "previewDiscount" -> {
                    check(canPreview)
                    val code = (args[1] as DiscountPreviewRequest).discountCode
                    if (code == "SOL") Response.success(DiscountPreviewResponse(true, code, "100", "20", "80"))
                    else Response.success(DiscountPreviewResponse(false, code, "100", "0", "100", "DISCOUNT_EXPIRED"))
                }
                "createDirectOrder" -> {
                    val request = args[2] as CreateDirectOrderRequest
                    orders += request
                    if (request.discountCode == "AYER") {
                        Response.error<TenantOrderResponse>(409, """{"code":"ORDER_CONFLICT"}""".toResponseBody())
                    } else {
                        Response.success(TenantOrderResponse("order", 1, "approved", total = "80", createdAt = "", updatedAt = ""))
                    }
                }
                else -> error(method.name)
            }
        } as KomandaApi
        val manager = PosManager("shop", api, canPreviewDiscount = canPreview)
        compose.setContent { KomandaTheme { PosScreen(manager, onOrderCreated = { confirmed++ }, onBack = {}) } }
        compose.onNodeWithText("Café").performClick()
        compose.onNodeWithText("Ver carrito").performClick()
        compose.onNodeWithText("Código promocional").assertIsDisplayed()
    }

    @Test fun correctApplyRemoveAndConfirmCode() {
        reviewCart(canPreview = true)
        compose.onNode(hasSetTextAction()).performTextInput("ayer")
        compose.onNodeWithText("Crear pedido").assertIsNotEnabled()
        compose.onNodeWithText("Aplicar").performClick()
        compose.onNodeWithText("La promoción venció.").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("sol")
        compose.onNodeWithText("Aplicar").performClick()
        compose.onNodeWithText("SOL · −$20").assertIsDisplayed()
        compose.onNodeWithText("$80").assertIsDisplayed()
        compose.onNodeWithText("Quitar").performClick()
        compose.onNodeWithText("$80").assertDoesNotExist()
        compose.onNodeWithText("Crear pedido").assertIsEnabled()
        assertTrue(orders.isEmpty())
        compose.onNode(hasSetTextAction()).performTextInput("sol")
        compose.onNodeWithText("Aplicar").performClick()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle { assertEquals("SOL", orders.single().discountCode) }
    }

    @Test fun employeeCanUseCodeAtCheckout() {
        reviewCart(canPreview = false)
        compose.onNode(hasSetTextAction()).performTextInput("sol")
        compose.onNodeWithText("Aplicar").assertDoesNotExist()
        compose.onNodeWithText("El código se valida al crear el pedido.").assertIsDisplayed()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle { assertEquals("SOL", orders.single().discountCode) }
    }

    @Test fun employeeCanCorrectRejectedCodeWithoutRebuildingCart() {
        reviewCart(canPreview = false)
        compose.onNode(hasSetTextAction()).performTextInput("ayer")
        compose.onNodeWithText("Crear pedido").performClick()
        compose.onNodeWithText("Revisá el código", substring = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextContains("ayer")
        compose.runOnIdle { assertEquals(0, confirmed) }
        compose.onNode(hasSetTextAction()).performTextReplacement("sol")
        compose.onNodeWithText("Revisá el código", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle {
            assertEquals(listOf("AYER", "SOL"), orders.map { it.discountCode })
            assertEquals(orders.first().items, orders.last().items)
            assertEquals(1, confirmed)
        }
    }
}
