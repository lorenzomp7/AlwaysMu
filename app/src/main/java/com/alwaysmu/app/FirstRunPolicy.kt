package com.alwaysmu.app

/** Passo della prima configurazione (Piano N° 57), in ordine di presentazione. */
enum class FirstRunStep(val position: Int) {
    APP(1),
    PERMISSIONS(2),
    START(3),
}

/**
 * Esito della decisione all'apertura: mostrare la carta, nasconderla perché la
 * configurazione è già stata completata o saltata, oppure nasconderla e
 * segnare completata in silenzio per un utente di una versione precedente
 * ([HIDE_LEGACY_MARK_DONE]).
 */
enum class FirstRunDecision { SHOW, HIDE_DONE, HIDE_LEGACY_MARK_DONE }

/**
 * Prima configurazione (Piano N° 57): carta inline non modale in cima allo
 * scroll di `MainActivity`, in tre passi (app musicale, permessi, avvio).
 * Avanzamento sempre consentito, «Salta» a ogni passo, «Indietro» dal secondo.
 *
 * Decisione pura, senza dipendenze Android (così si testa sulla JVM), presa
 * da uno snapshot all'apertura prima di qualsiasi scrittura delle preferenze:
 * la chiave `first_run_setup_done` in [Prefs] distingue chi non ha mai visto
 * la carta (assente) da chi la sta facendo (false) e da chi l'ha finita o
 * saltata (true). Senza chiave ma con altre preferenze salvate è un utente
 * di una versione precedente: la carta non si mostra e si segna completata in
 * silenzio. Senza chiave e senza nessuna preferenza è una prima
 * installazione (o un utente vecchio che non ha mai salvato niente: la vede
 * una volta sola, poi la chiave resta).
 */
object FirstRunPolicy {

    /**
     * [setupDone] è il valore salvato (null = chiave assente);
     * [hasAnySavedPreference] dice se esiste già qualche preferenza salvata
     * (file dei token delle scorciatoie escluso, vedi [Prefs]).
     * true → nascosta; false → mostrata sempre, qualunque altra preferenza
     * ci sia; null senza preferenze → mostrata; null con preferenze →
     * nascosta da segnare completata in silenzio.
     */
    fun decide(setupDone: Boolean?, hasAnySavedPreference: Boolean): FirstRunDecision = when {
        setupDone == true -> FirstRunDecision.HIDE_DONE
        setupDone == false -> FirstRunDecision.SHOW
        hasAnySavedPreference -> FirstRunDecision.HIDE_LEGACY_MARK_DONE
        else -> FirstRunDecision.SHOW
    }

    /** Passo successivo; all'ultimo resta l'ultimo (il primario lì finisce, non avanza). */
    fun next(step: FirstRunStep): FirstRunStep = when (step) {
        FirstRunStep.APP -> FirstRunStep.PERMISSIONS
        FirstRunStep.PERMISSIONS -> FirstRunStep.START
        FirstRunStep.START -> FirstRunStep.START
    }

    /** Passo precedente; al primo resta il primo («Indietro» lì non si mostra). */
    fun previous(step: FirstRunStep): FirstRunStep = when (step) {
        FirstRunStep.APP -> FirstRunStep.APP
        FirstRunStep.PERMISSIONS -> FirstRunStep.APP
        FirstRunStep.START -> FirstRunStep.PERMISSIONS
    }

    /**
     * Passo ripristinato dal nome salvato in `savedInstanceState`: solo i nomi
     * esatti dell'enum valgono, null o sconosciuto ripartono dal primo passo.
     */
    fun restore(name: String?): FirstRunStep =
        FirstRunStep.entries.firstOrNull { it.name == name } ?: FirstRunStep.APP
}
