package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackPolicyTest {

    private val both = FeedbackPolicy.Presentation(animate = true, haptic = true)
    private val animateOnly = FeedbackPolicy.Presentation(animate = true, haptic = false)
    private val hapticOnly = FeedbackPolicy.Presentation(animate = false, haptic = true)
    private val none = FeedbackPolicy.Presentation.NONE

    /** Presentazione «tutto a posto»: segnale nuovo, app aperta, opt-in acceso. */
    private fun present(
        seq: Long = 2L,
        lastSeen: Long = 1L,
        foreground: Boolean = true,
        optIn: Boolean = true,
        inCall: Boolean = false,
        quiet: Boolean = false,
        animatorScale: Float = 1f,
        hapticSystemEnabled: Boolean = true,
        nowElapsed: Long = 100_000L,
        lastHapticElapsed: Long? = null,
    ) = FeedbackPolicy.present(
        seq, lastSeen, foreground, optIn, inCall, quiet,
        animatorScale, hapticSystemEnabled, nowElapsed, lastHapticElapsed,
    )

    // ---------- shouldEmit ----------

    @Test
    fun `shouldEmit solo con comando opt-in e fuori da chiamata e silenzio`() {
        assertTrue(FeedbackPolicy.shouldEmit(commanded = true, optIn = true, inCall = false, quiet = false))
    }

    @Test
    fun `shouldEmit matrice completa`() {
        // Tutte le 16 combinazioni: vero solo per (comando, opt-in, no chiamata, no silenzio).
        for (commanded in listOf(false, true)) for (optIn in listOf(false, true))
            for (inCall in listOf(false, true)) for (quiet in listOf(false, true)) {
                assertEquals(
                    "commanded=$commanded optIn=$optIn inCall=$inCall quiet=$quiet",
                    commanded && optIn && !inCall && !quiet,
                    FeedbackPolicy.shouldEmit(commanded, optIn, inCall, quiet),
                )
            }
    }

    @Test
    fun `shouldEmit musica partita da sola non emette`() {
        assertFalse(FeedbackPolicy.shouldEmit(commanded = false, optIn = true, inCall = false, quiet = false))
    }

    // ---------- present: casi base e blocchi ----------

    @Test
    fun `present segnale nuovo app aperta anima e vibra`() {
        assertEquals(both, present())
    }

    @Test
    fun `present sequenza non nuova niente`() {
        assertEquals(none, present(seq = 1L, lastSeen = 1L))
        assertEquals(none, present(seq = 1L, lastSeen = 2L))
        assertEquals(none, present(seq = 0L, lastSeen = 0L))
    }

    @Test
    fun `present in secondo piano niente e non si rigioca`() {
        assertEquals(none, present(foreground = false))
    }

    @Test
    fun `present opt-in spento niente`() {
        assertEquals(none, present(optIn = false))
    }

    @Test
    fun `present in chiamata o silenzio niente`() {
        assertEquals(none, present(inCall = true))
        assertEquals(none, present(quiet = true))
        assertEquals(none, present(inCall = true, quiet = true))
    }

    // ---------- present: scala animazioni e vibrazione di sistema ----------

    @Test
    fun `present animazioni spente niente animazione vibrazione resta`() {
        assertEquals(hapticOnly, present(animatorScale = 0f))
        assertEquals(hapticOnly, present(animatorScale = -1f))
        assertEquals(hapticOnly, present(animatorScale = Float.NaN))
    }

    @Test
    fun `present scala animazioni ridotta o aumentata anima comunque`() {
        assertEquals(both, present(animatorScale = 0.5f))
        assertEquals(both, present(animatorScale = 2f))
    }

    @Test
    fun `present vibrazione di sistema spenta solo animazione`() {
        assertEquals(animateOnly, present(hapticSystemEnabled = false))
    }

    @Test
    fun `present animazioni e vibrazione spente niente`() {
        assertEquals(none, present(animatorScale = 0f, hapticSystemEnabled = false))
    }

    // ---------- present: cooldown della vibrazione ----------

    @Test
    fun `present cooldown limita solo la vibrazione`() {
        val now = 100_000L
        // Vibrazione 1 ms fa o quasi 20 s fa: solo animazione.
        assertEquals(animateOnly, present(nowElapsed = now, lastHapticElapsed = now - 1))
        assertEquals(
            animateOnly,
            present(nowElapsed = now, lastHapticElapsed = now - FeedbackPolicy.HAPTIC_COOLDOWN_MS + 1),
        )
    }

    @Test
    fun `present cooldown scaduto esattamente a 20 secondi vibra`() {
        val now = 100_000L
        assertEquals(both, present(nowElapsed = now, lastHapticElapsed = now - FeedbackPolicy.HAPTIC_COOLDOWN_MS))
        assertEquals(
            both,
            present(nowElapsed = now, lastHapticElapsed = now - FeedbackPolicy.HAPTIC_COOLDOWN_MS - 1),
        )
    }

    @Test
    fun `present mai vibrato vibra anche subito dopo il boot`() {
        assertEquals(both, present(nowElapsed = 500L, lastHapticElapsed = null))
    }

    @Test
    fun `present ultima vibrazione nel futuro solo animazione`() {
        // elapsedRealtime è monotono, ma un istante incoerente non deve far vibrare.
        assertEquals(animateOnly, present(nowElapsed = 100_000L, lastHapticElapsed = 100_001L))
    }

    @Test
    fun `present cooldown con animazioni spente niente`() {
        val now = 100_000L
        assertEquals(none, present(animatorScale = 0f, nowElapsed = now, lastHapticElapsed = now - 1))
    }

    // ---------- present: matrice completa ----------

    @Test
    fun `present matrice completa`() {
        // Segnale nuovo o no × primo piano × opt-in × chiamata × silenzio ×
        // scala animazioni (0/1) × vibrazione di sistema × cooldown
        // (mai/recente/scaduto): 2×2×2×2×2×2×2×3 = 384 combinazioni.
        val now = 100_000L
        val cooldowns = listOf<Long?>(null, now - 1, now - FeedbackPolicy.HAPTIC_COOLDOWN_MS)
        for (seqNew in listOf(false, true)) for (foreground in listOf(false, true))
            for (optIn in listOf(false, true)) for (inCall in listOf(false, true))
                for (quiet in listOf(false, true)) for (scale in listOf(0f, 1f))
                    for (hapticSystem in listOf(false, true)) for (lastHaptic in cooldowns) {
                        val blocked = !seqNew || !foreground || !optIn || inCall || quiet
                        val expected = if (blocked) {
                            none
                        } else {
                            FeedbackPolicy.Presentation(
                                animate = scale > 0f,
                                haptic = hapticSystem &&
                                    (lastHaptic == null || now - lastHaptic >= FeedbackPolicy.HAPTIC_COOLDOWN_MS),
                            )
                        }
                        assertEquals(
                            "seqNew=$seqNew foreground=$foreground optIn=$optIn inCall=$inCall " +
                                "quiet=$quiet scale=$scale hapticSystem=$hapticSystem lastHaptic=$lastHaptic",
                            expected,
                            present(
                                seq = if (seqNew) 2L else 1L,
                                foreground = foreground,
                                optIn = optIn,
                                inCall = inCall,
                                quiet = quiet,
                                animatorScale = scale,
                                hapticSystemEnabled = hapticSystem,
                                nowElapsed = now,
                                lastHapticElapsed = lastHaptic,
                            ),
                        )
                    }
    }
}
