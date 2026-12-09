package com.alwaysmu.app

/** Ultimo broadcast di stato di Spotify e istante (elapsedRealtime) in cui è arrivato. */
data class SpotifyBroadcast(val playing: Boolean, val atMs: Long)

/**
 * Segnale di riproduzione opzionale pubblicato dall'app Spotify (serve "Device Broadcast Status").
 * Il ricevitore è esportato: un'app qualunque può mandare lo stesso broadcast, e Spotify chiuso
 * (scorri via, arresto forzato, crash) non manda più playing=false. Per questo il segnale serve solo
 * ad attribuire a Spotify l'audio che suona davvero: vale entro [MAX_AGE_MS] dall'ultimo
 * playing=true, solo col flusso musica attivo e solo se Spotify è installato. Non blocca mai un avvio.
 */
object SpotifyBroadcastPolicy {
    const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val ACTION_PLAYBACK_STATE_CHANGED = "$SPOTIFY_PACKAGE.playbackstatechanged"
    const val EXTRA_PLAYING = "playing"

    /** Validità di un playing=true: dopo, senza un nuovo broadcast, non vale più. */
    const val MAX_AGE_MS = 60_000L

    fun playingState(action: String?, hasPlayingExtra: Boolean, playing: Boolean): Boolean? =
        if (action == ACTION_PLAYBACK_STATE_CHANGED && hasPlayingExtra) playing else null

    /** true se secondo il broadcast suona Spotify (solo per attribuire l'audio locale attivo). */
    fun isPlaying(last: SpotifyBroadcast?, nowMs: Long, audioActive: Boolean, spotifyInstalled: Boolean): Boolean =
        retain(last, nowMs, audioActive, spotifyInstalled)?.playing == true

    /**
     * Stato da tenere: scade senza audio locale, dopo [MAX_AGE_MS], con un orologio tornato indietro
     * o se Spotify non è installato.
     */
    fun retain(last: SpotifyBroadcast?, nowMs: Long, audioActive: Boolean, spotifyInstalled: Boolean): SpotifyBroadcast? {
        if (last == null || !audioActive || !spotifyInstalled) return null
        val age = nowMs - last.atMs
        return last.takeIf { age in 0..MAX_AGE_MS }
    }
}
