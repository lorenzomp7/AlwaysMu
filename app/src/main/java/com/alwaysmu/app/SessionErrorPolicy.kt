package com.alwaysmu.app

/** Reazione a STATE_ERROR della sessione dell'app selezionata. */
object SessionErrorPolicy {
    fun isSelectedSessionInError(selectedPackage: String?, sessions: List<SessionSnapshot>): Boolean {
        if (selectedPackage.isNullOrBlank()) return false
        return sessions.any { it.pkg == selectedPackage && it.state == PauseDetector.STATE_ERROR }
    }

    fun shouldCancelAttempt(
        sessionPackage: String?,
        selectedPackage: String?,
        state: Int,
        attemptInProgress: Boolean,
    ): Boolean = attemptInProgress &&
        !sessionPackage.isNullOrBlank() &&
        sessionPackage == selectedPackage &&
        state == PauseDetector.STATE_ERROR
}
