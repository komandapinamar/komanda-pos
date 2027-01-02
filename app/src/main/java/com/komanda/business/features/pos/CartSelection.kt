package com.komanda.business.features.pos

import com.komanda.business.core.network.AddonGroupDto
import com.komanda.business.core.network.AddonOptionDto
import com.komanda.business.core.network.CatalogItemDto
import java.math.BigDecimal

/** Una línea agrupa únicamente unidades con las mismas opciones, sin importar el orden de selección. */
data class CartSelection(val itemId: String, val optionIds: Set<String> = emptySet()) {
    val requestOptions: List<String>? get() = optionIds.sorted().ifEmpty { null }

    // Mantener la clave original en pedidos simples permite recuperar intentos de versiones anteriores.
    val key: String = requestOptions?.joinToString(separator = ",", prefix = "$itemId/") ?: itemId

    fun options(item: CatalogItemDto): List<AddonOptionDto> =
        item.addonGroups.orEmpty().flatMap { group -> group.options.filter { it.id in optionIds } }

    fun unitPrice(item: CatalogItemDto): BigDecimal =
        (item.price.toBigDecimalOrNull() ?: BigDecimal.ZERO) + options(item).sumOf { it.priceDelta.toBigDecimal() }

    fun validFor(item: CatalogItemDto): Boolean =
        item.id == itemId && optionIds.size <= MAX_OPTIONS && options(item).size == optionIds.size &&
            item.addonGroups.orEmpty().all { group ->
                group.options.count { it.id in optionIds } in group.minSelected..group.maxSelected
            }

    fun toggle(group: AddonGroupDto, id: String): CartSelection {
        if (group.options.none { it.id == id }) return this
        val selected = group.options.filter { it.id in optionIds }.map { it.id }
        return when {
            id in optionIds && group.minSelected == 1 && group.maxSelected == 1 -> this
            id in optionIds -> copy(optionIds = optionIds - id)
            group.maxSelected == 1 && selected.isNotEmpty() -> copy(optionIds = optionIds - selected.toSet() + id)
            selected.size < group.maxSelected && optionIds.size < MAX_OPTIONS -> copy(optionIds = optionIds + id)
            else -> this
        }
    }

    companion object {
        const val MAX_OPTIONS = 50
    }
}

internal val CatalogItemDto.hasChoices: Boolean
    get() = addonGroups.orEmpty().any { it.minSelected > 0 || (it.maxSelected > 0 && it.options.isNotEmpty()) }

internal fun Map<CartSelection, Int>.productCounts(): Map<String, Int> =
    entries.groupingBy { it.key.itemId }.fold(0) { count, entry -> count + entry.value }
