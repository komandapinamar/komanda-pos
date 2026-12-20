package com.komanda.business.core.model

import com.squareup.moshi.JsonClass
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@JsonClass(generateAdapter = true)
data class PedidosYaInfo(
    val code: String,
    val shortCode: String? = null,
    val delivery: String,
    val address: String? = null,
    val promisedAt: String? = null,
    val expiresAt: String? = null,
    val preOrder: Boolean = false,
    val test: Boolean = false,
    val collectFromCustomer: String? = null,
    val payRestaurant: String? = null,
    val courierArrived: Boolean = false,
    val stockWarning: Boolean = false,
    val printVia: String = "pos",
    val pendingAction: String? = null,
    val syncError: String? = null
) {
    val reference: String get() = shortCode?.takeIf { it.isNotBlank() } ?: code
    val method: String get() = when (delivery) {
        "pickup" -> "Retiro en local"
        "vendor" -> "Envío propio"
        else -> "Repartidor de PedidosYa"
    }
    val promisedTime: String? get() = promisedAt?.let {
        runCatching {
            OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of("America/Argentina/Buenos_Aires"))
                .format(DateTimeFormatter.ofPattern(if (preOrder) "dd/MM HH:mm" else "HH:mm"))
        }.getOrNull()
    }

    fun paymentLabel(paid: Boolean): String = when {
        paid -> "Pagado online"
        delivery == "rider" -> "Cobro a cargo del repartidor"
        else -> "Cobro contra entrega" + (collectFromCustomer?.let { " · $$it" } ?: "")
    }

    fun ticketNotes(paid: Boolean, notes: String?) = listOfNotNull(
        if (test) "PRUEBA" else null,
        "PedidosYa #$reference",
        method,
        promisedTime?.let { if (preOrder) "Programado $it" else "Horario $it" },
        address,
        if (stockWarning) "Revisar stock y productos sin vincular" else null,
        paymentLabel(paid),
        if (delivery == "rider" && (payRestaurant?.toDoubleOrNull() ?: 0.0) > 0)
            "Recibir del repartidor $$payRestaurant" else null,
        notes
    ).joinToString(" · ")
}
