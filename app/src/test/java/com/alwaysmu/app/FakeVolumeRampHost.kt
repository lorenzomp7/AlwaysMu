package com.alwaysmu.app

/** Host finto di [VolumeRampRunner]: valori modificabili e registro ordinato delle chiamate. */
class FakeVolumeRampHost : VolumeRampHost {
    override var activeKey: DeviceKey? = null
    override var volumeConnectionId: Long = 1L
    override var lastConnectedKey: DeviceKey? = null
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true
    override var askEpisode: AskEpisode = AskEpisode()
    override var firstApplyFromIndex: Int? = null
    override var volumeOverride: VolumeOverrideState = VolumeOverrideState()

    var quiet = false

    /** Salita graduale per chiave; senza voce vale [defaultGradual]. */
    var defaultGradual = true
    val gradualByKey = mutableMapOf<DeviceKey?, Boolean>()

    /** Percentuale del volume per chiave; senza voce vale [defaultPercent]. */
    var defaultPercent = 67
    val percentByKey = mutableMapOf<DeviceKey?, Int>()

    /** Ordine di noteApplied, nudge, markGuarded e wake lock. */
    val events = mutableListOf<String>()
    val noteApplied = mutableListOf<Triple<Int, DeviceKey?, Long>>()
    val nudges = mutableListOf<Triple<Int, Boolean, Boolean>>()
    val guarded = mutableListOf<DeviceKey?>()
    var wakeLockCalls = 0

    /** Per ogni wake lock: nel momento della chiamata la rampa del runner era impostata? */
    val rampSetAtWake = mutableListOf<Boolean>()
    var runner: VolumeRampRunner? = null

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings = EffectiveSettings(
        enabled = true,
        appKey = "app",
        volumePercent = percentByKey[key] ?: defaultPercent,
        enforceVolume = false,
        graceSeconds = 0,
        openAppFirst = false,
        gradualVolume = gradualByKey[key] ?: defaultGradual,
    )

    override fun isQuietNow(): Boolean = quiet

    override fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        noteApplied.add(Triple(index, key, connectionId))
        events.add("noteApplied:$index")
    }

    override fun maybeNudgeThenArmGuard(targetIndex: Int, noteAppliedOnSkip: Boolean, allowNudge: Boolean) {
        nudges.add(Triple(targetIndex, noteAppliedOnSkip, allowNudge))
        events.add("nudge:$targetIndex,$noteAppliedOnSkip,$allowNudge")
    }

    override fun markVolumeGuarded(key: DeviceKey?) {
        guarded.add(key)
        events.add("guarded")
    }

    override fun updateWakeLock() {
        wakeLockCalls++
        rampSetAtWake.add(runner?.volumeRamp != null)
        events.add("wake")
    }
}
