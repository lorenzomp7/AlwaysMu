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
 * mai in log Android, mai artista o album. Nel registro «Ultimi comandi» il titolo c'è, per
 * scelta di Lorenzo, come il nome del dispositivo: solo nella riga NAME a parte, ripulito e di
 * al massimo [MAX_LOG_TITLE_CHARS] caratteri ([logTitle]); la riga SPOT resta col codice
 * chiuso PLAY|PAUSE, una riga ai cambi di stato o di brano e al massimo una ogni
 * [MIN_LOG_INTERVAL_MS] contro gli spam da broadcast falsi, e solo a controllo attivo. Il broadcast sticky alla registrazione semina stato, titolo e dedup senza riga:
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

    /** Titolo nel registro: al massimo 40 caratteri, come il nome del dispositivo. */
    const val MAX_LOG_TITLE_CHARS = 40

    /** Distanza minima tra due aggiornamenti immediati del titolo nello stato. */
    const val MIN_TITLE_REFRESH_MS = 3_000L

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

    /**
     * Aggiornamento immediato del titolo nello stato (Piano N° 27): solo se lo stato mostrato è
     * «in riproduzione» ([playingStatusShown]), il broadcast non è lo sticky della registrazione
     * e il titolo è davvero cambiato (un titolo assente non toglie quello mostrato), al massimo
     * una volta ogni [MIN_TITLE_REFRESH_MS]: il ricevitore è esportato e un broadcast in
     * raffica non deve riscrivere stato, notifica e stato live a ogni titolo.
     */
    fun titleRefresh(
        sticky: Boolean, playingStatusShown: Boolean, shownTitle: String?, newTitle: String?,
        lastRefreshAtMs: Long?, nowMs: Long,
    ): Boolean =
        !sticky && playingStatusShown && newTitle != null && newTitle != shownTitle &&
            (lastRefreshAtMs == null || nowMs - lastRefreshAtMs >= MIN_TITLE_REFRESH_MS)

    /** Riga SPOT per un titolo nuovo mostrato (Spotify suona), mai da sticky. */
    fun logOnTitleChange(sticky: Boolean, shownTitle: String?, shownNow: String?): Boolean =
        !sticky && shownNow != null && shownNow != shownTitle

    /** Codice chiuso per la riga del registro: PLAY o PAUSE, mai il titolo. */
    fun logDetail(playing: Boolean): String = if (playing) "PLAY" else "PAUSE"

    /** Titolo per la riga NAME del registro: ripulito e di al massimo [MAX_LOG_TITLE_CHARS] caratteri, "" se manca. */
    fun logTitle(title: String?): String {
        // Il registro taglia a 40 unità UTF-16 ([DeviceProfiles.sanitizeName]): con le emoji (due
        // unità per carattere) si accorcia prima, così i puntini restano e la chiave coincide.
        var max = MAX_LOG_TITLE_CHARS
        while (true) {
            val t = FreeTextPolicy.sanitize(title, max) ?: return ""
            if (t.length <= MAX_LOG_TITLE_CHARS || max <= 1) return DeviceProfiles.sanitizeName(t)
            max--
        }
    }

    /** Chiave di deduplicazione della riga: stato e titolo, per registrare anche il cambio di brano. */
    fun logKey(playing: Boolean, title: String?): String = "${logDetail(playing)}|${logTitle(title)}"

    /**
     * Una riga SPOT solo a controllo attivo ([enabled]), solo ai cambi di [logKey] (stato o
     * brano) e al massimo una ogni [MIN_LOG_INTERVAL_MS] (orologio indietro: nessuna riga). A
     * controllo fermo nessuna riga e il dedup non si consuma: il servizio può esistere
     * un istante per un allarme senza che il broadcast conti. Un cambio soppresso
     * dall'intervallo non aggiorna il dedup, così un broadcast ripetuto dopo
     * l'intervallo lo registra: il registro è diagnostica, non la storia dell'ascolto.
     */
    fun shouldLog(
        enabled: Boolean,
        previousKey: String?,
        lastLogAtMs: Long?,
        key: String,
        nowMs: Long,
    ): Boolean {
        if (!enabled) return false
        if (key == previousKey) return false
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
