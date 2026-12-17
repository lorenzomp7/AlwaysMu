package com.alwaysmu.app

/**
 * Sorveglianza del volume finta per [VolumeGuardRunner]: registra avvii e fermate (nel registro
 * [log] se dato, per l'ordine rispetto all'host) e tiene le funzioni ricevute, azzerate in [stop].
 * Con [autoPoll] simula la rilettura del watcher vero: ogni 500 ms `onReading(false)`, alla
 * scadenza `onReading(true)` (l'osservatore e il broadcast di Android non girano in JVM).
 */
class FakeVolumeObserver(
    private val scheduler: ScriptedScheduler? = null,
    private val clock: FakeClock? = null,
    private val log: MutableList<String>? = null,
) : VolumeObserver {
    var registerOk = true
    var autoPoll = false
    val starts = mutableListOf<Long>()
    var stops = 0
    val events = mutableListOf<String>()
    var onExact: ((Int, Int) -> Unit)? = null
    var onReading: ((Boolean) -> Unit)? = null

    private val pollToken = Any()
    private var active = false
    private var endsAtMs = 0L

    override fun start(endsAtMs: Long, onExact: (Int, Int) -> Unit, onReading: (Boolean) -> Unit): Boolean {
        // Come il watcher vero, che si ferma da solo prima di ripartire (senza contare come fermata).
        active = false
        scheduler?.cancel(pollToken)
        starts.add(endsAtMs)
        record("observer:start")
        this.onExact = onExact
        this.onReading = onReading
        this.endsAtMs = endsAtMs
        active = true
        if (autoPoll) schedulePoll()
        return registerOk
    }

    override fun stop() {
        stops++
        record("observer:stop")
        active = false
        onExact = null
        onReading = null
        scheduler?.cancel(pollToken)
    }

    private fun schedulePoll() {
        requireNotNull(scheduler).postDelayed(pollToken, 500L) { poll() }
    }

    private fun poll() {
        if (!active) return
        if (requireNotNull(clock).elapsedRealtime() >= endsAtMs) {
            onReading?.invoke(true)
            return
        }
        onReading?.invoke(false)
        if (active) schedulePoll()
    }

    private fun record(event: String) {
        events.add(event)
        log?.add(event)
    }
}
