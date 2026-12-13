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
 * Effetto di una scorciatoia riconosciuta: cosa fa [MainActivity]. [START_SERVICE] è «Controlla
 * ora» a servizio fermo: passa dall'avvio dell'interfaccia (`startServiceFromUi`), che chiede il
 * permesso delle notifiche come il pulsante Avvia.
 */
enum class ShortcutEffect { CHECK_NOW, START_SERVICE, SNOOZE_60, STOP_SERVICE }

/** Esito della decisione su un'azione arrivata a [MainActivity] (Piano N° 64). */
sealed interface ShortcutDecision {

    /** Azione riconosciuta: esegui [effect]. */
    data class Execute(val action: ShortcutAction, val effect: ShortcutEffect) : ShortcutDecision

    /** Nessuna azione di scorciatoia (apertura normale o azione sconosciuta): nessun effetto. */
    data object Reject : ShortcutDecision

    /**
     * Scorciatoia riconosciuta che non fa nulla: prima configurazione non finita (qualunque
     * azione), oppure «Pausa 1 ora» con il servizio fermo (non lo accende per metterlo in pausa).
     */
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
     * Decisione prima di ogni effetto. Le scorciatoie statiche esistono subito dopo
     * l'installazione: finché la prima configurazione non è finita ([setupDone] false) nessuna fa
     * nulla ([ShortcutDecision.NoOp]). Dopo: «Pausa 1 ora» con il servizio fermo ([enabled]
     * false) non fa nulla; «Controlla ora» a servizio fermo avvia il controllo come il pulsante
     * Avvia ([ShortcutEffect.START_SERVICE], con la richiesta del permesso delle notifiche), a
     * servizio attivo controlla subito; «Ferma» ferma (da fermo resta fermo).
     */
    fun decide(intentAction: String?, enabled: Boolean, setupDone: Boolean = true): ShortcutDecision {
        val action = parse(intentAction) ?: return ShortcutDecision.Reject
        if (!setupDone) return ShortcutDecision.NoOp(action)
        if (action == ShortcutAction.PAUSE_1H && !enabled) return ShortcutDecision.NoOp(action)
        if (action == ShortcutAction.CHECK_NOW && !enabled) {
            return ShortcutDecision.Execute(action, ShortcutEffect.START_SERVICE)
        }
        return ShortcutDecision.Execute(action, effectOf(action))
    }
}
