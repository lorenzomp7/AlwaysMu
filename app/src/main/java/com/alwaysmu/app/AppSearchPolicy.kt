package com.alwaysmu.app

import java.text.Normalizer
import java.util.Locale

/**
 * Una voce del dialogo di scelta app (Piano N° 63): [key] è il pacchetto
 * (o, in «Dispositivi», la chiave app del profilo, null = come le
 * impostazioni generali) e [label] il testo mostrato e cercato.
 */
data class AppPickerEntry(val key: String?, val label: String)

/**
 * Ricerca e unione delle voci del dialogo di scelta app (Piano N° 63),
 * pura e testata: normalizzazione (spazi, minuscolo, accenti), filtro a
 * parole in AND e unione app note installate + app con icona nel launcher.
 * Il menù principale resta non modificabile: la ricerca vive solo qui.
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
}
