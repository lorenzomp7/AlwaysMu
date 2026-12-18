package com.alwaysmu.app

/**
 * Host finto di [VolumeNudgeRunner]: lo stato del servizio (chiavi, connessione, sovrascrittura,
 * impostazioni) è quello del [shared] [FakeVolumeGuardHost], come nel servizio vero dove i due
 * host leggono le stesse variabili; qui si registra in ordine ciò che il runner chiede.
 */
class FakeVolumeNudgeHost(val shared: FakeVolumeGuardHost) : VolumeNudgeHost {
    override val activeKey: DeviceKey? get() = shared.activeKey
    override val volumeConnectionId: Long get() = shared.volumeConnectionId
    override val lastConnectedKey: DeviceKey? get() = shared.lastConnectedKey
    override val destroyed: Boolean get() = shared.destroyed
    override val serviceEnabled: Boolean get() = shared.serviceEnabled
    override var volumeOverride: VolumeOverrideState
        get() = shared.volumeOverride
        set(value) {
            shared.volumeOverride = value
        }

    /** Opzione «ritocco» del profilo (letta da effectiveFor, come dal profilo del dispositivo). */
    var nudgeOptIn = true

    /** Ordine delle chiamate; wake con lo stato del pending in quel momento. */
    val events = mutableListOf<String>()
    val noteApplied = mutableListOf<Triple<Int, DeviceKey?, Long>>()
    val logs = mutableListOf<Triple<LogType, String, Long>>()
    var flushes = 0
    var wakeLockCalls = 0
    var runner: VolumeNudgeRunner? = null

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings =
        shared.effectiveFor(key).copy(volumeNudge = nudgeOptIn)

    override fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        noteApplied.add(Triple(index, key, connectionId))
        events.add("noteApplied:$index")
    }

    override fun log(type: LogType, detail: String, value: Long) {
        logs.add(Triple(type, detail, value))
        events.add("log:$type,$detail,$value")
    }

    override fun flushLog() {
        flushes++
        events.add("flush")
    }

    override fun updateWakeLock() {
        wakeLockCalls++
        events.add("wake:pending=${runner?.pendingVolumeNudge != null}")
    }
}
