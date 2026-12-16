package com.alwaysmu.app

import android.os.Handler
import androidx.core.os.HandlerCompat

/** Compiti rimandati con token, sostituibile nei test (Piano N° 69, passo 1). */
interface Scheduler {
    fun postDelayed(token: Any, delayMs: Long, block: () -> Unit)
    fun cancel(token: Any)
}

/** Avvolge lo stesso [Handler] del servizio: `removeCallbacksAndMessages(null)` svuota anche questi. */
class HandlerScheduler(private val handler: Handler) : Scheduler {
    override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) {
        HandlerCompat.postDelayed(handler, { block() }, token, delayMs)
    }

    override fun cancel(token: Any) = handler.removeCallbacksAndMessages(token)
}
