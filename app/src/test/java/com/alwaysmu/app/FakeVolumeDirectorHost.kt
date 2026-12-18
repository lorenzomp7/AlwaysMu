package com.alwaysmu.app

/**
 * Host finto di [VolumeDirector]: come nel servizio vero, lo stato del volume (sovrascrittura,
 * `firstApplyFromIndex`, chiavi, connessione) è lo stesso degli altri host: qui è quello del
 * [shared] [FakeVolumeGuardHost]; `noteAppliedVolume` va all'host del ritocco [nudge], così
 * il registro dei volumi imposti è uno solo. Valori modificabili e registro delle chiamate.
 */
class FakeVolumeDirectorHost(
    val shared: FakeVolumeGuardHost,
    val nudge: FakeVolumeNudgeHost,
) : VolumeDirectorHost {
    override val activeKey: DeviceKey? get() = shared.activeKey
    override val volumeConnectionId: Long get() = shared.volumeConnectionId
    override var connectedAt: Long = 0L
    override val attemptInProgress: Boolean get() = shared.attemptInProgress
    override var attemptPlayingSeen: Boolean = false
    override var attemptVolume: Int = 67
    override var attemptEff: EffectiveSettings? = null
    override var volumeOverride: VolumeOverrideState
        get() = shared.volumeOverride
        set(value) {
            shared.volumeOverride = value
        }
    override var firstApplyFromIndex: Int?
        get() = shared.firstApplyFromIndex
        set(value) {
            shared.firstApplyFromIndex = value
        }
    override var connectPreStartAtMs: Long = 0L

    /** Esito di [isAnyMusicPlaying]. */
    var musicPlaying = false

    /** Esito di [startDecision] (quello dell'host condiviso) e istanti richiesti. */
    val startDecisionNows = mutableListOf<Long>()

    override fun isAnyMusicPlaying(): Boolean = musicPlaying

    override fun isQuietNow(): Boolean = shared.quiet

    override fun startDecision(now: Long): OutputDecision {
        startDecisionNows.add(now)
        return shared.decision
    }

    override fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
        nudge.noteAppliedVolume(index, key, connectionId)
}
