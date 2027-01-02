package com.komanda.business.core.auth

import com.komanda.business.core.network.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class BackofficeAccessTest {
    private val login = MobileLoginRequest("owner", "test-password")
    private val shop = MobileTenantDto("shop", "Local", "local", "active", "owner")
    private var staff = StaffVerification(true, "owner")
    private var context: suspend () -> MobileContextResponse = { MobileContextResponse(listOf(shop)) }
    private val calls = mutableListOf<String>()

    private val terminal = object : KomandaApi by FakeKomandaApi() {
        override suspend fun verifyStaff(tenantId: String, credentials: MobileLoginRequest): Response<StaffVerification> {
            assertEquals(shop.id, tenantId)
            assertEquals(login, credentials)
            return Response.success(staff)
        }

        override suspend fun mobileLogin(body: MobileLoginRequest): Response<MobileLoginResponse> {
            assertEquals(login, body)
            calls += "login"
            return Response.success(MobileLoginResponse("temporary", "2099-01-01T00:00:00Z"))
        }

        override suspend fun getMobileContext(authHeader: String?): Response<MobileContextResponse> {
            assertEquals("Bearer temporary", authHeader)
            return Response.success(context())
        }

        override suspend fun mobileRevokeSession(authHeader: String?): Response<Unit> {
            calls += "revoke:$authHeader"
            return Response.success(Unit)
        }
    }

    private suspend fun open(role: String) = BackofficeAccess.open(shop.id, role, terminal, login, { token ->
        assertEquals("temporary", token)
        calls += "client"
        object : KomandaApi by FakeKomandaApi() {
            override suspend fun listItems(tenantId: String, include: String?): Response<CatalogResponse<CatalogItemDto>> {
                calls += "catalog:$tenantId"
                return Response.success(CatalogResponse(emptyList()))
            }
        }
    }, onSaved = {})

    @Test fun ownerTerminalDoesNotGrantItsRoleToOtherStaffOrRevokeTheSalesSession() = runTest {
        staff = StaffVerification(false, "owner")
        assertNull(open("owner"))
        for (role in listOf("employee", "admin", null, "owner")) {
            staff = StaffVerification(true, role)
            val access = checkNotNull(open("owner"))
            assertEquals(role == "owner", access.products != null)
            access.close()
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun ownerOnEmployeeTerminalUsesSeparateCatalogClientUntilExit() = runTest {
        val access = checkNotNull(open("employee"))
        checkNotNull(access.products).load()
        assertEquals(listOf("login", "client", "catalog:shop"), calls)
        access.close()
        assertEquals(listOf("login", "client", "catalog:shop", "revoke:Bearer temporary"), calls)
    }

    @Test fun wrongShopInsufficientRoleOrSuspensionRevokesOnlyTheTemporarySession() = runTest {
        for (membership in listOf(shop.copy(id = "other"), shop.copy(role = "admin"), shop.copy(status = "suspended"), shop.copy(status = "onboarding"))) {
            calls.clear()
            context = { MobileContextResponse(listOf(membership)) }
            assertNull(open("employee"))
            assertEquals(listOf("login", "revoke:Bearer temporary"), calls)
        }
    }

    @Test fun cancellingDuringMembershipCheckRevokesTheTemporarySession() = runTest {
        context = { awaitCancellation() }
        val request = launch(start = CoroutineStart.UNDISPATCHED) { open("employee") }
        request.cancelAndJoin()
        assertEquals(listOf("login", "revoke:Bearer temporary"), calls)
    }
}
