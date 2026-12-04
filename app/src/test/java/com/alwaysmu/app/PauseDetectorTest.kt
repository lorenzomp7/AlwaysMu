package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Riconoscere la pausa dell'utente: da «suona» a «ferma» dopo almeno
 * [PauseDetector.MIN_PLAY_MS] di riproduzione continua.
 */
class PauseDetectorTest {

    private val step = 10_000L

    // ---------- sequenze di onPoll ----------

    @Test
    fun `musica ferma che non ha mai suonato non e una pausa`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(isPlaying = false, outputConnected = true, inCall = false, nowMs = 1_000L))
    }

    @Test
    fun `suona poi si ferma e una pausa`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertTrue(d.onPoll(false, true, false, 1_000L + step))
    }

    @Test
    fun `la pausa si segnala una sola volta`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(true, true, false, 1_000L + step))
        assertTrue(d.onPoll(false, true, false, 1_000L + 2 * step))
        assertFalse(d.onPoll(false, true, false, 1_000L + 3 * step))
    }

    @Test
    fun `ogni nuova pausa dopo una ripresa si segnala`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertTrue(d.onPoll(false, true, false, 1_000L + step))
        assertFalse(d.onPoll(true, true, false, 1_000L + 2 * step))
        assertTrue(d.onPoll(false, true, false, 1_000L + 3 * step))
    }

    @Test
    fun `fermata con uscita scollegata non e una pausa e azzera la memoria`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(false, false, false, 1_000L + step))
        assertFalse(d.hasPlayed)
        assertFalse(d.onPoll(false, true, false, 1_000L + 2 * step))
    }

    @Test
    fun `fermata durante una chiamata non e una pausa`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(false, true, true, 1_000L + step))
        assertFalse(d.onPoll(false, true, false, 1_000L + 2 * step))
    }

    @Test
    fun `dopo reset serve che la musica suoni di nuovo`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        d.reset()
        assertFalse(d.hasPlayed)
        assertFalse(d.wasPlaying)
        assertEquals(0L, d.playingSinceMs)
        assertFalse(d.onPoll(false, true, false, 1_000L + step))
    }

    // ---------- durata minima della riproduzione ----------

    @Test
    fun `fermata dopo meno di 5 s di musica non e una pausa`() {
        // Es. fine di un vocale o di un breve video.
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(false, true, false, 1_000L + PauseDetector.MIN_PLAY_MS - 1))
    }

    @Test
    fun `fermata dopo esattamente 5 s di musica e una pausa`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertTrue(d.onPoll(false, true, false, 1_000L + PauseDetector.MIN_PLAY_MS))
    }

    @Test
    fun `la durata si conta dall'inizio della riproduzione continua`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(true, true, false, 4_000L))
        assertEquals(1_000L, d.playingSinceMs)
        assertTrue(d.onPoll(false, true, false, 6_000L))
    }

    @Test
    fun `dopo una fermata breve la durata riparte da zero`() {
        val d = PauseDetector()
        assertFalse(d.onPoll(true, true, false, 1_000L))
        assertFalse(d.onPoll(false, true, false, 3_000L))
        assertFalse(d.onPoll(true, true, false, 4_000L))
        assertFalse(d.onPoll(false, true, false, 8_999L))
        assertFalse(d.onPoll(true, true, false, 9_000L))
        assertTrue(d.onPoll(false, true, false, 14_000L))
    }

    @Test
    fun `durata minima coerente con il piano`() {
        assertEquals(5_000L, PauseDetector.MIN_PLAY_MS)
    }

    // ---------- isUserPause ----------

    @Test
    fun `pausa dell'utente con tutte le condizioni`() {
        assertTrue(
            PauseDetector.isUserPause(
                wasPlaying = true, isPlaying = false, hasPlayed = true, playedMs = 5_000L,
                outputConnected = true, inCall = false,
            )
        )
    }

    @Test
    fun `una condizione sbagliata alla volta non e pausa dell'utente`() {
        assertFalse(PauseDetector.isUserPause(false, false, true, 5_000L, true, false))
        assertFalse(PauseDetector.isUserPause(true, true, true, 5_000L, true, false))
        assertFalse(PauseDetector.isUserPause(true, false, false, 5_000L, true, false))
        assertFalse(PauseDetector.isUserPause(true, false, true, 4_999L, true, false))
        assertFalse(PauseDetector.isUserPause(true, false, true, 5_000L, false, false))
        assertFalse(PauseDetector.isUserPause(true, false, true, 5_000L, true, true))
    }

    // ---------- pausa rapida dopo un avvio di AlwaysMu (decisione B) ----------

    @Test
    fun `fermata dopo 3 s con la regola rapida e una pausa`() {
        assertTrue(PauseDetector.isUserPause(true, false, true, 3_000L, true, false, quick = true))
        val d = PauseDetector()
        d.onPoll(true, true, false, 1_000L)
        assertTrue(d.onPoll(false, true, false, 4_000L, quick = true))
    }

    @Test
    fun `fermata dopo 3 s senza la regola rapida non e una pausa`() {
        assertFalse(PauseDetector.isUserPause(true, false, true, 3_000L, true, false))
        val d = PauseDetector()
        d.onPoll(true, true, false, 1_000L)
        assertFalse(d.onPoll(false, true, false, 4_000L))
    }

    @Test
    fun `regola rapida senza musica vista suonare non e una pausa`() {
        assertFalse(PauseDetector.isUserPause(true, false, false, 3_000L, true, false, quick = true))
        assertFalse(PauseDetector.isUserPause(false, false, true, 3_000L, true, false, quick = true))
    }

    @Test
    fun `regola rapida in chiamata non e una pausa`() {
        assertFalse(PauseDetector.isUserPause(true, false, true, 3_000L, true, true, quick = true))
    }

    // ---------- sessionEvent ----------

    @Test
    fun `stato della sessione tradotto in evento`() {
        assertEquals(SessionPauseEvent.PLAYING, PauseDetector.sessionEvent(3))
        assertEquals(SessionPauseEvent.PAUSED, PauseDetector.sessionEvent(2))
    }

    @Test
    fun `stopped, none ed errore azzerano e non sono mai una pausa`() {
        for (state in listOf(0, 1, 7)) assertEquals("stato $state", SessionPauseEvent.RESET, PauseDetector.sessionEvent(state))
        assertEquals(0, PauseDetector.STATE_NONE)
        assertEquals(1, PauseDetector.STATE_STOPPED)
        assertEquals(7, PauseDetector.STATE_ERROR)
    }

    @Test
    fun `stati intermedi della sessione ignorati`() {
        // 6 buffering, 8 connecting, 9-11 skip, 4-5 avanti e indietro veloci.
        for (state in listOf(6, 8, 9, 10, 11, 4, 5)) {
            assertEquals("stato $state", SessionPauseEvent.IGNORE, PauseDetector.sessionEvent(state))
        }
    }

    @Test
    fun `costanti uguali a PlaybackState`() {
        assertEquals(2, PauseDetector.STATE_PAUSED)
        assertEquals(3, PauseDetector.STATE_PLAYING)
    }

    // ---------- fase della riproduzione (flusso audio e sessioni, Piano N° 5) ----------

    private fun pollPhase(d: PauseDetector, phase: PlaybackPhase, now: Long): Boolean {
        val signal = PauseDetector.phaseSignal(phase) ?: return false
        return d.onPoll(signal, true, false, now)
    }

    @Test
    fun `fase in segnale caricamento neutro`() {
        assertEquals(true, PauseDetector.phaseSignal(PlaybackPhase.PLAYING))
        assertEquals(false, PauseDetector.phaseSignal(PlaybackPhase.STOPPED))
        assertNull(PauseDetector.phaseSignal(PlaybackPhase.STARTING))
    }

    @Test
    fun `caricamento mai partito poi fermo non e una pausa dell'utente`() {
        val d = PauseDetector()
        var t = 1_000L
        repeat(5) {
            assertFalse(pollPhase(d, PlaybackPhase.STARTING, t))
            t += step
        }
        assertFalse(pollPhase(d, PlaybackPhase.STOPPED, t))
    }

    @Test
    fun `suona poi ricarica poi suona non e una pausa`() {
        val d = PauseDetector()
        assertFalse(pollPhase(d, PlaybackPhase.PLAYING, 1_000L))
        assertFalse(pollPhase(d, PlaybackPhase.PLAYING, 1_000L + step))
        assertFalse(pollPhase(d, PlaybackPhase.STARTING, 1_000L + 2 * step))
        assertFalse(pollPhase(d, PlaybackPhase.PLAYING, 1_000L + 3 * step))
    }

    @Test
    fun `suona almeno 5 s poi ferma e una pausa`() {
        val d = PauseDetector()
        assertFalse(pollPhase(d, PlaybackPhase.PLAYING, 1_000L))
        assertTrue(pollPhase(d, PlaybackPhase.STOPPED, 1_000L + PauseDetector.MIN_PLAY_MS))
    }
}
