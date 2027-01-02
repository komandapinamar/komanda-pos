package com.komanda.business.features.pos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.core.network.AddonGroupDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.features.pos.CartSelection
import com.komanda.business.features.pos.hasChoices
import com.komanda.business.ui.theme.*
import java.math.BigDecimal

internal data class OptionEditor(val itemId: String, val previous: CartSelection? = null)

@Composable
internal fun ProductOptionsDialog(
    item: CatalogItemDto,
    previous: CartSelection?,
    quantity: Int,
    amount: (BigDecimal) -> String,
    onCancel: () -> Unit,
    onConfirm: (CartSelection) -> Unit
) {
    var selection by remember(item, previous) {
        // Tras refrescar el catálogo, conservar solo las opciones que se siguen ofreciendo.
        val available = previous?.options(item).orEmpty().mapTo(mutableSetOf()) { it.id }
        mutableStateOf(CartSelection(item.id, available))
    }
    val total = amount(selection.unitPrice(item) * quantity.toBigDecimal())
    val accent = KomandaTokens.AccentTertiary
    AlertDialog(
        containerColor = Zinc900,
        onDismissRequest = onCancel,
        title = {
            Text(item.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (quantity > 1) Text("El cambio se aplica a las $quantity unidades.", color = Zinc300)
                if (!item.hasChoices) Text("Este producto ya se vende sin opciones.", color = Zinc300)
                item.addonGroups.orEmpty().forEach { group ->
                    if (group.minSelected == 0 && (group.options.isEmpty() || group.maxSelected == 0)) return@forEach
                    Text(group.name, Modifier.padding(top = 12.dp), fontSize = 18.sp, color = Color.White,
                        fontWeight = FontWeight.SemiBold)
                    val unavailable = group.options.size < group.minSelected
                    Text(group.instructions(), color = if (unavailable) Red400 else Zinc300,
                        modifier = Modifier.padding(bottom = 6.dp))
                    val single = group.maxSelected == 1 && group.minSelected == 1
                    group.options.forEach { option ->
                        val chosen = option.id in selection.optionIds
                        val next = selection.toggle(group, option.id)
                        val enabled = !unavailable && (chosen || next != selection)
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (chosen) accent.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(12.dp))
                                .toggleable(chosen, enabled, if (single) Role.RadioButton else Role.Checkbox) { selection = next }
                                .heightIn(min = 52.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (single) {
                                RadioButton(selected = chosen, onClick = null, enabled = enabled,
                                    colors = RadioButtonDefaults.colors(selectedColor = accent, unselectedColor = Zinc300))
                            } else {
                                Checkbox(checked = chosen, onCheckedChange = null, enabled = enabled,
                                    colors = CheckboxDefaults.colors(checkedColor = accent, checkmarkColor = Zinc950,
                                        uncheckedColor = Zinc300))
                            }
                            Text(option.name, Modifier.weight(1f), fontSize = 16.sp,
                                color = if (enabled) Color.White else Zinc600)
                            val delta = option.priceDelta.toBigDecimal()
                            Text(if (delta.signum() == 0) "Sin cargo" else "+${amount(delta)}",
                                color = if (chosen) accent else Zinc300)
                        }
                    }
                }
                if (selection.optionIds.size >= CartSelection.MAX_OPTIONS) {
                    Text("Hasta ${CartSelection.MAX_OPTIONS} opciones por producto.", color = Zinc300)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selection) }, enabled = selection.validFor(item),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Zinc950)) {
                Text(if (previous == null) "Agregar · $total" else "Guardar · $total", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar", color = Zinc300) } }
    )
}

private fun AddonGroupDto.instructions(): String = when {
    options.size < minSelected -> "No hay suficientes opciones disponibles para este producto."
    minSelected == 0 -> "Opcional · Hasta $maxSelected"
    minSelected == maxSelected -> "Obligatorio · Elegí $minSelected"
    else -> "Obligatorio · Elegí entre $minSelected y $maxSelected"
}
