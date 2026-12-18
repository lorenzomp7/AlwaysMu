package com.alwaysmu.app

import java.time.ZoneId

/**
 * Host finto di [QuietAndSnoozeAlarms]: valori modificabili e registro ordinato di ciò che la
 * classe chiede (`program*`, `cancel*`, `dropStaleSnooze(now)`, `effectiveFor(key)`, righe di
 * registro). Ora reale e fuso modificabili.
 */
class FakeQuietAndSnoozeAlarmsHost : QuietAndSnoozeAlarmsHost {
    override var activeKey: DeviceKey? = null
    override var serviceEnabled: Boolean = true
    override var quietSchedule: QuietSchedule = QuietSchedule()
    override var snoozeUntil: Long = 0L
    override var snoozeUntilReconnect: Boolean = false
    override var zone: ZoneId = ZoneId.of("Europe/Rome")
    var nowMs: Long = 0L
    var ignoreQuiet = false

    /** Ordine di tutte le chiamate, con argomenti. */
    val events = mutableListOf<String>()
    val quietPrograms = mutableListOf<Long?>()
    val snoozePrograms = mutableListOf<Long?>()
    val effectiveKeys = mutableListOf<DeviceKey?>()
    val staleNows = mutableListOf<Long>()
    val logs = mutableListOf<List<Any>>()
    var quietCancels = 0
    var snoozeCancels = 0

    /** Se impostato, [dropStaleSnooze] lo esegue (per simulare lo scarto di una pausa). */
    var onDropStale: ((Long) -> Unit)? = null

    override fun currentTimeMillis(): Long = nowMs

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings {
        effectiveKeys.add(key)
        return EffectiveSettings(
            enabled = true,
            appKey = "app",
            volumePercent = 50,
            enforceVolume = false,
            graceSeconds = 0,
            openAppFirst = false,
            ignoreQuietHours = ignoreQuiet,
        )
    }

    override fun dropStaleSnooze(now: Long) {
        staleNows.add(now)
        events.add("dropStaleSnooze:$now")
        onDropStale?.invoke(now)
    }

    override fun programQuietAlarm(next: Long?) {
        quietPrograms.add(next)
        events.add("programQuiet:$next")
    }

    override fun cancelQuietAlarmIntent() {
        quietCancels++
        events.add("cancelQuiet")
    }

    override fun programSnoozeAlarm(next: Long?) {
        snoozePrograms.add(next)
        events.add("programSnooze:$next")
    }

    override fun cancelSnoozeAlarmIntent() {
        snoozeCancels++
        events.add("cancelSnooze")
    }

    override fun log(type: LogType, pkg: String, detail: String, value: Long) {
        logs.add(listOf(type, pkg, detail, value))
        events.add("log:$type,$pkg,$detail,$value")
    }
}
