package com.komanda.business.features.catalog.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.features.catalog.ProductDraft
import com.komanda.business.features.catalog.ProductEditor
import com.komanda.business.features.catalog.ProductEditorState
import com.komanda.business.features.catalog.canMoveTo
import com.komanda.business.ui.theme.*
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
internal fun ProductsScreen(editor: ProductEditor, onBack: () -> Unit, onEdit: () -> Unit = {}) {
    val state by editor.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<CatalogItemDto?>(null) }
    val categories = remember(state.categories) { state.categories.associateBy { it.id } }
    val selected = categories[categoryId]
    val products = remember(state.items, selected, query) {
        val text = query.trim()
        state.items.filter {
            (selected == null || it.categoryId == selected.id) &&
                (it.name.contains(text, ignoreCase = true) || it.barcode?.contains(text) == true)
        }
    }
    val money = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("es-AR")) }
    val withCents = remember(money) {
        (money.clone() as NumberFormat).apply { minimumFractionDigits = 2 }
    }
    LaunchedEffect(editor) { editor.load() }
    BackHandler(enabled = state.saving) { }

    Scaffold(containerColor = Zinc950, modifier = Modifier.imePadding()) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = !state.saving) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver al backoffice")
                }
                Text("Productos", Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { scope.launch { editor.load() } }, enabled = !state.loading && !state.saving) {
                    Icon(Icons.Default.Refresh, "Actualizar catálogo")
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Buscar producto") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isEmpty()) null else ({
                    IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Borrar búsqueda") }
                }),
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(selected == null, onClick = { categoryId = null }, label = { Text("Todas") })
                }
                items(state.categories, key = { it.id }) { category ->
                    FilterChip(category == selected, onClick = { categoryId = category.id },
                        label = { Text(category.label()) })
                }
            }
            state.notice?.let {
                Text(it, color = Zinc100, style = MaterialTheme.typography.bodyMedium)
            }
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                state.error != null -> {
                    Text(state.error.orEmpty(), color = Red400)
                    OutlinedButton(onClick = { scope.launch { editor.load() } }) { Text("Reintentar") }
                }
                products.isEmpty() -> Text(
                    if (query.isBlank()) "No hay productos en esta selección." else "No se encontraron productos.",
                    color = Zinc400
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(products, key = { it.id }) { product ->
                        val amount = product.price.toBigDecimalOrNull()?.let {
                            if (it.stripTrailingZeros().scale() > 0) withCents.format(it) else money.format(it)
                        } ?: product.price
                        ProductRow(product, categories[product.categoryId]?.name, "$" + amount) {
                            focus.clearFocus()
                            editor.clearEditError()
                            editing = product
                        }
                    }
                }
            }
        }
    }

    editing?.let { item ->
        EditProductDialog(item, state, onChange = {
            onEdit()
            editor.clearEditError()
        }, onDismiss = { editing = null }) { draft ->
            onEdit()
            scope.launch {
                if (editor.save(item, draft)) editing = null
            }
        }
    }
}

private fun CatalogCategoryDto.label() = if (status == "draft") "$name · Borrador" else name

@Composable
private fun ProductRow(product: CatalogItemDto, category: String?, amount: String, edit: () -> Unit) {
    val (status, color) = when (product.status) {
        "active" -> "Publicado" to Emerald600
        "unavailable" -> "Pausado" to Amber400
        "draft" -> "Borrador" to Zinc400
        else -> "Sin publicar" to Zinc400
    }
    val price = if (product.itemType == "weighted") "$amount / kg" else amount
    Surface(color = Zinc900, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, KomandaTokens.BorderSubtle)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            val wide = maxWidth >= 600.dp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(product.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(category ?: "Sin categoría", color = Zinc400, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!wide) {
                        Text(price, fontWeight = FontWeight.SemiBold)
                        Text(status, color = color, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (wide) {
                    Surface(color = color.copy(alpha = 0.1f), shape = RoundedCornerShape(50)) {
                        Text(status, color = color, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    Box(Modifier.widthIn(min = 130.dp).padding(end = 12.dp), contentAlignment = Alignment.CenterEnd) {
                        Text(price, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                OutlinedButton(onClick = edit,
                    modifier = Modifier.semantics { contentDescription = "Editar ${product.name}" },
                    contentPadding = PaddingValues(horizontal = 16.dp)) {
                    Icon(Icons.Default.Edit, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Editar")
                }
            }
        }
    }
}

@Composable
private fun EditProductDialog(
    item: CatalogItemDto,
    state: ProductEditorState,
    onChange: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (ProductDraft) -> Unit
) {
    var draft by remember(item) { mutableStateOf(ProductDraft(item)) }
    var showCategories by remember { mutableStateOf(false) }
    val validation = draft.validationError(item, state.categories)
    val enabled = !state.saving && !state.loading
    fun change(value: ProductDraft) {
        onChange()
        draft = value
    }

    AlertDialog(
        onDismissRequest = { if (enabled) onDismiss() },
        containerColor = Zinc800,
        title = { Text("Editar producto", fontWeight = FontWeight.SemiBold) },
        text = {
            val focus = LocalFocusManager.current
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(draft.name, { change(draft.copy(name = it)) },
                    Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Nombre") }, singleLine = true)
                OutlinedTextField(draft.price, { change(draft.copy(price = it)) },
                    Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                    label = { Text(if (item.itemType == "weighted") "Precio de referencia por kg" else "Precio") },
                    prefix = { Text("$ ") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Column {
                    Text("Categoría", color = Zinc400, style = MaterialTheme.typography.bodySmall)
                    Box {
                        OutlinedButton(
                            onClick = { focus.clearFocus(); showCategories = true },
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .semantics { contentDescription = "Cambiar categoría" },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp)
                        ) {
                            Text(state.categories.find { it.id == draft.categoryId }?.label() ?: "Elegí una categoría",
                                Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        // The anchor moves as the dialog expands when the keyboard closes.
                        val menuReady = showCategories && WindowInsets.ime.getBottom(LocalDensity.current) == 0
                        DropdownMenu(expanded = menuReady, onDismissRequest = { showCategories = false }) {
                            state.categories.filter { canMoveTo(item, it) }.forEach { category ->
                                DropdownMenuItem(text = { Text(category.label()) }, onClick = {
                                    change(draft.copy(categoryId = category.id))
                                    showCategories = false
                                })
                            }
                        }
                    }
                }
                (state.editError ?: validation)?.let {
                    Text(it, color = Red400, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            val focus = LocalFocusManager.current
            Button(onClick = { focus.clearFocus(); onSave(draft) }, enabled = enabled && validation == null && draft.hasChanges(item)) {
                Text(if (state.saving) "Guardando…" else "Guardar cambios")
            }
        },
        dismissButton = { TextButton(enabled = enabled, onClick = onDismiss) { Text("Cancelar") } }
    )
}
