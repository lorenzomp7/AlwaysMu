package com.alwaysmu.app

/**
 * Per quali app vale la «Pagina da aprire» (Piano N° 33), logica pura:
 * Brave sempre, un'app fuori catalogo solo se è un browser, le app
 * musicali del catalogo mai. Un'app è un browser se gestisce un indirizzo
 * https qualsiasi (sonda VIEW BROWSABLE su [PROBE_URL]). Le pagine già
 * salvate per le app non ammesse restano nel file ma non si usano.
 */
object BrowserPagePolicy {

    /**
     * Indirizzo di sonda riservato (schema https): lo apre di norma solo chi gestisce un https
     * qualsiasi, cioè un browser. Con `MATCH_ALL` può comparire anche un'app non browser con un
     * filtro https senza host: rischio basso, l'apertura della pagina ricade sull'app.
     */
    const val PROBE_URL = "https://www.example.com/"

    /** Pacchetti browser dai candidati VIEW della sonda: esportati, senza permesso, AlwaysMu esclusa. */
    fun browsers(candidates: List<ReceiverCandidate>, ownPackage: String): Set<String> =
        candidates
            .filter { it.exported && it.permission == null && it.pkg.isNotBlank() && it.pkg != ownPackage }
            .map { it.pkg }
            .toSet()

    /**
     * Decisione completa dai candidati della sonda: catalogo ([MusicApp.findKnown]) e browser
     * ([browsers]) composti in [pageAllowed]. Chiave vuota mai.
     */
    fun pageAllowedFor(appKey: String, candidates: List<ReceiverCandidate>, ownPackage: String): Boolean =
        pageAllowed(appKey, MusicApp.findKnown(appKey) != null, appKey in browsers(candidates, ownPackage))

    /** Il campo «Pagina da aprire» si vede solo con un'app scelta (chiave nota) e ammessa. */
    fun fieldVisible(appKey: String?, pageAllowed: Boolean): Boolean = appKey != null && pageAllowed

    /**
     * Pagina salvata da usare: quella di [saved] solo se esiste e [allowed] la ammette (la
     * decisione, che interroga il PackageManager, si calcola solo con una pagina salvata).
     */
    inline fun savedPageIfAllowed(saved: String?, allowed: () -> Boolean): String? =
        if (saved != null && allowed()) saved else null

    /** Brave sempre; un'app fuori catalogo solo se è un browser; le app musicali del catalogo mai. */
    fun pageAllowed(appKey: String, isCatalogApp: Boolean, isBrowser: Boolean): Boolean =
        appKey.isNotBlank() &&
            (appKey == CompatibilityPolicy.BRAVE_PACKAGE || (!isCatalogApp && isBrowser))
}
