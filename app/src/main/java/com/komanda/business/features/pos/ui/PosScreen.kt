package com.komanda.business.features.pos.ui

import android.widget.Toast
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.features.pos.CartSelection
import com.komanda.business.features.pos.DirectOrderResult
import com.komanda.business.features.pos.PosManager
import com.komanda.business.features.pos.Promotion
import com.komanda.business.features.pos.hasChoices
import com.komanda.business.features.pos.productCounts
import com.komanda.business.ui.theme.*
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PosScreen(posManager: PosManager, onOrderCreated: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val promotion by posManager.promotion.collectAsState()
    val quote = promotion.quote
    val categories by posManager.categories.collectAsState()
    val items by posManager.items.collectAsState()
    val cart by posManager.cart.collectAsState()
    val quantities = remember(cart) { cart.productCounts() }
    val catalog = remember(items) { items.associateBy { it.id } }
    val loading by posManager.isLoading.collectAsState()
    val submitting by posManager.submitting.collectAsState()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<OptionEditor?>(null) }
    var error by remember(cart, promotion.input, promotion.checking) { mutableStateOf<String?>(null) }
    val cartError = remember(cart, items) { posManager.cartError() }
    val count = cart.values.sum()
    val money = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("es-AR")).apply { maximumFractionDigits = 2 } }
    fun amount(value: BigDecimal) = "$" + money.format(value)
    fun price(item: CatalogItemDto) = item.price.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val subtotal = remember(cart, catalog) {
        cart.entries.sumOf { (line, quantity) ->
            catalog[line.itemId]?.let { line.unitPrice(it) * quantity.toBigDecimal() } ?: BigDecimal.ZERO
        }
    }
    val payable = if (cartError == null) amount(quote?.total ?: subtotal) else "—"
    val groups = categories.filter { cat -> items.any { it.categoryId == cat.id } }
    val filter = groups.firstOrNull { it.id == categoryId }
    val visible = if (filter == null) items else items.filter { it.categoryId == filter.id }
    val goBack = { if (reviewing) reviewing = false else onBack() }

    fun submitOrder() {
        if (posManager.submitting.value) return
        val hasCode = promotion.code.isNotEmpty()
        scope.launch {
            error = null
            when (val result = posManager.submitDirectOrder()) {
                is DirectOrderResult.Success -> {
                    if (hasCode) {
                        result.order.total.toBigDecimalOrNull()?.let { total ->
                            Toast.makeText(context, "Pedido creado · Total ${amount(total)}", Toast.LENGTH_LONG).show()
                        }
                    }
                    onOrderCreated()
                }
                is DirectOrderResult.Error -> error = result.message
            }
        }
    }

    LaunchedEffect(posManager) { posManager.loadCatalog() }
    BackHandler(reviewing) { if (!submitting) reviewing = false }

    editor?.let { edit ->
        catalog[edit.itemId]?.let { product ->
            ProductOptionsDialog(
                item = product,
                previous = edit.previous,
                quantity = cart[edit.previous] ?: 1,
                amount = ::amount,
                onCancel = { editor = null },
                onConfirm = { selection ->
                    if (edit.previous == null) posManager.addUnit(selection)
                    else posManager.changeOptions(edit.previous, selection)
                    editor = null
                }
            )
        }
    }

    Scaffold(modifier = Modifier.imePadding(), containerColor = Zinc950, bottomBar = {
        Surface(color = Zinc900) {
            Column {
                (cartError ?: error)?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = Red400) }
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val label = when {
                            quote != null -> "Total"
                            reviewing -> "Subtotal"
                            count == 1 -> "1 unidad"
                            else -> "$count unidades"
                        }
                        Text(label, color = Zinc300)
                        Text(payable, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    Button(
                        enabled = count > 0 && !submitting &&
                            (!reviewing || (!loading && cartError == null && promotion.readyForCheckout(posManager.canPreviewCartDiscount))),
                        colors = ButtonDefaults.buttonColors(containerColor = KomandaTokens.AccentTertiary, contentColor = Zinc950),
                        modifier = Modifier.heightIn(min = 52.dp),
                        onClick = {
                            if (!reviewing) reviewing = true
                            else submitOrder()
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
            if (reviewing) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (cart.isEmpty()) item { Text("El carrito está vacío.", color = Zinc300) }
                    if (count > 0) item {
                        PromotionField(
                            promotion = promotion,
                            canPreview = posManager.canPreviewCartDiscount,
                            enabled = !submitting,
                            amount = ::amount,
                            onChange = posManager::setDiscountCode,
                            onApply = { scope.launch { posManager.applyDiscount() } }
                        )
                    }
                    items(cart.entries.toList(), key = { (line, _) -> line.key }) { (line, quantity) ->
                        CartLine(
                            manager = posManager, line = line, item = catalog[line.itemId], quantity = quantity,
                            enabled = !submitting, canAdd = (quantities[line.itemId] ?: 0) < 50, amount = ::amount,
                            edit = { editor = OptionEditor(line.itemId, line) }
                        )
                    }
                    item { OptionalOrderDetails(posManager, enabled = !submitting) }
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
                            ProductTile(item, amount(price(item)), quantities[item.id] ?: 0) {
                                if (item.hasChoices) editor = OptionEditor(item.id)
                                else posManager.addUnit(CartSelection(item.id))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartLine(
    manager: PosManager,
    line: CartSelection,
    item: CatalogItemDto?,
    quantity: Int,
    enabled: Boolean,
    canAdd: Boolean,
    amount: (BigDecimal) -> String,
    edit: () -> Unit
) {
    val valid = item != null && line.validFor(item)
    val choices = item?.let { line.options(it).joinToString(" · ") { option -> option.name } }.orEmpty()
    val description = listOfNotNull(item?.name, choices.takeIf { it.isNotEmpty() }).joinToString(", ")
    Surface(color = Zinc900, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item?.name ?: "Producto no disponible", color = Color.White,
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (item != null) {
                    if (valid) {
                        if (line.optionIds.isNotEmpty()) {
                            Text(choices, color = Zinc300)
                        }
                        Text(amount(line.unitPrice(item) * quantity.toBigDecimal()), color = Zinc300)
                    } else {
                        Text("Las opciones cambiaron", color = Red400)
                    }
                    if (item.hasChoices || !valid) {
                        TextButton(enabled = enabled, onClick = edit) {
                            Text("Cambiar opciones", color = KomandaTokens.AccentTertiary)
                        }
                    }
                }
            }
            if (!valid) {
                TextButton(enabled = enabled, onClick = { manager.removeLine(line) }) {
                    Text("Quitar ×$quantity", color = Red400)
                }
            } else {
                IconButton(enabled = enabled, onClick = { manager.removeUnit(line) }) {
                    Icon(Icons.Default.Remove, contentDescription = "Quitar una unidad de $description")
                }
                Text(quantity.toString(), color = KomandaTokens.AccentTertiary,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold)
                IconButton(enabled = enabled && canAdd,
                    onClick = { manager.addUnit(line) }) {
                    Icon(Icons.Default.Add, contentDescription = "Sumar una unidad de $description")
                }
            }
        }
    }
}

@Composable
private fun ProductTile(item: CatalogItemDto, price: String, count: Int, add: () -> Unit) {
    Card(onClick = add, enabled = count < 50,
        modifier = Modifier.aspectRatio(1f).semantics { stateDescription = "$count en el carrito" },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Zinc900, disabledContainerColor = Zinc900),
        border = if (count > 0) BorderStroke(2.dp, KomandaTokens.PrismRingBrush) else BorderStroke(1.dp, Zinc700)) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Text(item.name, Modifier.weight(1f), color = Color.White, fontSize = 23.sp, lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
            if (item.hasChoices) {
                Text("Elegir opciones", color = KomandaTokens.AccentTertiary, fontWeight = FontWeight.Medium)
            }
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
private fun PromotionField(
    promotion: Promotion,
    canPreview: Boolean,
    enabled: Boolean,
    amount: (BigDecimal) -> String,
    onChange: (String) -> Unit,
    onApply: () -> Unit
) {
    val focus = LocalFocusManager.current
    val quote = promotion.quote
    val canApply = enabled && canPreview && promotion.canApply
    fun applyCode() {
        focus.clearFocus()
        if (canApply) onApply()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (quote != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Subtotal ${amount(quote.subtotal)}", color = Zinc300)
                    Text("${promotion.code} · −${amount(quote.discount)}", color = KomandaTokens.AccentTertiary,
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                TextButton(enabled = enabled, onClick = { onChange("") }) { Text("Quitar") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = promotion.input,
                    onValueChange = onChange,
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    singleLine = true,
                    label = { Text("Código promocional") },
                    isError = promotion.error != null || promotion.tooLong,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applyCode() }),
                    trailingIcon = {
                        if (promotion.input.isNotEmpty()) {
                            IconButton(enabled = enabled, onClick = { onChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Quitar código")
                            }
                        }
                    }
                )
                if (canPreview) {
                    OutlinedButton(enabled = canApply, onClick = ::applyCode) {
                        Text(if (promotion.checking) "Validando…" else "Aplicar")
                    }
                }
            }
            when {
                promotion.tooLong -> Text("El código admite hasta 50 caracteres.", color = Red400)
                promotion.error != null -> Text(promotion.error, color = Red400)
                !canPreview && promotion.code.isNotEmpty() ->
                    Text("El código se valida al crear el pedido.", color = Zinc300)
            }
        }
    }
}

@Composable
private fun OptionalOrderDetails(manager: PosManager, enabled: Boolean) {
    val customer by manager.customerName.collectAsState()
    val notes by manager.notes.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Ocultar detalles" else "Cliente y notas", color = Zinc300)
        }
        if (expanded) {
            OutlinedTextField(customer, manager::setCustomerName, Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Nombre del cliente") }, singleLine = true)
            OutlinedTextField(notes, manager::setNotes, Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Notas del pedido") })
        }
    }
}
