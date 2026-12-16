package com.alwaysmu.app

/** Orologio dei test: parte da [now] e avanza solo con [advance]. */
class FakeClock(var now: Long = 0L) : Clock {
    override fun elapsedRealtime(): Long = now

    fun advance(ms: Long) {
        now += ms
    }
}
