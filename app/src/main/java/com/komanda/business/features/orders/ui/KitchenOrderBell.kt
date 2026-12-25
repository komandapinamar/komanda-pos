package com.komanda.business.features.orders.ui

import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.komanda.business.R
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.OrderStatuses
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.features.orders.SnapshotState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

internal fun kitchenArrivals(
    orders: StateFlow<List<AdminDashboardOrder>>,
    snapshotState: StateFlow<SnapshotState>
) = flow {
    snapshotState.first { it == SnapshotState.Ready }
    var previous: Set<String>? = null
    orders.collect { tickets ->
        val known = previous
        val current = mutableSetOf<String>()
        for (ticket in tickets) {
            if (ticket.isInKitchenStage) {
                if (current.add(ticket.id) && known != null && ticket.id !in known) emit(Unit)
            } else if (ticket.status == OrderStatuses.READY) {
                current.add(ticket.id)
            }
        }
        previous = current
    }
}

@Composable
internal fun KitchenOrderBell(orderManager: OrderManager) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(orderManager, lifecycle, context) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val sounds = SoundPool.Builder()
                .setMaxStreams(2)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()
            try {
                val loaded = CompletableDeferred<Boolean>()
                sounds.setOnLoadCompleteListener { _, _, status -> loaded.complete(status == 0) }
                val bell = sounds.load(context, R.raw.kitchen_bell, 1)
                if (bell == 0) return@repeatOnLifecycle
                kitchenArrivals(orderManager.orders, orderManager.snapshotState).buffer().collect {
                    if (loaded.await()) {
                        sounds.play(bell, 1f, 1f, 1, 0, 1f)
                        delay(300)
                    }
                }
            } finally {
                sounds.release()
            }
        }
    }
}
