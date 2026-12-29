package com.komanda.business.core.auth

import com.komanda.business.core.network.CatalogItemDto
import com.komanda.business.core.network.KomandaApi
import com.komanda.business.core.network.MobileLoginRequest
import com.komanda.business.features.catalog.ProductEditor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Response

internal class BackofficeAccess private constructor(
    val products: ProductEditor?,
    val close: suspend () -> Unit = {}
) {
    companion object {
        suspend fun open(
            tenantId: String,
            terminalRole: String?,
            api: KomandaApi,
            credentials: MobileLoginRequest,
            ownerClient: (String) -> KomandaApi,
            onSaved: (CatalogItemDto) -> Unit
        ): BackofficeAccess? {
            val staff = api.verifyStaff(tenantId, credentials).content() ?: return null
            if (!staff.authorized) return null
            if (!staff.isOwner) return BackofficeAccess(null)
            if (terminalRole == "owner") {
                return BackofficeAccess(ProductEditor(tenantId, api, staff, onSaved))
            }

            val token = api.mobileLogin(credentials).content()?.token?.takeIf { it.isNotBlank() } ?: return null
            val authorization = "Bearer $token"
            var accepted = false
            try {
                val membership = api.getMobileContext(authorization).content()?.activeTenants
                    ?.firstOrNull { it.id == tenantId }
                if (membership?.role != "owner" || membership.status != "active") return null
                currentCoroutineContext().ensureActive()
                val editor = ProductEditor(tenantId, ownerClient(token), staff, onSaved)
                accepted = true
                return BackofficeAccess(editor) { api.revokeOperator(authorization) }
            } finally {
                if (!accepted) api.revokeOperator(authorization)
            }
        }

        private fun <T> Response<T>.content(): T? {
            errorBody()?.close()
            return body()
        }

        private suspend fun KomandaApi.revokeOperator(authorization: String) = withContext(NonCancellable) {
            withTimeoutOrNull(5_000) {
                try {
                    mobileRevokeSession(authorization).errorBody()?.close()
                } catch (_: java.io.IOException) {
                    Unit
                }
            }
            Unit
        }
    }
}
