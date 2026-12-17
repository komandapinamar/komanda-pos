package com.komanda.business.features.orders

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Once a request leaves the POS the server may already have notified the customer.
// Wait before dispatch, so undo never requires a compensating mutation.
internal class OrderAction(val id: String, val label: String) {
    private val decision = CompletableDeferred<Boolean>()
    var seconds by mutableIntStateOf(6)
        private set

    fun undo() = decision.complete(false)
    fun confirm() = decision.complete(true)

    suspend fun awaitConfirmation(): Boolean {
        while (seconds > 0) {
            val answer = withTimeoutOrNull(1_000L) { decision.await() }
            if (answer != null) {
                seconds = 0
                return answer
            }
            seconds--
        }
        confirm()
        return decision.await()
    }
}

// Confined to the session's Compose scope. Different orders have independent timers.
internal class OrderActions(
    private val scope: CoroutineScope,
    private val onFailure: (String) -> Unit
) {
    private val active = mutableStateListOf<OrderAction>()
    val actions: List<OrderAction> get() = active

    fun schedule(id: String, label: String, execute: suspend () -> Boolean) {
        if (active.any { it.id == id }) return
        val action = OrderAction(id, label)
        active.add(0, action)
        scope.launch {
            try {
                if (action.awaitConfirmation() && !execute()) onFailure(action.label)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure(action.label)
            } finally {
                active.remove(action)
            }
        }
    }
}
