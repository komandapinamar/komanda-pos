package com.komanda.business.features.pos

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CheckoutAttemptStoreTest {

    @Test
    fun attemptStatus_usesMoshiEnumRulesInRelease() {
        // Las reglas de Moshi preservan los nombres de los enums anotados al ejecutar R8.
        val annotation = AttemptStatus::class.java.getAnnotation(JsonClass::class.java)
        assertEquals(false, annotation?.generateAdapter)
    }

    @Test
    fun checkoutAttempt_preservesStoredStatusesAndIdempotencyKey() {
        val adapter = Moshi.Builder().build().adapter(CheckoutAttempt::class.java)
        for (name in listOf("PENDING", "UNKNOWN", "CONFIRMED")) {
            val saved = """{"idempotencyKey":"order-1","cartHash":"abc","status":"$name","createdAt":123}"""
            val restored = requireNotNull(adapter.fromJson(saved))
            assertEquals(CheckoutAttempt("order-1", "abc", AttemptStatus.valueOf(name), createdAt = 123L), restored)
            val encoded = adapter.toJsonValue(restored) as Map<*, *>
            assertEquals(name, encoded["status"])
            assertEquals(restored, adapter.fromJson(adapter.toJson(restored)))
        }
    }

    @Test
    fun computeCartHash_isDeterministic() {
        val items1 = listOf("item-1" to 2, "item-2" to 1)
        val hash1 = CheckoutAttemptStore.computeCartHash(items1, "Juan Perez", "Sin cebolla")

        val items2 = listOf("item-2" to 1, "item-1" to 2) // different input order
        val hash2 = CheckoutAttemptStore.computeCartHash(items2, "Juan Perez", "Sin cebolla")

        assertEquals(hash1, hash2)
    }

    @Test
    fun computeCartHash_differsOnDifferentData() {
        val items1 = listOf("item-1" to 2)
        val hash1 = CheckoutAttemptStore.computeCartHash(items1, "Juan Perez", null)

        val items2 = listOf("item-1" to 3)
        val hash2 = CheckoutAttemptStore.computeCartHash(items2, "Juan Perez", null)

        assertNotEquals(hash1, hash2)
    }
}
