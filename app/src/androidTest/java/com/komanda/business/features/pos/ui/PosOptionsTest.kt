package com.komanda.business.features.pos.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.komanda.business.core.network.*
import com.komanda.business.features.pos.CheckoutAttemptStore
import com.komanda.business.features.pos.PosManager
import com.komanda.business.ui.theme.KomandaTheme
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.UUID

class PosOptionsTest {
    @get:Rule val compose = createComposeRule()
    private val side = AddonGroupDto("side", "Guarnición", 1, 1, listOf(
        AddonOptionDto("fries", "Papas", "0.00"), AddonOptionDto("salad", "Ensalada", "25.00")
    ))
    private val burger = CatalogItemDto("burger", "Hamburguesa", price = "100.00", addonGroups = listOf(side))
    private val soda = CatalogItemDto("soda", "Gaseosa", price = "20.00")
    private val requests = mutableListOf<CreateDirectOrderRequest>()
    private val keys = mutableListOf<String>()
    private var confirmed = 0

    private fun showPos(product: CatalogItemDto = burger, failFirst: Int = 0) {
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "listCategories" -> Response.success(CatalogResponse(emptyList<CatalogCategoryDto>()))
                "listItems" -> Response.success(CatalogResponse(listOf(soda, product)))
                "createDirectOrder" -> {
                    keys += args[1] as String
                    requests += args[2] as CreateDirectOrderRequest
                    if (requests.size <= failFirst) Response.error<TenantOrderResponse>(500, "{}".toResponseBody())
                    else Response.success(TenantOrderResponse("id", 1, "approved", createdAt = "", updatedAt = ""))
                }
                else -> error(method.name)
            }
        } as KomandaApi
        val store = CheckoutAttemptStore(InstrumentationRegistry.getInstrumentation().targetContext, "pos_options_test")
        val pos = PosManager(UUID.randomUUID().toString(), api, attemptStore = store, canPreviewDiscount = true)
        compose.setContent { KomandaTheme { PosScreen(pos, onOrderCreated = { confirmed++ }, onBack = {}) } }
    }

    @Test fun mixedOrderRequiresSideAndAllowsCorrectionBeforeConfirmation() {
        showPos(failFirst = 2)
        compose.onNodeWithText("Gaseosa").performClick()
        compose.onNodeWithText("Hamburguesa").performClick()
        compose.onNodeWithText("Agregar · $100").assertIsNotEnabled()
        compose.onNodeWithText("Ensalada").performClick()
        compose.onNodeWithText("Agregar · $125").performClick()
        compose.onNodeWithText("$145").assertIsDisplayed()
        compose.onNodeWithText("Ver carrito").performClick()
        compose.onNodeWithText("Ensalada").assertIsDisplayed()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle {
            assertEquals(0, confirmed)
            assertEquals(2, keys.size)
            assertEquals(keys.first(), keys.last())
        }
        compose.onNodeWithText("Cambiar opciones").performClick()
        compose.onNodeWithText("Papas").performClick()
        compose.onNodeWithText("Guardar · $100").performClick()
        compose.onNodeWithText("$120").assertIsDisplayed()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle {
            assertEquals(1, confirmed)
            assertNotEquals(keys.first(), keys.last())
            assertEquals(listOf("salad"), requests.first().items.last().optionIds)
            assertEquals(listOf(null, listOf("fries")), requests.last().items.map { it.optionIds })
        }
    }

    @Test fun unavailableRequiredGroupCanBeCancelledWithoutBlockingSimpleOrder() {
        showPos(burger.copy(addonGroups = listOf(side.copy(options = emptyList()))))
        compose.onNodeWithText("Hamburguesa").performClick()
        compose.onNodeWithText("No hay suficientes opciones", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Agregar · $100").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Ver carrito").assertIsNotEnabled()
        compose.onNodeWithText("Gaseosa").performClick()
        compose.onNodeWithText("Ver carrito").performClick()
        compose.onNodeWithText("Crear pedido").performClick()
        compose.runOnIdle {
            assertEquals(1, confirmed)
            assertEquals(DirectOrderItemRequest("item", "soda", 1), requests.single().items.single())
        }
    }
}
