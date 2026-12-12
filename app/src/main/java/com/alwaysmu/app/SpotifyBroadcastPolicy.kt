package com.alwaysmu.app

/** Ultimo broadcast di stato di Spotify e istante (elapsedRealtime) in cui è arrivato. */
data class SpotifyBroadcast(val playing: Boolean, val atMs: Long)

/**
 * Segnale di riproduzione opzionale pubblicato dall'app Spotify (serve "Device Broadcast Status").
 * Il ricevitore è esportato: un'app qualunque può mandare lo stesso broadcast, e Spotify chiuso
 * (scorri via, arresto forzato, crash) non manda più playing=false. Per questo il segnale serve solo
 * ad attribuire a Spotify l'audio che suona davvero: vale entro [MAX_AGE_MS] dall'ultimo
 * playing=true, solo col flusso musica attivo e solo se Spotify è installato. Non blocca mai un avvio.
 * Residuo Piano N° 27: dal broadcast `metadatachanged` si legge solo il titolo del brano,
 * sanificato e troncato ([FreeTextPolicy]), tenuto solo in memoria e mostrato solo nello stato
 * live in memoria («Spotify: <titolo>», [LiveStatus]) finché il segnale di riproduzione è
 * valido come sopra; mai nel generico persistito (`prefs.lastStatus`), mai nella notifica,
 * mai nel registro «Ultimi comandi» (copiabile e condivisibile: lì solo il codice chiuso
 * PLAY|PAUSE, una riga ai cambi di stato e al massimo una ogni [MIN_LOG_INTERVAL_MS] contro
 * gli spam da broadcast falsi, e solo a controllo attivo), mai in log Android, mai artista
 * o album. Il broadcast sticky alla registrazione semina stato, titolo e dedup senza riga:
 * è una fotografia, non un cambio.
 */
object SpotifyBroadcastPolicy {
    const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val ACTION_PLAYBACK_STATE_CHANGED = "$SPOTIFY_PACKAGE.playbackstatechanged"
    const val ACTION_METADATA_CHANGED = "$SPOTIFY_PACKAGE.metadatachanged"
    const val EXTRA_PLAYING = "playing"
    const val EXTRA_TRACK = "track"

    /** Validità di un playing=true: dopo, senza un nuovo broadcast, non vale più. */
    const val MAX_AGE_MS = 60_000L

    /** Distanza minima tra due righe SPOT nel registro: i broadcast falsi non lo inondano. */
    const val MIN_LOG_INTERVAL_MS = 30_000L

    fun playingState(action: String?, hasPlayingExtra: Boolean, playing: Boolean): Boolean? =
        if (action == ACTION_PLAYBACK_STATE_CHANGED && hasPlayingExtra) playing else null

    /**
     * Titolo dal broadcast `metadatachanged`, sanificato e troncato; null per altre azioni,
     * extra assente o titolo vuoto (un titolo vuoto azzera quello tenuto in memoria).
     */
    fun trackTitle(action: String?, hasTrackExtra: Boolean, rawTitle: CharSequence?): String? =
        if (action == ACTION_METADATA_CHANGED && hasTrackExtra) {
            FreeTextPolicy.sanitize(rawTitle, FreeTextPolicy.MAX_TRACK_TITLE_CHARS)
        } else {
            null
        }

    /** Titolo da mostrare nello stato live: solo finché Spotify suona davvero ([isPlaying]). */
    fun statusTitle(
        last: SpotifyBroadcast?,
        title: String?,
        nowMs: Long,
        audioActive: Boolean,
        spotifyInstalled: Boolean,
    ): String? = title?.takeIf { isPlaying(last, nowMs, audioActive, spotifyInstalled) }

    /** Codice chiuso per la riga del registro: PLAY o PAUSE, mai il titolo. */
    fun logDetail(playing: Boolean): String = if (playing) "PLAY" else "PAUSE"

    /**
     * Una riga SPOT solo a controllo attivo ([enabled]), solo ai cambi di stato e al
     * massimo una ogni [MIN_LOG_INTERVAL_MS] (orologio indietro: nessuna riga). A
     * controllo fermo nessuna riga e il dedup non si consuma: il servizio può esistere
     * un istante per un allarme senza che il broadcast conti. Un cambio soppresso
     * dall'intervallo non aggiorna il dedup, così un broadcast ripetuto dopo
     * l'intervallo lo registra: il registro è diagnostica, non la storia dell'ascolto.
     */
    fun shouldLog(
        enabled: Boolean,
        previousDetail: String?,
        lastLogAtMs: Long?,
        detail: String,
        nowMs: Long,
    ): Boolean {
        if (!enabled) return false
        if (detail == previousDetail) return false
        if (lastLogAtMs == null) return true
        return nowMs - lastLogAtMs >= MIN_LOG_INTERVAL_MS
    }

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
