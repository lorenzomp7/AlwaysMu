package com.alwaysmu.app

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

/** Strada dell'invio (Piano N° 23): PendingIntent da Android 14, riserva startActivity. */
class LaunchDispatchPolicyTest {

    private val calls = mutableListOf<String>()

    private fun run(
        sdk: Int,
        pi: () -> Unit = {},
        direct: () -> Unit = {},
    ): LaunchDispatch = LaunchDispatchPolicy.dispatch(
        sdkInt = sdk,
        sendPendingIntent = {
            calls += "PI"
            pi()
        },
        startDirect = {
            calls += "DIRECT"
            direct()
        },
    )

    @Test
    fun `api 34 con PendingIntent accettato non ripete in diretto`() {
        assertEquals(LaunchDispatch.PI, run(34))
        assertEquals(listOf("PI"), calls)
    }

    @Test
    fun `api 35 con PendingIntent accettato non ripete in diretto`() {
        assertEquals(LaunchDispatch.PI, run(35))
        assertEquals(listOf("PI"), calls)
    }

    @Test
    fun `api 34 PendingIntent con IllegalArgumentException usa la riserva`() {
        assertEquals(LaunchDispatch.DIRECT, run(34, pi = { throw IllegalArgumentException("x") }))
        assertEquals(listOf("PI", "DIRECT"), calls)
    }

    @Test
    fun `api 34 PendingIntent con SecurityException usa la riserva`() {
        assertEquals(LaunchDispatch.DIRECT, run(34, pi = { throw SecurityException("x") }))
        assertEquals(listOf("PI", "DIRECT"), calls)
    }

    @Test
    fun `api 34 PendingIntent con eccezione controllata usa la riserva`() {
        assertEquals(LaunchDispatch.DIRECT, run(34, pi = { throw IOException("x") }))
        assertEquals(listOf("PI", "DIRECT"), calls)
    }

    @Test
    fun `api 34 falliscono entrambe le strade`() {
        val result = run(
            34,
            pi = { throw IllegalStateException("pi") },
            direct = { throw SecurityException("direct") },
        )
        assertEquals(LaunchDispatch.FAILED, result)
        assertEquals(listOf("PI", "DIRECT"), calls)
    }

    @Test
    fun `api 33 solo startActivity diretto`() {
        assertEquals(LaunchDispatch.DIRECT, run(33))
        assertEquals(listOf("DIRECT"), calls)
    }

    @Test
    fun `api 33 con startActivity rifiutato e FAILED senza PendingIntent`() {
        assertEquals(LaunchDispatch.FAILED, run(33, direct = { throw SecurityException("x") }))
        assertEquals(listOf("DIRECT"), calls)
    }

    @Test
    fun `api 26 solo startActivity diretto`() {
        assertEquals(LaunchDispatch.DIRECT, run(26))
        assertEquals(listOf("DIRECT"), calls)
    }

    @Test
    fun `api 34 PendingIntent accettato resta PI anche se il diretto lancerebbe`() {
        assertEquals(LaunchDispatch.PI, run(34, direct = { throw SecurityException("x") }))
        assertEquals(listOf("PI"), calls)
    }

    @Test
    fun `soglia del PendingIntent e Android 14`() {
        assertEquals(34, LaunchDispatchPolicy.PENDING_INTENT_MIN_SDK)
    }
}
