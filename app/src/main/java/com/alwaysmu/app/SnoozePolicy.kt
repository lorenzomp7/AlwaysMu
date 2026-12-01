package com.alwaysmu.app

/** Da dove arriva il segnale di pausa: sessione multimediale (versione completa) o flusso audio. */
enum class PauseSource { SESSION, STREAM }

/**
 * Pausa temporanea (logica pura, testata sulla JVM): «Pausa 15 min», «Pausa 1 h»,
 * «Fino alla connessione» e pausa automatica quando l'utente mette in pausa da sé.
 * Gli istanti sono `SystemClock.elapsedRealtime()`.
 */
object SnoozePolicy {
    const val SHORT_MS = 15 * 60_000L
    const val LONG_MS = 60 * 60_000L
    const val AUTO_DEFAULT_MIN = 10
    const val AUTO_MAX_MIN = 120
    /** Attesa prima di confermare che la musica ferma è una pausa dell'utente. */
    const val CONFIRM_MS = 3_000L
    /**
     * Una fermata vista al massimo 5 s dopo un evento di uscita (noisy, rimozione, fine modalità auto),
     * o seguita da un evento prima della conferma, non è una pausa dell'utente.
     */
    const val NOISY_IGNORE_MS = 5_000L

    /** Pausa a tempo più lunga possibile: oltre questo il valore salvato non è valido. */
    const val MAX_SNOOZE_MS = AUTO_MAX_MIN * 60_000L

    fun isActive(untilElapsedMs: Long, untilReconnect: Boolean, nowElapsedMs: Long): Boolean =
        untilReconnect || nowElapsedMs < untilElapsedMs

    /**
     * true se la pausa attiva è una scelta dell'utente (a tempo dalla notifica o «fino alla
     * connessione»): una fermata in quel momento è stata data da AlwaysMu, non va confermata.
     * La pausa automatica invece non blocca: una nuova pausa dell'utente la rinnova.
     */
    fun blocksUserPause(untilElapsedMs: Long, untilReconnect: Boolean, isAuto: Boolean, nowElapsedMs: Long): Boolean =
        untilReconnect || (!isAuto && isActive(untilElapsedMs, false, nowElapsedMs))

    /** Fine della pausa automatica: da adesso per [minutes], senza accorciare quella in corso. */
    fun autoSnoozeUntil(currentUntilElapsedMs: Long, nowElapsedMs: Long, minutes: Int): Long =
        maxOf(currentUntilElapsedMs, nowElapsedMs + minutes * 60_000L)

    /** Ingresso in modalità auto (Android Auto): vale come una connessione di cuffie o auto. */
    fun isConnectTransition(before: OutputKind, after: OutputKind): Boolean =
        before != OutputKind.CAR && after == OutputKind.CAR

    /** Pausa salvata più lunga del massimo possibile (es. da un boot precedente): va scartata. */
    fun isStale(untilElapsedMs: Long, nowElapsedMs: Long): Boolean =
        untilElapsedMs - nowElapsedMs > maxOf(LONG_MS, MAX_SNOOZE_MS)

    /** Pausa salvata in un altro boot del telefono (numero negativo = sconosciuto: non si scarta). */
    fun fromOtherBoot(savedBoot: Int, currentBoot: Int): Boolean =
        savedBoot >= 0 && currentBoot >= 0 && savedBoot != currentBoot

    /**
     * Ritardo del prossimo controllo: con una pausa a tempo attiva si controlla alla scadenza
     * (non prima di [minMs], non dopo l'intervallo), altrimenti si segue l'intervallo.
     */
    fun nextCheckDelayMs(
        untilElapsedMs: Long, untilReconnect: Boolean, nowElapsedMs: Long, intervalMs: Long, minMs: Long,
    ): Long {
        if (untilReconnect || nowElapsedMs >= untilElapsedMs) return intervalMs
        return minOf(intervalMs, maxOf(minMs, untilElapsedMs - nowElapsedMs))
    }

    /** Alla connessione di cuffie o auto si toglie la pausa «fino alla connessione» e quella automatica. */
    fun clearOnConnect(untilReconnect: Boolean, isAuto: Boolean): Boolean = untilReconnect || isAuto

    fun clampAutoMinutes(v: Int): Int = v.coerceIn(0, AUTO_MAX_MIN)

    /**
     * true se l'ultimo evento di uscita cade tra [NOISY_IGNORE_MS] prima della rilevazione (escluso)
     * e la conferma (inclusa): anche un evento arrivato durante l'attesa della conferma conta.
     */
    fun outputEventNear(eventAtMs: Long, pendingAtMs: Long, nowMs: Long): Boolean =
        eventAtMs > 0 && eventAtMs > pendingAtMs - NOISY_IGNORE_MS && eventAtMs <= nowMs

    /**
     * true se la musica ferma va trattata come pausa voluta dall'utente.
     * [alreadySnoozed] = [blocksUserPause] (pausa manuale o «fino alla connessione»).
     * Mai se: pausa automatica disattivata, pausa già attiva (es. data da AlwaysMu dalla notifica),
     * tentativo di avvio in corso, chiamata, uscita non ammessa (es. pausa di AlwaysMu dopo la
     * perdita di cuffie o auto), musica ripartita, evento di uscita vicino ([outputEventNear]),
     * sessione a schermo spento.
     */
    fun confirmAutoSnooze(
        source: PauseSource,
        autoMinutes: Int,
        alreadySnoozed: Boolean,
        busy: Boolean,
        anyMusicPlaying: Boolean,
        allowedOutputPresent: Boolean,
        inCall: Boolean,
        screenOn: Boolean,
        eventAtMs: Long,
        pendingAtMs: Long,
        nowMs: Long,
    ): Boolean = when {
        autoMinutes <= 0 -> false
        alreadySnoozed -> false
        busy -> false
        inCall -> false
        !allowedOutputPresent -> false
        anyMusicPlaying -> false
        outputEventNear(eventAtMs, pendingAtMs, nowMs) -> false
        source == PauseSource.SESSION && !screenOn -> false
        else -> true
    }
}
