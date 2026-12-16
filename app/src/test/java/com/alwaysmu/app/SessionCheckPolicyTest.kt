package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCheckPolicyTest {

    private fun check(
        state: Int,
        sessionChanged: Boolean = false,
        enabled: Boolean = true,
        destroyed: Boolean = false,
        attempt: Boolean = false,
    ) = SessionCheckPolicy.shouldCheckImmediately(enabled, destroyed, attempt, state, sessionChanged)

    @Test
    fun `errore o cambio della sessione anticipano il controllo a servizio attivo e senza tentativo`() {
        assertTrue(check(PauseDetector.STATE_ERROR))
        assertTrue(check(PauseDetector.STATE_PAUSED, sessionChanged = true))
        assertFalse(check(PauseDetector.STATE_ERROR, enabled = false))
        assertFalse(check(PauseDetector.STATE_ERROR, destroyed = true))
        assertFalse(check(PauseDetector.STATE_ERROR, attempt = true))
        assertFalse(check(PauseDetector.STATE_PLAYING, sessionChanged = true, attempt = true))
    }

    @Test
    fun `stop nessuna sessione pausa e play seguono l'intervallo`() {
        // Un controllo immediato dopo STOPPED o NONE farebbe ripartire la musica all'istante.
        for (state in listOf(
            PauseDetector.STATE_STOPPED, PauseDetector.STATE_NONE,
            PauseDetector.STATE_PAUSED, PauseDetector.STATE_PLAYING,
        )) {
            assertFalse("$state", check(state))
        }
    }

    private fun stop(
        state: Int,
        enabled: Boolean = true,
        destroyed: Boolean = false,
        attempt: Boolean = false,
        snoozed: Boolean = false,
        userPause: Boolean = false,
        autoPause: Boolean = true,
        now: Long = 1_000L,
        nextAt: Long? = now + 600_000L,
    ) = SessionCheckPolicy.stopCheckDelayMs(
        enabled, destroyed, attempt, state, snoozed, userPause, autoPause, now, nextAt,
    )

    @Test
    fun `pausa stop o sessione sparita programmano un controllo a 5 secondi anche con intervallo di 10 minuti`() {
        for (state in listOf(PauseDetector.STATE_PAUSED, PauseDetector.STATE_STOPPED, PauseDetector.STATE_NONE)) {
            assertEquals("$state", 5_000L, stop(state))
            assertEquals("$state", 5_000L, stop(state, nextAt = null))
        }
    }

    @Test
    fun `playing buffering ed errore non programmano il controllo a 5 secondi`() {
        for (state in listOf(PauseDetector.STATE_PLAYING, 6, PauseDetector.STATE_ERROR)) {
            assertNull("$state", stop(state))
        }
    }

    @Test
    fun `nessun controllo a 5 secondi con servizio spento distrutto tentativo o pausa attiva`() {
        val paused = PauseDetector.STATE_PAUSED
        assertNull(stop(paused, enabled = false))
        assertNull(stop(paused, destroyed = true))
        assertNull(stop(paused, attempt = true))
        assertNull(stop(paused, snoozed = true))
    }

    @Test
    fun `pausa dell'utente senza pausa automatica salta il controllo a 5 secondi, con pausa automatica no`() {
        val paused = PauseDetector.STATE_PAUSED
        assertNull(stop(paused, userPause = true, autoPause = false))
        assertEquals(5_000L, stop(paused, userPause = true, autoPause = true))
        assertEquals(5_000L, stop(paused, userPause = false, autoPause = false))
    }

    @Test
    fun `se un controllo e gia previsto entro 5 secondi non se ne aggiunge un altro`() {
        val paused = PauseDetector.STATE_PAUSED
        assertNull(stop(paused, now = 1_000L, nextAt = 6_000L))
        assertNull(stop(paused, now = 1_000L, nextAt = 3_000L))
        assertEquals(5_000L, stop(paused, now = 1_000L, nextAt = 6_001L))
    }

    private fun recheck(
        state: Int,
        userPause: Boolean = false,
        autoPause: Boolean = true,
        interval: Long = 30_000L,
        now: Long = 1_000L,
        nextAt: Long? = null,
    ) = SessionCheckPolicy.recheckDelayMs(state, userPause, autoPause, interval, now, nextAt)

    @Test
    fun `dopo la pausa dell'utente con pausa automatica spenta il controllo lontano torna all'intervallo`() {
        // Controllo previsto a x4 (120 s): riparte al prossimo intervallo di 30 s, come prima del Piano N° 15.
        assertEquals(30_000L, recheck(PauseDetector.STATE_PAUSED, userPause = true, autoPause = false, nextAt = 121_000L))
        // Gia entro l'intervallo, o nessun controllo programmato, o pausa automatica accesa: nulla da cambiare.
        assertNull(recheck(PauseDetector.STATE_PAUSED, userPause = true, autoPause = false, nextAt = 31_000L))
        assertNull(recheck(PauseDetector.STATE_PAUSED, userPause = true, autoPause = false, nextAt = null))
        assertNull(recheck(PauseDetector.STATE_PAUSED, userPause = true, autoPause = true, nextAt = 121_000L))
        assertNull(recheck(PauseDetector.STATE_PAUSED, userPause = false, autoPause = false, nextAt = 121_000L))
    }

    @Test
    fun `se torna PLAYING con il controllo a 5 secondi in coda lo riprogramma a quattro intervalli`() {
        assertEquals(120_000L, recheck(PauseDetector.STATE_PLAYING, nextAt = 6_000L))
        assertEquals(120_000L, recheck(PauseDetector.STATE_PLAYING, nextAt = 2_000L))
        // Nessun controllo, controllo immediato (cambio di sessione) o lontano: non si tocca.
        assertNull(recheck(PauseDetector.STATE_PLAYING, nextAt = null))
        assertNull(recheck(PauseDetector.STATE_PLAYING, nextAt = 1_000L))
        assertNull(recheck(PauseDetector.STATE_PLAYING, nextAt = 6_001L))
        assertNull(recheck(PauseDetector.STATE_PAUSED, nextAt = 6_000L))
    }
}
