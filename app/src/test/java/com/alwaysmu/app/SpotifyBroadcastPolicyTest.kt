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
}
