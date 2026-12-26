package com.komanda.business.features.billing

import androidx.compose.runtime.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.komanda.business.core.network.*
import com.komanda.business.ui.theme.KomandaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class InvoiceDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun retryMakesTheEnvironmentExplicitAndWaitsForConfirmation() {
        var environment by mutableStateOf("dev")
        val preview = InvoiceResponse("order", "42", "uncertain", "1200.00", "ARS", "20111111112", "dev", "B", "208.26")
        val posts = CopyOnWriteArrayList<CreateInvoiceRequest>()
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getInvoice" -> Response.success(preview.copy(environment = environment))
                "createInvoice" -> {
                    posts.add(args!![2] as CreateInvoiceRequest)
                    Response.success(preview.copy(environment = environment, status = "pending"))
                }
                else -> error(method.name)
            }
        } as KomandaApi
        compose.setContent {
            KomandaTheme {
                val service = remember(environment) { BillingService(api, "shop", "Prueba") { error("Unexpected print") } }
                InvoiceDialog("order", service) {}
            }
        }
        compose.onNodeWithText("Reintentar simulación").assertExists()
        compose.runOnIdle { environment = "prod" }
        compose.onNodeWithText("Reintentar simulación").assertDoesNotExist()
        assertEquals(0, posts.size)
        compose.onNodeWithText("Reintentar emisión de factura B").performClick()
        compose.onNodeWithText("Consultar estado").assertExists()
        assertEquals("prod", posts.single().environment)
        assertEquals("order", posts.single().expectedOrderId)
        assertEquals("B", posts.single().invoiceType)
        assertEquals("208.26", posts.single().expectedVatAmount)
        assertEquals("uncertain", posts.single().expectedStatus)
    }

    @Test fun cancellingDoesNotBillAndReopeningAnApprovalDoesNotBillAgain() {
        val preview = InvoiceResponse("order", "42", "ready", "1200.00", "ARS", "20111111112", "dev", "B", "208.26")
        val issued = preview.copy(status = "approved", invoice = AuthorizedInvoice(
            2, 7, "2026-12-20", "76412345678901", "2026-12-30", "https://www.arca.gob.ar/fe/qr/?p=test"
        ))
        val posts = CopyOnWriteArrayList<String>()
        val api = Proxy.newProxyInstance(
            KomandaApi::class.java.classLoader, arrayOf(KomandaApi::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getInvoice" -> Response.success(if (posts.isEmpty()) preview else issued)
                "createInvoice" -> {
                    posts.add("${args!![0]}/${args[1]}")
                    Response.success(issued)
                }
                else -> error(method.name)
            }
        } as KomandaApi
        val service = BillingService(api, "shop", "Prueba") { error("Unexpected print") }
        compose.setContent {
            KomandaTheme {
                var open by remember { mutableStateOf(true) }
                if (open) InvoiceDialog("order", service) { open = false }
                else Button(onClick = { open = true }) { Text("Abrir pedido") }
            }
        }
        compose.onNodeWithText("Factura B · Pedido #42").assertExists()
        compose.onNodeWithText("IVA incluido (21 %): $208,26").assertExists()
        compose.onNodeWithText("Cancelar").performClick()
        assertEquals(0, posts.size)
        compose.onNodeWithText("Abrir pedido").performClick()
        compose.onNodeWithText("Simular factura B").performClick()
        compose.onNodeWithText("Aprobada · 00002-00000007").assertExists()
        compose.onNodeWithText("Cerrar").performClick()
        compose.onNodeWithText("Abrir pedido").performClick()
        compose.onNodeWithText("Imprimir").assertExists()
        compose.onNodeWithText("Simular factura B").assertDoesNotExist()
        assertEquals(listOf("shop/order"), posts.toList())
    }
}
