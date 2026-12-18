package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [QuietAndSnoozeAlarms] (Piano N° 69, passo 6.3):
 * dispositivo attivo, impostazioni, pausa salvata, ora e fuso, impostazioni efficaci, scarto
 * della pausa stantia, chiamate ad AlarmManager (con i PendingIntent del servizio) e registro.
 * Nei test è un finto.
 */
interface QuietAndSnoozeAlarmsHost {
    val activeKey: DeviceKey?

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    /** `prefs.quietSchedule`. */
    val quietSchedule: QuietSchedule

    /** `prefs.snoozeUntil` e `prefs.snoozeUntilReconnect`. */
    val snoozeUntil: Long
    val snoozeUntilReconnect: Boolean

    /** `ZoneId.systemDefault()`. */
    val zone: java.time.ZoneId

    /** `System.currentTimeMillis()`. */
    fun currentTimeMillis(): Long

    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun dropStaleSnooze(now: Long)

    /** Programma (o, con null, cancella) l'allarme di transizione: RTC_WAKEUP inesatto. */
    fun programQuietAlarm(next: Long?)

    /** `getSystemService(AlarmManager::class.java)?.cancel(quietPendingIntent())`. */
    fun cancelQuietAlarmIntent()

    /** Programma (o, con null, cancella) l'allarme di fine pausa: ELAPSED_REALTIME_WAKEUP inesatto. */
    fun programSnoozeAlarm(next: Long?)

    /** `getSystemService(AlarmManager::class.java)?.cancel(snoozePendingIntent())`. */
    fun cancelSnoozeAlarmIntent()

    fun log(type: LogType, pkg: String, detail: String, value: Long)
}

/**
 * Fasce di silenzio (Piano N° 16) e allarme di fine pausa (Piano N° 18), tolti da
 * `MusicWatchdogService` (Piano N° 69, passo 6.3): codice spostato senza cambiare i corpi, senza
 * dipendenze Android. Le chiamate ad AlarmManager e i PendingIntent restano nel servizio, dietro
 * [QuietAndSnoozeAlarmsHost].
 */
class QuietAndSnoozeAlarms(
    private val clock: Clock,
    private val host: QuietAndSnoozeAlarmsHost,
) {

    private fun log(type: LogType, pkg: String = "", detail: String = "", value: Long = 0L) =
        host.log(type, pkg, detail, value)

    /**
     * Ore di silenzio (Piano N° 16): istante dell'allarme di transizione programmato
     * ([QuietHoursPolicy.ALARM_UNKNOWN_MS] = non ancora deciso in questa istanza o
     * allarme già consegnato, null = nessuno) e ultimo stato visto dal controllo
     * (null = non ancora visto in questa istanza), per la riga QUIET solo ai cambi
     * osservati. Lo stato si rilegge fresco a ogni uso ([quietStateNow]), mai in cache.
     */
    var quietAlarmAtMs: Long? = QuietHoursPolicy.ALARM_UNKNOWN_MS
    var lastQuiet: Boolean? = null
        private set

    /**
     * Pausa a tempo (Piano N° 18): istante (elapsedRealtime) dell'allarme di fine pausa
     * programmato ([SnoozePolicy.ALARM_UNKNOWN_MS] = non ancora deciso in questa istanza
     * o allarme già consegnato, null = nessuno). Si allinea solo in [syncSnoozeAlarm].
     */
    var snoozeAlarmAtMs: Long? = SnoozePolicy.ALARM_UNKNOWN_MS

    /**
     * Stato fresco dell'elenco di fasce: ora reale e fuso di sistema riletti a ogni chiamata,
     * mai in cache; il prossimo cambio unisce le fasce che si toccano (fine e allarme).
     */
    fun quietStateNow(): QuietState =
        QuietHoursPolicy.state(host.quietSchedule, host.currentTimeMillis(), host.zone)

    /** true se adesso le ore di silenzio valgono sul dispositivo attivo (lettura fresca). */
    fun isQuietNow(): Boolean = isQuietFor(host.activeKey)

    /**
     * Ore di silenzio per [key] (Piano N° 16): nella fascia (lettura fresca, come
     * [quietStateNow]) e il dispositivo non ha «Ignora le ore di silenzio» (AMDEV8).
     */
    fun isQuietFor(key: DeviceKey?): Boolean = QuietHoursPolicy.appliesTo(
        QuietHoursPolicy.isQuiet(host.quietSchedule, host.currentTimeMillis(), host.zone),
        host.effectiveFor(key).ignoreQuietHours,
    )

    /**
     * Ore di silenzio in testa al controllo (righe di `runCheck` spostate qui): stato fresco, riga
     * QUIET solo ai cambi osservati (il primo controllo dell'istanza inizializza lo stato senza
     * riga), allarme alla prossima transizione. Restituisce lo stato letto.
     */
    fun observeQuietOnCheck(): QuietState {
        val quietState = quietStateNow()
        QuietHoursPolicy.transitionLogDetail(lastQuiet, quietState.quiet)?.let {
            log(LogType.QUIET, detail = it)
        }
        lastQuiet = quietState.quiet
        scheduleQuietAlarm(quietState)
        return quietState
    }

    /**
     * Allarme alla prossima transizione (inizio o fine fascia): inesatto ma con risveglio
     * ([AlarmManager.setAndAllowWhileIdle] su RTC_WAKEUP, nessun permesso di allarme esatto),
     * così in silenzio non servono controlli periodici né wake lock. Si riprogramma solo se
     * l'istante cambia o lo stato è sconosciuto (mai deciso, o allarme già consegnato e
     * consumato: vedi [QuietHoursPolicy.shouldProgramAlarm]); fascia spenta o controllo
     * fermo: nessun allarme.
     */
    fun scheduleQuietAlarm(state: QuietState) {
        val next = if (host.serviceEnabled) state.nextTransitionMs else null
        if (!QuietHoursPolicy.shouldProgramAlarm(quietAlarmAtMs, next)) return
        host.programQuietAlarm(next)
        quietAlarmAtMs = next
    }

    /** Nessun allarme di transizione: «Ferma», distruzione del servizio, allarme a controllo fermo. */
    fun cancelQuietAlarm() {
        host.cancelQuietAlarmIntent()
        quietAlarmAtMs = null
    }

    /**
     * Unico punto di armamento dell'allarme di fine pausa a tempo (Piano N° 18),
     * idempotente: allinea l'allarme programmato alla scadenza salvata
     * ([SnoozePolicy.alarmAtMs]) e lo (ri)programma o cancella solo se l'istante
     * cambia o lo stato è sconosciuto ([SnoozePolicy.shouldRearm]). Allarme inesatto
     * ma con risveglio ([AlarmManager.setAndAllowWhileIdle] su
     * ELAPSED_REALTIME_WAKEUP, la stessa base della scadenza salvata, nessun permesso
     * di allarme esatto): può arrivare in ritardo in Doze, mai in anticipo sulla
     * scadenza. Prima scarta una pausa stantia o di un altro boot
     * ([dropStaleSnooze]), così non si arma mai una scadenza non valida. Lo chiamano
     * pausa manuale e automatica, «Riprendi», «fino alla connessione», fine pausa
     * alla connessione, avvio del servizio e ogni controllo (consegna compresa: se
     * la pausa si è allungata riarma invece di avviare). true se l'allarme è armato
     * alla scadenza attiva.
     */
    fun syncSnoozeAlarm(now: Long = clock.elapsedRealtime()): Boolean {
        host.dropStaleSnooze(now)
        val next = SnoozePolicy.alarmAtMs(host.snoozeUntil, host.snoozeUntilReconnect, now)
        if (SnoozePolicy.shouldRearm(snoozeAlarmAtMs, next)) {
            host.programSnoozeAlarm(next)
            snoozeAlarmAtMs = next
        }
        return SnoozePolicy.isAlarmArmed(snoozeAlarmAtMs, host.snoozeUntil, host.snoozeUntilReconnect, now)
    }

    /** Nessun allarme di fine pausa: «Ferma», distruzione del servizio, allarme a controllo fermo. */
    fun cancelSnoozeAlarm() {
        host.cancelSnoozeAlarmIntent()
        snoozeAlarmAtMs = null
    }
}
