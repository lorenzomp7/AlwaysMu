package com.alwaysmu.app

/** Perché la voce «App musicale predefinita del telefono» (Piano N° 42) non si può avviare. */
enum class DefaultMusicAppFallback {
    /** Android non risolve nessuna app musicale predefinita. */
    NONE_SET,

    /** L'app musicale predefinita è AlwaysMu stessa: avviarsi da sola non avvia musica. */
    SELF,

    /** Nessuna scelta salvata in Android: la risoluzione cade sul selettore di sistema. */
    CHOOSER,
}

/**
 * Decisione sulla voce «App musicale predefinita del telefono» (Piano N° 42): [choiceKey]
 * è la chiave scelta dall'utente, sempre invariata (la risoluzione non
 * cambia mai la scelta da sola); [packageName] è il pacchetto da comandare,
 * oppure null con [fallback] che dice perché non si avvia nulla.
 * [canOpen] dice se quel pacchetto ha un'icona nel launcher e quindi si
 * può anche aprire: risolta ma senza launcher resta comandabile senza
 * apertura (sessione, ripresa, tasto diretto/di sistema), non è
 * «non installata» e non va aperta né cercata con la ricerca vuota.
 */
data class DefaultMusicAppDecision(
    val choiceKey: String,
    val packageName: String?,
    val fallback: DefaultMusicAppFallback?,
    val canOpen: Boolean = false,
)

/**
 * Risoluzione fresca con etichetta: [decision] pura e [label] il nome
 * dell'app risolta se noto (null in fallback o se Android non lo dà).
 * La riempie `MusicController` a ogni tentativo e apertura del dialogo.
 */
data class DefaultMusicAppResolution(
    val decision: DefaultMusicAppDecision,
    val label: String?,
)

/**
 * Risoluzione dell'app musicale predefinita (Piano N° 42, residuo Excel),
 * pura e testata: la query Android (`Intent.makeMainSelectorActivity`
 * con `ACTION_MAIN`/`CATEGORY_APP_MUSIC` e `PackageManager.resolveActivity`)
 * sta in `MusicController` e va rifatta a ogni tentativo, così un cambio
 * della predefinita in Android vale subito senza toccare la scelta
 * salvata. Qui arrivano solo pacchetto e classe dell'attività risolti.
 *
 * La voce è una scelta dell'utente come le altre, salvata con la chiave
 * speciale [KEY] (non è un pacchetto: non collide con nessuna app e
 * [MusicApp.normalizeKey] la lascia passare invariata). Fallback onesto:
 * nessuna app risolta, AlwaysMu stessa o selettore di sistema (nessuna
 * predefinita scelta in Android) danno [DefaultMusicAppDecision.packageName]
 * null e un motivo chiaro da mostrare, mai un avvio a vuoto e mai un
 * cambio automatico della scelta. Un'app risolta senza icona nel
 * launcher non è un fallback: il pacchetto resta e [DefaultMusicAppDecision.canOpen]
 * è false, così il tentativo usa solo comandi senza apertura.
 */
object DefaultMusicAppPolicy {

    /** Chiave speciale salvata nelle preferenze e nei profili dispositivo. */
    const val KEY = "@default_music_app"

    /** Pacchetto del selettore di sistema quando manca una predefinita. */
    private const val SYSTEM_PACKAGE = "android"

    /** Classi del selettore di sistema (ResolverActivity e la sua variante). */
    private val CHOOSER_ACTIVITIES = setOf("ResolverActivity", "ChooserActivity")

    fun isDefaultKey(key: String?): Boolean = key == KEY

    /**
     * Decisione per la chiave scelta [choiceKey]: se non è la chiave
     * speciale, il pacchetto è la chiave stessa (comportamento di sempre);
     * se lo è, vale la risoluzione fresca ([resolvedPackage] e
     * [resolvedActivity] da `resolveActivity`, null se Android non risolve
     * nulla o la query fallisce). [ownPackage] è AlwaysMu.
     * [hasLauncher] dice se il pacchetto risolto ha un intent dal
     * launcher (`getLaunchIntentForPackage` in `MusicController`).
     */
    fun decide(
        choiceKey: String,
        resolvedPackage: String?,
        resolvedActivity: String?,
        ownPackage: String,
        hasLauncher: Boolean = true,
    ): DefaultMusicAppDecision {
        if (!isDefaultKey(choiceKey)) {
            return DefaultMusicAppDecision(choiceKey, choiceKey, null, canOpen = hasLauncher)
        }
        val pkg = resolvedPackage?.takeIf { it.isNotBlank() }
            ?: return DefaultMusicAppDecision(choiceKey, null, DefaultMusicAppFallback.NONE_SET)
        val activity = resolvedActivity.orEmpty().substringAfterLast('.')
        return when {
            pkg == ownPackage ->
                DefaultMusicAppDecision(choiceKey, null, DefaultMusicAppFallback.SELF)
            pkg == SYSTEM_PACKAGE || activity in CHOOSER_ACTIVITIES ->
                DefaultMusicAppDecision(choiceKey, null, DefaultMusicAppFallback.CHOOSER)
            else -> DefaultMusicAppDecision(choiceKey, pkg, null, canOpen = hasLauncher)
        }
    }
}
