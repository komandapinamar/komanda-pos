package com.komanda.business.features.catalog

import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CatalogProblem
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.StaffVerification
import com.komanda.business.core.network.UpdateCatalogItemRequest
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import retrofit2.Response

internal data class ProductEditorState(
    val items: List<CatalogItemDto> = emptyList(),
    val categories: List<CatalogCategoryDto> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val editError: String? = null
)

internal fun canMoveTo(item: CatalogItemDto, category: CatalogCategoryDto): Boolean =
    category.status == "active" || (category.status == "draft" && item.status != "active")

private val decimalPrice = Regex("""[0-9]{1,10}([.,][0-9]{1,2})?""")
private val groupedPrice = Regex("""[1-9][0-9]{0,2}(\.[0-9]{3}){1,3}(,[0-9]{1,2})?""")

private fun normalizedPrice(input: String): String? {
    val text = input.trim().removePrefix("$").trimStart()
    val value = when {
        decimalPrice.matches(text) -> text
        groupedPrice.matches(text) -> text.replace(".", "")
        else -> return null
    }.replace(',', '.')
    if (value.substringBefore('.').length > 10) return null
    return value.toBigDecimal().setScale(2).toPlainString()
}

internal data class ProductDraft(val name: String, val price: String, val categoryId: String?) {
    constructor(item: CatalogItemDto) : this(item.name, item.price.replace('.', ','), item.categoryId)

    fun validationError(item: CatalogItemDto, categories: List<CatalogCategoryDto>): String? {
        if (item.status == "archived") return "El producto está archivado."
        if ((item.version ?: 0) < 1) return "Falta la versión del producto. Actualizá el catálogo."
        if (name.isBlank()) return "Ingresá el nombre del producto."
        if (name.trim().length > 160) return "El nombre admite hasta 160 caracteres."
        val category = categories.find { it.id == categoryId } ?: return "Elegí una categoría."
        if (!canMoveTo(item, category)) return "Elegí una categoría publicada para este producto."
        val amount = normalizedPrice(price) ?: return "Ingresá un precio válido con hasta dos decimales."
        if (amount == "0.00" && normalizedPrice(item.price) != amount) return "El precio debe ser mayor a cero."
        return null
    }

    fun hasChanges(item: CatalogItemDto) = changes(item) != UpdateCatalogItemRequest()

    fun changes(item: CatalogItemDto) = UpdateCatalogItemRequest(
        name = name.trim().takeIf { it != item.name },
        price = normalizedPrice(price)?.takeIf { it != normalizedPrice(item.price) },
        categoryId = categoryId?.takeIf { it != item.categoryId }
    )
}

internal class ProductEditor(
    private val tenantId: String,
    private val api: KomandaApi,
    private val staff: StaffVerification,
    private val onSaved: (CatalogItemDto) -> Unit = {}
) {
    private val mutableState = MutableStateFlow(ProductEditorState())
    val state: StateFlow<ProductEditorState> = mutableState.asStateFlow()
    private val operation = Mutex()
    private val problem = Moshi.Builder().build().adapter(CatalogProblem::class.java)

    fun clearEditError() = mutableState.update { it.copy(editError = null) }

    suspend fun load() {
        if (!operation.tryLock()) return
        try {
            if (!staff.isOwner) {
                mutableState.value = ProductEditorState(error = OWNER_REQUIRED)
                return
            }
            refresh()
        } finally {
            operation.unlock()
        }
    }

    private suspend fun refresh(notice: String? = null) {
        mutableState.value = ProductEditorState(loading = true, notice = notice)
        try {
            val categories = api.listCategories(tenantId).requireBody().data.filter { it.status != "archived" }
            val items = api.listItems(tenantId).requireBody().data.filter { it.status != "archived" }
            mutableState.value = ProductEditorState(items = items, categories = categories, notice = notice)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            mutableState.update { it.copy(error = "No pudimos cargar el catálogo. Volvé a intentarlo.") }
        } finally {
            mutableState.update { it.copy(loading = false) }
        }
    }

    private fun <T> Response<T>.requireBody(): T {
        errorBody()?.close()
        return checkNotNull(body())
    }

    suspend fun save(item: CatalogItemDto, draft: ProductDraft): Boolean {
        if (!operation.tryLock()) return false
        try {
            if (!staff.isOwner) return reject(OWNER_REQUIRED)
            val current = state.value
            if (item !in current.items) {
                mutableState.update { it.copy(notice = ITEM_CHANGED) }
                return true
            }
            draft.validationError(item, current.categories)?.let { return reject(it) }
            if (!draft.hasChanges(item)) return false
            mutableState.update { it.copy(saving = true, editError = null, notice = null) }
            val response = api.updateCatalogItem(tenantId, item.id, item.version.toString(), draft.changes(item))
            if (!response.isSuccessful) return handleFailure(response)

            val updated = response.body()
            if (updated == null || updated.id != item.id || updated.categoryId != draft.categoryId ||
                (updated.version ?: 0) <= checkNotNull(item.version) || updated.status == "archived"
            ) {
                refresh("No pudimos confirmar los cambios. Revisá el producto antes de reintentar.")
                return true
            }
            mutableState.update { state ->
                state.copy(
                    items = state.items.map { if (it.id == updated.id) updated else it },
                    notice = "Cambios guardados en «${updated.name}»."
                )
            }
            onSaved(updated)
            return true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return reject("No pudimos confirmar los cambios. Verificá la conexión y el producto antes de reintentar.")
        } finally {
            mutableState.update { it.copy(saving = false) }
            operation.unlock()
        }
    }

    private suspend fun handleFailure(response: Response<*>): Boolean {
        val detail = response.errorBody()?.use { body ->
            runCatching { problem.fromJson(body.source())?.detail }.getOrNull()
        }
        return when (response.code()) {
            401, 403 -> reject("La sesión no permite editar productos.")
            404 -> {
                refresh("El producto o la categoría ya no están disponibles. Revisá el catálogo y tus permisos.")
                true
            }
            409, 412 -> when (detail) {
                "Duplicate item name." -> reject("Ya existe un producto con ese nombre.")
                "Item category must be active." -> reject("Elegí una categoría publicada.")
                "Item media must be ready." -> reject("La imagen o el video del producto todavía no está listo.")
                else -> {
                    refresh(ITEM_CHANGED)
                    true
                }
            }
            422 -> reject("Revisá el nombre, el precio y la categoría.")
            else -> reject("No pudimos guardar el producto. Volvé a intentarlo.")
        }
    }

    private fun reject(message: String): Boolean {
        mutableState.update { it.copy(editError = message) }
        return false
    }

    private companion object {
        const val OWNER_REQUIRED = "Solo el dueño puede editar productos."
        const val ITEM_CHANGED = "El producto cambió. Revisá el catálogo antes de volver a editarlo."
    }
}
