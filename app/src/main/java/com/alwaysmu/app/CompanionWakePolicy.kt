package com.alwaysmu.app

object CompanionWakePolicy {
    fun shouldWake(serviceEnabled: Boolean, wakeEnabled: Boolean): Boolean =
        serviceEnabled && wakeEnabled
}
