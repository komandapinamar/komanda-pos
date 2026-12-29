package com.komanda.business.features.orders.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.SseOrderEventListener
import com.komanda.business.core.network.TenantOrderEvent
import com.komanda.business.core.network.TenantOrderLineResponse
import com.komanda.business.core.network.TenantOrderResponse
import com.komanda.business.core.network.TenantOrdersListResponse
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.ui.theme.KomandaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy

class KitchenCancellationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancellationsAreSpokenOnceAndRemainUntilAcknowledgedInOrder() {
        val listener = SseOrderEventListener("https://example.invalid/", "test")
        val orders = listOf("128", "127").map { number ->
            TenantOrderResponse(
                id = "ticket-$number", purchaseNumber = number,
                fulfillmentStatus = "preparing", paymentStatus = "paid",
                customer = mapOf("name" to "Cliente $number"), createdAt = "", updatedAt = "",
                lines = listOf(TenantOrderLineResponse(name = "Hamburguesa", quantity = 2))
            )
        }
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "listOrders" -> Response.success(TenantOrdersListResponse(orders))
                "getOrder" -> Response.success(orders.first { it.id == args!![1] }.copy(
                    fulfillmentStatus = "cancelled", paymentStatus = "refunded", lines = emptyList()
                ))
                else -> error(method.name)
            }
        } as KomandaApi
        val manager = OrderManager("test", api, listener)
        val spoken = mutableListOf<String>()
        runBlocking { check(listener.reconcile()) }
        compose.setContent {
            KomandaTheme {
                OrdersDashboardScreen(
                    orderManager = manager, kitchenMode = true, onKitchenModeChange = {},
                    onVisibilityChange = {}, onNavigateToPos = {}, onOpenHistory = {},
                    onAnnounceCancellation = { spoken.add(it) }
                )
            }
        }
        compose.onNodeWithText("Total de productos").assertIsDisplayed()
        val first = TenantOrderEvent("ticket-128", "1", "preparing", "cancelled")
        runBlocking {
            check(listener.applyEvent(first))
            check(listener.applyEvent(first))
            check(listener.applyEvent(TenantOrderEvent("ticket-127", "2", "preparing", "cancelled")))
        }
        compose.onNodeWithText("Pedido #128 cancelado").assertIsDisplayed()
        compose.onNodeWithText("Cliente 128").assertIsDisplayed()
        compose.onNodeWithText("2× Hamburguesa").assertIsDisplayed()
        compose.onNodeWithText("2 cancelaciones por confirmar").assertIsDisplayed()
        compose.onNodeWithText("Entendido").performClick()
        compose.onNodeWithText("Pedido #127 cancelado").assertIsDisplayed()
        compose.onNodeWithText("Entendido").performClick()
        compose.onNodeWithText("Entendido").assertDoesNotExist()
        compose.onNodeWithText("No hay tickets pendientes en cocina.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("128", "127"), spoken) }
    }
}
