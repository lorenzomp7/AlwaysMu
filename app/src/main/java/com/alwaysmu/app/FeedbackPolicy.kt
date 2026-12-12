package com.alwaysmu.app

/**
 * Feedback di successo (Piano N° 67): una breve vibrazione e un'evidenziazione
 * dello stato quando la musica parte grazie a un comando di AlwaysMu, solo con
 * l'app aperta e solo con l'opt-in acceso (chiave `success_feedback_enabled` in
 * [Prefs], spento di default).
 *
 * Due decisioni pure, senza dipendenze Android (così si testano sulla JVM):
 * - [shouldEmit], nel servizio: se un tentativo riuscito merita un segnale.
 *   Il segnale è solo un numero di sequenza crescente (`success_seq`) nelle
 *   preferenze: nessuna notifica, nessun permesso nuovo.
 * - [present], in `MainActivity`: se e come presentare un segnale nuovo
 *   (animazione, vibrazione, entrambe o nessuna).
 *
 * Mai durante una chiamata o nelle ore di silenzio, né all'emissione né alla
 * presentazione: le guardie si ricontrollano fresche da entrambe le parti.
 */
object FeedbackPolicy {

    /** Attesa minima tra due vibrazioni di successo: l'animazione non è limitata. */
    const val HAPTIC_COOLDOWN_MS = 20_000L

    /** Come presentare un successo: evidenziazione animata, vibrazione, entrambe o nessuna. */
    data class Presentation(val animate: Boolean, val haptic: Boolean) {
        companion object {
            val NONE = Presentation(animate = false, haptic = false)
        }
    }

    /**
     * true se il servizio deve emettere il segnale: solo se la musica è partita
     * con un comando di AlwaysMu ([commanded], passi del tentativo non vuoti),
     * con l'opt-in [optIn] acceso e fuori da chiamata ([inCall]) e ore di
     * silenzio ([quiet]). Una musica partita da sola non emette niente.
     */
    fun shouldEmit(commanded: Boolean, optIn: Boolean, inCall: Boolean, quiet: Boolean): Boolean =
        commanded && optIn && !inCall && !quiet

    /**
     * Come presentare il segnale [seq] rispetto all'ultimo visto [lastSeen]:
     * - sequenza non nuova ([seq] ≤ [lastSeen]), app in secondo piano
     *   ([foreground] false), opt-in spento, chiamata o ore di silenzio:
     *   niente, e il segnale non si rigioca più tardi;
     * - animazioni di sistema spente ([animatorScale] 0 o non positiva):
     *   niente animazione, la vibrazione resta;
     * - vibrazione di sistema spenta ([hapticSystemEnabled] false): solo
     *   animazione;
     * - vibrazione recente (meno di [HAPTIC_COOLDOWN_MS] da
     *   [lastHapticElapsed], null = mai): solo animazione, così successi
     *   ravvicinati non vibrano a raffica.
     *
     * [nowElapsed] e [lastHapticElapsed] sono istanti `elapsedRealtime`.
     */
    fun present(
        seq: Long,
        lastSeen: Long,
        foreground: Boolean,
        optIn: Boolean,
        inCall: Boolean,
        quiet: Boolean,
        animatorScale: Float,
        hapticSystemEnabled: Boolean,
        nowElapsed: Long,
        lastHapticElapsed: Long?,
    ): Presentation {
        if (seq <= lastSeen || !foreground || !optIn || inCall || quiet) return Presentation.NONE
        val animate = animatorScale > 0f
        val cooldownOver = lastHapticElapsed == null ||
            nowElapsed - lastHapticElapsed >= HAPTIC_COOLDOWN_MS
        val haptic = hapticSystemEnabled && cooldownOver
        return Presentation(animate = animate, haptic = haptic)
    }
}
