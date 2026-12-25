package com.komanda.business.features.orders.ui

import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.CustomerInfo
import com.komanda.business.features.orders.SnapshotState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KitchenOrderBellTest {
    private val orders = MutableStateFlow(emptyList<AdminDashboardOrder>())
    private val snapshot = MutableStateFlow<SnapshotState>(SnapshotState.Ready)
    private var rings = 0
    private val arrivals = kitchenArrivals(orders, snapshot).onEach { rings++ }

    private fun order(id: String, status: String = "approved") = AdminDashboardOrder(
        id = id, purchaseNumber = id, customer = CustomerInfo(), status = status,
        paymentStatus = "paid", createdAt = "", updatedAt = ""
    )

    @Test fun firstSuccessfulSnapshotIsSilentEvenAfterAnError() = runTest {
        snapshot.value = SnapshotState.Loading
        arrivals.launchIn(backgroundScope)
        runCurrent()
        snapshot.value = SnapshotState.Error
        orders.value = listOf(order("old"))
        runCurrent()
        snapshot.value = SnapshotState.Ready
        runCurrent()
        assertEquals(0, rings)

        orders.value = listOf(order("new"), order("old"))
        runCurrent()
        assertEquals(1, rings)
    }

    @Test fun arrivalsAreIdentifiedByIdEvenIfTheTicketCountStaysTheSame() = runTest {
        orders.value = listOf(order("old"))
        arrivals.launchIn(backgroundScope)
        runCurrent()
        orders.value = listOf(order("new", "preparing"))
        runCurrent()
        assertEquals(1, rings)

        orders.value = listOf(order("new", "ready"))
        runCurrent()
        orders.value = listOf(order("new"))
        runCurrent()
        orders.value = listOf(order("new", "preparing").copy(version = 2))
        runCurrent()
        assertEquals(1, rings)
    }

    @Test fun pendingCashOnlyRingsWhenPaidAndEachNewOrderInABatchRingsOnce() = runTest {
        arrivals.launchIn(backgroundScope)
        runCurrent()
        val cash = order("cash").copy(tender = "cash", paymentStatus = "pending")
        orders.value = listOf(cash, order("ready", "ready"))
        runCurrent()
        assertEquals(0, rings)

        val paid = cash.copy(paymentStatus = "paid")
        orders.value = listOf(paid, order("other"), order("other"))
        runCurrent()
        assertEquals(2, rings)
        orders.value = listOf(order("other"), paid)
        runCurrent()
        assertEquals(2, rings)
    }

    @Test fun returningToKitchenDoesNotReplayOrdersReceivedWhileAway() = runTest {
        val firstVisit = arrivals.launchIn(backgroundScope)
        runCurrent()
        firstVisit.cancelAndJoin()
        orders.value = listOf(order("elsewhere"))
        arrivals.launchIn(backgroundScope)
        runCurrent()
        assertEquals(0, rings)
        orders.value += order("here")
        runCurrent()
        assertEquals(1, rings)
    }
}
