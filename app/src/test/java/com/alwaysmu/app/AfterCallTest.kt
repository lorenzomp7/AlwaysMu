package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dopo una chiamata: breve attesa e controllo subito (Piano N° 36). */
class AfterCallTest {

    private val hour = 3_600_000L

    @Test
    fun `modalita normale e valori non validi non sono chiamata`() {
        for (mode in listOf(0, -1, -2, 7)) assertFalse("modo $mode", AfterCall.isCallMode(mode))
    }

    @Test
    fun `suoneria chiamata comunicazione screening e redirect sono chiamata`() {
        for (mode in 1..6) assertTrue("modo $mode", AfterCall.isCallMode(mode))
    }

    @Test
    fun `fine della chiamata solo nel passaggio da chiamata a nessuna chiamata`() {
        assertTrue(AfterCall.isCallEnd(wasInCall = true, inCall = false))
        assertFalse(AfterCall.isCallEnd(wasInCall = false, inCall = false))
        assertFalse(AfterCall.isCallEnd(wasInCall = true, inCall = true))
        assertFalse(AfterCall.isCallEnd(wasInCall = false, inCall = true))
    }

    @Test
    fun `attesa residua dopo la fine della chiamata`() {
        assertEquals(0L, AfterCall.settleRemainingMs(0L, 5_000L))
        assertEquals(4_000L, AfterCall.settleRemainingMs(1_000L, 1_000L))
        assertEquals(1L, AfterCall.settleRemainingMs(1_000L, 4_999L))
        assertEquals(0L, AfterCall.settleRemainingMs(1_000L, 5_000L))
        assertEquals(0L, AfterCall.settleRemainingMs(10_000L, 5_000L))
    }

    @Test
    fun `in chiamata senza listener controllo ogni 5 s`() {
        assertEquals(5_000L, AfterCall.nextCheckDelayMs(true, true, hour, hasModeListener = false))
        assertEquals(5_000L, AfterCall.nextCheckDelayMs(true, false, 10_000L, hasModeListener = false))
        assertEquals(5_000L, AfterCall.nextCheckDelayMs(true, false, 30_000L, hasModeListener = false))
    }

    @Test
    fun `in chiamata con listener intervallo normale`() {
        assertEquals(hour, AfterCall.nextCheckDelayMs(true, true, hour, hasModeListener = true))
    }

    @Test
    fun `chiamata appena finita controllo dopo 4 s`() {
        assertEquals(4_000L, AfterCall.nextCheckDelayMs(false, true, hour, hasModeListener = false))
        assertEquals(4_000L, AfterCall.nextCheckDelayMs(false, true, 10_000L, hasModeListener = true))
    }

    @Test
    fun `senza chiamata intervallo normale`() {
        assertEquals(30_000L, AfterCall.nextCheckDelayMs(false, false, 30_000L, hasModeListener = false))
    }

    @Test
    fun `controllo in chiamata ogni 5 s come da specifica N° 36`() {
        assertEquals(5_000L, AfterCall.IN_CALL_POLL_MS)
        assertEquals(4_000L, AfterCall.SETTLE_MS)
    }

    @Test
    fun `proprieta in chiamata senza listener 5 s, con listener l'intervallo`() {
        var interval = 10_000L
        while (interval <= hour) {
            assertEquals("$interval senza listener", 5_000L, AfterCall.nextCheckDelayMs(true, true, interval, false))
            val d = AfterCall.nextCheckDelayMs(true, true, interval, true)
            assertEquals("$interval con listener", interval, d)
            assertTrue("$interval con listener: $d", d >= 10_000L)
            interval += 1_000L
        }
    }

    @Test
    fun `controllo durante la chiamata senza listener al massimo 5 s`() {
        assertEquals(5_000L, AfterCall.pollDuringCallMs(hour))
        assertEquals(5_000L, AfterCall.pollDuringCallMs(30_000L))
        // La fine della pausa temporanea più vicina resta.
        assertEquals(4_000L, AfterCall.pollDuringCallMs(4_000L))
    }
}
