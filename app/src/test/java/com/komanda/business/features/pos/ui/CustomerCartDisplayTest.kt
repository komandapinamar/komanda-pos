package com.komanda.business.features.pos.ui

import com.komanda.business.core.network.CatalogItemDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CustomerCartDisplayTest {
    private val catalog = MutableStateFlow(listOf(
        CatalogItemDto(id = "coffee", name = "Espresso", price = "2400.00"),
        CatalogItemDto(id = "pastry", name = "Medialuna", price = "1300.00")
    ))
    private val quantities = MutableStateFlow(emptyMap<String, Int>())

    @Test
    fun emptyCartAndSuccessfulCheckoutReturnToVideo() = runTest {
        val screens = mutableListOf<String?>()
        backgroundScope.launch { observeCustomerCart(catalog, quantities) { screens.add(it) } }
        runCurrent()
        quantities.value = mapOf("coffee" to 1)
        runCurrent()
        quantities.value = mapOf("coffee" to 2, "pastry" to 1)
        runCurrent()
        quantities.value = emptyMap() // PosManager.clearForm() tras crear el pedido.
        runCurrent()

        assertEquals(listOf(null, "1 × Espresso", "2 × Espresso\n1 × Medialuna", null), screens)
    }

    @Test
    fun leavingManualOrderHidesTheDraftWithoutClearingIt() = runTest {
        quantities.value = mapOf("coffee" to 1)
        var screen: String? = null
        val order = launch { observeCustomerCart(catalog, quantities) { screen = it } }
        runCurrent()
        assertEquals("1 × Espresso", screen)
        order.cancelAndJoin()
        assertNull(screen)
        assertEquals(1, quantities.value["coffee"])
    }

    @Test
    fun noEmptyTicketWhenAllProductsAreRemovedOrUnavailable() = runTest {
        val screens = mutableListOf<String?>()
        quantities.value = mapOf("coffee" to 1)
        backgroundScope.launch { observeCustomerCart(catalog, quantities) { screens.add(it) } }
        runCurrent()
        quantities.value = mapOf("coffee" to 0, "unknown" to 2)
        runCurrent()
        quantities.value = emptyMap()
        runCurrent()

        assertEquals(listOf("1 × Espresso", null), screens)
    }
}
