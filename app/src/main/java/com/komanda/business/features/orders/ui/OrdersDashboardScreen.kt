package com.komanda.business.features.orders.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.komanda.business.core.model.AdminDashboardOrder
import com.komanda.business.core.model.KitchenProductAggregate
import com.komanda.business.core.model.OrderStatuses
import com.komanda.business.core.network.ConnectionState
import com.komanda.business.features.billing.BillingService
import com.komanda.business.features.orders.CollectCashResult
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.features.orders.RefundCashResult
import com.komanda.business.features.orders.SnapshotState
import com.komanda.business.hardware.printing.model.PrinterConfig
import com.komanda.business.hardware.printing.enums.PrinterRole
import com.komanda.business.ui.theme.Amber400
import com.komanda.business.ui.theme.Amber500
import com.komanda.business.ui.theme.Amber700
import com.komanda.business.ui.theme.Emerald600
import com.komanda.business.ui.theme.KomandaTokens
import com.komanda.business.ui.theme.Red400
import com.komanda.business.ui.theme.Zinc100
import com.komanda.business.ui.theme.Zinc300
import com.komanda.business.ui.theme.Zinc400
import com.komanda.business.ui.theme.Zinc600
import com.komanda.business.ui.theme.Zinc700
import com.komanda.business.ui.theme.Zinc800
import com.komanda.business.ui.theme.Zinc900
import com.komanda.business.ui.theme.Zinc950
import kotlinx.coroutines.launch

@Composable
fun OrdersDashboardScreen(
    orderManager: OrderManager,
    billingService: BillingService? = null,
    onNavigateToPos: () -> Unit,
    onNavigateToPrinterSettings: (() -> Unit)? = null,
    onNavigateToProjectorSettings: (() -> Unit)? = null,
    isProjectorPresenting: Boolean = false,
    tenantName: String? = null,
    onLogout: (() -> Unit)? = null,
    onCollectCash: ((AdminDashboardOrder) -> Unit)? = null
) {
    val orders by orderManager.orders.collectAsState()
    val snapshotState by orderManager.snapshotState.collectAsState()
    val connectionState by orderManager.connectionState.collectAsState()
    val lastUpdatedAt by orderManager.lastUpdatedAt.collectAsState()
    val transitioningOrderId by orderManager.transitioningOrderId.collectAsState()
    val scope = rememberCoroutineScope()
    var orderToPrint by remember { mutableStateOf<AdminDashboardOrder?>(null) }
    var orderToCollectCash by remember { mutableStateOf<AdminDashboardOrder?>(null) }
    var orderToRefundCash by remember { mutableStateOf<AdminDashboardOrder?>(null) }
    var orderToVoidUnpaid by remember { mutableStateOf<AdminDashboardOrder?>(null) }
    var isKitchenMode by remember { mutableStateOf(false) }
    val masterAutoPrint by orderManager.masterAutoPrintEnabled.collectAsState()
    val configuredPrinters by orderManager.configuredPrinters.collectAsState()
    val kitchenOrders = remember(orders) { orders.filter { it.isInKitchenStage } }
    val kitchenProductTotals = remember(orders) { AdminDashboardOrder.aggregateKitchenProducts(orders) }
    val totalKitchenUnits = remember(kitchenProductTotals) { kitchenProductTotals.sumOf { it.totalQuantity } }

    Scaffold(
        containerColor = Zinc950
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // "OPERACIÓN" / "Pedidos en curso" / "Los cambios se reciben por eventos incrementales..."
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "OPERACIÓN EN VIVO",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.12.em,
                            color = Zinc400
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (!tenantName.isNullOrBlank()) "Komanda POS · $tenantName" else "Komanda POS",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = (-0.02).em,
                            color = KomandaTokens.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Los cambios se reciben por eventos incrementales del tenant activo.",
                            fontSize = 14.sp,
                            color = Zinc400
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Master Auto-Print Switch
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(Zinc900, CircleShape)
                                .border(1.dp, KomandaTokens.Border, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Impresión Automática",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (masterAutoPrint) KomandaTokens.AccentTertiary else Zinc400
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = masterAutoPrint,
                                onCheckedChange = { orderManager.setMasterAutoPrint(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Zinc950,
                                    checkedTrackColor = KomandaTokens.AccentTertiary,
                                    uncheckedThumbColor = Zinc400,
                                    uncheckedTrackColor = Zinc800
                                )
                            )
                        }

                        if (onNavigateToProjectorSettings != null) {
                            OutlinedButton(
                                onClick = onNavigateToProjectorSettings,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (isProjectorPresenting) KomandaTokens.StatusReadyBg else KomandaTokens.SurfacePill,
                                    contentColor = if (isProjectorPresenting) Color(0xFF6EE7B7) else Zinc300
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (isProjectorPresenting) KomandaTokens.StatusReady.copy(alpha = 0.45f) else KomandaTokens.Border
                                ),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Cast,
                                    contentDescription = "Proyector de Piso",
                                    tint = if (isProjectorPresenting) Color(0xFF6EE7B7) else Zinc300,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isProjectorPresenting) "Proyector Activo" else "Proyector",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (onNavigateToPrinterSettings != null) {
                            IconButton(
                                onClick = onNavigateToPrinterSettings,
                                modifier = Modifier
                                    .background(KomandaTokens.SurfacePill, CircleShape)
                                    .border(1.dp, KomandaTokens.Border, CircleShape)
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = "Configurar Impresoras", tint = Zinc300)
                            }
                        }

                        IconButton(
                            onClick = { orderManager.refreshOrders() },
                            modifier = Modifier
                                .background(KomandaTokens.SurfacePill, CircleShape)
                                .border(1.dp, KomandaTokens.Border, CircleShape)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refrescar", tint = Zinc300)
                        }

                        if (onLogout != null) {
                            OutlinedButton(
                                onClick = onLogout,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = KomandaTokens.SurfacePill,
                                    contentColor = Zinc300
                                ),
                                border = BorderStroke(1.dp, KomandaTokens.Border),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = "Salir",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        Button(
                            onClick = onNavigateToPos,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = KomandaTokens.AccentTertiary,
                                contentColor = KomandaTokens.AccentPrimary
                            ),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Text(
                                text = "Crear pedido directo",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Main section container (AdminOrdersLive.tsx)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Zinc900),
                    border = BorderStroke(1.25.dp, KomandaTokens.PrismRingBrush)
                ) {
                    Column(modifier = Modifier.padding(24.dp)) {
                        // Section Header: "Activos" / "{N} pedidos esperando entrega" + Connection badges
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = if (isKitchenMode) "Modo cocina" else "Activos",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = KomandaTokens.TextPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (isKitchenMode) {
                                        "$totalKitchenUnits ${if (totalKitchenUnits == 1) "unidad" else "unidades"} en ${kitchenOrders.size} ${if (kitchenOrders.size == 1) "ticket" else "tickets"} · Sin precios"
                                    } else {
                                        "${orders.size} pedido${if (orders.size == 1) "" else "s"} esperando entrega."
                                    },
                                    fontSize = 14.sp,
                                    color = Zinc400
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { isKitchenMode = !isKitchenMode },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isKitchenMode) KomandaTokens.StatusReadyBg else KomandaTokens.SurfacePill,
                                        contentColor = if (isKitchenMode) KomandaTokens.StatusReady else KomandaTokens.TextPrimary
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isKitchenMode) KomandaTokens.StatusReady else KomandaTokens.Border
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = if (isKitchenMode) "Salir de Modo cocina" else "Modo cocina",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                ConnectionBadge(connectionState = connectionState)

                                if (lastUpdatedAt != null) {
                                    Box(
                                        modifier = Modifier
                                            .border(1.dp, Zinc700, CircleShape)
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "Sync ${AdminDashboardOrder.formatDate(lastUpdatedAt)}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Zinc400
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider(color = Zinc800)
                        Spacer(modifier = Modifier.height(16.dp))

                        // Empty State or Orders List
                        if (snapshotState == SnapshotState.Error) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)) {
                                Text("No se pudieron actualizar los pedidos. Verificá la conexión.", color = Red400)
                                OutlinedButton(onClick = { orderManager.refreshOrders() }) { Text("Reintentar") }
                            }
                        }
                        if (orders.isEmpty() && snapshotState == SnapshotState.Loading) {
                            Text("Cargando pedidos...", color = Zinc300, modifier = Modifier.padding(vertical = 40.dp))
                        } else if (isKitchenMode) {
                            KitchenModeSplitSection(
                                productTotals = kitchenProductTotals,
                                totalUnits = totalKitchenUnits,
                                kitchenOrders = kitchenOrders,
                                transitioningOrderId = transitioningOrderId,
                                onTransitionOrder = { orderManager.transitionOrder(it) },
                                onPrintOrder = { orderToPrint = it }
                            )
                        } else if (orders.isEmpty() && snapshotState == SnapshotState.Ready) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "No hay pedidos en proceso.",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Cuando entre un nuevo pedido aprobado va a aparecer aca.",
                                    fontSize = 14.sp,
                                    color = Zinc400
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                orders.forEach { order ->
                                    AdminDashboardOrderCard(
                                        order = order,
                                        isTransitioning = transitioningOrderId == order.id,
                                        onTransition = { orderManager.transitionOrder(order) },
                                        onCollectCash = {
                                            if (onCollectCash != null) {
                                                onCollectCash(order)
                                            } else {
                                                orderToCollectCash = order
                                            }
                                        },
                                        onVoidUnpaid = { orderToVoidUnpaid = order },
                                        onRefundCash = { orderToRefundCash = order },
                                        onPrint = {
                                            orderToPrint = order
                                        },
                                        onInvoice = {
                                            billingService?.let { bs ->
                                                scope.launch {
                                                    // todo: por que seria demo?
                                                    bs.invoiceOrder("demo", order)
                                                }
                                            }
                                        },
        text = {
            Text(
                text = "¿Seguro que querés anular este pedido impago? La orden se cancelará y no se registrará ningún movimiento de caja.",
                fontSize = 14.sp,
                color = Zinc300
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (confirmed) return@Button
                    confirmed = true
                    onConfirm()
                },
                enabled = !confirmed,
                colors = ButtonDefaults.buttonColors(containerColor = Red400, contentColor = Color.White),
                shape = CircleShape
            ) {
                Text("Sí, anular", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !confirmed) {
                Text("No, mantener", color = Zinc400)
            }
        },
        containerColor = Zinc900
    )
}

@Composable
private fun PrintTargetDialog(
    order: AdminDashboardOrder,
    printers: List<PrinterConfig>,
    onDismiss: () -> Unit,
    onSelectPrinter: (targetPrinterId: String?) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Imprimir Comanda — Compra #${order.purchaseNumber}",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = KomandaTokens.TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Seleccioná la impresora de destino:",
                    fontSize = 13.sp,
                    color = Zinc400
                )

                val activePrinters = printers.filter { it.role != PrinterRole.DISABLED }
                if (activePrinters.isEmpty()) {
                    Text(
                        text = "No hay impresoras activas configuradas.",
                        fontSize = 13.sp,
                        color = Red400
                    )
                } else {
                    activePrinters.forEach { p ->
                        val roleLabel = when (p.role) {
                            PrinterRole.KITCHEN -> "Cocina"
                            PrinterRole.COUNTER -> "Mostrador"
                            PrinterRole.DISABLED -> "Desactivada"
                        }
                        OutlinedButton(
                            onClick = { onSelectPrinter(p.id) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, KomandaTokens.Border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = KomandaTokens.SurfaceDeep,
                                contentColor = KomandaTokens.TextPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("[$roleLabel]", fontSize = 12.sp, color = KomandaTokens.AccentTertiary)
                            }
                        }
                    }

                    if (activePrinters.size > 1) {
                        Button(
                            onClick = { onSelectPrinter("ALL") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = KomandaTokens.AccentTertiary, contentColor = KomandaTokens.AccentPrimary)
                        ) {
                            Text("Todas las impresoras activas", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = Zinc400)
            }
        },
        containerColor = Zinc900
    )
}

@Composable
fun CollectCashDialog(
    order: AdminDashboardOrder,
    orderManager: OrderManager,
    onDismiss: () -> Unit
) {
    var authMethod by remember { mutableStateOf("pickup_pin") }
    var pin by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Cobrar en Efectivo — Compra #${order.purchaseNumber}",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = KomandaTokens.TextPrimary
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Prominent Total Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(KomandaTokens.SurfaceDeep, RoundedCornerShape(16.dp))
                        .border(1.dp, Amber500.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                        .padding(vertical = 12.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Total a cobrar en efectivo:",
                            fontSize = 13.sp,
                            color = Zinc400
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "$${order.total} ${order.currency}",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = Amber400,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Text(
                    text = "Seleccioná el método de validación:",
                    fontSize = 13.sp,
                    color = Zinc400
                )

                // Selector: PIN del Pedido vs Confirmar con mi Cuenta
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isPin = authMethod == "pickup_pin"
                    val isAccount = authMethod == "account_auth"

                    OutlinedButton(
                        onClick = {
                            authMethod = "pickup_pin"
                            errorMessage = null
                        },
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isPin) Amber500.copy(alpha = 0.15f) else Color.Transparent,
                            contentColor = if (isPin) Amber400 else Zinc400
                        ),
                        border = BorderStroke(1.dp, if (isPin) Amber500 else Zinc700),
                        enabled = !isLoading,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "PIN del Pedido",
                            fontSize = 13.sp,
                            fontWeight = if (isPin) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            authMethod = "account_auth"
                            errorMessage = null
                        },
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isAccount) Amber500.copy(alpha = 0.15f) else Color.Transparent,
                            contentColor = if (isAccount) Amber400 else Zinc400
                        ),
                        border = BorderStroke(1.dp, if (isAccount) Amber500 else Zinc700),
                        enabled = !isLoading,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "Confirmar con mi Cuenta",
                            fontSize = 13.sp,
                            fontWeight = if (isAccount) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }

                // Input / Details based on selected method
                if (authMethod == "pickup_pin") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { input ->
                                if (input.length <= 4 && input.all { it.isDigit() }) {
                                    pin = input
                                    errorMessage = null
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            label = { Text("PIN de 4 dígitos") },
                            placeholder = { Text("Ej: 1234", color = Zinc600) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = KomandaTokens.SurfaceDeep,
                                unfocusedContainerColor = KomandaTokens.SurfaceDeep,
                                focusedBorderColor = Amber400,
                                unfocusedBorderColor = Zinc700,
                                focusedLabelColor = Amber400,
                                unfocusedLabelColor = Zinc400,
                                cursorColor = Amber400,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isLoading
                        )
                        Text(
                            text = "Ingresá el PIN numérico de 4 dígitos provisto por el comensal.",
                            fontSize = 11.sp,
                            color = Zinc400
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(KomandaTokens.SurfaceDeep, RoundedCornerShape(14.dp))
                            .border(1.dp, Zinc700, RoundedCornerShape(14.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "Se autorizará el cobro en efectivo utilizando la cuenta de usuario del operador actualmente autenticado.",
                            fontSize = 13.sp,
                            color = Zinc300
                        )
                    }
                }

                // Error message banner (if any)
                if (!errorMessage.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Red400.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                            .border(1.dp, Red400.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = errorMessage!!,
                            color = Red400,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        },
        confirmButton = {
            val canConfirm = !isLoading && (
                (authMethod == "pickup_pin" && pin.length == 4) ||
                authMethod == "account_auth"
            )

            Button(
                onClick = {
                    if (!canConfirm) return@Button
                    isLoading = true
                    errorMessage = null
                    scope.launch {
                        val code = if (authMethod == "pickup_pin") pin else null
                        val result = orderManager.collectCash(order, authMethod, code)
                        isLoading = false
                        when (result) {
                            is CollectCashResult.Success -> {
                                onDismiss()
                            }
                            is CollectCashResult.Error -> {
                                errorMessage = result.message
                            }
                        }
                    }
                },
                enabled = canConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber500,
                    contentColor = Zinc950,
                    disabledContainerColor = Zinc800,
                    disabledContentColor = Zinc600
                ),
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (isLoading) "Procesando cobro..." else "Confirmar Cobro",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isLoading
            ) {
                Text("Cancelar", color = Zinc400)
            }
        },
        containerColor = Zinc900
    )
}

@Composable
fun RefundCashDialog(
    order: AdminDashboardOrder,
    orderManager: OrderManager,
    onDismiss: () -> Unit
) {
    var reason by remember { mutableStateOf("") }
    var operatorNote by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Cancelar y Devolver Efectivo — Compra #${order.purchaseNumber}",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = KomandaTokens.TextPrimary
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(KomandaTokens.SurfaceDeep, RoundedCornerShape(16.dp))
                        .border(1.dp, Red400.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                        .padding(vertical = 12.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Devolver en efectivo al cliente: $${formatRefundAmount(order.total)}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = Red400,
                        fontFamily = FontFamily.Monospace,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }

                OutlinedTextField(
                    value = reason,
                    onValueChange = {
                        reason = it
                        errorMessage = null
                    },
                    shape = RoundedCornerShape(16.dp),
                    label = { Text("Motivo de cancelación") },
                    placeholder = { Text("Ej: Sin stock, error operativo, reclamo", color = Zinc600) },
                    singleLine = false,
                    minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KomandaTokens.SurfaceDeep,
                        unfocusedContainerColor = KomandaTokens.SurfaceDeep,
                        focusedBorderColor = Red400,
                        unfocusedBorderColor = Zinc700,
                        focusedLabelColor = Red400,
                        unfocusedLabelColor = Zinc400,
                        cursorColor = Red400,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isLoading
                )

                OutlinedTextField(
                    value = operatorNote,
                    onValueChange = { operatorNote = it },
                    shape = RoundedCornerShape(16.dp),
                    label = { Text("Nota del operador (opcional)") },
                    singleLine = false,
                    minLines = 1,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = KomandaTokens.SurfaceDeep,
                        unfocusedContainerColor = KomandaTokens.SurfaceDeep,
                        focusedBorderColor = Zinc400,
                        unfocusedBorderColor = Zinc700,
                        focusedLabelColor = Zinc400,
                        unfocusedLabelColor = Zinc400,
                        cursorColor = Zinc400,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isLoading
                )

                if (!errorMessage.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Red400.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                            .border(1.dp, Red400.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = errorMessage!!,
                            color = Red400,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        },
        confirmButton = {
            val canConfirm = !isLoading && reason.trim().isNotEmpty()

            Button(
                onClick = {
                    if (!canConfirm) return@Button
                    isLoading = true
                    errorMessage = null
                    scope.launch {
                        val result = orderManager.refundCash(
                            order,
                            reason.trim(),
                            operatorNote.trim().ifEmpty { null }
                        )
                        isLoading = false
                        when (result) {
                            is RefundCashResult.Success -> onDismiss()
                            is RefundCashResult.Error -> errorMessage = result.message
                        }
                    }
                },
                enabled = canConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Red400,
                    contentColor = Color.White,
                    disabledContainerColor = Zinc800,
                    disabledContentColor = Zinc600
                ),
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (isLoading) "Procesando devolución..." else "Confirmar Devolución",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isLoading) {
                Text("Cancelar", color = Zinc400)
            }
        },
        containerColor = Zinc900
    )
}

private fun formatRefundAmount(total: String): String {
    val value = total.toDoubleOrNull() ?: return total
    val symbols = java.text.DecimalFormatSymbols(java.util.Locale("es", "AR"))
    val df = java.text.DecimalFormat("#,##0.##", symbols)
    return df.format(value)
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
