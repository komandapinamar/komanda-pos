package com.komanda.business.features.catalog

import com.komanda.business.core.auth.FakeKomandaApi
import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CatalogResponse
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.StaffVerification
import com.komanda.business.core.network.UpdateCatalogItemRequest
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class ProductEditorTest {
    private val drinks = CatalogCategoryDto("drinks", "Bebidas")
    private val breakfast = CatalogCategoryDto("breakfast", "Desayuno")
    private val draftCategory = CatalogCategoryDto("draft", "Borrador", status = "draft")
    private val categories = listOf(drinks, breakfast, draftCategory)
    private val coffee = CatalogItemDto(
        "coffee", "Café", price = "1200.50", categoryId = drinks.id, version = 4,
        barcode = "001234", trackStock = true, stockQuantity = 20
    )
    private val draft = ProductDraft(coffee).copy(price = "$ 1.500,50")
    private val updated = coffee.copy(price = "1500.50", version = 5, stockQuantity = 19)
    private val saved = mutableListOf<CatalogItemDto>()
    private val patches = mutableListOf<UpdateCatalogItemRequest>()
    private var products = listOf(coffee)
    private var loads = 0
    private var categoryResult = Response.success(CatalogResponse(categories))
    private var patch: suspend () -> Response<CatalogItemDto> = { Response.success(updated) }
    private val api = object : KomandaApi by FakeKomandaApi() {
        override suspend fun listCategories(tenantId: String): Response<CatalogResponse<CatalogCategoryDto>> {
            assertEquals("shop", tenantId)
            loads++
            return categoryResult
        }

        override suspend fun listItems(tenantId: String, include: String?): Response<CatalogResponse<CatalogItemDto>> {
            assertEquals("shop", tenantId)
            assertNull(include)
            return Response.success(CatalogResponse(products))
        }

        override suspend fun updateCatalogItem(
            tenantId: String, itemId: String, ifMatch: String, body: UpdateCatalogItemRequest
        ): Response<CatalogItemDto> {
            assertEquals("shop", tenantId)
            assertEquals("coffee", itemId)
            assertEquals("4", ifMatch)
            patches += body
            return patch()
        }
    }

    private fun editor(staff: StaffVerification = StaffVerification(true, "owner")) =
        ProductEditor("shop", api, staff) { saved += it }

    @Test fun onlyVerifiedOwnersCanLoadOrSave() = runTest {
        val adapter = Moshi.Builder().build().adapter(StaffVerification::class.java)
        assertTrue(adapter.fromJson("""{"authorized":true,"role":"owner"}""")!!.isOwner)
        for (staff in listOf(
            StaffVerification(false, "owner"), StaffVerification(true, "employee"),
            StaffVerification(true, "admin"), adapter.fromJson("""{"authorized":true}""")!!
        )) {
            val editor = editor(staff)
            editor.load()
            assertNotNull(editor.state.value.error)
            assertFalse(editor.save(coffee, draft))
            assertNotNull(editor.state.value.editError)
        }
        assertEquals(0, loads)
        assertTrue(patches.isEmpty())
    }

    @Test fun omitsUnchangedFieldsAndUsesTheServerVersionAndStock() = runTest {
        val editor = editor()
        editor.load()
        assertTrue(editor.save(coffee, draft))
        val adapter = Moshi.Builder().build().adapter(UpdateCatalogItemRequest::class.java)
        assertEquals("""{"price":"1500.50"}""", adapter.toJson(patches.single()))
        assertEquals(updated, editor.state.value.items.single())
        assertEquals(updated, saved.single())
        assertTrue(editor.save(coffee, draft.copy(name = "Cambio desactualizado")))
        assertEquals(1, patches.size)
    }

    @Test fun changingWeightedItemNameAndCategoryDoesNotResetItsPriceOrPlu() = runTest {
        val item = coffee.copy(itemType = "weighted", barcode = "00123", price = "0.00", trackStock = false)
        products = listOf(item)
        patch = { Response.success(item.copy(name = "Pan", categoryId = breakfast.id, version = 5)) }
        val editor = editor()
        editor.load()
        assertTrue(editor.save(item, ProductDraft(item).copy(name = "  Pan  ", categoryId = breakfast.id)))
        assertEquals(UpdateCatalogItemRequest(name = "Pan", categoryId = breakfast.id), patches.single())
        assertEquals("00123", saved.single().barcode)
    }

    @Test fun exactPricesWithArgentineThousandsAndEitherDecimalSeparator() {
        for ((input, expected) in mapOf(
            "1.500" to "1500.00", "1500,5" to "1500.50", "1500.5" to "1500.50",
            "$ 1.500,50" to "1500.50", "0,01" to "0.01", "9.999.999.999,99" to "9999999999.99"
        )) {
            val change = draft.copy(price = input)
            assertNull(input, change.validationError(coffee, categories))
            assertEquals(input, expected, change.changes(coffee).price)
        }
        for (input in listOf("", "0", "-1", "1e4", "1,234", "0.005", "1.23,45", "1234.567", "10000000000")) {
            assertNotNull(input, draft.copy(price = input).validationError(coffee, categories))
        }
        assertFalse(draft.copy(price = "1.200,50", name = " Café ").hasChanges(coffee))
    }

    @Test fun filtersArchivedProductsAndCategoriesAndRespectsPublicationRules() = runTest {
        val paused = coffee.copy(id = "paused", status = "unavailable")
        val unpublished = coffee.copy(id = "draft", status = "draft")
        val archived = drinks.copy(id = "removed", status = "archived")
        products = listOf(coffee, paused, unpublished, coffee.copy(id = "old", status = "archived"))
        categoryResult = Response.success(CatalogResponse(categories + archived))
        val editor = editor()
        editor.load()
        assertEquals(listOf(coffee, paused, unpublished), editor.state.value.items)
        assertEquals(categories, editor.state.value.categories)
        assertTrue(canMoveTo(unpublished, draftCategory))
        assertFalse(canMoveTo(paused, archived))
        assertFalse(canMoveTo(coffee, draftCategory))
        for (badDraft in listOf(
            draft.copy(categoryId = "missing"), draft.copy(categoryId = null),
            draft.copy(categoryId = draftCategory.id), draft.copy(name = " "), draft.copy(name = "x".repeat(161))
        )) {
            assertFalse(editor.save(coffee, badDraft))
            assertNotNull(editor.state.value.editError)
        }
        assertTrue(patches.isEmpty())
    }

    @Test fun missingAndNonpositiveVersionsAreNeverSent() = runTest {
        val editor = editor()
        for (version in listOf(null, 0, -1)) {
            val item = coffee.copy(version = version)
            products = listOf(item)
            editor.load()
            assertFalse(editor.save(item, draft))
        }
        assertTrue(patches.isEmpty())
    }

    @Test fun conflictsRefreshTheCatalogWithoutReplayingThePatch() = runTest {
        val editor = editor()
        editor.load()
        products = listOf(updated)
        patch = { Response.error(409, """{"detail":"Item version conflict."}""".toResponseBody()) }
        assertTrue(editor.save(coffee, draft))
        assertEquals(2, loads)
        assertNotNull(editor.state.value.notice)
        assertEquals(updated, editor.state.value.items.single())
        assertEquals(1, patches.size)
        assertTrue(saved.isEmpty())
    }

    @Test fun missingProductAndFailedReloadDoNotLeaveAStaleList() = runTest {
        val editor = editor()
        editor.load()
        patch = { Response.error(404, "{}".toResponseBody()) }
        categoryResult = Response.error(403, "{}".toResponseBody())
        assertTrue(editor.save(coffee, draft))
        assertNotNull(editor.state.value.error)
        assertTrue(editor.state.value.items.isEmpty())
        assertFalse(editor.state.value.loading)
        assertFalse(editor.state.value.saving)
        assertTrue(saved.isEmpty())
    }

    @Test fun duplicateNameAndNetworkErrorsAllowCorrectionsInPlace() = runTest {
        val editor = editor()
        editor.load()
        patch = { Response.error(409, """{"detail":"Duplicate item name."}""".toResponseBody()) }
        assertFalse(editor.save(coffee, draft.copy(name = "Té")))
        assertEquals("Ya existe un producto con ese nombre.", editor.state.value.editError)
        editor.clearEditError()
        assertNull(editor.state.value.editError)
        patch = { throw IOException("private") }
        assertFalse(editor.save(coffee, draft))
        assertFalse(editor.state.value.editError!!.contains("private"))
        assertEquals(coffee, editor.state.value.items.single())
        assertFalse(editor.state.value.saving)
        assertTrue(saved.isEmpty())
    }

    @Test fun aSaveInProgressBlocksAdditionalRequestsAndCancellationReleasesIt() = runTest {
        val editor = editor()
        editor.load()
        val pending = CompletableDeferred<Response<CatalogItemDto>>()
        patch = { pending.await() }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { editor.save(coffee, draft) }
        assertTrue(editor.state.value.saving)
        assertFalse(editor.save(coffee, draft))
        editor.load()
        assertEquals(1, loads)
        assertEquals(1, patches.size)
        first.cancelAndJoin()
        assertFalse(editor.state.value.saving)
        assertTrue(saved.isEmpty())
        patch = { Response.success(updated) }
        assertTrue(editor.save(coffee, draft))
    }
}
