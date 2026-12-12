package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyBroadcastPolicyTest {

    private val t0 = 1_000_000L

    @Test
    fun `estrae entrambi gli stati solo dal broadcast di riproduzione Spotify`() {
        assertEquals(
            true,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = true,
                playing = true,
            ),
        )
        assertEquals(
            false,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = true,
                playing = false,
            ),
        )
    }

    @Test
    fun `ignora azioni diverse o broadcast senza stato`() {
        assertEquals(
            null,
            SpotifyBroadcastPolicy.playingState(
                action = "com.spotify.music.metadatachanged",
                hasPlayingExtra = true,
                playing = true,
            ),
        )
        assertEquals(
            null,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = false,
                playing = true,
            ),
        )
    }

    @Test
    fun `suona solo entro 60 s dall'ultimo playing true e con audio locale`() {
        val last = SpotifyBroadcast(playing = true, atMs = t0)
        assertTrue(SpotifyBroadcastPolicy.isPlaying(last, t0, audioActive = true, spotifyInstalled = true))
        assertTrue(SpotifyBroadcastPolicy.isPlaying(last, t0 + SpotifyBroadcastPolicy.MAX_AGE_MS, true, true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + SpotifyBroadcastPolicy.MAX_AGE_MS + 1, true, true))
        // Senza audio locale (Spotify chiuso senza playing=false, broadcast finto, Connect) non suona.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + 1_000L, audioActive = false, spotifyInstalled = true))
        // Spotify non installato: un broadcast di un'altra app non conta.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + 1_000L, audioActive = true, spotifyInstalled = false))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(SpotifyBroadcast(false, t0), t0, true, true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(null, t0, true, true))
        // Orologio indietro: il broadcast «dal futuro» non vale.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 - 1, true, true))
    }

    @Test
    fun `lo stato scade senza audio locale o dopo 60 s`() {
        val last = SpotifyBroadcast(playing = true, atMs = t0)
        assertEquals(last, SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = true, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = false, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 61_000L, audioActive = true, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = true, spotifyInstalled = false))
    }

    @Test
    fun `titolo solo da metadatachanged sanificato e troncato`() {
        val meta = SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED
        assertEquals("Brano bello", SpotifyBroadcastPolicy.trackTitle(meta, true, " Brano\nbello "))
        assertNull(SpotifyBroadcastPolicy.trackTitle(meta, true, "  "))
        assertNull(SpotifyBroadcastPolicy.trackTitle(meta, false, "Brano"))
        assertNull(SpotifyBroadcastPolicy.trackTitle(
            SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED, true, "Brano",
        ))
        assertNull(SpotifyBroadcastPolicy.trackTitle(null, true, "Brano"))
        val long = SpotifyBroadcastPolicy.trackTitle(meta, true, "z".repeat(300))!!
        assertEquals(FreeTextPolicy.MAX_TRACK_TITLE_CHARS, long.codePointCount(0, long.length))
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun `titolo nello stato solo finche spotify suona davvero`() {
        val playing = SpotifyBroadcast(playing = true, atMs = t0)
        assertEquals("Brano", SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0 + 1_000L, true, true))
        // Pausa, scaduto, senza audio locale, Spotify assente, titolo assente: niente titolo.
        assertNull(SpotifyBroadcastPolicy.statusTitle(SpotifyBroadcast(false, t0), "Brano", t0, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0 + 61_000L, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0, audioActive = false, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0, true, spotifyInstalled = false))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, null, t0, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(null, "Brano", t0, true, true))
    }

    @Test
    fun `registro codice chiuso ai cambi e al massimo una riga ogni 30 s`() {
        assertEquals("PLAY", SpotifyBroadcastPolicy.logDetail(true))
        assertEquals("PAUSE", SpotifyBroadcastPolicy.logDetail(false))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, null, null, "PLAY", t0))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PLAY", t0 + 60_000L))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PAUSE", t0 + 1_000L))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(
            true, "PLAY", t0, "PAUSE", t0 + SpotifyBroadcastPolicy.MIN_LOG_INTERVAL_MS,
        ))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PAUSE", t0 - 1))
        // A controllo fermo nessuna riga, neanche al primo broadcast o a un cambio.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(false, null, null, "PLAY", t0))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(
            false, "PLAY", t0, "PAUSE", t0 + SpotifyBroadcastPolicy.MIN_LOG_INTERVAL_MS,
        ))
        // Dedup seminato dallo sticky (dettaglio senza istante): stesso stato niente
        // riga, primo cambio vero registra subito.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", null, "PLAY", t0))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", null, "PAUSE", t0))
        // La riga SPOT si salva e si rilegge senza titolo; testo formattato col solo stato.
        val event = LogEvent(1_700_000_000_000L, LogType.SPOTIFY, "com.spotify.music", "PLAY")
        assertEquals(listOf(event), EventLog.parse(EventLog.write(listOf(event))))
        assertEquals("Spotify (broadcast): in riproduzione", EventLogFormat.text(event))
        assertEquals("Spotify (broadcast): in pausa", EventLogFormat.text(event.copy(detail = "PAUSE")))
    }
}
