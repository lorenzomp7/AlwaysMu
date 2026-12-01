package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Fase della riproduzione: suona, sta partendo (caricamento, connessione) o è ferma (Piano N° 5). */
class PlaybackPhaseTest {

    private val now = 100_000L

    private fun s(state: Int, updatedAt: Long, pkg: String = "com.spotify.music") = SessionSnapshot(pkg, state, updatedAt)

    // ---------- fromState ----------

    @Test
    fun `PLAYING suona`() {
        assertEquals(PlaybackPhase.PLAYING, PlaybackPhases.fromState(3))
    }

    @Test
    fun `caricamento connessione salti e avanti veloce stanno partendo`() {
        for (state in listOf(6, 8, 9, 10, 11, 4, 5)) {
            assertEquals("stato $state", PlaybackPhase.STARTING, PlaybackPhases.fromState(state))
        }
    }

    @Test
    fun `nessuno fermo pausa errore e sconosciuto sono fermi`() {
        for (state in listOf(0, 1, 2, 7, 99)) {
            assertEquals("stato $state", PlaybackPhase.STOPPED, PlaybackPhases.fromState(state))
        }
    }

    // ---------- of ----------

    @Test
    fun `flusso audio attivo senza sessioni suona`() {
        assertEquals(PlaybackPhase.PLAYING, PlaybackPhases.of(true, emptyList(), now))
    }

    @Test
    fun `niente flusso e niente sessioni fermo`() {
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, emptyList(), now))
    }

    @Test
    fun `Spotify in PLAYING suona anche se remota senza flusso locale`() {
        assertEquals(PlaybackPhase.PLAYING, PlaybackPhases.of(false, listOf(s(3, now - 60_000L)), now))
        assertEquals(PlaybackPhase.PLAYING, PlaybackPhases.of(false, listOf(s(3, 0L)), now))
    }

    @Test
    fun `BUFFERING aggiornata un secondo fa sta partendo`() {
        assertEquals(PlaybackPhase.STARTING, PlaybackPhases.of(false, listOf(s(6, now - 1_000L)), now))
    }

    @Test
    fun `BUFFERING aggiornata esattamente 30 s fa sta ancora partendo`() {
        assertEquals(PlaybackPhase.STARTING, PlaybackPhases.of(false, listOf(s(6, now - 30_000L)), now))
    }

    @Test
    fun `BUFFERING aggiornata 30001 ms fa e bloccata quindi ferma`() {
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, listOf(s(6, now - 30_001L)), now))
    }

    @Test
    fun `BUFFERING senza ora di aggiornamento ferma`() {
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, listOf(s(6, 0L)), now))
    }

    @Test
    fun `BUFFERING aggiornata nel futuro conta come recente`() {
        assertEquals(PlaybackPhase.STARTING, PlaybackPhases.of(false, listOf(s(6, now + 5_000L)), now))
    }

    @Test
    fun `una app in pausa e un'altra in connessione recente stanno partendo`() {
        val sessions = listOf(s(2, now - 1_000L, "a"), s(8, now - 2_000L, "b"))
        assertEquals(PlaybackPhase.STARTING, PlaybackPhases.of(false, sessions, now))
    }

    @Test
    fun `una app che suona prevale su una che carica`() {
        val sessions = listOf(s(3, now - 1_000L, "a"), s(6, now - 1_000L, "b"))
        assertEquals(PlaybackPhase.PLAYING, PlaybackPhases.of(false, sessions, now))
    }

    @Test
    fun `errore e fermo`() {
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, listOf(s(7, now - 1_000L)), now))
    }

    @Test
    fun `limite di 30 s`() {
        assertEquals(30_000L, PlaybackPhases.STARTING_FRESH_MS)
    }

    // ---------- Chi sta caricando (testi di stato) ----------

    @Test
    fun `caricamento dell'app scelta riconosciuto`() {
        val sessions = listOf(s(6, now - 1_000L, "com.spotify.music"))
        assertEquals(true, PlaybackPhases.isStartingFor("com.spotify.music", sessions, now))
    }

    @Test
    fun `caricamento di un'altra app non e dell'app scelta`() {
        val sessions = listOf(s(8, now - 1_000L, "org.altro"), s(2, now - 1_000L, "com.spotify.music"))
        assertEquals(false, PlaybackPhases.isStartingFor("com.spotify.music", sessions, now))
    }

    @Test
    fun `caricamento dell'app scelta vecchio o senza ora non conta`() {
        assertEquals(false, PlaybackPhases.isStartingFor("com.spotify.music", listOf(s(6, now - 30_001L)), now))
        assertEquals(false, PlaybackPhases.isStartingFor("com.spotify.music", listOf(s(6, 0L)), now))
        assertEquals(false, PlaybackPhases.isStartingFor("com.spotify.music", emptyList(), now))
    }
}
