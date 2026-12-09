package com.alwaysmu.app

/** Un evento della sessione può anticipare il controllo periodico solo fuori da tentativi e stop. */
object SessionCheckPolicy {
    fun shouldCheckImmediately(serviceEnabled: Boolean, destroyed: Boolean, attemptInProgress: Boolean): Boolean =
        serviceEnabled && !destroyed && !attemptInProgress
}
