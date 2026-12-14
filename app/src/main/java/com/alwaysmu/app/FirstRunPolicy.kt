package com.alwaysmu.app

/** Passo della prima configurazione (Piano N° 57), in ordine di presentazione. */
enum class FirstRunStep(val position: Int) {
    APP(1),
    PERMISSIONS(2),
    START(3),
}

/**
 * Esito della decisione all'apertura: mostrare la guida, nasconderla perché la
 * configurazione è già stata completata o rimandata, oppure nasconderla e
 * segnare completata in silenzio per un utente di una versione precedente
 * ([HIDE_LEGACY_MARK_DONE]).
 */
enum class FirstRunDecision { SHOW, HIDE_DONE, HIDE_LEGACY_MARK_DONE }

/** Cosa fa il pulsante principale della guida a un dato passo (Piano N° 57). */
enum class FirstRunPrimary { NEXT, START, DONE }

/**
 * Prima configurazione (Piano N° 57): `FirstRunActivity`, tre schermate (app
 * musicale, permessi, avvio) con pulsante fisso in basso. Avanzamento sempre
 * consentito, «Più tardi» a ogni passo, «Indietro» dal secondo; dal primo
 * chiude la guida senza segnarla.
 *
 * Decisione pura, senza dipendenze Android (così si testa sulla JVM), presa
 * da uno snapshot all'apertura prima di qualsiasi scrittura delle preferenze:
 * la chiave `first_run_setup_done` in [Prefs] distingue chi non ha mai visto
 * la guida (assente) da chi la sta facendo (false) e da chi l'ha finita o
 * rimandata (true). Senza chiave ma con altre preferenze salvate è un utente
 * di una versione precedente: la guida non si mostra e si segna completata in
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

    /** Passo precedente; al primo null: la guida si chiude senza segnarla (D3). */
    fun back(step: FirstRunStep): FirstRunStep? = when (step) {
        FirstRunStep.APP -> null
        FirstRunStep.PERMISSIONS -> FirstRunStep.APP
        FirstRunStep.START -> FirstRunStep.PERMISSIONS
    }

    /** Il pulsante «Indietro» si mostra dal secondo passo. */
    fun showBack(step: FirstRunStep): Boolean = step != FirstRunStep.APP

    /** La guida si apre solo se la decisione è «mostra» e non si sta ripristinando la schermata. */
    fun shouldLaunch(decision: FirstRunDecision, restoring: Boolean): Boolean =
        decision == FirstRunDecision.SHOW && !restoring

    /**
     * Pulsante principale: ai primi due passi «Continua»; all'ultimo «Avvia
     * AlwaysMu», oppure «Fatto» se il servizio è già attivo.
     */
    fun primary(step: FirstRunStep, serviceEnabled: Boolean): FirstRunPrimary = when (step) {
        FirstRunStep.APP, FirstRunStep.PERMISSIONS -> FirstRunPrimary.NEXT
        FirstRunStep.START -> if (serviceEnabled) FirstRunPrimary.DONE else FirstRunPrimary.START
    }

    /**
     * Passo ripristinato dal nome salvato in `savedInstanceState`: solo i nomi
     * esatti dell'enum valgono, null o sconosciuto ripartono dal primo passo.
     */
    fun restore(name: String?): FirstRunStep =
        FirstRunStep.entries.firstOrNull { it.name == name } ?: FirstRunStep.APP
}
