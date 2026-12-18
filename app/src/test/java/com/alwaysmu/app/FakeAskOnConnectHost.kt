package com.alwaysmu.app

/**
 * Host finto di [AskOnConnectFlow]: valori modificabili e registro ordinato di ciò che il flusso
 * chiede ([events]: stato, ricontrolli, avvio, notifica e sua cancellazione, righe di registro,
 * wake lock, rilettura dell'uscita). [onRefreshOutput] simula quello che farebbe il servizio
 * dentro `refreshOutput` (cambio dell'uscita attiva e chiamata a `onAskOutputChanged`).
 */
class FakeAskOnConnectHost : AskOnConnectHost {
    override var activeKey: DeviceKey? = null
    override var outputKind: OutputKind = OutputKind.BLUETOOTH
    override var lastOutputEventAt: Long = 0L
    override var attemptInProgress: Boolean = false
    override var destroyed: Boolean = false
    override var serviceEnabled: Boolean = true

    var appKey = "app"
    var deviceEnabled = true
    var optInAll = true
    val optOut = mutableSetOf<DeviceKey>()
    var quiet = false
    var resolution = DefaultMusicAppResolution(DefaultMusicAppDecision("x", "com.x", null), null)
    var phase = PlaybackPhase.STOPPED
    val packageByApp = mutableMapOf<String, String?>("app" to "com.music")
    val startingPackages = mutableSetOf<String>()
    val startingQueries = mutableListOf<String>()
    var canPresent = true
    var notifyResult = true
    var onRefreshOutput: ((Long) -> Unit)? = null

    /** Ordine di tutte le chiamate, con argomenti. */
    val events = mutableListOf<String>()
    val logs = mutableListOf<List<Any>>()
    val notified = mutableListOf<Pair<Long, String>>()
    val statuses = mutableListOf<String>()

    fun count(prefix: String): Int = events.count { it == prefix || it.startsWith("$prefix:") }

    override fun effective(): EffectiveSettings = effectiveFor(activeKey)

    override fun effectiveFor(key: DeviceKey?): EffectiveSettings = EffectiveSettings(
        enabled = deviceEnabled,
        appKey = appKey,
        volumePercent = 50,
        enforceVolume = false,
        graceSeconds = 0,
        openAppFirst = false,
        askOnConnect = optInAll && key !in optOut,
    )

    override fun packageFor(appKey: String): String? = packageByApp[appKey]

    override fun isQuietNow(): Boolean = quiet

    override fun quietStatus(): String = "QUIET"

    override fun defaultMusicAppResolution(): DefaultMusicAppResolution = resolution

    override fun defaultMusicAppFallbackStatus(fallback: DefaultMusicAppFallback): String = "FALLBACK:$fallback"

    override fun playbackPhase(): PlaybackPhase = phase

    override fun isStartingFor(pkg: String): Boolean {
        startingQueries.add(pkg)
        return pkg in startingPackages
    }

    override fun startPlayback() {
        events.add("startPlayback")
    }

    override fun postCheck() {
        events.add("postCheck")
    }

    override fun scheduleNext(delayMs: Long) {
        events.add("scheduleNext:$delayMs")
    }

    override fun refreshOutput(now: Long) {
        events.add("refreshOutput:$now")
        onRefreshOutput?.invoke(now)
    }

    override fun updateWakeLock() {
        events.add("updateWakeLock")
    }

    override fun setStatus(text: String) {
        statuses.add(text)
        events.add("setStatus:$text")
    }

    override fun waitOutputStatus(): String = "WAIT_OUTPUT"

    override fun startingWaitStatus(label: String): String = "STARTING:$label"

    override fun startingWaitOtherStatus(): String = "STARTING_OTHER"

    override fun askWaitingStatus(selectedApp: MusicApp): String = "WAITING:${selectedApp.label}"

    override fun askDeclinedStatus(): String = "DECLINED"

    override fun canPresentAsk(): Boolean {
        events.add("canPresent")
        return canPresent
    }

    override fun notifyAsk(episodeId: Long, selectedApp: MusicApp): Boolean {
        notified.add(episodeId to selectedApp.label)
        events.add("notifyAsk:$episodeId")
        return notifyResult
    }

    override fun cancelAskNotification() {
        events.add("cancelAsk")
    }

    override fun cancelAskNotificationOnAnswer() {
        events.add("cancelAskOnAnswer")
    }

    override fun log(type: LogType, pkg: String, detail: String, value: Long) {
        logs.add(listOf(type, pkg, detail, value))
        events.add("log:$type,$pkg,$detail,$value")
    }

    override fun flushLog() {
        events.add("flushLog")
    }
}
