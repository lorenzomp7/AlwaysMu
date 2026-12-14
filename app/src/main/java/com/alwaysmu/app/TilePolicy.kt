package com.alwaysmu.app

/** Faccia del riquadro delle impostazioni rapide (Piano N° 32): cosa mostra il tile. */
enum class TileFace { SPENTO, ATTIVO, PAUSA_A_TEMPO, PAUSA_CONNESSIONE, SILENZIO }

/**
 * Cosa mostra il tile: [face], se il tile è «acceso» ([active], stato attivo di Android:
 * il servizio è abilitato anche in pausa o nelle ore di silenzio, perché riprenderà da sé)
 * e, per la pausa a tempo e il silenzio, l'istante di fine in ora reale ([untilWallMs],
 * null se non c'è o non è noto).
 */
data class TileView(val face: TileFace, val active: Boolean, val untilWallMs: Long?)

/** Cosa fa un tocco sul tile: come il pulsante Avvia/Ferma di [MainActivity]. */
enum class TileClickAction { START, STOP }

/**
 * Riquadro delle impostazioni rapide (Piano N° 32), logica pura testata sulla JVM:
 * le chiamate Android (TileService, preferenze, orologi) stanno in [AlwaysMuTileService].
 * I nomi delle chiavi sono i `const val` di [Prefs], sostituiti a tempo di compilazione,
 * quindi nessun riferimento a classi Android.
 */
object TilePolicy {

    /**
     * Vista del tile dallo stato salvato. Servizio spento: [TileFace.SPENTO] qualunque
     * pausa o fascia resti salvata. Acceso: prima la pausa temporanea (a tempo o fino
     * alla connessione), poi le ore di silenzio, altrimenti [TileFace.ATTIVO]. Solo la
     * pausa a tempo scaduta, più lunga del possibile ([SnoozePolicy.isStale]) o salvata
     * in un altro boot del telefono ([SnoozePolicy.fromOtherBoot]) non vale più e si
     * ignora, come nel servizio (`dropStaleSnooze` tocca solo quella); con boot
     * sconosciuto (-1) resta valida. La pausa fino alla connessione invece sopravvive
     * al riavvio: anche di un altro boot resta [TileFace.PAUSA_CONNESSIONE] e vince sul
     * silenzio (il servizio la toglie all'avvio solo se un'uscita esterna è già presente,
     * [SnoozePolicy.clearReconnectAtStartup]). La fine della pausa a tempo, salvata in
     * `elapsedRealtime`, si riporta in ora reale con lo scarto tra
     * i due orologi adesso; quella del silenzio è già in ora reale ([quietNextMs]).
     */
    fun view(
        enabled: Boolean,
        snoozeUntilElapsed: Long,
        snoozeReconnect: Boolean,
        snoozeBoot: Int,
        currentBoot: Int,
        nowElapsed: Long,
        nowWall: Long,
        quiet: Boolean,
        quietNextMs: Long?,
    ): TileView {
        if (!enabled) return TileView(TileFace.SPENTO, active = false, untilWallMs = null)
        // Fino alla connessione: il boot salvato non conta, sopravvive al riavvio.
        if (snoozeReconnect) {
            return TileView(TileFace.PAUSA_CONNESSIONE, active = true, untilWallMs = null)
        }
        if (!SnoozePolicy.fromOtherBoot(snoozeBoot, currentBoot) &&
            nowElapsed < snoozeUntilElapsed &&
            !SnoozePolicy.isStale(snoozeUntilElapsed, nowElapsed)
        ) {
            return TileView(
                TileFace.PAUSA_A_TEMPO,
                active = true,
                untilWallMs = nowWall + (snoozeUntilElapsed - nowElapsed),
            )
        }
        if (quiet) {
            return TileView(
                TileFace.SILENZIO,
                active = true,
                untilWallMs = quietNextMs?.takeIf { it > nowWall },
            )
        }
        return TileView(TileFace.ATTIVO, active = true, untilWallMs = null)
    }

    /**
     * Tocco sul tile, come il pulsante di [MainActivity]: da spento avvia (togliendo le
     * pause temporanee), da acceso ferma — anche in pausa temporanea o nelle ore di
     * silenzio: il tocco non «riprende» né salta la fascia, spegne il servizio.
     */
    fun clickAction(view: TileView): TileClickAction =
        if (view.face == TileFace.SPENTO) TileClickAction.START else TileClickAction.STOP

    /**
     * true se la chiave di preferenza cambiata può cambiare la faccia del tile:
     * acceso/spento, pausa temporanea, ore di silenzio e ultimo stato (il servizio lo
     * riscrive a ogni controllo, così il tile si riallinea anche quando scade una pausa
     * o finisce la fascia senza che nessuna chiave «vera» cambi). Null (file ripulito)
     * conta come rilevante: si rilegge tutto.
     */
    fun isRelevantKey(key: String?): Boolean = key == null ||
        key == Prefs.KEY_ENABLED || key == Prefs.KEY_STATUS ||
        key.startsWith("snooze_") || key.startsWith("quiet_hours_")
}
