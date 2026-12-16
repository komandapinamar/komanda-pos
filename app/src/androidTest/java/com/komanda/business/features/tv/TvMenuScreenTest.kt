package com.komanda.business.features.tv

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.komanda.business.core.network.CatalogCategoryDto
import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.CatalogResponse
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.ui.theme.KomandaTheme
import java.lang.reflect.Proxy
import java.io.File
import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

@RunWith(AndroidJUnit4::class)
class TvMenuScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsProductDescriptionPriceAndPlaylistPosition() {
        val manager = menu()
        compose.setContent { KomandaTheme { TvMenuScreen(manager, playVideos = false) } }
        compose.onNodeWithText("Pollo con papas").assertIsDisplayed()
        compose.onNodeWithTag("tv-preview-price").assertTextEquals(tvPrice(products[0])).assertIsDisplayed()
        compose.onNodeWithTag("tv-menu-item-one").assertIsSelected()
        compose.onNodeWithTag("tv-menu-item-two").assertIsNotSelected()
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
    }

    @Test fun imagesAdvanceAfterTenSecondsAndLoop() {
        val manager = menu()
        compose.mainClock.autoAdvance = false
        compose.setContent { KomandaTheme { TvMenuScreen(manager, playVideos = false) } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
        compose.onNodeWithTag("tv-preview-title").assertTextEquals("Pollo")
        compose.mainClock.advanceTimeBy(10_100)
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        compose.onNodeWithTag("tv-menu-item-two").assertIsSelected()
        compose.onNodeWithTag("tv-menu-item-one").assertIsNotSelected()
        compose.onNodeWithTag("tv-preview-title").assertTextEquals("Pizza")
        compose.mainClock.advanceTimeBy(10_100)
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
        compose.onNodeWithTag("tv-preview-title").assertTextEquals("Pollo")
    }

    @Test fun longPlaylistScrollsToKeepSelectionAndPreviewInSync() {
        val catalog = (1..15).map {
            CatalogItemDto("product-$it", "Producto $it", price = "${it * 1000}.00")
        }
        val manager = menu(catalog)
        compose.mainClock.autoAdvance = false
        compose.setContent { KomandaTheme { TvMenuScreen(manager, playVideos = false) } }
        compose.mainClock.advanceTimeBy(100)
        repeat(8) { compose.mainClock.advanceTimeBy(10_100) }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithTag("tv-menu-item-product-9").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithTag("tv-preview-title").assertTextEquals("Producto 9")
    }

    @Test fun clearingSessionRemovesTenantAndProducts() {
        val manager = mutableStateOf<TvMenuManager?>(menu())
        compose.setContent { KomandaTheme { TvMenuScreen(manager.value, playVideos = false) } }
        compose.onNodeWithText("Local de prueba").assertIsDisplayed()
        compose.runOnIdle { manager.value = null }
        compose.onNodeWithText("Iniciá sesión en el POS para mostrar el menú.").assertIsDisplayed()
        compose.onNodeWithText("Local de prueba").assertDoesNotExist()
        compose.onNodeWithText("1 / 2").assertDoesNotExist()
    }

    @Test fun captureTvPreview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = File(context.cacheDir, "tv-preview")
        val image = File(root, "api/v1/public/media/tenant/image.jpg")
        image.parentFile!!.mkdirs()
        instrumentation.context.assets.open("tv-menu-pizza.jpg").use { input ->
            image.outputStream().use { input.copyTo(it) }
        }
        val sample = listOf(
            CatalogItemDto(
                "pizza", "Pizza napolitana",
                description = "Muzzarella, tomate y albahaca fresca. Recién salida del horno.",
                price = "12500.00", categoryId = "food", imageAssetId = "image.jpg"
            ),
            CatalogItemDto("chicken", "Pollo crocante", price = "8900.00", categoryId = "food"),
            CatalogItemDto("quesadilla", "Quesadillas", price = "7400.00", categoryId = "food"),
            CatalogItemDto("fries", "Papas fritas", price = "4200.00", categoryId = "food"),
            CatalogItemDto("croissant", "Medialunas de jamón y queso", price = "3800.00", categoryId = "food"),
            CatalogItemDto("cookies", "Cookies", price = "2400.00", categoryId = "food"),
            CatalogItemDto("sauce", "Salsa de la casa", price = "1500.00", categoryId = "sauces")
        )
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, _ ->
            if (method.name == "listCategories") {
                Response.success(CatalogResponse(listOf(
                    CatalogCategoryDto("food", "Para disfrutar"), CatalogCategoryDto("sauces", "Salsas")
                )))
            } else Response.success(CatalogResponse(sample))
        } as KomandaApi
        val manager = TvMenuManager(api, "tenant", "Komanda", root.toURI().toString())
        runBlocking { manager.refresh() }
        compose.mainClock.autoAdvance = false
        compose.setContent { KomandaTheme { TvMenuScreen(manager, playVideos = false) } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("Pizza napolitana").assertIsDisplayed()
        compose.onNodeWithText("Salsa de la casa").assertDoesNotExist()
        compose.onNodeWithText("1 / 6").assertIsDisplayed()
        // Local Coil decoding happens outside Compose's test clock.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("tv-product-image").fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription] == "Imagen cargada"
        }
        File(context.filesDir, "tv-menu-preview.png").outputStream().use {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val width = minOf(bitmap.width, bitmap.height * 16 / 9)
            val height = width * 9 / 16
            Bitmap.createBitmap(bitmap, (bitmap.width - width) / 2, (bitmap.height - height) / 2, width, height)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private val products = listOf(
        CatalogItemDto("one", "Pollo", description = "Pollo con papas", price = "3500.50"),
        CatalogItemDto("two", "Pizza", description = "Muzzarella y albahaca", price = "12500.00")
    )

    private fun menu(catalog: List<CatalogItemDto> = products): TvMenuManager {
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "listCategories" -> Response.success(CatalogResponse<CatalogCategoryDto>(emptyList()))
                else -> Response.success(CatalogResponse(catalog))
            }
        } as KomandaApi
        return TvMenuManager(api, "tenant", "Local de prueba", "https://kda.ar").also {
            runBlocking { it.refresh() }
        }
    }
}
