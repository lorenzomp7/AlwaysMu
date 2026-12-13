package com.alwaysmu.app

/**
 * Play-from-search con ricerca vuota (Piano N° 13), logica pura: ultima risorsa quando non c'è
 * niente da riprendere, solo con l'opt-in per app acceso (spento di default, chiave
 * `play_from_search_pkgs` in [Prefs]), una volta per tentativo e solo dopo un'apertura
 * ([AttemptBudget]: così la cadenza resta quella del backoff delle aperture). La query è vuota:
 * è l'app a scegliere che cosa suonare, e può aprirsi in primo piano. Non è un metodo di play
 * classificato ([MethodRanker]): un suo successo non premia nessun metodo. Senza dipendenze
 * Android, così si può testare sulla JVM: le chiamate Android stanno in `MusicController`.
 */
object PlayFromSearchPolicy {

    /** Azione dell'intent play-from-search (copia di `MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH`). */
    const val ACTION = "android.media.action.MEDIA_PLAY_FROM_SEARCH"

    /** Ricerca vuota: nessun testo, l'app decide che cosa far partire. */
    const val QUERY = ""

    /**
     * Attività dell'app [pkg] a cui chiedere di suonare: la prima esportata e senza permesso
     * richiesto, come per il ricevitore MEDIA_BUTTON ([ReceiverPicker.pick]); null se nessuna.
     */
    fun pickTarget(candidates: List<ReceiverCandidate>, pkg: String): ReceiverCandidate? =
        ReceiverPicker.pick(candidates, pkg)

    /**
     * Piano N° 13, «nella versione completa transportControls.playFromSearch("", null)»: nella
     * completa ([hasMediaListener]) con una sessione dell'app disponibile ([sessionAvailable]) la
     * ricerca vuota passa prima dalla sessione; l'intent resta il ripiego.
     */
    fun useSession(hasMediaListener: Boolean, sessionAvailable: Boolean, sessionSupportsSearch: Boolean): Boolean =
        hasMediaListener && sessionAvailable && sessionSupportsSearch

    /** Copia di `PlaybackState.ACTION_PLAY_FROM_SEARCH`. */
    const val ACTION_PLAY_FROM_SEARCH = 1L shl 11

    /** La sessione dichiara la ricerca ([actions] di `PlaybackState`, null = stato assente). */
    fun actionsSupportSearch(actions: Long?): Boolean =
        actions != null && (actions and ACTION_PLAY_FROM_SEARCH) != 0L

    /**
     * La ricerca vuota conta come inviata (CMD «Q», slot del budget) solo se è partita dalla
     * sessione ([viaSession]) o se l'intent si può inviare ([intentPossible]: overlay e
     * attività). Altrimenti nessun comando e nessuna riga fittizia.
     */
    fun searchSent(viaSession: Boolean, intentPossible: Boolean): Boolean = viaSession || intentPossible
}
