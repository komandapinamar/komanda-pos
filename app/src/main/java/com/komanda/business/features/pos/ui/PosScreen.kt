package com.komanda.business.features.pos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.features.pos.DirectOrderResult
import com.komanda.business.features.pos.PosManager
import com.komanda.business.ui.theme.*
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PosScreen(
    posManager: PosManager,
    onOrderCreated: () -> Unit,
    onBack: () -> Unit,
    pendingPedidosYa: Int = 0,
    orderNotice: String? = null
) {
    val scope = rememberCoroutineScope()
    val categories by posManager.categories.collectAsState()
    val items by posManager.items.collectAsState()
    val quantities by posManager.quantities.collectAsState()
    val loading by posManager.isLoading.collectAsState()
    val submitting by posManager.submitting.collectAsState()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val count = quantities.values.sum()
    val selected = items.filter { (quantities[it.id] ?: 0) > 0 }
    val money = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("es-AR")).apply { maximumFractionDigits = 2 } }
    fun amount(value: BigDecimal) = "$" + money.format(value)
    fun price(item: CatalogItemDto) = item.price.toBigDecimalOrNull() ?: BigDecimal.ZERO
    fun line(item: CatalogItemDto) = price(item) * (quantities[item.id] ?: 0).toBigDecimal()
    val subtotal = amount(selected.sumOf { line(it) })
    val groups = categories.filter { cat -> items.any { it.categoryId == cat.id } }
    val filter = groups.firstOrNull { it.id == categoryId }
    val visible = if (filter == null) items else items.filter { it.categoryId == filter.id }
    val goBack = { if (reviewing) reviewing = false else onBack() }

    LaunchedEffect(posManager) { posManager.loadCatalog() }
    BackHandler(reviewing) { if (!submitting) reviewing = false }

    Scaffold(containerColor = Zinc950, bottomBar = {
        Surface(color = Zinc900) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (reviewing) "Subtotal" else "$count " + if (count == 1) "unidad" else "unidades", color = Zinc300)
                    Text(subtotal, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Button(enabled = count > 0 && !submitting,
                    colors = ButtonDefaults.buttonColors(containerColor = KomandaTokens.AccentTertiary, contentColor = Zinc950),
                    modifier = Modifier.heightIn(min = 52.dp),
                    onClick = {
                        if (!reviewing) reviewing = true
                        else if (!posManager.submitting.value) scope.launch {
                            error = null
                            when (val result = posManager.submitDirectOrder()) {
                                is DirectOrderResult.Success -> onOrderCreated()
                                is DirectOrderResult.Error -> error = result.message
                            }
                        }
                    }) {
                    if (!reviewing) {
                        Icon(Icons.Default.ShoppingCart, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (submitting) "Creando…" else if (reviewing) "Crear pedido" else "Ver carrito",
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = goBack, enabled = !submitting) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, if (reviewing) "Volver a productos" else "Volver a pedidos", tint = Color.White)
                }
                Text(if (reviewing) "Revisar pedido" else "Nuevo pedido", color = Color.White, fontSize = 30.sp,
                    fontWeight = FontWeight.Bold)
            }
            if (pendingPedidosYa > 0 || orderNotice != null) {
                // The cart lives in PosManager. Navigating to respond preserves it.
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    enabled = !submitting,
                    onClick = onBack,
                    border = BorderStroke(1.dp, Amber400)
                ) {
                    Text(
                        listOfNotNull(
                            orderNotice,
                            if (pendingPedidosYa > 0) "PedidosYa · $pendingPedidosYa por responder" else null,
                            "Ver pedidos"
                        ).joinToString("  ·  "),
                        color = Amber400,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (reviewing) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (selected.isEmpty()) item { Text("El carrito está vacío.", color = Zinc300) }
                    items(selected, key = { it.id }) { item ->
                        val quantity = quantities[item.id] ?: 0
                        Surface(color = Zinc900, shape = RoundedCornerShape(14.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(item.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                    Text(amount(line(item)), color = Zinc300)
                                }
                                IconButton(enabled = !submitting, onClick = { posManager.removeUnit(item.id) }) {
                                    Icon(Icons.Default.Remove, contentDescription = "Quitar una unidad de ${item.name}")
                                }
                                Text(quantity.toString(), color = KomandaTokens.AccentTertiary,
                                    fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                IconButton(enabled = !submitting && quantity < 50, onClick = { posManager.addUnit(item.id) }) {
                                    Icon(Icons.Default.Add, contentDescription = "Sumar una unidad de ${item.name}")
                                }
                            }
                        }
                    }
                    item { OptionalOrderDetails(posManager) }
                    error?.let { message -> item { Text(message, color = Red400) } }
                }
            } else {
                if (groups.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = filter == null, onClick = { categoryId = null }, label = { Text("Todos") }) }
                        items(groups, key = { it.id }) { cat ->
                            FilterChip(selected = cat == filter, onClick = { categoryId = cat.id }, label = { Text(cat.name) })
                        }
                    }
                }
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    visible.isEmpty() -> Text("No hay productos disponibles.", color = Zinc300)
                    else -> LazyVerticalGrid(columns = GridCells.Adaptive(172.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(visible, key = { it.id }) { item ->
                            ProductTile(item.name, amount(price(item)), quantities[item.id] ?: 0) { posManager.addUnit(item.id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductTile(name: String, price: String, count: Int, add: () -> Unit) {
    Card(onClick = add, enabled = count < 50,
        modifier = Modifier.aspectRatio(1f).semantics { stateDescription = "$count en el carrito" },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Zinc900, disabledContainerColor = Zinc900),
        border = if (count > 0) BorderStroke(2.dp, KomandaTokens.PrismRingBrush) else BorderStroke(1.dp, Zinc700)) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Text(name, Modifier.weight(1f), color = Color.White, fontSize = 23.sp, lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(price, Modifier.weight(1f), color = Zinc300, fontSize = 18.sp)
                if (count > 0) Surface(color = KomandaTokens.AccentTertiary, shape = CircleShape) {
                    Text("×$count", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        color = Zinc950, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun OptionalOrderDetails(manager: PosManager) {
    val customer by manager.customerName.collectAsState()
    val discount by manager.discountCode.collectAsState()
    val notes by manager.notes.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Ocultar detalles" else "Cliente, descuento y notas", color = Zinc300)
        }
        if (expanded) {
            OutlinedTextField(customer, manager::setCustomerName, Modifier.fillMaxWidth(), label = { Text("Nombre del cliente") }, singleLine = true)
            OutlinedTextField(discount, { manager.setDiscountCode(it.uppercase()) }, Modifier.fillMaxWidth(), label = { Text("Código de descuento") }, singleLine = true)
            OutlinedTextField(notes, manager::setNotes, Modifier.fillMaxWidth(), label = { Text("Notas del pedido") })
        }
    }
}
