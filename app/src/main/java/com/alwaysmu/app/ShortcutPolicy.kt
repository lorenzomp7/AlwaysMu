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

/**
 * Effetto di una scorciatoia riconosciuta: cosa fa [MainActivity]. «Controlla ora» agisce solo a
 * servizio attivo: da fermo non lo accende (D-64a) e lo dice con un [ShortcutNotice].
 */
enum class ShortcutEffect { CHECK_NOW, SNOOZE_60, STOP_SERVICE }

/**
 * Motivo dell'avviso breve quando una scorciatoia riconosciuta non fa nulla (D-64b, aggiunta
 * non prevista dall'Excel).
 */
enum class ShortcutNotice { SETUP_NOT_DONE, SERVICE_STOPPED }

/** Esito della decisione su un'azione arrivata a [MainActivity] (Piano N° 64). */
sealed interface ShortcutDecision {

    /** Azione riconosciuta: esegui [effect]. */
    data class Execute(val action: ShortcutAction, val effect: ShortcutEffect) : ShortcutDecision

    /** Nessuna azione di scorciatoia (apertura normale o azione sconosciuta): nessun effetto. */
    data object Reject : ShortcutDecision

    /**
     * Scorciatoia riconosciuta che non fa nulla, con il motivo [notice]: prima configurazione non
     * finita (qualunque azione), oppure «Controlla ora» e «Pausa 1 ora» con il servizio fermo.
     */
    data class NoOp(val action: ShortcutAction, val notice: ShortcutNotice) : ShortcutDecision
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
     * Decisione prima di ogni effetto. Le scorciatoie statiche esistono subito dopo
     * l'installazione: finché la prima configurazione non è finita ([setupDone] false) nessuna fa
     * nulla ([ShortcutNotice.SETUP_NOT_DONE], che prevale sul servizio fermo). Dopo: con il
     * servizio fermo ([enabled] false) «Controlla ora» e «Pausa 1 ora» non fanno nulla
     * ([ShortcutNotice.SERVICE_STOPPED]) e non accendono il servizio; «Ferma» ferma sempre.
     */
    fun decide(intentAction: String?, enabled: Boolean, setupDone: Boolean = true): ShortcutDecision {
        val action = parse(intentAction) ?: return ShortcutDecision.Reject
        if (!setupDone) return ShortcutDecision.NoOp(action, ShortcutNotice.SETUP_NOT_DONE)
        if (!enabled && action != ShortcutAction.STOP) {
            return ShortcutDecision.NoOp(action, ShortcutNotice.SERVICE_STOPPED)
        }
        return ShortcutDecision.Execute(action, effectOf(action))
    }

    /** Avviso da mostrare; null se la scorciatoia agisce o se non è una scorciatoia. */
    fun noticeOf(decision: ShortcutDecision): ShortcutNotice? = (decision as? ShortcutDecision.NoOp)?.notice

    /** Avviso dall'extra della guida (nome esatto dell'enum), null se assente o sconosciuto. */
    fun parseNotice(name: String?): ShortcutNotice? = ShortcutNotice.entries.firstOrNull { it.name == name }
}

/** Testo di ogni avviso: la scelta del messaggio sta qui, testata sulla JVM. */
val ShortcutNotice.messageRes: Int
    get() = when (this) {
        ShortcutNotice.SETUP_NOT_DONE -> R.string.shortcut_notice_setup
        ShortcutNotice.SERVICE_STOPPED -> R.string.shortcut_notice_stopped
    }
