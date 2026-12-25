package com.komanda.business.features.orders

import com.komanda.business.core.auth.FakeKomandaApi
import com.komanda.business.core.network.*
import com.squareup.moshi.Moshi
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class OrderHistoryTest {
    private val timestamp = "2026-12-24T12:00:00Z"
    private val order = HistoryOrder(
        "ticket", "52", "Juli", "delivered", "paid", "4500.00", "ARS", timestamp,
        3, emptyList(), RevertTarget("37", "ready")
    )
    private val restored = TenantOrderResponse(
        id = "ticket", purchaseNumber = "52", fulfillmentStatus = "ready", paymentStatus = "paid",
        createdAt = timestamp, updatedAt = timestamp, version = 4
    )

    @Test fun historyUsesTheAuthenticatedTenantAndPreservesTheServerCursor() = runBlocking {
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun orderHistory(tenantId: String, query: String?, status: String?, cursor: String?): Response<OrderHistoryPage> {
                assertEquals("shop", tenantId)
                assertEquals("Juli", query)
                assertEquals("delivered", status)
                assertEquals("time|uuid", cursor)
                return Response.success(OrderHistoryPage(listOf(order), "next"))
            }
        }
        val manager = OrderManager("shop", api, SseOrderEventListener("https://example.test", "shop"))
        val page = manager.orderHistory(" Juli ", "delivered", "time|uuid")
        assertEquals(listOf(order), page.data)
        assertEquals("next", page.nextCursor)
    }

    @Test fun restoresDeliveredTicketOnlyAfterAcknowledgementAndNeverPrintsIt() = runBlocking {
        val requests = mutableListOf<RevertOrderRequest>()
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun revertOrder(
                tenantId: String, orderId: String, version: String, body: RevertOrderRequest
            ): Response<TenantOrderResponse> {
                assertEquals("shop", tenantId)
                assertEquals("ticket", orderId)
                assertEquals("3", version)
                requests.add(body)
                return Response.success(restored)
            }
        }
        val manager = OrderManager("shop", api, SseOrderEventListener("https://example.test", "shop"))
        assertEquals(RevertResult.Conflict, manager.revertOrder(order.copy(revert = null), "Error"))
        assertEquals(RevertResult.Conflict, manager.revertOrder(order.copy(paymentStatus = "refunded"), "Error"))
        assertEquals(RevertResult.Conflict, manager.revertOrder(order, "    "))
        assertTrue(requests.isEmpty())
        assertTrue(manager.orders.value.isEmpty())
        assertEquals(RevertResult.Success, manager.revertOrder(order, " Error de entrega "))
        assertEquals(listOf(RevertOrderRequest("37", "Error de entrega")), requests)
        assertEquals("ready", manager.orders.value.single().status)
        assertEquals(4, manager.orders.value.single().version)
    }

    @Test fun conflictsAndInvalidRepliesCannotResurrectAnOrder() = runBlocking {
        for ((response, expected) in listOf(
            Response.error<TenantOrderResponse>(409, "".toResponseBody()) to RevertResult.Conflict,
            Response.success(restored.copy(id = "different")) to RevertResult.Unconfirmed,
            Response.success(restored.copy(version = 3)) to RevertResult.Unconfirmed,
            Response.success(restored.copy(fulfillmentStatus = "delivered")) to RevertResult.Unconfirmed
        )) {
            val api = object : KomandaApi by FakeKomandaApi() {
                override suspend fun revertOrder(
                    tenantId: String, orderId: String, version: String, body: RevertOrderRequest
                ) = response
            }
            val manager = OrderManager("shop", api, SseOrderEventListener("https://example.test", "shop"))
            assertEquals(expected, manager.revertOrder(order, "Error de entrega"))
            assertTrue(manager.orders.value.isEmpty())
        }
    }

    @Test fun contractCarriesTheOriginalSequenceAndNoClientChosenDestination() {
        val moshi = Moshi.Builder().build()
        val json = moshi.adapter(RevertOrderRequest::class.java).toJson(RevertOrderRequest("37", "Error"))
        assertTrue(json.contains("\"action\":\"revert\""))
        assertFalse(json.contains("fulfillmentStatus"))
        val adapter = moshi.adapter(OrderHistoryPage::class.java)
        val page = OrderHistoryPage(listOf(order.copy(changes = listOf(
            OrderChange("39", "delivered", "ready", timestamp, "Error", "37")
        ))))
        assertEquals(page, adapter.fromJson(adapter.toJson(page)))
    }
}
