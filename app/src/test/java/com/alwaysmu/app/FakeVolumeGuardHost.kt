package com.alwaysmu.app

import kotlin.math.min

/** Host finto di [VolumeGuardRunner]: valori modificabili e registro ordinato delle chiamate con i loro argomenti. */
class FakeVolumeGuardHost : VolumeGuardHost {
    override var activeKey: DeviceKey? = null
    override var volumeConnectionId: Long = 1L
    override var lastConnectedKey: DeviceKey? = null
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true
    override var askEpisode: AskEpisode = AskEpisode()
    override var attemptInProgress: Boolean = false
    override var firstApplyFromIndex: Int? = null
    override var connectVolumeAppliedId: Long? = null
    override var volumeOverride: VolumeOverrideState = VolumeOverrideState()

    private var raw: String? = null
    var profileWrites = 0

    override var deviceProfilesRaw: String?
        get() = raw
        set(value) {
            raw = value
            profileWrites++
            events.add("profileWrite")
        }

    var quiet = false

    /** Esito di [startDecision]. */
    var decision = OutputDecision.ALLOW

    /** Volume e «mantieni» senza profilo. */
    var defaultPercent = 67
    var defaultEnforce = false

    class Apply(
        val percent: Int, val enforce: Boolean, val bypassSettle: Boolean,
        val atConnect: Boolean, val atStart: Boolean, val connectAppliedId: Long?,
    )

    class Observed(val key: DeviceKey?, val connectionId: Long, val index: Int, val now: Long)

    /** Ordine di tutte le chiamate, con argomenti; wake con lo stato del runner in quel momento. */
    val events = mutableListOf<String>()
    val applies = mutableListOf<Apply>()
    val noteApplied = mutableListOf<Triple<Int, DeviceKey?, Long>>()
    val observed = mutableListOf<Observed>()
    val validated = mutableListOf<Triple<Int, DeviceKey?, Long>>()
    var postChecks = 0
    var refreshes = 0
    var wakeLockCalls = 0
    var runner: VolumeGuardRunner? = null

    /** Simulano il servizio: durante refreshOutput e durante applyVolumeWithOverride. */
    var onRefresh: (() -> Unit)? = null
    var onApply: ((Apply) -> Unit)? = null

    /** Profili iniziali, senza contare come scrittura. */
    fun seedProfiles(vararg profiles: DeviceProfile) {
        raw = DeviceProfileCodec.write(profiles.toList())
    }

    fun profile(key: DeviceKey): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(raw), key)

    override fun effective(): EffectiveSettings = effectiveFor(activeKey)

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings {
        val p = DeviceProfiles.find(DeviceProfileCodec.parse(raw), key)
        val percent = p?.volumePercent?.let { min(it, p.maxVolumePercent ?: 100) } ?: defaultPercent
        return EffectiveSettings(
            enabled = true,
            appKey = "app",
            volumePercent = percent,
            enforceVolume = p?.enforceVolume ?: defaultEnforce,
            graceSeconds = 0,
            openAppFirst = false,
            saveManualVolume = p?.saveManualVolume ?: false,
        )
    }

    override fun isQuietNow(): Boolean = quiet

    override fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision {
        events.add("startDecision:$now,$kind,$key")
        return decision
    }

    override fun refreshOutput() {
        refreshes++
        events.add("refresh")
        onRefresh?.invoke()
    }

    override fun postCheck() {
        postChecks++
        events.add("postCheck")
    }

    override fun applyVolumeWithOverride(
        percent: Int, enforce: Boolean, bypassSettle: Boolean, atConnect: Boolean, atStart: Boolean,
    ) {
        val apply = Apply(percent, enforce, bypassSettle, atConnect, atStart, connectVolumeAppliedId)
        applies.add(apply)
        events.add("apply:$percent,$enforce,$bypassSettle,$atConnect,$atStart,$connectVolumeAppliedId")
        onApply?.invoke(apply)
    }

    override fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        noteApplied.add(Triple(index, key, connectionId))
        events.add("noteApplied:$index")
    }

    override fun updateConnectionObserved(key: DeviceKey?, connectionId: Long, index: Int, now: Long) {
        observed.add(Observed(key, connectionId, index, now))
        events.add("observed:$index,$now")
    }

    override fun noteValidatedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        validated.add(Triple(index, key, connectionId))
        events.add("validated:$index")
    }

    override fun updateWakeLock() {
        wakeLockCalls++
        events.add("wake:guard=${runner?.volumeGuard != null},pending=${runner?.pendingVolumeApply != null}")
    }
}
