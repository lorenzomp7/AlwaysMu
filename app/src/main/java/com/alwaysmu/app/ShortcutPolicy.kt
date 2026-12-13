package com.alwaysmu.app

/**
 * Scorciatoie statiche del launcher (Piano N° 64, `res/xml/shortcuts.xml`), in ordine di
 * [rank]: «Controlla ora · Pausa 1 ora · Ferma». Ognuna apre [MainActivity] con l'azione
 * [action]; [id] è quello della scorciatoia nel file xml (stabile, mai rinominato).
 */
enum class ShortcutAction(val id: String, val action: String, val rank: Int) {
    CHECK_NOW("check_now", "com.alwaysmu.app.shortcut.CHECK_NOW", 0),
    PAUSE_1H("pause_1h", "com.alwaysmu.app.shortcut.PAUSE_1H", 1),
    STOP("stop", "com.alwaysmu.app.shortcut.STOP", 2),
}

/** Effetto di una scorciatoia riconosciuta: cosa fa [MainActivity]. */
enum class ShortcutEffect { CHECK_NOW, SNOOZE_60, STOP_SERVICE }

/** Esito della decisione su un'azione arrivata a [MainActivity] (Piano N° 64). */
sealed interface ShortcutDecision {

    /** Azione riconosciuta: esegui [effect]. */
    data class Execute(val action: ShortcutAction, val effect: ShortcutEffect) : ShortcutDecision

    /** Nessuna azione di scorciatoia (apertura normale o azione sconosciuta): nessun effetto. */
    data object Reject : ShortcutDecision

    /** «Pausa 1 ora» con il servizio fermo: non fa nulla, non accende il servizio per metterlo in pausa. */
    data class NoOp(val action: ShortcutAction) : ShortcutDecision
}

/**
 * Logica pura delle scorciatoie (Piano N° 64), testata sulla JVM. [MainActivity] è esportata:
 * anche un'altra app può mandarle queste azioni, e Lorenzo lo accetta; gli effetti sono gli
 * stessi dei comandi dell'app e le guardie del servizio (chiamata, ore di silenzio, «chiedi alla
 * connessione») restano quelle di sempre.
 */
object ShortcutPolicy {

    /**
     * Id delle scorciatoie dinamiche delle versioni precedenti (Avvia, Pausa 15 min e le tre
     * dinamiche della #64 con i token): all'aggiornamento si tolgono e, se salvate sulla Home,
     * si disattivano con un messaggio ([LegacyShortcuts]). Mai uguali agli [ShortcutAction.id].
     */
    val RETIRED_IDS: List<String> = listOf("avvia", "pausa_15", "controlla_ora", "pausa_1h", "ferma")

    /** Azione da quella dell'intent, null se sconosciuta o mancante. */
    fun parse(intentAction: String?): ShortcutAction? =
        ShortcutAction.entries.firstOrNull { it.action == intentAction }

    /** Effetto di ogni azione. */
    fun effectOf(action: ShortcutAction): ShortcutEffect = when (action) {
        ShortcutAction.CHECK_NOW -> ShortcutEffect.CHECK_NOW
        ShortcutAction.PAUSE_1H -> ShortcutEffect.SNOOZE_60
        ShortcutAction.STOP -> ShortcutEffect.STOP_SERVICE
    }

    /**
     * Decisione prima di ogni effetto: «Pausa 1 ora» con il servizio fermo ([enabled] false) è un
     * [ShortcutDecision.NoOp]; «Controlla ora» vale anche da fermo (avvia il controllo, come la
     * scorciatoia di prima); «Ferma» lo lascia fermo.
     */
    fun decide(intentAction: String?, enabled: Boolean): ShortcutDecision {
        val action = parse(intentAction) ?: return ShortcutDecision.Reject
        if (action == ShortcutAction.PAUSE_1H && !enabled) return ShortcutDecision.NoOp(action)
        return ShortcutDecision.Execute(action, effectOf(action))
    }
}
