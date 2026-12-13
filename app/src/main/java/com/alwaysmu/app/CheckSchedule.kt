package com.alwaysmu.app

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Orari dell'ultimo e del prossimo controllo del servizio (Piano N° 55), in
 * `SystemClock.elapsedRealtime()`. Solo in memoria: il servizio li scrive (inizio del controllo,
 * programmazione, annullamento, Ferma), l'interfaccia li legge e si registra come ascoltatore.
 * Gli ascoltatori sono chiamati sul thread di chi scrive: l'interfaccia deve passare al main thread.
 */
object CheckSchedule {

    @Volatile
    var lastCheckAtMs: Long? = null
        private set

    @Volatile
    var nextCheckAtMs: Long? = null
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Un controllo è iniziato: diventa l'ultimo; il prossimo non è ancora programmato. */
    fun onCheckStarted(nowMs: Long) {
        synchronized(this) {
            lastCheckAtMs = nowMs
            nextCheckAtMs = null
        }
        notifyListeners()
    }

    /** Il prossimo controllo è programmato tra [delayMs] (negativo = subito). */
    fun onScheduled(nowMs: Long, delayMs: Long) {
        synchronized(this) { nextCheckAtMs = nowMs + delayMs.coerceAtLeast(0L) }
        notifyListeners()
    }

    /** Nessun controllo programmato (servizio a riposo, in attesa di un evento). */
    fun onCancelled() {
        synchronized(this) { nextCheckAtMs = null }
        notifyListeners()
    }

    /** Servizio fermato o distrutto: niente ultimo né prossimo. */
    fun clear() {
        synchronized(this) {
            lastCheckAtMs = null
            nextCheckAtMs = null
        }
        notifyListeners()
    }

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun notifyListeners() {
        for (l in listeners) l()
    }
}
