package com.alwaysmu.app

import java.text.Normalizer
import java.util.Locale

/**
 * Una voce del dialogo di scelta app (Piano N° 63): [key] è il pacchetto
 * (o, in «Dispositivi», la chiave app del profilo, null = come le
 * impostazioni generali; la chiave speciale [DefaultMusicAppPolicy.KEY]
 * è la voce «App musicale predefinita del telefono» in testa), [label] il testo
 * mostrato e cercato e [capabilities] le capacità dichiarate dall'app
 * (Piano N° 42, annotate da [CommandableAppsPolicy] all'apertura del
 * dialogo e mostrate come sottotitolo; vuote = nessuna annotazione, mai
 * cercate). [resolvedPackage] è il pacchetto a cui la predefinita si
 * risolve all'apertura (solo per quella voce: serve ad annotarne le
 * capacità, la chiave salvata resta quella speciale).
 * [resolvedWithoutLauncher] marca quella voce quando l'app risolta non
 * ha un'icona nel launcher: si annotano solo ripresa e tasto diretto,
 * mai la ricerca vuota che richiede un'apertura.
 * [emptySearchOptIn] dice se l'opt-in «ricerca vuota» (Piano N° 13) è
 * acceso per quell'app: spento, l'annotazione lo segnala.
 */
data class AppPickerEntry(
    val key: String?,
    val label: String,
    val capabilities: List<CommandCapability> = emptyList(),
    val resolvedPackage: String? = null,
    val resolvedWithoutLauncher: Boolean = false,
    val emptySearchOptIn: Boolean = false,
)

/**
 * Sezioni del pannello di scelta app (Piano N° 63). [HEAD] raccoglie le
 * voci di testa (null = come le impostazioni generali, «App musicale
 * predefinita»), mostrate in cima senza intestazione; le altre tre hanno
 * un'intestazione: app note del catalogo installate, app comandabili senza
 * aprirle (Piano N° 42, capacità non vuote), tutte le altre.
 */
enum class AppPickerSectionKind { HEAD, CATALOG, COMMANDABLE, OTHER }

/** Una sezione del pannello con le sue voci, nell'ordine dato. */
data class AppPickerSection(val kind: AppPickerSectionKind, val items: List<AppPickerEntry>)

/**
 * Ricerca e unione delle voci del dialogo di scelta app (Piano N° 63),
 * pura e testata: normalizzazione (spazi, minuscolo, accenti), filtro a
 * parole in AND e unione app note installate + app con icona nel launcher.
 * La ricerca vive solo nel pannello, anche per la scelta dell'app musicale.
 */
object AppSearchPolicy {

    private val WHITESPACE = Regex("\\s+")
    private val NON_SPACING_MARKS = Regex("\\p{Mn}+")

    /**
     * Forma cercabile di [text]: spazi ai bordi tolti e interni ridotti a
     * uno, minuscolo con [Locale.ROOT] (mai la lingua del telefono) e
     * accenti rimossi via decomposizione NFD senza i segni Mn, così
     * «città», «CITTA» e «citta» coincidono.
     */
    fun normalize(text: String): String {
        val lowered = text.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)
        return NON_SPACING_MARKS.replace(Normalizer.normalize(lowered, Normalizer.Form.NFD), "")
    }

    /**
     * Voci la cui etichetta normalizzata contiene ogni parola della
     * ricerca (AND, sottostringa, ordine libero). Ricerca vuota o di soli
     * spazi: tutte le voci, nell'ordine dato.
     */
    fun filter(entries: List<AppPickerEntry>, query: String): List<AppPickerEntry> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isEmpty()) return entries.toList()
        val tokens = normalizedQuery.split(" ")
        return entries.filter { entry ->
            val label = normalize(entry.label)
            tokens.all { token -> token in label }
        }
    }

    /** Sottotitolo «comandabile senza aprirla» del pannello (Piano N° 42): stesso criterio della sezione. */
    fun showsCommandableSubtitle(capabilities: List<CommandCapability>): Boolean =
        CommandableAppsPolicy.commandableWithoutOpening(capabilities)

    /**
     * Voci filtrate da [query] (stesso filtro di [filter]) e divise in
     * sezioni: prima le voci di testa (chiave null o «App musicale
     * predefinita») fuori sezione, poi [AppPickerSectionKind.CATALOG]
     * (chiave in [catalogKeys]), [AppPickerSectionKind.COMMANDABLE]
     * ([CommandableAppsPolicy.commandableWithoutOpening]: ripresa o ricerca
     * vuota, non il solo tasto diretto) e [AppPickerSectionKind.OTHER]. Ogni voce va
     * nella prima sezione utile e in una sola; l'ordine dentro ogni
     * sezione resta quello dato; le sezioni vuote non compaiono.
     */
    fun sections(
        entries: List<AppPickerEntry>,
        query: String,
        catalogKeys: Set<String>,
    ): List<AppPickerSection> {
        val byKind = AppPickerSectionKind.values().associateWith { mutableListOf<AppPickerEntry>() }
        for (entry in filter(entries, query)) {
            val key = entry.key
            val kind = when {
                key == null || DefaultMusicAppPolicy.isDefaultKey(key) -> AppPickerSectionKind.HEAD
                key in catalogKeys -> AppPickerSectionKind.CATALOG
                CommandableAppsPolicy.commandableWithoutOpening(entry.capabilities) -> AppPickerSectionKind.COMMANDABLE
                else -> AppPickerSectionKind.OTHER
            }
            byKind.getValue(kind) += entry
        }
        return AppPickerSectionKind.values()
            .filter { byKind.getValue(it).isNotEmpty() }
            .map { AppPickerSection(it, byKind.getValue(it).toList()) }
    }

    /**
     * Unisce le app note installate ([known], chiave = pacchetto reale
     * installato, etichetta canonica) con le app del launcher
     * ([installed]): un pacchetto presente in entrambe compare una volta
     * sola con l'etichetta canonica, [ownPackage] (AlwaysMu) è escluso e
     * le voci senza chiave sono scartate. Ordine per etichetta
     * normalizzata, a pari merito etichetta originale e poi chiave.
     */
    fun mergeKnownAndInstalled(
        known: List<AppPickerEntry>,
        installed: List<AppPickerEntry>,
        ownPackage: String,
    ): List<AppPickerEntry> {
        val byPackage = LinkedHashMap<String, AppPickerEntry>()
        // Prima le note: la loro etichetta canonica vince su quella del launcher.
        for (entry in known + installed) {
            val pkg = entry.key?.takeIf { it.isNotBlank() } ?: continue
            if (pkg == ownPackage || pkg in byPackage) continue
            byPackage[pkg] = if (entry.label.isBlank()) entry.copy(label = pkg) else entry
        }
        return byPackage.values.sortedWith(
            compareBy<AppPickerEntry> { normalize(it.label) }
                .thenBy { it.label }
                .thenBy { it.key.orEmpty() },
        )
    }

    /**
     * Vero se la voce del pannello è l'app musicale scelta ([selectedKey]):
     * stessa chiave, oppure un pacchetto di un'app nota la cui chiave è la
     * scelta. Voce senza chiave: mai.
     */
    fun isSelectedMain(entryKey: String?, selectedKey: String): Boolean =
        entryKey != null &&
            (entryKey == selectedKey || MusicApp.findKnown(entryKey)?.key == selectedKey)

    /**
     * App musicale da salvare per la voce scelta: la predefinita per la chiave
     * speciale, l'app del catalogo per un pacchetto noto, altrimenti un'app
     * con l'etichetta della voce (o il pacchetto se vuota). Voce senza chiave: null.
     */
    fun musicAppFor(entry: AppPickerEntry): MusicApp? {
        val key = entry.key ?: return null
        return when {
            DefaultMusicAppPolicy.isDefaultKey(key) -> MusicApp.DEFAULT
            else -> MusicApp.findKnown(key) ?: MusicApp(entry.label.ifBlank { key }, listOf(key))
        }
    }
}
