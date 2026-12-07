package com.alwaysmu.app

/**
 * Perché il servizio è partito (Piano N° 37): dall'app o dalla notifica, dopo il boot, dopo un
 * aggiornamento dell'app o riavviato da Android (START_STICKY, intent nullo). [code] va nell'extra
 * dell'intent di avvio.
 */
enum class StartReason(val code: String) {
    USER("user"), BOOT("boot"), UPDATE("update"), RESTART("restart");

    companion object {
        private const val ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"
        private const val ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"

        /** Intent nullo (riavvio START_STICKY) → RESTART; extra mancante o sconosciuto → USER. */
        fun parse(raw: String?, intentPresent: Boolean): StartReason {
            if (!intentPresent) return RESTART
            return entries.firstOrNull { it.code == raw } ?: USER
        }

        /** Azione del broadcast ricevuto da BootReceiver; null per ogni altra azione. */
        fun forBroadcast(action: String?): StartReason? = when (action) {
            ACTION_BOOT_COMPLETED -> BOOT
            ACTION_MY_PACKAGE_REPLACED -> UPDATE
            else -> null
        }
    }
}

/**
 * Attesa all'avvio del servizio (Piano N° 37), con due fini separate (elapsedRealtime, 0 = nessuna):
 * - [bootUntilMs]: dopo il boot 12 s, così il telefono si assesta e l'autoradio o l'app che riprende
 *   da sola partono senza contesa; solo in memoria, nessuna connessione la toglie;
 * - [updateUntilMs]: dopo un aggiornamento un intervallo intero, così installare una versione nuova
 *   non apre l'app; una connessione vera la toglie; il servizio la salva col numero di boot
 *   ([restoreUpdate]), così sopravvive a un riavvio del servizio.
 * Nessun avvio della musica fino alla fine più lontana ([untilMs]); il motivo dello stato è quello
 * della fine più lontana ([reason]).
 */
data class StartupHold(val bootUntilMs: Long = 0L, val updateUntilMs: Long = 0L) {

    /** Fine più lontana delle due. */
    val untilMs: Long get() = maxOf(bootUntilMs, updateUntilMs)

    /** Motivo della fine più lontana (a pari fine l'aggiornamento); null senza nessuna fine. */
    val reason: StartReason?
        get() = when {
            untilMs <= 0L -> null
            updateUntilMs >= bootUntilMs -> StartReason.UPDATE
            else -> StartReason.BOOT
        }

    companion object {
        const val BOOT_GRACE_MS = 12_000L

        /**
         * BOOT: fine del boot = max(attuale, ora + 12 s); UPDATE: fine dell'aggiornamento =
         * max(attuale, ora + intervallo), invariata con un intervallo ≤ 0; USER: nessuna attesa
         * (l'utente ha chiesto di controllare); RESTART: invariata. Le somme si fermano a Long.MAX_VALUE.
         */
        fun onStart(current: StartupHold, reason: StartReason, nowMs: Long, intervalMs: Long): StartupHold =
            when (reason) {
                StartReason.USER -> StartupHold()
                StartReason.RESTART -> current
                StartReason.BOOT ->
                    current.copy(bootUntilMs = maxOf(current.bootUntilMs, plus(nowMs, BOOT_GRACE_MS)))
                StartReason.UPDATE ->
                    if (intervalMs <= 0L) current
                    else current.copy(updateUntilMs = maxOf(current.updateUntilMs, plus(nowMs, intervalMs)))
            }

        /** [a] + [b] con [b] ≥ 0, fermata a Long.MAX_VALUE. */
        private fun plus(a: Long, b: Long): Long = if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

        /** Millisecondi che restano fino a [untilMs] (0 = nessuna attesa o attesa finita). */
        fun remainingMs(h: StartupHold, nowMs: Long): Long = left(h.untilMs, nowMs)

        /**
         * Millisecondi che restano della sola attesa di [reason] (BOOT o UPDATE; per gli altri motivi
         * l'attesa complessiva): la riga HOLD del registro dice quella del motivo appena arrivato.
         */
        fun remainingFor(h: StartupHold, reason: StartReason, nowMs: Long): Long = when (reason) {
            StartReason.BOOT -> left(h.bootUntilMs, nowMs)
            StartReason.UPDATE -> left(h.updateUntilMs, nowMs)
            else -> remainingMs(h, nowMs)
        }

        private fun left(untilMs: Long, nowMs: Long): Long {
            if (untilMs <= 0L || nowMs >= untilMs) return 0L
            val d = untilMs - nowMs
            // Ora molto negativa (mai con elapsedRealtime): la differenza trabocca, l'attesa resta piena.
            return if (d < 0L) Long.MAX_VALUE else d
        }

        /**
         * Connessione vera di cuffie o auto (o ingresso in modalità auto) che toglie le pause alla
         * connessione: toglie solo l'attesa dell'aggiornamento; quella del boot resta.
         */
        fun onConnect(h: StartupHold): StartupHold = h.copy(updateUntilMs = 0L)

        /**
         * Fine dell'attesa dell'aggiornamento salvata, riletta all'avvio del servizio: vale solo se dello
         * stesso boot (numero di boot sconosciuto, -1, → scartata: dopo un riavvio del telefono l'orologio
         * riparte e una fine «nel futuro» non si distingue), ancora da venire e non più lontana di
         * [maxHoldMs] (un intervallo massimo). Altrimenti 0.
         */
        fun restoreUpdate(savedUntilMs: Long, savedBoot: Int, currentBoot: Int, nowMs: Long, maxHoldMs: Long): Long {
            if (savedUntilMs <= 0L || savedUntilMs <= nowMs) return 0L
            if (savedBoot < 0 || currentBoot < 0 || savedBoot != currentBoot) return 0L
            if (left(savedUntilMs, nowMs) > maxHoldMs) return 0L
            return savedUntilMs
        }
    }
}

/** Perché non si avvia adesso, controllato dopo la finestra di tolleranza. */
enum class StartBlock { NONE, STARTUP, BACKOFF }

/** Ultimo cancello prima dell'avvio: attesa all'avvio, poi attesa tra i tentativi. */
object StartGate {
    /** STARTUP ha la precedenza; [bypassRetry] ignora solo l'attesa tra i tentativi. */
    fun block(startupLeftMs: Long, retryLeftMs: Long, bypassRetry: Boolean): StartBlock = when {
        startupLeftMs > 0L -> StartBlock.STARTUP
        !bypassRetry && retryLeftMs > 0L -> StartBlock.BACKOFF
        else -> StartBlock.NONE
    }

    /** Ricontrollo alla fine dell'attesa se arriva prima del controllo previsto (almeno 1 s). */
    fun recheckDelayMs(plannedMs: Long, leftMs: Long): Long = minOf(plannedMs, maxOf(leftMs, 1_000L))
}
