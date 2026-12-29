package com.komanda.business.features.orders.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.ui.theme.KomandaTokens
import java.io.Serializable

private data class CancelledTicket(
    val number: String,
    val customer: String,
    val items: List<String>
) : Serializable

@Composable
internal fun KitchenCancellationAlerts(
    orderManager: OrderManager,
    onCancellation: (AdminDashboardOrder) -> Unit
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val notify by rememberUpdatedState(onCancellation)
    var pending by rememberSaveable(orderManager) { mutableStateOf(emptyList<CancelledTicket>()) }

    LaunchedEffect(orderManager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            orderManager.kitchenCancellations.collect { ticket ->
                pending += CancelledTicket(
                    ticket.purchaseNumber,
                    ticket.customer.name,
                    ticket.lines.map { "${it.quantity}× ${it.name}" }
                )
                notify(ticket)
            }
        }
    }

    val ticket = pending.firstOrNull() ?: return
    key(ticket) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = KomandaTokens.Surface),
                border = BorderStroke(2.dp, KomandaTokens.Error)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null, tint = KomandaTokens.Error)
                        Text(
                            "Pedido #${ticket.number} cancelado",
                            color = KomandaTokens.Error, fontWeight = FontWeight.Bold,
                            fontSize = 28.sp, lineHeight = 32.sp, textAlign = TextAlign.Center
                        )
                        Text("No preparar ni entregar", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(ticket.customer, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        ticket.items.forEach { item ->
                            Text(item, fontSize = 16.sp, color = KomandaTokens.TextSecondary)
                        }
                    }
                    if (pending.size > 1) {
                        Text("${pending.size} cancelaciones por confirmar", color = KomandaTokens.Error)
                    }
                    Button(
                        onClick = { pending = pending.drop(1) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = KomandaTokens.Error,
                            contentColor = KomandaTokens.Background
                        )
                    ) {
                        Text("Entendido", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
