package com.komanda.business.features.orders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.ui.theme.Amber400
import com.komanda.business.ui.theme.Red400
import com.komanda.business.ui.theme.Zinc300
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun PedidosYaSummary(order: AdminDashboardOrder, kitchen: Boolean = false) {
    val info = order.pedidosYa ?: return
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp)
            .background(Color(0xFF351821), RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            listOfNotNull(
                if (info.test) "PRUEBA · NO PREPARAR" else null,
                "PedidosYa #${info.reference}", info.method,
                info.promisedTime?.let { if (info.preOrder) "Programado $it" else "Horario $it" }
            ).joinToString("  ·  "),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp
        )
        if (!kitchen) {
            Text(info.paymentLabel(order.paymentStatus == "paid"), color = Zinc300)
            info.address?.let { Text(it, color = Zinc300) }
            if (info.delivery == "rider" && (info.payRestaurant?.toDoubleOrNull() ?: 0.0) > 0)
                Text("Recibir del repartidor $${info.payRestaurant}", color = Amber400)
        }
        if (info.courierArrived) Text("El repartidor está esperando", color = Amber400)
        if (info.stockWarning) Text("Revisá el stock y los productos sin vincular.", color = Amber400)
        if (info.pendingAction != null) Text("Esperando confirmación de PedidosYa…", color = Amber400)
        if (info.syncError != null) Text("Cambio sin confirmar. Revisá el pedido antes de reintentar.", color = Red400)
    }
}

private val reasons = listOf(
    "ITEM_UNAVAILABLE" to "Producto agotado",
    "TOO_BUSY" to "Cocina saturada",
    "CLOSED" to "Local cerrado",
    "MENU_ACCOUNT_SETTINGS" to "Error en la carta o el precio",
    "TECHNICAL_PROBLEM" to "Problema técnico"
)

@Composable
internal fun PedidosYaDecision(
    order: AdminDashboardOrder,
    busy: Boolean,
    onDecision: (Int?, String?) -> Unit
) {
    val info = order.pedidosYa ?: return
    val deadline = AdminDashboardOrder.parseIsoTimestamp(info.expiresAt)
    var now by remember(order.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(order.id, deadline) {
        while (deadline != null && now < deadline) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val expired = deadline != null && now >= deadline
    val enabled = !expired && !busy && info.pendingAction == null
    var dialog by remember(order.id, order.version) { mutableStateOf<String?>(null) }
    if (deadline != null) {
        val remaining = ((deadline - now) / 1000).coerceAtLeast(0)
        Text(
            if (expired) "Plazo vencido" else "Responder en %d:%02d".format(remaining / 60, remaining % 60),
            color = if (remaining < 60) Red400 else Amber400
        )
    }
    Button(onClick = { dialog = "accept" }, enabled = enabled) { Text(if (info.test) "Aceptar prueba" else "Aceptar pedido") }
    OutlinedButton(onClick = { dialog = "reject" }, enabled = enabled) { Text("Rechazar", color = Red400) }

    if (dialog != null && enabled) {
        val accept = dialog == "accept"
        val fixedTime = info.promisedTime != null && (info.preOrder || info.delivery == "rider")
        var minutes by remember { mutableIntStateOf(20) }
        var useSuggested by remember { mutableStateOf(info.promisedTime != null) }
        var reason by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text((if (accept) "Aceptar" else "Rechazar") + " PedidosYa #${info.reference}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (accept) {
                        Text(info.method)
                        info.promisedTime?.let { Text("Horario solicitado · $it") }
                        if (!fixedTime) {
                            Text(if (useSuggested) "Se respetará el horario solicitado" else if (info.delivery == "vendor") "Tiempo hasta la entrega · $minutes min" else "Tiempo estimado · $minutes min")
                            Slider(
                                value = minutes.toFloat(), valueRange = 5f..120f, steps = 22,
                                onValueChange = {
                                    minutes = (it / 5).roundToInt() * 5
                                    useSuggested = false
                                }
                            )
                            if (info.promisedTime != null && !useSuggested) {
                                TextButton(onClick = { useSuggested = true }) { Text("Usar horario solicitado") }
                            }
                        }
                    } else {
                        Text("Elegí el motivo que se enviará a PedidosYa.")
                        reasons.forEach { (value, label) ->
                            TextButton(onClick = { reason = value }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (reason == value) "✓ $label" else label)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = accept || reason != null, onClick = {
                    dialog = null
                    onDecision(if (accept && !useSuggested) minutes else null, reason)
                }) { Text(if (accept) "Confirmar y preparar" else "Confirmar rechazo") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Volver") } }
        )
    }
}
