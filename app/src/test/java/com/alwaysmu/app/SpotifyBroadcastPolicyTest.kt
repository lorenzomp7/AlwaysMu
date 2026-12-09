package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyBroadcastPolicyTest {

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
    fun `solo lo stato Spotify attivo aggiunge un segnale di riproduzione`() {
        assertEquals(true, SpotifyBroadcastPolicy.countsAsPlaying(audioActive = false, broadcastPlaying = true))
        assertEquals(false, SpotifyBroadcastPolicy.countsAsPlaying(audioActive = false, broadcastPlaying = false))
        assertEquals(false, SpotifyBroadcastPolicy.countsAsPlaying(audioActive = false, broadcastPlaying = null))
        assertEquals(true, SpotifyBroadcastPolicy.countsAsPlaying(audioActive = true, broadcastPlaying = false))
    }
}
