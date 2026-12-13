package com.alwaysmu.app

/** Icona del riquadro di stato (Piano N° 55). */
enum class StatusIcon { STOPPED, ACTIVE }

/**
 * Icona sempre presente nel riquadro di stato in alto (Piano N° 55: «icona, «Attivo ·
 * Spotify in riproduzione», ultimo controllo e prossimo controllo»). Pura e testata.
 */
object StatusIconPolicy {
    fun icon(enabled: Boolean): StatusIcon = if (enabled) StatusIcon.ACTIVE else StatusIcon.STOPPED
}
