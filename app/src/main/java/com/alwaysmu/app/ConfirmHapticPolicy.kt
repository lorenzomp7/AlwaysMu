package com.alwaysmu.app

/** Vibrazione di conferma su Avvia/Ferma (Piano N° 67). */
enum class ConfirmHaptic { CONFIRM, LIGHT, NONE }

/**
 * Quale vibrazione dare al tocco di Avvia/Ferma. «Tutto spento se Android ha le animazioni
 * disattivate» (Piano N° 67): con le animazioni spente nessuna vibrazione; altrimenti
 * CONFIRM da Android 11 (API 30), un tocco leggero sotto. Pura e testata.
 */
object ConfirmHapticPolicy {
    const val CONFIRM_MIN_SDK = 30 // Build.VERSION_CODES.R

    fun decide(sdkInt: Int, animationsOn: Boolean): ConfirmHaptic = when {
        !animationsOn -> ConfirmHaptic.NONE
        sdkInt >= CONFIRM_MIN_SDK -> ConfirmHaptic.CONFIRM
        else -> ConfirmHaptic.LIGHT
    }
}
