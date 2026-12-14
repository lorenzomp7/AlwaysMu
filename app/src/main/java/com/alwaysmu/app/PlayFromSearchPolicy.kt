package com.alwaysmu.app

/** Strada della ricerca vuota (Piano N° 13): sessione, intent o nessuna. */
enum class SearchRoute { SESSION, INTENT, NONE }

/**
 * Play-from-search con ricerca vuota (Piano N° 13), logica pura: ultima risorsa quando non c'è
 * niente da riprendere, solo se il dispositivo ha scelto «Riproduci qualcosa»
 * ([EmptyResumePolicy]), una volta per tentativo e solo dopo un'apertura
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

    /** Parametri dell'intent della ricerca vuota: azione, pacchetto, componente, query. */
    data class IntentSpec(val action: String, val pkg: String, val className: String, val query: String)

    /**
     * Parametri dell'intent verso [pkg] (`setPackage` più componente esplicito): null se il
     * componente [targetPkg] non è dell'app [pkg].
     */
    fun intentSpec(pkg: String, targetPkg: String, targetClass: String): IntentSpec? =
        if (targetPkg == pkg) IntentSpec(ACTION, pkg, targetClass, QUERY) else null

    /** Copia di `PlaybackState.ACTION_PLAY_FROM_SEARCH`. */
    const val ACTION_PLAY_FROM_SEARCH = 1L shl 11

    /** La sessione dichiara la ricerca ([actions] di `PlaybackState`, null = stato assente). */
    fun actionsSupportSearch(actions: Long?): Boolean =
        actions != null && (actions and ACTION_PLAY_FROM_SEARCH) != 0L

    /**
     * Strada della ricerca vuota dopo la prova sulla sessione ([sessionSent], completa): la
     * sessione se è partita; l'intent se overlay ([canLaunchFromBackground]) e attività
     * ([searchTargetPresent]) ci sono; altrimenti nessuna (nessuna «Q» fittizia).
     */
    fun route(sessionSent: Boolean, canLaunchFromBackground: Boolean, searchTargetPresent: Boolean): SearchRoute = when {
        sessionSent -> SearchRoute.SESSION
        canLaunchFromBackground && searchTargetPresent -> SearchRoute.INTENT
        else -> SearchRoute.NONE
    }
}
