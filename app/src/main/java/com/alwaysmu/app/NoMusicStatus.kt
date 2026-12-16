package com.alwaysmu.app

/**
 * Testo di stato «Nessuna musica dopo il play» (Piano N° 61, regole di scrittura): ogni errore
 * dice cosa fare. Senza «Mostra sopra altre app» AlwaysMu non può aprire l'app da background
 * ([OVERLAY]); nella completa senza accesso alle notifiche non vede le sessioni ([ACCESS]).
 * Con il telefono bloccato e l'opzione «Accendi lo schermo per aprire l'app» spenta (Piano N° 38)
 * il consiglio è [LOCKED] e vince sugli altri.
 */
enum class NoMusicHint { NONE, OVERLAY, ACCESS, LOCKED }

object NoMusicStatus {

    fun hint(
        canLaunchFromBackground: Boolean,
        hasMediaListener: Boolean,
        hasNotificationAccess: Boolean,
        lockedOff: Boolean = false,
    ): NoMusicHint =
        when {
            lockedOff -> NoMusicHint.LOCKED
            !canLaunchFromBackground -> NoMusicHint.OVERLAY
            hasMediaListener && !hasNotificationAccess -> NoMusicHint.ACCESS
            else -> NoMusicHint.NONE
        }

    /**
     * Unisce lo stato principale e un'informazione in più (es. «Riprovo ad aprire … tra …») in
     * due frasi, senza parentesi; una parte vuota si omette.
     */
    fun join(main: String, more: String): String = when {
        more.isBlank() -> main
        main.isBlank() -> more
        else -> "$main. $more"
    }
}
