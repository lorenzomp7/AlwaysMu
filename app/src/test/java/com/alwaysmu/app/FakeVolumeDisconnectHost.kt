package com.alwaysmu.app

/** Host finto di [VolumeDisconnect]: stato modificabile, registro e contatori catturati. */
class FakeVolumeDisconnectHost : VolumeDisconnectHost {
    override var activeKey: DeviceKey? = null
    override var volumeConnectionId: Long = 1L
    override var lastConnectedKey: DeviceKey? = null
    override var connectedAt: Long = 0L
    override var graceMs: Long = 0L
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true

    private var raw: String? = null
    var failProfileWrites = false
    var profileWrites = 0

    override var deviceProfilesRaw: String?
        get() = raw
        set(value) {
            if (failProfileWrites) throw IllegalStateException("scrittura rifiutata")
            raw = value
            profileWrites++
        }

    var blocksObservation = false
    var nudgeStep = false
    var unrestoredNudgeStep = false

    /** Righe di registro: tipo, dettaglio, valore. */
    val logs = mutableListOf<Triple<LogType, String, Long>>()

    /** Ordine di log, flush e wake lock. */
    val events = mutableListOf<String>()
    var wakeLockCalls = 0
    var flushCalls = 0

    /** Profili iniziali, senza contare come scrittura. */
    fun seedProfiles(vararg profiles: DeviceProfile) {
        raw = DeviceProfileCodec.write(profiles.toList())
    }

    fun profile(key: DeviceKey): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(raw), key)

    override fun volumeWorkBlocksObservation(key: DeviceKey): Boolean = blocksObservation

    /** Argomenti con cui [VolumeDisconnect] ha interrogato l'host (chiave, connessione, indice). */
    val nudgeStepCalls = mutableListOf<Triple<DeviceKey, Long, Int>>()
    val unrestoredCalls = mutableListOf<Pair<DeviceKey, Int>>()

    override fun isNudgeStep(key: DeviceKey, connectionId: Long, index: Int): Boolean {
        nudgeStepCalls.add(Triple(key, connectionId, index))
        return nudgeStep
    }

    override fun isUnrestoredNudgeStep(key: DeviceKey, index: Int): Boolean {
        unrestoredCalls.add(key to index)
        return unrestoredNudgeStep
    }

    override fun log(type: LogType, detail: String, value: Long) {
        logs.add(Triple(type, detail, value))
        events.add("log")
    }

    override fun flushLog() {
        flushCalls++
        events.add("flush")
    }

    override fun updateWakeLock() {
        wakeLockCalls++
        events.add("wake")
    }
}
