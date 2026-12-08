package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Casi limite dei file puri del gruppo A (Piano N° 5, 6, 35, 36) non coperti dagli altri test:
 * aggiunti dal QA dopo il mutation testing (ogni test uccide un mutante sopravvissuto).
 */
class AvvioCasiLimiteTest {

    @Test
    fun `subito dopo il boot una sessione in caricamento senza ora di aggiornamento resta ferma`() {
        // elapsedRealtime < 30 s: senza il controllo updatedAt > 0 risulterebbe «sta partendo».
        val s = SessionSnapshot("com.spotify.music", PlaybackPhases.STATE_BUFFERING, 0L)
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, listOf(s), 10_000L))
    }

    @Test
    fun `base piu lunga del massimo il caricamento dura fino alla base`() {
        assertEquals(500L, StartupVerify.next(PlaybackPhase.STARTING, 9_000L, 10_000L).waitMs)
        assertEquals(null, StartupVerify.next(PlaybackPhase.STARTING, 9_000L, 10_000L).result)
        assertEquals(
            VerifyResult.STILL_STARTING, StartupVerify.next(PlaybackPhase.STARTING, 10_000L, 10_000L).result
        )
    }

    @Test
    fun `mai aperta si puo aprire subito anche dopo il boot`() {
        // BootReceiver avvia il servizio quando elapsedRealtime è ancora sotto i 5 minuti.
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(), 60_000L))
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(), 0L))
    }

    @Test
    fun `con due ricevitori esportati si sceglie il primo`() {
        val a = ReceiverCandidate("com.amazon.mp3", "A", exported = true, permission = null)
        val b = ReceiverCandidate("com.amazon.mp3", "B", exported = true, permission = "")
        assertEquals(a, ReceiverPicker.pick(listOf(a, b), "com.amazon.mp3"))
        assertEquals(b, ReceiverPicker.pick(listOf(b), "com.amazon.mp3"))
    }

    @Test
    fun `attesa dopo la chiamata mai negativa e nulla senza chiamata anche subito dopo il boot`() {
        assertEquals(0L, AfterCall.settleRemainingMs(0L, 1_000L))
        assertEquals(0L, AfterCall.settleRemainingMs(1_000L, 60_000L))
    }

    @Test
    fun `riserva PLAY_PAUSE mai permessa con l'opzione spenta anche senza blocco`() {
        // L'opzione è spenta di default: senza questo controllo la riserva partirebbe per tutte le app.
        val lock = PlayPauseLock()
        assertEquals(false, lock.locked)
        assertEquals(false, lock.allows(false))
        assertEquals(true, lock.allows(true))
    }

    @Test
    fun `app scelta che carica riconosciuta anche con altre sessioni attive`() {
        val now = 100_000L
        val sessions = listOf(
            SessionSnapshot("org.altro", PlaybackPhases.STATE_PAUSED, now - 1_000L),
            SessionSnapshot("com.spotify.music", PlaybackPhases.STATE_BUFFERING, now - 1_000L),
        )
        assertEquals(true, PlaybackPhases.isStartingFor("com.spotify.music", sessions, now))
    }
}
