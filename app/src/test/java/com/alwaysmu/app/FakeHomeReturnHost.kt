package com.alwaysmu.app

/**
 * Host finto di [HomeReturnRunner]: valori modificabili e registro ordinato di ciò che il runner
 * chiede (chiavi di `effectiveFor`, argomenti di `startDecision`, `now` di `dropStaleSnooze`,
 * righe di registro, flush, richieste della Home).
 */
class FakeHomeReturnHost : HomeReturnHost {
    override var attemptSeq: Int = 1
    override var attemptInProgress: Boolean = false
    override var attemptKey: DeviceKey? = null
    override var lastConnectedKey: DeviceKey? = null
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true
    override var snoozeUntil: Long = 0L
    override var snoozeUntilReconnect: Boolean = false
    override var hasMediaListener: Boolean = false

    /** Opzione «torna alla Home» (letta da effectiveFor). */
    var optIn = true
    var effectivePkg: String? = "com.music"
    var quiet = false
    var decision = OutputDecision.ALLOW
    var interactive = true
    var keyguardLocked = false
    var callLikeAudio = false
    var notificationAccess = false
    var phase = PlaybackPhase.PLAYING
    var playingPkg: String? = null
    var ownForeground = false
    var homeResult = LaunchDispatch.PI

    /** Hook chiamato dentro `goHome()`: il test lo usa per far passare tempo (es. goHome che impiega tempo). */
    var onGoHome: (() -> Unit)? = null

    val events = mutableListOf<String>()
    val effectiveKeys = mutableListOf<DeviceKey?>()
    val decisionArgs = mutableListOf<Triple<Long, OutputKind, DeviceKey?>>()
    val staleSnoozeNows = mutableListOf<Long>()
    val logs = mutableListOf<List<Any>>()
    var flushes = 0
    var goHomeCalls = 0
    var accessCalls = 0
    var playingPackageCalls = 0

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings {
        effectiveKeys.add(key)
        return EffectiveSettings(
            enabled = true, appKey = "app", volumePercent = 50, enforceVolume = false,
            graceSeconds = 0, openAppFirst = false, homeReturn = optIn,
        )
    }

    override fun effectivePackage(): String? = effectivePkg

    override fun isQuietNow(): Boolean = quiet

    override fun dropStaleSnooze(now: Long) {
        staleSnoozeNows.add(now)
        events.add("dropStaleSnooze:$now")
    }

    override fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision {
        decisionArgs.add(Triple(now, kind, key))
        events.add("startDecision")
        return decision
    }

    override fun isInteractiveFailClosed(): Boolean = interactive

    override fun isKeyguardLocked(): Boolean = keyguardLocked

    override fun isCallLikeAudio(): Boolean = callLikeAudio

    override fun hasNotificationAccess(): Boolean {
        accessCalls++
        return notificationAccess
    }

    override fun playbackPhase(): PlaybackPhase = phase

    override fun playingPackage(): String? {
        playingPackageCalls++
        return playingPkg
    }

    override fun isOwnAppForeground(): Boolean = ownForeground

    override fun goHome(): LaunchDispatch {
        goHomeCalls++
        events.add("goHome")
        onGoHome?.invoke()
        return homeResult
    }

    override fun log(type: LogType, pkg: String, detail: String, value: Long) {
        logs.add(listOf(type, pkg, detail, value))
        events.add("log:$type,$pkg,$detail,$value")
    }

    override fun flushLog() {
        flushes++
        events.add("flush")
    }
}
