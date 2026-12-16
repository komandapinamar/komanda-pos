package com.komanda.business.features.tv

import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CatalogResponse
import com.komanda.business.core.network.KomandaApi
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class TvMenuManagerTest {
    private val category = CatalogCategoryDto("food", "Comidas")
    private fun item(id: String = "one") =
        CatalogItemDto(id = id, name = "Pollo", price = "3500.50", categoryId = "food")

    @Test fun `playlist keeps catalog order and excludes inactive categories and sold out stock`() {
        val result = availableTvItems(
            listOf(
                item("first"), item("paused").copy(status = "paused"),
                item("soldout").copy(trackStock = true, stockQuantity = 0),
                item("untracked").copy(stockQuantity = 0),
                item("hidden").copy(categoryId = "hidden"),
                item("orphan").copy(categoryId = "missing"),
                item("uncategorized").copy(categoryId = null)
            ),
            listOf(category, category.copy(id = "hidden", status = "paused"))
        )
        assertEquals(listOf("first", "untracked", "uncategorized"), result.map { it.id })
    }

    @Test fun `price uses Argentine separators and indicates weighted products`() {
        val price = tvPrice(item())
        assertTrue(price.contains("3.500,50"))
        assertTrue(tvPrice(item().copy(price = "3500.00")).contains("3.500"))
        assertTrue(tvPrice(item().copy(itemType = "weighted")).endsWith(" / kg"))
        assertEquals("Consultar precio", tvPrice(item().copy(price = "bad")))
        assertEquals("Consultar precio", tvPrice(item().copy(price = "-1")))
        assertEquals("Consultar precio", tvPrice(item().copy(currency = "invalid")))
    }

    @Test fun `sauces are absent from playlist without hiding dishes that include sauce`() {
        val result = availableTvItems(
            listOf(
                item("sauce-category").copy(name = "Alioli", categoryId = "sauces"),
                item("dressing-category").copy(name = "Mayonesa", categoryId = "dressings"),
                item("sauce-name").copy(name = "Salsa de la casa"),
                item("uncategorized-sauce").copy(name = "  SÁLSA   picante", categoryId = null),
                item("dish").copy(name = "Pollo con salsa criolla"),
                item("pizza").copy(name = "Pizza napolitana")
            ),
            listOf(
                category, CatalogCategoryDto("sauces", "Nuestras SALSAS"),
                CatalogCategoryDto("dressings", "Aderezos y extras")
            )
        )
        assertEquals(listOf("dish", "pizza"), result.map { it.id })
    }

    @Test fun `DTO reads asset identifiers from existing API and retains defaults for older payloads`() {
        val adapter = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
            .adapter(CatalogItemDto::class.java)
        val dto = adapter.fromJson(
            """{"id":"one","name":"Pollo","price":"3500.50","imageAssetId":"image","videoAssetId":"video","itemType":"weighted"}"""
        )!!
        assertEquals("image", dto.imageAssetId)
        assertEquals("video", dto.videoAssetId)
        assertEquals("ARS", dto.currency)
        assertEquals("active", dto.status)
    }

    @Test fun `successful refresh filters products and uses tenant scoped public media URLs`() = runTest {
        val manager = manager(api { method ->
            when (method) {
                "listCategories" -> Response.success(CatalogResponse(listOf(category)))
                else -> Response.success(CatalogResponse(listOf(item())))
            }
        })
        manager.refresh()
        assertEquals(listOf(item()), manager.state.value.items)
        assertFalse(manager.state.value.loading)
        assertFalse(manager.state.value.refreshFailed)
        assertEquals(
            "https://kda.ar/api/v1/public/media/tenant-a/asset",
            manager.mediaUrl("asset")
        )
        assertNull(manager.mediaUrl(null))
        assertNull(manager.mediaUrl(""))
    }

    @Test fun `transient errors preserve last menu but access errors clear it`() = runTest {
        var failure: Int? = null
        val manager = manager(api { method ->
            if (failure != null) Response.error<Any>(failure!!, "".toResponseBody())
            else if (method == "listCategories") Response.success(CatalogResponse(listOf(category)))
            else Response.success(CatalogResponse(listOf(item())))
        })
        manager.refresh()
        failure = 503
        manager.refresh()
        assertEquals(1, manager.state.value.items.size)
        assertTrue(manager.state.value.refreshFailed)
        failure = 403
        manager.refresh()
        assertTrue(manager.state.value.items.isEmpty())
        assertTrue(manager.state.value.refreshFailed)
    }

    @Test fun `empty successful refresh removes deleted products`() = runTest {
        val manager = manager(api { method ->
            if (method == "listCategories") Response.success(CatalogResponse(listOf(category)))
            else Response.success(CatalogResponse<CatalogItemDto>(emptyList()))
        })
        manager.refresh()
        assertTrue(manager.state.value.items.isEmpty())
        assertFalse(manager.state.value.refreshFailed)
    }

    @Test fun `session cancellation is not swallowed as a network error`() = runTest {
        val manager = manager(api { throw CancellationException("Session ended") })
        try {
            manager.refresh()
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(manager.state.value.refreshFailed)
        }
    }

    private fun manager(api: KomandaApi) = TvMenuManager(api, "tenant-a", "Local", "https://kda.ar/")
    private fun api(response: (String) -> Any): KomandaApi = Proxy.newProxyInstance(
        KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
    ) { _, method, _ -> response(method.name) } as KomandaApi
}
