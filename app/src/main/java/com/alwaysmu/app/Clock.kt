package com.alwaysmu.app

import android.os.SystemClock

/** Orologio monotono, sostituibile nei test (Piano N° 69, passo 1). */
fun interface Clock {
    fun elapsedRealtime(): Long
}

object SystemClockClock : Clock {
    override fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()
}
