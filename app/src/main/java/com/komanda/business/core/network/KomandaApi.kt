package com.komanda.business.core.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class StaffVerification(val authorized: Boolean, val role: String? = null) {
    val isOwner: Boolean get() = authorized && role == "owner"
}

interface KomandaApi {
    @POST("/api/v1/tenants/{tenantId}/auth/verify-staff")
    suspend fun verifyStaff(
        @Path("tenantId") tenantId: String,
        @Body credentials: MobileLoginRequest
    ): Response<StaffVerification>


    @Headers("Content-Type: application/json")
    @POST("/api/v1/auth/mobile/sessions")
    suspend fun mobileLogin(
        @Body body: MobileLoginRequest
    ): Response<MobileLoginResponse>

    @retrofit2.http.DELETE("/api/v1/auth/mobile/sessions")
    suspend fun mobileRevokeSession(
        @Header("Authorization") authHeader: String? = null
    ): Response<Unit>

    @GET("/api/v1/auth/mobile/context")
    suspend fun getMobileContext(
        @Header("Authorization") authHeader: String? = null
    ): Response<MobileContextResponse>

    @GET("/api/v1/tenants/{tenantId}/orders")
    suspend fun listOrders(
        @Path("tenantId") tenantId: String,
        @Query("status") status: String? = null,
        @Query("cursor") cursor: String? = null
    ): Response<TenantOrdersListResponse>

    @GET("/api/v1/tenants/{tenantId}/orders/history")
    suspend fun orderHistory(
        @Path("tenantId") tenantId: String,
        @Query("q") query: String?,
        @Query("status") status: String?,
        @Query("cursor") cursor: String?
    ): Response<OrderHistoryPage>

    @Headers("Content-Type: application/merge-patch+json")
    @PATCH("/api/v1/tenants/{tenantId}/orders/{orderId}")
    suspend fun revertOrder(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String,
        @Header("If-Match") version: String,
        @Body body: RevertOrderRequest
    ): Response<TenantOrderResponse>

    @GET("/api/v1/tenants/{tenantId}/orders/{orderId}")
    suspend fun getOrder(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String
    ): Response<TenantOrderResponse>

    @Headers("Content-Type: application/merge-patch+json")
    @PATCH("/api/v1/tenants/{tenantId}/orders/{orderId}")
    suspend fun transitionOrderStatus(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String,
        @Header("If-Match") version: String,
        @Body body: TransitionOrderRequest
    ): Response<TenantOrderResponse>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/orders/from-items")
    suspend fun createDirectOrder(
        @Path("tenantId") tenantId: String,
        @Header("idempotency-key") idempotencyKey: String,
        @Body body: CreateDirectOrderRequest
    ): Response<TenantOrderResponse>

    @POST("/api/v1/tenants/{tenantId}/kiosk/discount-preview")
    suspend fun previewDiscount(
        @Path("tenantId") tenantId: String,
        @Body body: DiscountPreviewRequest
    ): Response<DiscountPreviewResponse>

    @GET("/api/v1/tenants/{tenantId}/catalog/categories")
    suspend fun listCategories(
        @Path("tenantId") tenantId: String
    ): Response<CatalogResponse<CatalogCategoryDto>>

    @GET("/api/v1/tenants/{tenantId}/catalog/items")
    suspend fun listItems(
        @Path("tenantId") tenantId: String,
        @Query("include") include: String? = null
    ): Response<CatalogResponse<CatalogItemDto>>

    @GET("/api/v1/storefronts/{tenantSlug}/catalog")
    suspend fun storefrontCatalog(@Path("tenantSlug") tenantSlug: String): Response<StorefrontCatalogDto>

    @Headers("Content-Type: application/merge-patch+json")
    @PATCH("/api/v1/tenants/{tenantId}/catalog/items/{itemId}")
    suspend fun updateCatalogItem(
        @Path("tenantId") tenantId: String,
        @Path("itemId") itemId: String,
        @Header("If-Match") ifMatch: String,
        @Body body: UpdateCatalogItemRequest
    ): Response<CatalogItemDto>

    @GET("/api/v1/tenants/{tenantId}/catalog/lookup")
    suspend fun lookupBarcode(
        @Path("tenantId") tenantId: String,
        @Query("barcode") barcode: String
    ): Response<BarcodeLookupResponseDto>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/catalog/items")
    suspend fun createCatalogItem(
        @Path("tenantId") tenantId: String,
        @Body body: CreateCatalogItemRequest
    ): Response<CatalogItemDto>

    @GET("/api/v1/tenants/{tenantId}/orders/{orderId}/invoice")
    suspend fun getInvoice(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String
    ): Response<InvoiceResponse>

    @POST("/api/v1/tenants/{tenantId}/orders/{orderId}/invoice")
    suspend fun createInvoice(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String,
        @Body body: CreateInvoiceRequest
    ): Response<InvoiceResponse>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/orders/{orderId}/collect-cash")
    suspend fun collectCash(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: CollectCashRequest
    ): Response<CollectCashResponse>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/orders/{orderId}/refund-cash")
    suspend fun refundCash(
        @Path("tenantId") tenantId: String,
        @Path("orderId") orderId: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: RefundCashRequest
    ): Response<RefundCashResponse>

    @GET("/api/v1/tenants/{tenantId}/cash-shifts/current")
    suspend fun getCurrentCashShift(
        @Path("tenantId") tenantId: String
    ): Response<CashShiftResponse>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/cash-shifts/open")
    suspend fun openCashShift(
        @Path("tenantId") tenantId: String,
        @Body body: OpenCashShiftRequest
    ): Response<CashShiftDto>

    @Headers("Content-Type: application/json")
    @POST("/api/v1/tenants/{tenantId}/cash-shifts/{shiftId}/close")
    suspend fun closeCashShift(
        @Path("tenantId") tenantId: String,
        @Path("shiftId") shiftId: String,
        @Body body: CloseCashShiftRequest
    ): Response<CashShiftDto>
}
