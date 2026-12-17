package com.alwaysmu.app

/** Come aprire l'app musicale rispetto al blocco schermo (Piano N° 38). */
enum class LockedRoute { UNLOCKED, BRIDGE, LOCKED_OFF }

/** Esito della richiesta di sblocco fatta dall'attività-ponte. */
enum class DismissResult { SUCCEEDED, CANCELLED, ERROR, NOT_LOCKED }

/** Cosa fa l'attività-ponte dopo la richiesta di sblocco. */
enum class BridgeAction { OPEN_APP, CLOSE }

/**
 * Apertura dell'app con il telefono bloccato (Piano N° 38), logica pura. Con l'opzione «Accendi lo
 * schermo per aprire l'app» accesa e il telefono bloccato, `launchApp` passa da un'attività-ponte
 * trasparente che chiede lo sblocco (`requestDismissKeyguard`: PIN, sequenza o impronta, il blocco
 * non si salta) e poi apre l'app. Con l'opzione spenta e il telefono bloccato [LOCKED_OFF]: prima i
 * metodi che non aprono l'app (ripresa, ricerca vuota dalla sessione), poi l'apertura dietro il
 * blocco come prima. Annullato o errore: l'app si apre comunque dietro il blocco.
 */
object LaunchBridgePolicy {
    /** Request code del PendingIntent che apre il ponte. */
    const val REQUEST_CODE = 38

    /** Il pacchetto viaggia nel data URI `package:`, mai negli extra del PendingIntent. */
    const val PACKAGE_SCHEME = "package"

    fun route(optionOn: Boolean, keyguardLocked: Boolean): LockedRoute = when {
        !keyguardLocked -> LockedRoute.UNLOCKED
        optionOn -> LockedRoute.BRIDGE
        else -> LockedRoute.LOCKED_OFF
    }

    fun usesBridge(optionOn: Boolean, keyguardLocked: Boolean): Boolean =
        route(optionOn, keyguardLocked) == LockedRoute.BRIDGE

    fun defersOpening(route: LockedRoute): Boolean = route == LockedRoute.LOCKED_OFF

    /** Ripresa senza aprire prima dell'apertura: come da classifica, o sempre se l'apertura si rimanda. */
    fun resumeBeforeOpening(route: LockedRoute, rankedBeforeLaunch: Boolean): Boolean =
        rankedBeforeLaunch || defersOpening(route)

    /** Ricerca vuota dalla sessione prima dell'apertura: solo se rimandata e col backoff libero. */
    fun sessionSearchBeforeOpening(route: LockedRoute, backoffCanLaunch: Boolean): Boolean =
        defersOpening(route) && backoffCanLaunch

    /** Pacchetto dal data URI del ponte; null se lo schema o il nome non sono validi. */
    fun packageFrom(scheme: String?, ssp: String?): String? =
        if (scheme == PACKAGE_SCHEME) AskOnConnectPolicy.openPackage(ssp) else null

    /** Dopo lo sblocco (riuscito o no) si apre l'app, tranne a servizio fermo o in chiamata (mai musica in chiamata). */
    fun afterDismiss(result: DismissResult, serviceEnabled: Boolean, inCall: Boolean): BridgeAction =
        if (!serviceEnabled || inCall) BridgeAction.CLOSE else BridgeAction.OPEN_APP
}
