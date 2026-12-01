package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Scelta del metodo di play da una lista ordinata (Piano N° 6, aggancio per N° 9). */
class PlayMethodsTest {

    private val S = PlayMethod.SESSION
    private val B = PlayMethod.APP_BUTTON
    private val K = PlayMethod.SYSTEM_KEY

    @Test
    fun `tutti disponibili prima la sessione`() {
        assertEquals(S, PlayMethods.pick(setOf(S, B, K)))
    }

    @Test
    fun `senza sessione il tasto all'app`() {
        assertEquals(B, PlayMethods.pick(setOf(B, K)))
    }

    @Test
    fun `solo il tasto di sistema`() {
        assertEquals(K, PlayMethods.pick(setOf(K)))
    }

    @Test
    fun `tasto all'app gia provato si passa al tasto di sistema`() {
        assertEquals(K, PlayMethods.pick(setOf(B, K), avoid = setOf(B)))
    }

    @Test
    fun `tasto di sistema anche se da evitare quando non c'e altro`() {
        assertEquals(K, PlayMethods.pick(setOf(K), avoid = setOf(K)))
    }

    @Test
    fun `nessun metodo disponibile tasto di sistema`() {
        assertEquals(K, PlayMethods.pick(emptySet()))
    }

    @Test
    fun `ordine diverso rispettato`() {
        assertEquals(K, PlayMethods.pick(setOf(S, B, K), order = listOf(K, S)))
    }

    @Test
    fun `ordine predefinito`() {
        assertEquals(listOf(S, B, K), PlayMethods.DEFAULT_ORDER)
    }
}
