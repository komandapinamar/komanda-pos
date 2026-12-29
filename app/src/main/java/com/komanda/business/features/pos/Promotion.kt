package com.komanda.business.features.pos

import com.komanda.business.core.network.DiscountPreviewResponse
import java.math.BigDecimal

data class DiscountQuote(val subtotal: BigDecimal, val discount: BigDecimal, val total: BigDecimal)

data class Promotion(
    val input: String = "",
    val checking: Boolean = false,
    val quote: DiscountQuote? = null,
    val error: String? = null
) {
    val code = input.trim().uppercase()
    val tooLong = code.length > 50
    val canApply = code.isNotEmpty() && !tooLong && !checking && quote == null

    fun readyForCheckout(canPreview: Boolean): Boolean =
        code.isEmpty() || (!tooLong && !checking && (!canPreview || quote != null))
}

internal const val PREVIEW_FAILED = "No se pudo consultar el descuento. Volvé a intentarlo."

internal fun DiscountPreviewResponse.toPromotion(requestedCode: String): Promotion {
    if (!eligible) {
        val message = when (reason) {
            "DISCOUNT_NOT_FOUND" -> "No encontramos ese código."
            "DISCOUNT_INACTIVE" -> "El código está inactivo."
            "DISCOUNT_SCHEDULED" -> "La promoción todavía no empezó."
            "DISCOUNT_EXPIRED" -> "La promoción venció."
            "DISCOUNT_LIMIT_REACHED" -> "Se agotaron los usos de la promoción."
            "MIN_ORDER_NOT_MET" -> "El pedido no alcanza el mínimo de la promoción."
            "NO_QUALIFYING_ITEMS" -> "Ningún producto del carrito participa en la promoción."
            "COUPON_TENDER_MISMATCH" -> "La promoción no es válida para pagos en efectivo."
            else -> "El código no se aplica a este pedido."
        }
        return Promotion(requestedCode, error = message)
    }

    val before = subtotal.toBigDecimalOrNull()
    val savings = discountTotal.toBigDecimalOrNull()
    val after = total.toBigDecimalOrNull()
    if (!code.equals(requestedCode, ignoreCase = true) || before == null || savings == null ||
        after == null || savings.signum() <= 0 || after.signum() < 0 || (before - savings).compareTo(after) != 0
    ) {
        return Promotion(requestedCode, error = PREVIEW_FAILED)
    }
    return Promotion(requestedCode, quote = DiscountQuote(before, savings, after))
}
