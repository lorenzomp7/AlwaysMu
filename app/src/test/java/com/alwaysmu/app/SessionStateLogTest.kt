package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Riga SES del registro (Piano N° 7): quando un cambio di stato della sessione si scrive. */
class SessionStateLogTest {

    private val a = "com.spotify.music"
    private val b = "com.google.android.apps.youtube.music"

    @Test
    fun `prima osservazione registrata`() {
        assertEquals(2L, SessionStateLog().change(a, PlaybackPhases.STATE_PAUSED))
    }

    @Test
    fun `stato NONE registrato alla prima osservazione`() {
        val l = SessionStateLog()
        assertEquals(0L, l.change(a, PlaybackPhases.STATE_NONE))
        assertNull(l.change(a, PlaybackPhases.STATE_NONE))
    }

    @Test
    fun `stesso stato ripetuto non scrive`() {
        val l = SessionStateLog()
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertNull(l.change(a, PlaybackPhases.STATE_PLAYING))
    }

    @Test
    fun `ogni cambio scrive`() {
        val l = SessionStateLog()
        assertEquals(2L, l.change(a, PlaybackPhases.STATE_PAUSED))
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertEquals(2L, l.change(a, PlaybackPhases.STATE_PAUSED))
    }

    @Test
    fun `ERROR non scrive ma diventa l'ultimo stato visto`() {
        val l = SessionStateLog()
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertNull(l.change(a, PlaybackPhases.STATE_ERROR))
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertNull(l.change(a, PlaybackPhases.STATE_ERROR))
        assertNull(l.change(a, PlaybackPhases.STATE_ERROR))
    }

    @Test
    fun `altro pacchetto riparte da capo`() {
        val l = SessionStateLog()
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertEquals(3L, l.change(b, PlaybackPhases.STATE_PLAYING))
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
    }

    @Test
    fun `pacchetto vuoto o stato negativo ignorati senza toccare la memoria`() {
        val l = SessionStateLog()
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
        assertNull(l.change(null, PlaybackPhases.STATE_PAUSED))
        assertNull(l.change("", PlaybackPhases.STATE_PAUSED))
        assertNull(l.change("  ", PlaybackPhases.STATE_PAUSED))
        assertNull(l.change(a, -1))
        assertNull(l.change(a, PlaybackPhases.STATE_PLAYING))
    }

    @Test
    fun `stati transitori registrati`() {
        val l = SessionStateLog()
        assertEquals(6L, l.change(a, PlaybackPhases.STATE_BUFFERING))
        assertEquals(10L, l.change(a, PlaybackPhases.STATE_SKIPPING_TO_NEXT))
        assertEquals(3L, l.change(a, PlaybackPhases.STATE_PLAYING))
    }
}
