package com.komanda.business.features.billing

import com.komanda.business.core.auth.FakeKomandaApi
import com.komanda.business.core.model.TicketPayload
import com.komanda.business.core.network.*
import com.komanda.business.hardware.printing.model.PrintResult
import com.komanda.business.hardware.printing.renderer.EscPosTicketRenderer
import com.squareup.moshi.Moshi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import java.io.IOException

class BillingServiceTest {
    private val preview = InvoiceResponse("chosen", "42", "ready", "299.99", "ARS", "20111111112", "dev", "B", "52.06")
    private val approved = preview.copy(
        status = "approved",
        invoice = AuthorizedInvoice(
            2, 48, "2026-12-20", "76412345678901", "2026-12-30",
            "https://www.arca.gob.ar/fe/qr/?p=test", "https://app.afipsdk.com/api/v1/invoices/demo/pdf"
        )
    )

    @Test fun previewIsReadOnlyAndOnlyTheChosenOrderIsSentOnConfirmation() = runBlocking {
        val calls = mutableListOf<String>()
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun getInvoice(tenantId: String, orderId: String): Response<InvoiceResponse> {
                calls.add("GET $tenantId $orderId")
                return Response.success(preview)
            }
            override suspend fun createInvoice(tenantId: String, orderId: String, body: CreateInvoiceRequest): Response<InvoiceResponse> {
                calls.add("POST $tenantId $orderId")
                assertEquals(CreateInvoiceRequest(true, "chosen", "299.99", "52.06", "20111111112", "ready", "dev", "B", "FINAL"), body)
                val payload = Moshi.Builder().build().adapter(CreateInvoiceRequest::class.java).toJson(body)
                assertTrue(payload.contains("\"confirmed\":true"))
                assertTrue(payload.contains("\"expectedOrderId\":\"chosen\""))
                assertTrue(payload.contains("\"invoiceType\":\"B\""))
                return Response.success(approved)
            }
        }
        val service = BillingService(api, "my-shop", "Shop") { error("No automatic printing") }
        assertEquals(BillingResult.Success(preview), service.consult("chosen"))
        assertTrue(service.consult("other") is BillingResult.Error)
        assertEquals(listOf("GET my-shop chosen", "GET my-shop other"), calls)
        for (blocked in listOf(approved, preview.copy(status = "pending"), preview.copy(status = "rejected"),
            preview.copy(invoiceType = "C"), preview.copy(environment = "unknown"))) {
            assertTrue(service.confirm("chosen", blocked) is BillingResult.Error)
        }
        assertTrue(service.confirm("other", preview) is BillingResult.Error)
        assertEquals(BillingResult.Success(approved), service.confirm("chosen", preview))
        assertEquals(listOf("GET my-shop chosen", "GET my-shop other", "POST my-shop chosen"), calls)
    }

    @Test fun pendingVoucherOnAnotherOrderIsNotReportedAsAPaymentError() = runBlocking {
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun createInvoice(tenantId: String, orderId: String, body: CreateInvoiceRequest) =
                Response.error<InvoiceResponse>(409, """{"code":"INVOICE_POINT_BUSY"}""".toResponseBody())
        }
        val result = BillingService(api, "shop", "Shop") { error("Unexpected print") }.confirm("chosen", preview)
        assertTrue((result as BillingResult.Error).message.contains("otra factura pendiente"))
    }

    @Test fun lostResponseDoesNotTriggerAnotherPost() = runBlocking {
        var attempts = 0
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun createInvoice(tenantId: String, orderId: String, body: CreateInvoiceRequest): Response<InvoiceResponse> {
                attempts++
                throw IOException("private network diagnostics")
            }
            override suspend fun getInvoice(tenantId: String, orderId: String) = Response.success(approved)
        }
        val service = BillingService(api, "shop", "Shop") { error("Unexpected print") }
        val error = service.confirm("chosen", preview) as BillingResult.Error
        assertFalse(error.message.contains("private"))
        assertEquals(BillingResult.Success(approved), service.consult("chosen"))
        assertEquals(1, attempts)
    }

    @Test fun printingAnApprovalNeverCreatesAnInvoiceEvenWhenThePrinterFails() = runBlocking {
        val prints = mutableListOf<TicketPayload>()
        val api = object : KomandaApi by FakeKomandaApi() {
            override suspend fun getOrder(tenantId: String, orderId: String): Response<TenantOrderResponse> {
                assertEquals("shop", tenantId)
                assertEquals("chosen", orderId)
                return Response.success(TenantOrderResponse(
                    id = orderId, purchaseNumber = "42", fulfillmentStatus = "delivered", paymentStatus = "paid",
                    source = "admin_direct", pickupPin = "8246", notes = "Llamar al entregar",
                    customer = mapOf("name" to "Cliente reservado", "phone" to "1122334455"),
                    lines = listOf(TenantOrderLineResponse(name = "Tostado", lineTotal = "299.99")),
                    total = "299.99", createdAt = "2026-12-20T13:30:00Z", updatedAt = "2026-12-20T13:30:00Z"
                ))
            }
            override suspend fun createInvoice(tenantId: String, orderId: String, body: CreateInvoiceRequest): Response<InvoiceResponse> =
                error("Reprinting must never issue")
        }
        val service = BillingService(api, "shop", "Shop") {
            prints.add(it)
            if (prints.size == 1) PrintResult.Error("OFFLINE", "Sin papel") else PrintResult.Success
        }
        assertTrue(service.print(preview) is PrintResult.Error)
        assertTrue(service.print(approved.copy(status = "pending")) is PrintResult.Error)
        assertTrue(service.print(approved.copy(purchaseNumber = "43")) is PrintResult.Error)
        assertTrue(prints.isEmpty())
        assertTrue(service.print(approved) is PrintResult.Error)
        assertEquals(PrintResult.Success, service.print(approved))
        assertEquals(prints.first(), prints.last())
        val text = String(EscPosTicketRenderer.renderCounterTicket(prints.first()), Charsets.ISO_8859_1)
        assertTrue(text.contains("Compra #42"))
        assertTrue(text.contains("1 x Tostado"))
        assertTrue(text.contains("Total: $299,99"))
        assertTrue(text.contains("Consumidor final"))
        for (excluded in listOf("COBRAR EN CAJA", "CODIGO DE RETIRO", "8246", "Cliente reservado", "1122334455", "Llamar al entregar")) {
            assertFalse(text.contains(excluded))
        }
        assertTrue(text.contains("PRUEBA SIN VALIDEZ FISCAL"))
        assertTrue(text.contains("FACTURA B"))
        assertTrue(text.contains("IVA contenido: $52,06"))
        assertTrue(text.contains("00002"))
        assertTrue(text.contains(approved.invoice!!.cae))
        assertTrue(text.contains(approved.invoice.qrData))
        assertTrue(text.contains(approved.invoice.pdfUrl!!))
    }
}
