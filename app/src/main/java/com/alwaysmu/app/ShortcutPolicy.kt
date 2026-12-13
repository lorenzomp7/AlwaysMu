package com.alwaysmu.app

/**
 * Azioni delle scorciatoie dinamiche del launcher (Piano N° 64), in ordine di
 * [rank]: «Controlla ora · Pausa 1 ora · Ferma». Gli [id] sono stabili (li usa
 * Android per riconoscere le scorciatoie già pubblicate o salvate sulla
 * schermata Home) e non vanno mai rinominati.
 */
enum class ShortcutAction(val id: String, val rank: Int) {
    CONTROLLA_ORA("controlla_ora", 0),
    PAUSA_1H("pausa_1h", 1),
    FERMA("ferma", 2),
}

/** Effetto di una scorciatoia riconosciuta: cosa deve fare [ShortcutActivity]. */
enum class ShortcutEffect { CHECK_NOW, SNOOZE_60, STOP_SERVICE }

/** Esito della decisione su una scorciatoia (Piano N° 64). */
sealed interface ShortcutDecision {

    /** Azione riconosciuta: esegui [effect]. */
    data class Execute(val action: ShortcutAction, val effect: ShortcutEffect) : ShortcutDecision

    /** Azione sconosciuta o mancante (anche le vecchie «avvia» e «pausa_15»): nessun effetto. */
    data object Reject : ShortcutDecision

    /**
     * Niente da fare: «Pausa 1 ora» con il servizio fermo. Non deve
     * accendere il servizio solo per metterlo in pausa.
     */
    data class NoOp(val action: ShortcutAction) : ShortcutDecision
}

/**
 * Scorciatoie dinamiche del launcher (Piano N° 64), logica pura testata sulla
 * JVM: le chiamate Android (ShortcutManager, intent, servizio) stanno in
 * [ShortcutPublisher] e [ShortcutActivity].
 *
 * Niente token: il trampolino [ShortcutActivity] non è esportato, quindi lo
 * avviano solo AlwaysMu e il launcher per conto delle scorciatoie pubblicate
 * da AlwaysMu. Le scorciatoie restano dinamiche (non statiche in
 * `shortcuts.xml`) e puntano al trampolino, che si chiude subito.
 */
object ShortcutPolicy {

    /**
     * Id delle scorciatoie della versione precedente (Avvia, Pausa 15 min):
     * si tolgono dalle dinamiche e, se salvate sulla schermata Home, si
     * disattivano con un messaggio.
     */
    val RETIRED_IDS: List<String> = listOf("avvia", "pausa_15")

    /** Azione dall'[ShortcutAction.id] ricevuto, null se sconosciuta o mancante. */
    fun parse(id: String?): ShortcutAction? =
        ShortcutAction.entries.firstOrNull { it.id == id }

    /** Effetto di ogni azione. */
    fun effectOf(action: ShortcutAction): ShortcutEffect = when (action) {
        ShortcutAction.CONTROLLA_ORA -> ShortcutEffect.CHECK_NOW
        ShortcutAction.PAUSA_1H -> ShortcutEffect.SNOOZE_60
        ShortcutAction.FERMA -> ShortcutEffect.STOP_SERVICE
    }

    /**
     * Decisione prima di ogni effetto: si risolve l'azione e solo dopo si
     * guarda lo stato. «Pausa 1 ora» con il servizio fermo ([enabled]
     * false) è un [ShortcutDecision.NoOp]: la pausa non deve accendere il
     * servizio. «Controlla ora» vale anche da fermo (accende il servizio
     * come il pulsante dell'app), «Ferma» lo lascia fermo; le guardie
     * esistenti (chiamata, ore di silenzio, «chiedi alla connessione»)
     * restano quelle del servizio: nessuna scorciatoia le salta.
     */
    fun decide(actionId: String?, enabled: Boolean): ShortcutDecision {
        val action = parse(actionId) ?: return ShortcutDecision.Reject
        if (action == ShortcutAction.PAUSA_1H && !enabled) return ShortcutDecision.NoOp(action)
        return ShortcutDecision.Execute(action, effectOf(action))
    }

    /**
     * Prime [maxCount] azioni in ordine di rank: alcuni launcher accettano
     * meno scorciatoie delle tre pubblicate ([ShortcutPublisher] passa il
     * massimo di Android), e un massimo nullo o negativo non pubblica niente.
     */
    fun truncate(actions: List<ShortcutAction>, maxCount: Int): List<ShortcutAction> =
        actions.sortedBy { it.rank }.take(maxCount.coerceAtLeast(0))
}
