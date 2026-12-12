package com.alwaysmu.app

/**
 * Sezione collassabile della schermata principale (Piano N° 59), con [id]
 * stabile usato in `savedInstanceState`: non va rinominato, altrimenti il
 * ripristino dopo rotazione o ricreazione perde lo stato espanso.
 */
enum class CollapsibleSection(val id: String) {
    SERVICE_ADVANCED("service_advanced"),
    COMPANION("companion"),
    DIAGNOSTICS("diagnostics"),
}

/**
 * Opzioni avanzate collassabili (Piano N° 59): tre gruppi indipendenti
 * (niente fisarmonica: aprirne uno non chiude gli altri), collassati di
 * default salvo configurazione attiva senza stato salvato.
 *
 * Decisione pura, senza dipendenze Android (così si testa sulla JVM).
 * Precedenza dello stato iniziale: ripristinato da `savedInstanceState` >
 * salvato nelle preferenze (scritto solo al tocco dell'utente, mai in
 * setup/init, per non rompere lo snapshot della prima configurazione,
 * Piano N° 57) > configurazione attiva > default collassato. Lo stato
 * salvato vince sempre sulla configurazione attiva: chi ha collassato a
 * mano una sezione con opzioni attive la ritrova collassata. La
 * diagnostica non è mai «attiva»: senza stato ripristinato o salvato
 * parte sempre collassata.
 */
object SectionCollapsePolicy {

    /** Chiave stabile nelle preferenze per lo stato espanso di [section]. */
    fun prefKey(section: CollapsibleSection): String = when (section) {
        CollapsibleSection.SERVICE_ADVANCED -> "section_expanded_service_advanced"
        CollapsibleSection.COMPANION -> "section_expanded_companion"
        CollapsibleSection.DIAGNOSTICS -> "section_expanded_diagnostics"
    }

    /**
     * Stato espanso iniziale di [section]: [restored] (da
     * `savedInstanceState`, null se assente) vince su [saved] (preferenza
     * scritta al tocco dell'utente, null se assente o corrotta), che vince
     * su [hasActiveConfig] (opzioni attive dentro la sezione: espande solo
     * senza stato salvato); altrimenti collassata. Per la diagnostica
     * [hasActiveConfig] è ignorato: mai attiva.
     */
    fun resolve(
        section: CollapsibleSection,
        restored: Boolean?,
        saved: Boolean?,
        hasActiveConfig: Boolean,
    ): Boolean = restored ?: saved
        ?: (section != CollapsibleSection.DIAGNOSTICS && hasActiveConfig)

    /** Stato dopo il tocco sul toggle: l'opposto di [expanded]. */
    fun toggle(expanded: Boolean): Boolean = !expanded

    /** Sezione dall'[CollapsibleSection.id] stabile; null se sconosciuto. */
    fun fromId(id: String?): CollapsibleSection? =
        CollapsibleSection.entries.firstOrNull { it.id == id }

    /**
     * Sezioni espanse ripristinate dagli id salvati in
     * `savedInstanceState`: id sconosciuti (o duplicati) ignorati, null o
     * vuoto = nessuna sezione espansa.
     */
    fun parseExpandedIds(ids: Collection<String?>?): Set<CollapsibleSection> =
        ids.orEmpty().mapNotNull { fromId(it) }.toSet()

    /**
     * Sezione da espandere (senza persistere) prima di scroll e focus
     * quando la prima configurazione (Piano N° 57) porta l'utente a una
     * parte della schermata: i passi app e permessi puntano a sezioni mai
     * collassate («App musicale», «Per funzionare bene») e il passo finale
     * non naviga, quindi nessuna sezione va espansa.
     */
    fun sectionForFirstRunStep(step: FirstRunStep): CollapsibleSection? = when (step) {
        FirstRunStep.APP -> null
        FirstRunStep.PERMISSIONS -> null
        FirstRunStep.START -> null
    }
}
