package com.komanda.business.features.orders.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.komanda.business.core.network.*
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.ui.theme.KomandaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class OrderHistoryScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun historyShowsClosedOrdersAndConfirmsAReasonBeforeRestoringOne() {
        val time = "2026-12-24T12:00:00Z"
        val order = HistoryOrder(
            "one", "52", "Juli", "delivered", "paid", "4500.00", "ARS", time, 3,
            listOf(
                OrderChange("35", null, "approved", time),
                OrderChange("36", "approved", "ready", time),
                OrderChange("37", "ready", "delivered", time)
            ),
            RevertTarget("37", "ready")
        )
        val cancelled = order.copy(
            id = "two", purchaseNumber = "53", customerName = "Marco", fulfillmentStatus = "cancelled",
            paymentStatus = "refunded", changes = emptyList(), revert = null
        )
        val requests = CopyOnWriteArrayList<RevertOrderRequest>()
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "orderHistory" -> {
                    val result = if (requests.isEmpty()) order else order.copy(
                        fulfillmentStatus = "ready", version = 4, revert = RevertTarget("36", "approved"),
                        changes = order.changes + OrderChange("38", "delivered", "ready", time, requests.first().reason, "37")
                    )
                    Response.success(OrderHistoryPage(listOf(result, cancelled)))
                }
                "revertOrder" -> {
                    requests.add(args!![3] as RevertOrderRequest)
                    Response.success(TenantOrderResponse(
                        "one", "52", "ready", "paid", createdAt = time, updatedAt = time, version = 4
                    ))
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as KomandaApi
        val manager = OrderManager("tenant", api, SseOrderEventListener("https://example.invalid", "tenant"))
        compose.setContent {
            KomandaTheme { OrderHistoryScreen(manager, "Comercio de prueba", {}) }
        }
        compose.onNodeWithText("#53").assertIsDisplayed().performClick()
        compose.onNodeWithText("Este pedido ya tiene una devolución.").assertExists()
        compose.onNodeWithContentDescription("Cerrar").performClick()
        compose.onNodeWithText("#52").assertIsDisplayed().performClick()
        compose.onNodeWithText("Volver a Listo para entregar").performClick()
        compose.onNodeWithText("Confirmar corrección").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performClick()
        assertEquals(0, requests.size)
        compose.onNodeWithText("Volver a Listo para entregar").performClick()
        compose.onNodeWithText("Toqué el pedido equivocado").performScrollTo().performClick()
        compose.onNodeWithText("Confirmar corrección").performClick()
        compose.onNodeWithText("Ya está en el tablero.", substring = true).assertExists()
        assertEquals(listOf(RevertOrderRequest("37", "Toqué el pedido equivocado")), requests.toList())
        compose.onNodeWithText("#52").assertIsDisplayed().performClick()
        compose.onNodeWithText("Corrección · Entregado → Listo para entregar").assertExists()
    }
}
