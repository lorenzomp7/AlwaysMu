package com.alwaysmu.app

/**
 * Host finto di [LaunchFallbackNotifier]: valori modificabili e registro ordinato di ciò che il
 * notifier chiede (righe di registro, flush, `now` di `dropStaleSnooze`, argomenti di
 * `startDecisionNow`, notifiche costruite, cancellazioni).
 */
class FakeLaunchFallbackHost : LaunchFallbackHost {
    override var attemptSeq: Int = 1
    override var attemptInProgress: Boolean = false
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true
    override var snoozeUntil: Long = 0L
    override var snoozeUntilReconnect: Boolean = false
    override var askEpisode: AskEpisode = AskEpisode()
    override val askPendingKeys: MutableSet<DeviceKey> = LinkedHashSet()
    override var sessionErrorSince: Long? = null
    override var sdkInt: Int = 34

    var quiet = false
    var decision = OutputDecision.ALLOW
    var musicPlaying = false
    var phase = PlaybackPhase.STOPPED
    var canPresent = true
    var notifyResult = true

    /** Ordine di tutte le chiamate, con argomenti. */
    val events = mutableListOf<String>()
    val logs = mutableListOf<List<Any>>()
    val staleSnoozeNows = mutableListOf<Long>()
    val decisionNows = mutableListOf<Long>()
    val notified = mutableListOf<Pair<Long, LaunchFallbackPolicy.Candidate>>()
    var flushes = 0
    var canPresentCalls = 0
    var cancelCalls = 0
    var musicPlayingCalls = 0
    var phaseCalls = 0
    var quietCalls = 0

    override fun isQuietNow(): Boolean {
        quietCalls++
        return quiet
    }

    override fun dropStaleSnooze(now: Long) {
        staleSnoozeNows.add(now)
        events.add("dropStaleSnooze:$now")
    }

    override fun startDecisionNow(now: Long): OutputDecision {
        decisionNows.add(now)
        events.add("startDecisionNow:$now")
        return decision
    }

    override fun isAnyMusicPlaying(): Boolean {
        musicPlayingCalls++
        return musicPlaying
    }

    override fun playbackPhase(): PlaybackPhase {
        phaseCalls++
        return phase
    }

    override fun canPresentLaunchFallback(): Boolean {
        canPresentCalls++
        events.add("canPresent")
        return canPresent
    }

    override fun notifyLaunchFallback(episodeId: Long, candidate: LaunchFallbackPolicy.Candidate): Boolean {
        notified.add(episodeId to candidate)
        events.add("notify:$episodeId")
        return notifyResult
    }

    override fun cancelLaunchFallbackNotification() {
        cancelCalls++
        events.add("cancel")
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
