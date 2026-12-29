package com.komanda.business.features.catalog.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.komanda.business.BackofficeFlow
import com.komanda.business.core.auth.BackofficeAccess
import com.komanda.business.core.network.*
import com.komanda.business.features.catalog.ProductEditor
import com.komanda.business.ui.theme.KomandaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class ProductsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val categories = listOf(
        CatalogCategoryDto("coffee", "Cafetería"),
        CatalogCategoryDto("food", "Panadería"),
        CatalogCategoryDto("cold", "Bebidas frías")
    )
    private val latte = CatalogItemDto("latte", "Café con leche", price = "3500.00", categoryId = "coffee", version = 3)
    private val products = listOf(
        latte,
        CatalogItemDto("toast", "Tostado de jamón y queso", price = "5200.00", categoryId = "food", version = 2),
        CatalogItemDto("pastry", "Medialuna de manteca", price = "1400.00", categoryId = "food", status = "unavailable", version = 2),
        CatalogItemDto("juice", "Jugo de naranja", price = "3900.00", categoryId = "cold", version = 1),
        CatalogItemDto("lemon", "Limonada con menta", price = "4200.00", categoryId = "cold", status = "draft", version = 1)
    )
    private val patches = CopyOnWriteArrayList<UpdateCatalogItemRequest>()
    private val saved = CopyOnWriteArrayList<CatalogItemDto>()

    private fun catalogApi(role: String) =
        Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "verifyStaff" -> Response.success(StaffVerification(true, role))
                "listCategories" -> Response.success(CatalogResponse(categories))
                "listItems" -> Response.success(CatalogResponse(products))
                "updateCatalogItem" -> {
                    assertEquals("shop", args[0])
                    assertEquals(latte.id, args[1])
                    assertEquals("3", args[2])
                    val patch = args[3] as UpdateCatalogItemRequest
                    patches += patch
                    Response.success(latte.copy(
                        name = patch.name ?: latte.name,
                        price = patch.price ?: latte.price,
                        categoryId = patch.categoryId ?: latte.categoryId,
                        version = 4
                    ))
                }
                else -> error(method.name)
            }
        } as KomandaApi

    private fun openProducts() {
        val editor = ProductEditor("shop", catalogApi("owner"), StaffVerification(true, "owner")) { saved += it }
        compose.setContent { KomandaTheme { ProductsScreen(editor, onBack = {}) } }
        compose.onNodeWithContentDescription("Editar ${latte.name}").assertIsDisplayed()
    }

    private fun enterBackoffice(role: String, exit: () -> Unit = {}) {
        val api = catalogApi(role)
        compose.setContent {
            KomandaTheme {
                BackofficeFlow(
                    tenant = "Café del Puerto", server = "https://kda.ar",
                    verify = { email, password ->
                        BackofficeAccess.open("shop", "owner", api, MobileLoginRequest(email, password),
                            ownerClient = { error("Unexpected login") }, onSaved = {})
                    },
                    onServerChange = {}, onLogout = {}, onBack = exit, printers = {}
                )
            }
        }
        field("Usuario o correo del personal").performTextInput("operador")
        field("Contraseña").performTextInput("de-prueba")
        compose.onNodeWithText("Entrar").performClick()
        compose.onNodeWithText("Configurar impresoras").assertIsDisplayed()
    }

    @Test fun ownerAccessExpiresAfterTenIdleMinutesAndEditingRestartsTheTimer() {
        var exits = 0
        enterBackoffice("owner") { exits++ }
        compose.onNodeWithText("Productos").performClick()
        editLatte()
        compose.mainClock.advanceTimeBy(9 * 60_000L)
        field("Nombre").performTextReplacement("Café doble")
        // Let the new LaunchedEffect start before moving the test clock.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2 * 60_000L)
        compose.runOnIdle { assertEquals(0, exits) }
        compose.mainClock.advanceTimeBy(8 * 60_000L)
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    @Test fun employeeCannotUseCatalogEvenOnOwnerTerminal() {
        enterBackoffice("employee")
        compose.onNodeWithText("Productos").assertDoesNotExist()
    }

    @Test fun ownerCanFindProductsByCategoryAndNameAndReturnToBackoffice() {
        enterBackoffice("owner")
        compose.onNodeWithText("Productos").performClick()
        compose.onNode(hasText("Bebidas frías") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("Editar Café con leche").assertDoesNotExist()
        compose.onNodeWithContentDescription("Editar Jugo de naranja").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("menta")
        compose.onNodeWithContentDescription("Editar Jugo de naranja").assertDoesNotExist()
        compose.onNodeWithContentDescription("Editar Limonada con menta").assertExists()
        compose.onNodeWithContentDescription("Volver al backoffice").performClick()
        compose.onNodeWithText("Configurar impresoras").assertIsDisplayed()
    }

    private fun editLatte() {
        compose.onNodeWithContentDescription("Editar ${latte.name}").performClick()
        compose.onNodeWithText("Editar producto").assertIsDisplayed()
        compose.onNodeWithText("Guardar cambios").assertIsNotEnabled()
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    @Test fun ownerRenamesRepricesAndMovesAProduct() {
        openProducts()
        editLatte()
        field("Nombre").performTextReplacement("Café frío con leche")
        field("Precio").performClick().performTextReplacement("4200,50")
        val category = compose.onNodeWithContentDescription("Cambiar categoría")
        category.performScrollTo().assertIsDisplayed().performClick()
        val cold = hasText("Bebidas frías") and hasAnyAncestor(isPopup())
        compose.waitUntil { compose.onAllNodes(cold).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(cold).performScrollTo().assertIsDisplayed().performClick()
        category.assertTextContains("Bebidas frías")
        compose.onNodeWithText("Guardar cambios").assertIsEnabled().performClick()
        compose.onNodeWithText("Editar producto").assertDoesNotExist()
        compose.onNodeWithContentDescription("Editar Café frío con leche").assertExists()
        assertEquals(UpdateCatalogItemRequest("Café frío con leche", "4200.50", "cold"), patches.single())
        assertEquals(latte.copy(name = "Café frío con leche", price = "4200.50", categoryId = "cold", version = 4), saved.single())
    }

    @Test fun invalidPriceBlocksSavingAndCancelDiscardsTheDraft() {
        openProducts()
        editLatte()
        field("Nombre").performTextReplacement("Café doble")
        field("Precio").performTextReplacement("0")
        compose.onNodeWithText("Guardar cambios").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performClick()
        editLatte()
        field("Nombre").assertTextContains(latte.name)
        assertTrue(patches.isEmpty())
        assertTrue(saved.isEmpty())
    }
}
