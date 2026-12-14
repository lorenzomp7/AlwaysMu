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
 * profilo ([EmptyAction], AMDEV8) decide; senza scelta (null) vale «Niente», nessuna opzione
 * per app. Una playlist con URI non valido non apre nulla (fail-closed): non si ripiega da
 * soli sulla ricerca.
 */
object EmptyResumePolicy {

    fun resolve(profile: EmptyAction?, uri: String?): EmptyResume = when (profile) {
        null, EmptyAction.NOTHING -> EmptyResume.None
        EmptyAction.PLAY_SOMETHING -> EmptyResume.Search
        EmptyAction.PLAYLIST -> PlaylistUriPolicy.validate(uri)?.let { EmptyResume.Playlist(it) } ?: EmptyResume.None
    }

    /** Azione del tentativo dalle impostazioni effettive del dispositivo; senza dispositivo o scelta, niente. */
    fun forAttempt(eff: EffectiveSettings?): EmptyResume = resolve(eff?.emptyAction, eff?.playlistUri)

    /** Il dispositivo [key] ha scelto «Riproduci qualcosa» (per annotazioni e controlli). */
    fun searchChosen(profiles: List<DeviceProfile>, key: DeviceKey?): Boolean =
        DeviceProfiles.find(profiles, key)?.emptyAction == EmptyAction.PLAY_SOMETHING
}

/** Comando da inviare quando non c'è niente da riprendere (Piano N° 13). */
enum class EmptyCommand {
    /** Nessun comando: il tentativo finisce. */
    NONE,
    /** Ricerca vuota play-from-search (CMD «Q»). */
    SEARCH,
    /** Apertura della playlist (CMD «P», mai l'URI). */
    PLAYLIST,
    /** Playlist scelta ma AlwaysMu non ha il privilegio di aprire l'app: si registra, nessun comando. */
    PLAYLIST_BLOCKED,
    /** Playlist scelta ma l'app scelta non gestisce quell'indirizzo: si registra, nessun comando. */
    PLAYLIST_NO_TARGET,
}

/**
 * Decisione del comando (Piano N° 13), pura: [action] da [EmptyResumePolicy.resolve]; il tetto
 * dei comandi vale per tutte e due ([budgetAllows], lo slot della ricerca: la playlist conta
 * come la ricerca); la ricerca richiede l'attività play-from-search ([searchTargetPresent]) e
 * «Mostra sopra altre app» ([canLaunchFromBackground]); la playlist un privilegio di apertura
 * noto come le altre aperture ([hasLaunchPrivilege], Piano N° 23) e un'attività dell'app che
 * gestisca l'URI ([playlistTargetPresent]). Nella completa la ricerca vuota può passare dalla
 * sessione dell'app ([sessionSearch], [PlayFromSearchPolicy.useSession]): non apre nulla, quindi
 * non servono overlay né attività. Mai in chiamata ([inCall]).
 */
object EmptyCommandPolicy {
    fun decide(
        action: EmptyResume,
        inCall: Boolean,
        budgetAllows: Boolean,
        canLaunchFromBackground: Boolean,
        searchTargetPresent: Boolean,
        hasLaunchPrivilege: Boolean,
        playlistTargetPresent: Boolean,
        sessionSearch: Boolean = false,
    ): EmptyCommand = when {
        inCall || !budgetAllows -> EmptyCommand.NONE
        action is EmptyResume.Search ->
            if (sessionSearch || (canLaunchFromBackground && searchTargetPresent)) EmptyCommand.SEARCH else EmptyCommand.NONE
        action is EmptyResume.Playlist -> when {
            !playlistTargetPresent -> EmptyCommand.PLAYLIST_NO_TARGET
            !hasLaunchPrivilege -> EmptyCommand.PLAYLIST_BLOCKED
            else -> EmptyCommand.PLAYLIST
        }
        else -> EmptyCommand.NONE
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
