package com.komanda.business.features.billing

import com.komanda.business.core.model.FiscalInvoiceData
import com.komanda.business.core.model.TicketCustomer
import com.komanda.business.core.model.TicketPayload
import com.komanda.business.core.network.CreateInvoiceRequest
import com.komanda.business.core.network.InvoiceResponse
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.SessionProblem
import com.komanda.business.hardware.printing.model.PrintResult
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import retrofit2.Response

sealed class BillingResult {
    data class Success(val data: InvoiceResponse) : BillingResult()
    data class Error(val message: String) : BillingResult()
}

class BillingService(
    private val api: KomandaApi,
    private val tenantId: String,
    private val tenantName: String,
    private val printCounter: suspend (TicketPayload) -> PrintResult
) {
    private val problem = Moshi.Builder().build().adapter(SessionProblem::class.java)

    suspend fun consult(orderId: String) = request(orderId) { api.getInvoice(tenantId, orderId) }

    suspend fun confirm(orderId: String, preview: InvoiceResponse): BillingResult {
        if (!preview.canConfirm || !valid(preview, orderId)) {
            return BillingResult.Error("Volvé a consultar la factura de este pedido.")
        }
        return request(orderId) {
            api.createInvoice(
                tenantId, orderId,
                CreateInvoiceRequest(
                    confirmed = true,
                    expectedOrderId = preview.orderId,
                    expectedTotal = preview.total,
                    expectedVatAmount = preview.vatAmount,
                    expectedIssuerCuit = preview.issuerCuit,
                    expectedStatus = preview.status,
                    environment = preview.environment
                )
            )
        }
    }

    private fun valid(data: InvoiceResponse, orderId: String) =
        data.orderId == orderId && data.invoiceType == "B" && data.currency == "ARS" &&
            data.environment in listOf("dev", "prod") && data.issuerCuit.matches(Regex("[0-9]{11}")) &&
            data.total.toBigDecimalOrNull()?.let { total ->
                total.signum() == 1 && data.vatAmount.toBigDecimalOrNull()?.let { it.signum() >= 0 && it < total } == true
            } == true &&
            (data.status == "approved") == (data.invoice != null)

    private suspend fun request(orderId: String, fetch: suspend () -> Response<InvoiceResponse>): BillingResult {
        return try {
            val response = fetch()
            val data = response.body()
            if (response.isSuccessful && data != null && valid(data, orderId)) {
                BillingResult.Success(data)
            } else {
                val code = response.errorBody()?.use { body -> runCatching { problem.fromJson(body.source())?.code }.getOrNull() }
                BillingResult.Error(when {
                    code == "INVOICE_POINT_BUSY" -> "Hay otra factura pendiente en este punto de venta. Revisala en el historial antes de continuar."
                    code == "RECEIVER_ID_REQUIRED" -> "El importe requiere identificar al consumidor."
                    code == "INVOICE_PREVIEW_CHANGED" -> "El pedido cambió. Revisá los datos antes de confirmar."
                    response.code() == 409 -> "No se puede facturar este pedido. Revisá el pago y el importe."
                    response.code() in listOf(401, 403) -> "La sesión no permite facturar."
                    response.code() in listOf(404, 503) -> "Facturación no disponible para este comercio o pedido."
                    else -> "No pudimos confirmar el estado. Consultalo antes de reintentar."
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            BillingResult.Error("Sin respuesta del servidor. Consultá el estado antes de reintentar.")
        }
    }

    suspend fun print(data: InvoiceResponse): PrintResult {
        val invoice = data.invoice?.takeIf { valid(data, data.orderId) }
            ?: return PrintResult.Error("NOT_APPROVED", "Falta la autorización.")
        return try {
            val order = api.getOrder(tenantId, data.orderId).body()?.toDashboardOrder()
            if (order == null || order.id != data.orderId || order.purchaseNumber != data.purchaseNumber ||
                order.total != data.total || order.currency != data.currency) {
                return PrintResult.Error("ORDER_CHANGED", "No se pudo verificar el pedido para imprimir.")
            }
            val fiscal = FiscalInvoiceData(
                invoiceType = data.invoiceType, pointOfSale = invoice.pointOfSale, invoiceNumber = invoice.invoiceNumber,
                cae = invoice.cae, caeDueDate = invoice.caeDueDate, qrData = invoice.qrData,
                issuerCuit = data.issuerCuit, invoiceDate = invoice.invoiceDate, pdfUrl = invoice.pdfUrl,
                vatAmount = data.vatAmount, sandbox = data.environment == "dev"
            )
            printCounter(order.toTicketPayload(tenantName, copies = 1).copy(
                fiscalInfo = fiscal,
                customer = TicketCustomer(name = "Consumidor final"),
                notes = null,
                pickupPin = null
            ))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PrintResult.Error("PRINT_FAILED", "No se pudo imprimir. La factura sigue disponible.")
        }
    }
}
