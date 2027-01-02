package com.komanda.business.features.billing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.core.network.InvoiceResponse
import com.komanda.business.hardware.printing.model.PrintResult
import com.komanda.business.hardware.printing.renderer.EscPosTicketRenderer
import com.komanda.business.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun InvoiceDialog(orderId: String, service: BillingService, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var current by remember(service, orderId) { mutableStateOf<InvoiceResponse?>(null) }
    var message by remember(service, orderId) { mutableStateOf<String?>(null) }
    var busy by remember(service, orderId) { mutableStateOf(true) }

    fun show(result: BillingResult) {
        current = (result as? BillingResult.Success)?.data
        message = (result as? BillingResult.Error)?.message
        busy = false
    }

    LaunchedEffect(service, orderId) { show(service.consult(orderId)) }

    val preview = current
    val invoice = preview?.invoice
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        containerColor = Zinc900,
        title = { Text("Factura B" + (preview?.let { " · Pedido #${it.purchaseNumber}" } ?: "")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (preview != null) {
                    Text("Consumidor final · CUIT emisor ${preview.issuerCuit}", color = Zinc300)
                    Text(EscPosTicketRenderer.formatMoney(preview.total.toDouble()), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("IVA incluido (21 %): ${EscPosTicketRenderer.formatMoney(preview.vatAmount.toDouble())}", color = Zinc300)
                    if (preview.environment == "dev") {
                        Text("PRUEBA · Sin validez fiscal", color = Amber400, fontWeight = FontWeight.Bold)
                    }
                    if (invoice != null) {
                        val point = invoice.pointOfSale.toString().padStart(5, '0')
                        val number = invoice.invoiceNumber.toString().padStart(8, '0')
                        Text("Aprobada · $point-$number", fontWeight = FontWeight.Bold)
                        Text("CAE ${invoice.cae} · Vence ${invoice.caeDueDate}")
                        invoice.pdfUrl?.let { url ->
                            TextButton(enabled = !busy, onClick = {
                                try {
                                    uriHandler.openUri(url)
                                } catch (_: Exception) {
                                    message = "No se pudo abrir el PDF en este dispositivo."
                                }
                            }) { Text("Ver factura en PDF") }
                        }
                    } else if (!busy) {
                        Text(when (preview.status) {
                            "ready" -> "¿Confirmás la emisión solo para este pedido?"
                            "pending" -> "Solicitud en curso. Consultá el estado en unos segundos."
                            "uncertain" -> "Sin confirmación. Al reintentar se usará la misma solicitud para evitar duplicados."
                            "failed" -> "Falló la emisión. Revisá la configuración antes de reintentar."
                            "rejected" -> "Factura rechazada. Revisá los datos fiscales del comercio."
                            "cancelled" -> "Solicitud de factura cancelada."
                            else -> "No pudimos verificar el estado."
                        })
                    }
                }
                message?.let { Text(it, color = Zinc100) }
                if (busy) CircularProgressIndicator()
            }
        },
        confirmButton = {
            if (invoice != null) {
                Button(enabled = !busy, onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            message = when (val result = service.print(preview)) {
                                PrintResult.Success -> "Enviada a la impresora de mostrador."
                                is PrintResult.Error -> result.message
                            }
                            busy = false
                        }
                    }
                }) { Text("Imprimir") }
            } else if (preview?.canConfirm == true) {
                Button(enabled = !busy, onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch { show(service.confirm(orderId, preview)) }
                    }
                }) {
                    Text(when {
                        preview.status != "ready" && preview.environment == "dev" -> "Reintentar simulación"
                        preview.status != "ready" -> "Reintentar emisión de factura B"
                        preview.environment == "dev" -> "Simular factura B"
                        else -> "Emitir factura B"
                    })
                }
            } else if (preview == null || preview.status == "pending") {
                Button(enabled = !busy, onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch { show(service.consult(orderId)) }
                    }
                }) { Text("Consultar estado") }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onClose) {
                Text(if (preview?.canConfirm == true) "Cancelar" else "Cerrar")
            }
        }
    )
}
