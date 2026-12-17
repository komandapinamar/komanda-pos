package com.komanda.business.features.orders

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrderActionsTest {
    @Test fun undoBeforeDeadlineSuppressesEverySideEffect() = runTest {
        val queue = OrderActions(this) { error(it) }
        var submitted = false
        queue.schedule("a", "Entregado") { submitted = true; true }
        advanceTimeBy(5_999)
        val action = queue.actions.single()
        assertEquals(1, action.seconds)
        assertTrue(action.undo())
        assertFalse(action.confirm())
        advanceUntilIdle()
        assertFalse(submitted)
        assertTrue(queue.actions.isEmpty())
    }

    @Test fun timeoutsAndImmediateConfirmationAreIndependentAndCannotDuplicate() = runTest {
        val queue = OrderActions(this) { error(it) }
        val sent = mutableListOf<String>()
        for (id in listOf("a", "b", "a", "c")) {
            queue.schedule(id, "Listo para entregar") { sent.add(id) }
        }
        assertEquals(3, queue.actions.size)
        val first = queue.actions.single { it.id == "a" }
        first.confirm()
        assertFalse(first.undo())
        queue.actions.single { it.id == "b" }.undo()
        advanceTimeBy(5_999)
        assertEquals(listOf("a"), sent)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("a", "c"), sent)
        assertTrue(queue.actions.isEmpty())
    }

    @Test fun logoutCancelsPendingActionsAndFailuresReleaseTheOrder() = runTest {
        val errors = mutableListOf<String>()
        val session = CoroutineScope(coroutineContext + Job())
        val queue = OrderActions(session) { errors.add(it) }
        queue.schedule("a", "Anular") { false }
        queue.actions.single().confirm()
        runCurrent()
        assertEquals(listOf("Anular"), errors)
        assertTrue(queue.actions.isEmpty())
        queue.schedule("a", "Entregar") { error("No debe enviarse tras cerrar sesión") }
        runCurrent()
        session.cancel()
        advanceUntilIdle()
        assertTrue(queue.actions.isEmpty())
        assertEquals(listOf("Anular"), errors)
    }
}
