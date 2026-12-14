package com.alwaysmu.app

/**
 * Sezione ripiegabile della schermata principale (Piano N° 59), con [id]
 * stabile usato in `savedInstanceState`: non va rinominato, altrimenti il
 * ripristino dopo rotazione o ricreazione perde lo stato espanso.
 *
 * È rimasta una sola sezione, «Avanzate»: l'id e la chiave delle
 * preferenze sono quelli di «Opzioni avanzate del servizio», così chi
 * l'aveva aperta la ritrova aperta. Gli id `companion` e `diagnostics` e
 * le chiavi `section_expanded_companion` e `section_expanded_diagnostics`
 * di Risveglio e Diagnostica non si usano più (restano nelle preferenze,
 * non lette, non scritte e non cancellate).
 */
enum class CollapsibleSection(val id: String) {
    ADVANCED("service_advanced"),
}

/**
 * «Avanzate» ripiegabile (Piano N° 59): un'unica sezione, ripiegata di
 * default, con dentro intervallo, volume sempre, schermo spento, opzioni
 * del servizio, dispositivi, permessi, opzioni dell'app, risveglio e
 * diagnostica.
 *
 * Decisione pura, senza dipendenze Android (così si testa sulla JVM).
 * Precedenza dello stato iniziale: ripristinato da `savedInstanceState` >
 * salvato nelle preferenze (scritto solo al tocco dell'utente, mai in
 * setup/init, per non rompere lo snapshot della prima configurazione,
 * Piano N° 57) > ripiegata. Nessuna configurazione attiva la apre da
 * sola: chi non l'ha mai toccata la trova sempre ripiegata.
 */
object SectionCollapsePolicy {

    /** Chiave stabile nelle preferenze per lo stato espanso di [section]. */
    fun prefKey(section: CollapsibleSection): String = when (section) {
        CollapsibleSection.ADVANCED -> "section_expanded_service_advanced"
    }

    /**
     * Stato espanso iniziale: [restored] (da `savedInstanceState`, null se
     * assente) vince su [saved] (preferenza scritta al tocco dell'utente,
     * null se assente o corrotta); senza nessuno dei due, ripiegata.
     */
    fun resolve(restored: Boolean?, saved: Boolean?): Boolean = restored ?: saved ?: false

    /** Stato dopo il tocco sul toggle: l'opposto di [expanded]. */
    fun toggle(expanded: Boolean): Boolean = !expanded

    /** Sezione dall'[CollapsibleSection.id] stabile; null se sconosciuto (anche i vecchi id). */
    fun fromId(id: String?): CollapsibleSection? =
        CollapsibleSection.entries.firstOrNull { it.id == id }

    /**
     * Sezioni espanse ripristinate dagli id salvati in
     * `savedInstanceState`: id sconosciuti, vecchi o duplicati ignorati,
     * null o vuoto = nessuna sezione espansa.
     */
    fun parseExpandedIds(ids: Collection<String?>?): Set<CollapsibleSection> =
        ids.orEmpty().mapNotNull { fromId(it) }.toSet()

    /**
     * Sezione da espandere (senza persistere) prima di scroll e focus
     * quando la prima configurazione (Piano N° 57) porta l'utente a una
     * parte della schermata: «App musicale» sta in vista, i permessi stanno
     * dentro «Avanzate» e il passo finale non naviga.
     */
    fun sectionForFirstRunStep(step: FirstRunStep): CollapsibleSection? = when (step) {
        FirstRunStep.APP -> null
        FirstRunStep.PERMISSIONS -> CollapsibleSection.ADVANCED
        FirstRunStep.START -> null
    }
}
