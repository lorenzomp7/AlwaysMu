package com.alwaysmu.app

/** Segnale di riproduzione opzionale pubblicato dall'app Spotify (serve "Device Broadcast Status"). */
object SpotifyBroadcastPolicy {
    const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val ACTION_PLAYBACK_STATE_CHANGED = "$SPOTIFY_PACKAGE.playbackstatechanged"
    const val EXTRA_PLAYING = "playing"

    fun playingState(action: String?, hasPlayingExtra: Boolean, playing: Boolean): Boolean? =
        if (action == ACTION_PLAYBACK_STATE_CHANGED && hasPlayingExtra) playing else null

    fun countsAsPlaying(audioActive: Boolean, broadcastPlaying: Boolean?): Boolean =
        audioActive || broadcastPlaying == true
}
