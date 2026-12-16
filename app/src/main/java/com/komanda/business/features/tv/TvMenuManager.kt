package com.komanda.business.features.tv

import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.KomandaApi
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TvMenuState(
    val items: List<CatalogItemDto> = emptyList(),
    val categories: List<CatalogCategoryDto> = emptyList(),
    val loading: Boolean = true,
    val refreshFailed: Boolean = false
)

fun availableTvItems(
    items: List<CatalogItemDto>,
    categories: List<CatalogCategoryDto>
): List<CatalogItemDto> {
    val activeCategories = categories.filter {
        it.status == "active" && !isTvSauceCategory(it.name)
    }.map { it.id }.toSet()
    return items.filter {
        it.status == "active" &&
            !isTvSauceProduct(it.name) &&
            (it.categoryId == null || it.categoryId in activeCategories) &&
            (!it.trackStock || it.stockQuantity > 0)
    }
}

private fun normalizedWords(value: String): List<String> =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)
        .split(Regex("[^a-z0-9]+"))
        .filter { it.isNotEmpty() }

private fun isTvSauceCategory(name: String): Boolean =
    normalizedWords(name).any { it in setOf("salsa", "salsas", "aderezo", "aderezos") }

private fun isTvSauceProduct(name: String): Boolean =
    normalizedWords(name).firstOrNull() in setOf("salsa", "salsas")

fun tvPrice(item: CatalogItemDto): String {
    val amount = item.price.toBigDecimalOrNull() ?: return "Consultar precio"
    if (amount < BigDecimal.ZERO) return "Consultar precio"
    val currency = runCatching { Currency.getInstance(item.currency) }.getOrNull()
        ?: return "Consultar precio"
    val formatted = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-AR")).apply {
        this.currency = currency
        minimumFractionDigits = if (amount.stripTrailingZeros().scale() <= 0) 0 else 2
        maximumFractionDigits = 2
    }.format(amount)
    return if (item.itemType == "weighted") "$formatted / kg" else formatted
}

/** Owns only TV data, never the POS cart. Discarded on logout or tenant/session change. */
class TvMenuManager(
    private val api: KomandaApi,
    private val tenantId: String,
    val tenantName: String,
    private val baseUrl: String
) {
    private val _state = MutableStateFlow(TvMenuState())
    private val refreshMutex = Mutex()
    val state = _state.asStateFlow()

    fun mediaUrl(assetId: String?): String? = assetId?.takeIf { it.isNotBlank() }?.let {
        "${baseUrl.trimEnd('/')}/api/v1/public/media/$tenantId/$it"
    }

    suspend fun refresh(): Unit = refreshMutex.withLock {
        try {
            val categories = api.listCategories(tenantId)
            val items = api.listItems(tenantId)
            if (!categories.isSuccessful || !items.isSuccessful) {
                if (categories.code() in listOf(401, 403, 404) || items.code() in listOf(401, 403, 404)) {
                    _state.value = TvMenuState(loading = false, refreshFailed = true)
                } else {
                    _state.value = _state.value.copy(loading = false, refreshFailed = true)
                }
                return@withLock
            }
            val categoryList = categories.body()?.data ?: error("Missing categories")
            val itemList = items.body()?.data ?: error("Missing items")
            _state.value = TvMenuState(
                items = availableTvItems(itemList, categoryList),
                categories = categoryList,
                loading = false
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the last successful menu during transient outages; do not expose network details.
            _state.value = _state.value.copy(loading = false, refreshFailed = true)
        }
    }

    suspend fun run() {
        while (true) {
            refresh()
            delay(60_000)
        }
    }
}
