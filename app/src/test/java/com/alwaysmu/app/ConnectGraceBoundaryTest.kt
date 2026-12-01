package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Casi limite della finestra dopo la connessione (Piano N° 3 e 47), aggiunti dalla verifica QA:
 * conferma della pausa nella finestra con fermata vista prima, bordi esatti della finestra.
 */
class ConnectGraceBoundaryTest {

    @Test
    fun `fermata vista prima della connessione e confermata nella finestra non e dell'utente`() {
        // Fermata a 4 s, connessione a 5 s (finestra 10 s), conferma a 7 s.
        assertTrue(ConnectGrace.coversPause(5_000L, 10_000L, 4_000L, 7_000L))
    }

    @Test
    fun `fermata e conferma esattamente a fine finestra possono essere dell'utente`() {
        assertFalse(ConnectGrace.coversPause(1_000L, 10_000L, 11_000L, 11_000L))
    }

    @Test
    fun `fermata un millisecondo prima della fine e nella finestra`() {
        assertTrue(ConnectGrace.coversPause(1_000L, 10_000L, 10_999L, 14_000L))
    }

    @Test
    fun `un millisecondo prima della fine non si agisce ancora`() {
        assertEquals(1L, ConnectGrace.remainingMs(1_000L, 10_999L, 10_000L))
        assertFalse(ConnectGrace.shouldAct(1_000L, 10_999L, 10_000L, musicPlaying = false))
    }

    @Test
    fun `app che riprende da sola con attesa di 10 s o poco piu`() {
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(10, "com.spotify.music"))
        assertEquals(11_000L, ConnectGrace.effectiveGraceMs(11, "com.spotify.music"))
    }
}
