package com.komanda.business.core.network

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class OrderHistoryPage(
    val data: List<HistoryOrder>,
    val nextCursor: String? = null
)

@JsonClass(generateAdapter = true)
data class HistoryOrder(
    val id: String,
    val purchaseNumber: String,
    val customerName: String,
    val fulfillmentStatus: String,
    val paymentStatus: String,
    val total: String,
    val currency: String,
    val updatedAt: String,
    val version: Int,
    val changes: List<OrderChange>,
    val revert: RevertTarget? = null
)

@JsonClass(generateAdapter = true)
data class OrderChange(
    val sequence: String,
    val fromStatus: String? = null,
    val toStatus: String?,
    val occurredAt: String,
    val reason: String? = null,
    val revertedSequence: String? = null
)

@JsonClass(generateAdapter = true)
data class RevertTarget(val sequence: String, val toStatus: String)

@JsonClass(generateAdapter = true)
data class RevertOrderRequest(
    val sequence: String,
    val reason: String,
    val action: String = "revert"
)
