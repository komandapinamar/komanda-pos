package com.komanda.business.features.orders.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.SseOrderEventListener
import com.komanda.business.features.orders.OrderManager
import com.komanda.business.ui.theme.KomandaTheme
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit

class KitchenModeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun kitchenReplacesDashboardUntilExplicitExitEvenWhileLoading() {
        // El gestor queda en estado de carga sin iniciar la escucha ni hacer peticiones.
        val server = "https://example.invalid/"
        val manager = OrderManager(
            tenantId = "test",
            api = Retrofit.Builder().baseUrl(server).build().create(KomandaApi::class.java),
            sseListener = SseOrderEventListener(server, "test")
        )
        compose.setContent {
            var kitchenMode by remember { mutableStateOf(false) }
            KomandaTheme {
                OrdersDashboardScreen(
                    orderManager = manager,
                    kitchenMode = kitchenMode,
                    onKitchenModeChange = { kitchenMode = it },
                    onNavigateToPos = { error("No debe abrir la caja") },
                    onOpenHistory = { error("No debe abrir el historial") },
                    onOpenBackoffice = { error("No debe abrir el backoffice") }
                )
            }
        }

        compose.onNodeWithText("Modo cocina").performClick()
        compose.onNodeWithText("Total de productos").assertIsDisplayed()
        compose.onNodeWithText("Tickets en cocina").assertIsDisplayed()
        compose.onNodeWithText("OPERACIÓN EN VIVO").assertDoesNotExist()
        compose.onNodeWithText("Impresión Automática").assertDoesNotExist()
        compose.onNodeWithText("Crear pedido directo").assertDoesNotExist()
        compose.onNodeWithText("Historial").assertDoesNotExist()
        compose.onNodeWithContentDescription("Abrir backoffice").assertDoesNotExist()
        compose.onNodeWithContentDescription("Refrescar").assertDoesNotExist()

        compose.onNodeWithText("Salir del modo cocina").assertIsDisplayed().performClick()
        compose.onNodeWithText("Tickets en cocina").assertDoesNotExist()
        compose.onNodeWithText("Modo cocina").assertExists()
        compose.onNodeWithText("Historial").assertExists()
        compose.onNodeWithText("Crear pedido directo").assertExists()
        compose.onNodeWithContentDescription("Abrir backoffice").assertExists()
    }
}
