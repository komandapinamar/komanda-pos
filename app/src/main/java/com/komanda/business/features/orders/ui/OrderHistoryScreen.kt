package com.komanda.business.features.orders.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.OrderStatuses
import com.komanda.business.core.network.HistoryOrder
import com.komanda.business.features.billing.BillingService
import com.komanda.business.features.billing.InvoiceDialog
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.features.orders.RevertResult
import com.komanda.business.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

private val filters = linkedMapOf(
    null to "Todos",
    OrderStatuses.APPROVED to "Recibidos",
    OrderStatuses.PREPARING to "En preparación",
    OrderStatuses.READY to "Listos",
    OrderStatuses.DELIVERED to "Entregados",
    OrderStatuses.CANCELLED to "Cancelados"
)

private fun statusName(status: String?) = when (status) {
    OrderStatuses.APPROVED -> "Recibido"
    OrderStatuses.PREPARING -> "En preparación"
    null -> "Sin estado"
    else -> AdminDashboardOrder.statusLabel(status)
}

private fun paymentName(status: String) = when (status) {
    "paid" -> "Pagado"
    "pending" -> "Pago pendiente"
    "refunded" -> "Pago devuelto"
    "verification_required" -> "Pago en revisión"
    "failed" -> "Pago rechazado"
    else -> "Sin confirmar"
}

private fun HistoryOrder.amount(): String {
    val value = total.toBigDecimalOrNull() ?: return "$currency $total"
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag("es-AR"))
    format.maximumFractionDigits = 2
    return (if (currency == "ARS") "$" else "$currency ") + format.format(value)
}

@Composable
fun OrderHistoryScreen(
    orderManager: OrderManager,
    tenantName: String,
    onBack: () -> Unit,
    billingService: BillingService? = null
) {
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<HistoryOrder?>(null) }
    var sending by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lastUpdate by orderManager.lastUpdatedAt.collectAsState()
    val grid = rememberLazyGridState()
    BackHandler(enabled = sending) { }

    Scaffold(containerColor = Zinc950) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver a pedidos")
                }
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text("Historial de pedidos", fontWeight = FontWeight.SemiBold, fontSize = 23.sp)
                    if (tenantName.isNotBlank()) {
                        Text(tenantName, color = Zinc400, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = { revision++ }) { Icon(Icons.Default.Refresh, "Actualizar historial") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(100) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isEmpty()) null else ({
                    IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Borrar búsqueda") }
                }),
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Número de pedido o cliente") },
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { (key, label) ->
                    FilterChip(
                        selected = key == status,
                        onClick = { status = key },
                        shape = CircleShape,
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Zinc100, selectedLabelColor = Zinc950
                        )
                    )
                }
            }
            notice?.let {
                Row(
                    Modifier.fillMaxWidth().background(Zinc800, RoundedCornerShape(14.dp)).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(it, Modifier.weight(1f), fontSize = 14.sp)
                    IconButton(onClick = { notice = null }) { Icon(Icons.Default.Close, "Cerrar aviso") }
                }
            }

            key(orderManager, query, status, revision) {
                var rows by remember { mutableStateOf(emptyList<HistoryOrder>()) }
                var cursor by remember { mutableStateOf<String?>(null) }
                var next by remember { mutableStateOf<String?>(null) }
                var retry by remember { mutableIntStateOf(0) }
                var loading by remember { mutableStateOf(true) }
                var error by remember { mutableStateOf(false) }
                val snapshot = remember { lastUpdate }
                LaunchedEffect(cursor, retry) {
                    loading = true
                    error = false
                    if (cursor == null) {
                        grid.scrollToItem(0)
                        if (query.isNotBlank()) delay(300)
                    }
                    try {
                        val page = orderManager.orderHistory(query, status, cursor)
                        rows = (rows + page.data).distinctBy { it.id }
                        next = page.nextCursor?.takeUnless { it == cursor }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = true
                    } finally {
                        loading = false
                    }
                }
                if (snapshot != lastUpdate && !loading && !error) {
                    TextButton(onClick = { revision++ }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Hay cambios · Actualizar historial")
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(340.dp), state = grid, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(rows, key = { it.id }) { order ->
                        HistoryCard(order) { selected = order }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when {
                                loading -> CircularProgressIndicator(Modifier.size(28.dp))
                                error -> {
                                    Text("No se pudo cargar el historial.", color = Red400)
                                    OutlinedButton(onClick = { retry++ }) { Text("Reintentar") }
                                }
                                rows.isEmpty() -> {
                                    Text("No hay pedidos para mostrar.", color = Zinc400)
                                    if (query.isNotEmpty() || status != null) {
                                        TextButton(onClick = { query = ""; status = null }) { Text("Limpiar filtros") }
                                    }
                                }
                                next != null -> OutlinedButton(onClick = { cursor = next }) { Text("Ver más pedidos") }
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { order ->
        HistoryDialog(order, sending, billingService, onClose = { selected = null }) { reason ->
            if (!sending) {
                sending = true
                scope.launch {
                    try {
                        notice = when (orderManager.revertOrder(order, reason)) {
                            RevertResult.Success -> "Pedido #${order.purchaseNumber} · ${statusName(order.revert?.toStatus)}. Ya está en el tablero."
                            RevertResult.Conflict -> "El pedido cambió en otra pantalla. Revisá el estado actualizado."
                            RevertResult.Unconfirmed -> "No pudimos confirmar el cambio. Revisá el estado antes de reintentar."
                        }
                        selected = null
                        revision++
                    } finally {
                        sending = false
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: String) {
    val color = when (status) {
        OrderStatuses.READY -> Emerald600
        OrderStatuses.CANCELLED -> Red400
        OrderStatuses.DELIVERED -> Zinc300
        else -> Amber400
    }
    Text(
        statusName(status), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(color.copy(alpha = 0.12f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun HistoryCard(order: HistoryOrder, onClick: () -> Unit) {
    Card(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Zinc900),
        border = BorderStroke(1.dp, KomandaTokens.Border), shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#${order.purchaseNumber}", modifier = Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                StatusBadge(order.fulfillmentStatus)
            }
            Text(
                order.customerName.ifBlank { "Mostrador" }, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("${order.amount()} · ${paymentName(order.paymentStatus)}", color = Zinc400, fontSize = 14.sp)
            HorizontalDivider(color = KomandaTokens.BorderSubtle)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(AdminDashboardOrder.formatDate(order.updatedAt), Modifier.weight(1f), color = Zinc400, fontSize = 13.sp)
                if (order.revert != null) {
                    Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (order.revert != null) "Ver y corregir" else "Ver detalle", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun HistoryDialog(
    order: HistoryOrder,
    sending: Boolean,
    billingService: BillingService?,
    onClose: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var billing by remember(order, billingService) { mutableStateOf(false) }
    if (billing && billingService != null) {
        InvoiceDialog(order.id, billingService) { billing = false }
        return
    }
    var confirming by remember(order) { mutableStateOf(false) }
    var reason by remember(order) { mutableStateOf("") }
    val target = order.revert
    val close = {
        if (!sending) {
            if (confirming) confirming = false else onClose()
        }
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(dismissOnBackPress = !sending, dismissOnClickOutside = !sending)
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().imePadding(),
            shape = RoundedCornerShape(24.dp), color = Zinc900, border = BorderStroke(1.dp, KomandaTokens.Border)
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pedido #${order.purchaseNumber}", Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = close, enabled = !sending) { Icon(Icons.Default.Close, "Cerrar") }
                }
                key(confirming) {
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(order.customerName.ifBlank { "Mostrador" }, fontWeight = FontWeight.Medium, fontSize = 18.sp)
                        Text("${order.amount()} · ${paymentName(order.paymentStatus)}", color = Zinc400)
                        StatusBadge(order.fulfillmentStatus)
                        HorizontalDivider(color = KomandaTokens.Border)
                        if (confirming && target != null) {
                            Text("¿Volver a «${statusName(target.toStatus)}»?", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "El cambio se verá en todas las pantallas. Se mantiene el cobro y no se repite la impresión. Los avisos ya enviados no se pueden retirar.",
                                fontSize = 14.sp, color = Zinc400
                            )
                            OutlinedTextField(
                                value = reason, onValueChange = { reason = it.take(200) },
                                modifier = Modifier.fillMaxWidth(), enabled = !sending,
                                label = { Text("Motivo de la corrección") }, maxLines = 3,
                                shape = RoundedCornerShape(14.dp)
                            )
                            listOf("Toqué el pedido equivocado", "Lo marqué antes de tiempo").forEach { text ->
                                OutlinedButton(
                                    onClick = { reason = text }, enabled = !sending, modifier = Modifier.fillMaxWidth(),
                                    border = BorderStroke(1.dp, if (text == reason) Zinc100 else KomandaTokens.Border)
                                ) { Text(text) }
                            }
                        } else {
                            if (billingService != null && order.paymentStatus in listOf("paid", "refunded")) {
                                OutlinedButton(onClick = { billing = true }, enabled = !sending, modifier = Modifier.fillMaxWidth()) {
                                    Text("Factura C")
                                }
                            }
                            Text("Cambios de estado", fontWeight = FontWeight.SemiBold)
                            if (order.changes.isEmpty()) Text("Sin cambios registrados.", color = Zinc400)
                            order.changes.asReversed().forEach { change ->
                                val previous = change.fromStatus
                                val label = if (previous == null) "Pedido recibido"
                                    else "${statusName(previous)} → ${statusName(change.toStatus)}"
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        (if (change.revertedSequence != null) "Corrección · " else "") + label,
                                        fontSize = 15.sp, fontWeight = FontWeight.Medium
                                    )
                                    Text(AdminDashboardOrder.formatDate(change.occurredAt), color = Zinc400, fontSize = 13.sp)
                                    change.reason?.let { Text(it, fontSize = 14.sp, color = Zinc300) }
                                }
                            }
                            if (target == null) {
                                Text(
                                    when {
                                        order.paymentStatus == "refunded" -> "Este pedido ya tiene una devolución."
                                        order.fulfillmentStatus == OrderStatuses.CANCELLED -> "Los pedidos cancelados no se pueden reabrir."
                                        order.paymentStatus != "paid" -> "Los pagos se gestionan desde el mostrador."
                                        else -> "No hay un estado anterior para recuperar."
                                    }, color = Zinc400, fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
                if (target != null) {
                    Button(
                        onClick = { if (confirming) onConfirm(reason.trim()) else confirming = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        enabled = !sending && (!confirming || reason.isNotBlank())
                    ) {
                        Text(when {
                            sending -> "Guardando…"
                            confirming -> "Confirmar corrección"
                            else -> "Volver a ${statusName(target.toStatus)}"
                        }, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (confirming) TextButton(onClick = close, enabled = !sending, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancelar")
                }
            }
        }
    }
}
