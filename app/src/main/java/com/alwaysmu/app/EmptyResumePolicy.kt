package com.alwaysmu.app

/** Cosa fare quando non c'è niente da riprendere (Piano N° 13). */
sealed class EmptyResume {
    /** Nessuna azione: il tentativo finisce come oggi. */
    object None : EmptyResume()

    /** «Riproduci qualcosa»: ricerca vuota play-from-search. */
    object Search : EmptyResume()

    /** Apri la playlist [uri], già validata da [PlaylistUriPolicy]. */
    data class Playlist(val uri: String) : EmptyResume()
}

/**
 * Scelta dell'azione senza niente da riprendere (Piano N° 13), per dispositivo: la scelta del
 * profilo ([EmptyAction], AMDEV8) vince; senza scelta (null = come le generali) vale l'opt-in
 * per app della ricerca vuota ([Prefs.playFromSearch]). Una playlist con URI non valido non
 * apre nulla (fail-closed): non si ripiega da soli sulla ricerca.
 */
object EmptyResumePolicy {

    fun resolve(profile: EmptyAction?, appOptIn: Boolean, uri: String?): EmptyResume = when (profile) {
        null -> if (appOptIn) EmptyResume.Search else EmptyResume.None
        EmptyAction.NOTHING -> EmptyResume.None
        EmptyAction.PLAY_SOMETHING -> EmptyResume.Search
        EmptyAction.PLAYLIST -> PlaylistUriPolicy.validate(uri)?.let { EmptyResume.Playlist(it) } ?: EmptyResume.None
    }
}

/**
 * URI della playlist da aprire (Piano N° 13): https validato da [UrlFallbackPolicy], oppure lo
 * schema di un'app musicale nell'elenco chiuso [ALLOWED_SCHEMES]. Ogni altro schema è
 * rifiutato (tel, sms, market, intent, file, content, javascript, data, http, android-app…).
 * Solo ASCII stampabile (niente spazi, controlli, surrogati o caratteri invisibili) e al
 * massimo [MAX_CHARS] caratteri, lo stesso limite del campo euri di AMDEV8
 * ([DeviceProfileCodec.MAX_URI_BYTES]): ogni URI accettato si salva identico. L'URI non va
 * mai nel registro.
 */
object PlaylistUriPolicy {
    const val MAX_CHARS = DeviceProfileCodec.MAX_URI_BYTES

    private val APP_SCHEME = Regex("^[a-z][a-z0-9+.-]{1,31}:")
    /** Schemi delle app musicali ammessi, oltre a https. http e content restano esclusi. */
    val ALLOWED_SCHEMES = setOf(
        "spotify", "deezer", "tidal", "youtube", "vnd.youtube", "ytmusic", "soundcloud", "qobuz",
    )

    /** URI accettato (https normalizzato, altrimenti com'è dopo il taglio degli spazi esterni) o null. */
    fun validate(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.length > MAX_CHARS) return null
        if (s.any { it.code < 0x21 || it.code > 0x7E }) return null
        if (s.startsWith("https:", ignoreCase = true)) return UrlFallbackPolicy.normalizedOrNull(s)
        val scheme = APP_SCHEME.find(s)?.value?.dropLast(1) ?: return null
        if (scheme !in ALLOWED_SCHEMES) return null
        if (s.length == scheme.length + 1) return null
        return s
    }
}
