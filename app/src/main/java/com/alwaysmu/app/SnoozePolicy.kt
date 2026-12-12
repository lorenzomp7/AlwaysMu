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

    /** Fermate fino a 5 s dopo un'azione di pausa della notifica: pausa data da AlwaysMu (pauseIfPlaying). */
    const val OWN_PAUSE_MS = 5_000L

    /**
     * true se la fermata rilevata a [pendingAtMs] non va confermata come pausa dell'utente: con la
     * pausa «fino alla connessione» attiva, o se segue di al massimo [OWN_PAUSE_MS] un'azione di pausa
     * della notifica ([snoozeActionAtMs], 0 = nessuna): l'ha data AlwaysMu. Una pausa dell'utente
     * durante una pausa a tempo (manuale o automatica) invece si conferma e la allunga ([onUserPause]).
     */
    fun blocksUserPause(untilReconnect: Boolean, snoozeActionAtMs: Long, pendingAtMs: Long): Boolean =
        untilReconnect || (snoozeActionAtMs > 0 && pendingAtMs >= snoozeActionAtMs &&
            pendingAtMs - snoozeActionAtMs <= OWN_PAUSE_MS)

    /** Pausa a tempo: fine (elapsedRealtime) e se è la pausa automatica. */
    data class TimedSnooze(val untilMs: Long, val isAuto: Boolean)

    /**
     * Pausa dell'utente confermata: fine = max(fine attuale se attiva, ora + [minutes]); resta manuale
     * (isAuto = false) se c'era una pausa manuale a tempo attiva, altrimenti è automatica.
     */
    fun onUserPause(currentUntilMs: Long, currentIsAuto: Boolean, nowMs: Long, minutes: Int): TimedSnooze {
        val manualActive = !currentIsAuto && isActive(currentUntilMs, false, nowMs)
        return TimedSnooze(autoSnoozeUntil(currentUntilMs, nowMs, minutes), isAuto = !manualActive)
    }

    /** Fine della pausa automatica: da adesso per [minutes], senza accorciare quella in corso. */
    fun autoSnoozeUntil(currentUntilElapsedMs: Long, nowElapsedMs: Long, minutes: Int): Long =
        maxOf(currentUntilElapsedMs, nowElapsedMs + minutes * 60_000L)

    /**
     * Ingresso in modalità auto (Android Auto): vale come una connessione di cuffie o auto. Conta il
     * passaggio della modalità auto, non il tipo d'uscita: in auto l'A2DP che sparisce (Bluetooth → auto)
     * non è una connessione.
     */
    fun isCarModeEntry(wasCarMode: Boolean, carMode: Boolean): Boolean = !wasCarMode && carMode

    /**
     * All'avvio del servizio con un'uscita esterna già presente: la pausa «fino alla connessione» si
     * toglie se è di un altro boot o, con boot sconosciuto, se il telefono si è appena acceso
     * (al massimo [ConnectGrace.STARTUP_CONNECT_MS]): l'auto si è collegata prima che partisse AlwaysMu.
     */
    fun clearReconnectAtStartup(
        untilReconnect: Boolean, externalPresent: Boolean, elapsedSinceBootMs: Long, savedBoot: Int, currentBoot: Int,
    ): Boolean = untilReconnect && externalPresent && (fromOtherBoot(savedBoot, currentBoot) ||
        (savedBoot < 0 && elapsedSinceBootMs in 0..ConnectGrace.STARTUP_CONNECT_MS))

    /** Pausa salvata più lunga del massimo possibile (es. da un boot precedente): va scartata. */
    fun isStale(untilElapsedMs: Long, nowElapsedMs: Long): Boolean =
        untilElapsedMs - nowElapsedMs > maxOf(LONG_MS, MAX_SNOOZE_MS)

    /** Pausa salvata in un altro boot del telefono (numero negativo = sconosciuto: non si scarta). */
    fun fromOtherBoot(savedBoot: Int, currentBoot: Int): Boolean =
        savedBoot >= 0 && currentBoot >= 0 && savedBoot != currentBoot

    /**
     * Ritardo del prossimo controllo: con una pausa a tempo attiva si controlla alla scadenza
     * (non prima di [minMs], non dopo l'intervallo), altrimenti si segue l'intervallo. Mai un solo
     * controllo lontano: il wake lock (timeout intervallo × 2 + 60 s) scadrebbe prima e a schermo
     * spento la pausa finirebbe in ritardo.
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
     * [alreadySnoozed] = [blocksUserPause] («fino alla connessione» o fermata data da AlwaysMu entro
     * 5 s da un'azione di pausa della notifica).
     * Mai se: pausa automatica disattivata, fermata data da AlwaysMu o pausa «fino alla connessione»,
     * tentativo di avvio in corso, chiamata, uscita non ammessa (es. pausa di AlwaysMu dopo la
     * perdita di cuffie o auto), musica ripartita, evento di uscita vicino ([outputEventNear]),
     * indipendentemente dalla provenienza del segnale e dallo stato dello schermo. [source] e
     * [screenOn] restano parametri espliciti per verificare questa indipendenza nei test.
     * Nelle ore di silenzio ([quiet], Piano N° 16) la pausa automatica è soppressa: una pausa
     * fatta a mano nella fascia non crea nessuna attesa e a fine fascia si ricontrolla come
     * sempre (le pause manuali dalla notifica restano possibili).
     */
    @Suppress("UNUSED_PARAMETER")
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
        quiet: Boolean = false,
    ): Boolean = when {
        quiet -> false
        autoMinutes <= 0 -> false
        alreadySnoozed -> false
        busy -> false
        inCall -> false
        !allowedOutputPresent -> false
        anyMusicPlaying -> false
        outputEventNear(eventAtMs, pendingAtMs, nowMs) -> false
        else -> true
    }
}
