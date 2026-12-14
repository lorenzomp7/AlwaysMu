package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ri-sincronizzazione del volume (Piano N° 43): matrice pura. */
class VolumeNudgePolicyTest {

    private fun decide(
        kind: DeviceKind? = DeviceKind.BLUETOOTH,
        optIn: Boolean = true,
        fixedVolume: Boolean = false,
        currentIndex: Int = 8,
        targetIndex: Int = 8,
        maxIndex: Int = 15,
    ): VolumeNudgeDecision =
        VolumeNudgePolicy.decide(kind, optIn, fixedVolume, currentIndex, targetIndex, maxIndex)

    @Test
    fun `attesa tra passo e ripristino cento millisecondi`() {
        assertEquals(100L, VolumeNudgePolicy.STEP_GAP_MS)
    }

    @Test
    fun `volume gia uguale al target - un passo, zero compreso`() {
        assertEquals(VolumeNudgeDecision.Nudge(stepIndex = 7), decide(currentIndex = 8, targetIndex = 8))
        assertEquals(
            VolumeNudgeDecision.Nudge(stepIndex = 14),
            decide(currentIndex = 15, targetIndex = 15, maxIndex = 15),
        )
        // Target 0: si sale a 1 e poi si torna a 0.
        assertEquals(
            VolumeNudgeDecision.Nudge(stepIndex = 1),
            decide(currentIndex = 0, targetIndex = 0, maxIndex = 15),
        )
        assertEquals(
            VolumeNudgeDecision.Nudge(stepIndex = 1),
            decide(currentIndex = 0, targetIndex = 0, maxIndex = 1),
        )
        assertEquals(
            VolumeNudgeDecision.Nudge(stepIndex = 0),
            decide(currentIndex = 1, targetIndex = 1, maxIndex = 1),
        )
    }

    @Test
    fun `volume diverso dal target - nessun ritocco`() {
        assertEquals(VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.NOT_EQUAL), decide(currentIndex = 7, targetIndex = 8))
        assertEquals(VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.NOT_EQUAL), decide(currentIndex = 9, targetIndex = 8))
    }

    @Test
    fun `il passo coincide con il primo di nudgeSteps per ogni target`() {
        for (max in 1..30) {
            for (target in 0..max) {
                val d = decide(currentIndex = target, targetIndex = target, maxIndex = max)
                assertEquals("$target/$max", VolumeNudgeDecision.Nudge(VolumeMath.nudgeSteps(target, target, max).first()), d)
                assertEquals(VolumeMath.nudgeSteps(target, target, max).first(), VolumeNudgePolicy.stepIndexFor(target, max))
            }
        }
    }

    @Test
    fun `tutte le uscite esterne - bluetooth auto e cablato ritoccano, altoparlante e ignoto no`() {
        for (kind in listOf(DeviceKind.BLUETOOTH, DeviceKind.CAR, DeviceKind.WIRED)) {
            assertEquals("$kind", VolumeNudgeDecision.Nudge(stepIndex = 7), decide(kind = kind))
            assertTrue("$kind", VolumeNudgePolicy.appliesTo(kind))
        }
        for (kind in listOf(DeviceKind.SPEAKER, null)) {
            assertEquals(
                "$kind",
                VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.KIND_EXCLUDED),
                decide(kind = kind),
            )
            assertFalse("$kind", VolumeNudgePolicy.appliesTo(kind))
        }
    }

    @Test
    fun `passo del ritocco di ogni target`() {
        assertEquals(1, VolumeNudgePolicy.stepIndexFor(0, 15))
        assertEquals(7, VolumeNudgePolicy.stepIndexFor(8, 15))
        assertNull(VolumeNudgePolicy.stepIndexFor(0, 0))
    }

    @Test
    fun `opt-in spento di default - nessuna rilevazione automatica`() {
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.OPT_IN_OFF),
            decide(optIn = false),
        )
        // Anche con tutto il resto a posto.
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.OPT_IN_OFF),
            decide(optIn = false, targetIndex = 15, maxIndex = 15),
        )
    }

    @Test
    fun `volume fisso salta`() {
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.FIXED_VOLUME),
            decide(fixedVolume = true),
        )
    }

    @Test
    fun `massimo sotto uno o target fuori dal massimo salta`() {
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(currentIndex = 0, targetIndex = 0, maxIndex = 0),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(currentIndex = 1, targetIndex = 1, maxIndex = 0),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(currentIndex = 1, targetIndex = 1, maxIndex = -5),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_OUT_OF_RANGE),
            decide(currentIndex = 16, targetIndex = 16, maxIndex = 15),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_OUT_OF_RANGE),
            decide(currentIndex = -1, targetIndex = -1, maxIndex = 15),
        )
    }

    @Test
    fun `ripristino solo dal passo esatto`() {
        assertEquals(VolumeNudgeRestoreDecision.RESTORE, VolumeNudgePolicy.restoreDecision(currentIndex = 7, stepIndex = 7))
        // Target 0: il passo e 1.
        assertEquals(VolumeNudgeRestoreDecision.RESTORE, VolumeNudgePolicy.restoreDecision(currentIndex = 1, stepIndex = 1))
        // Passo target - 1 = 0 (target 1): si ripristina da 0.
        assertEquals(VolumeNudgeRestoreDecision.RESTORE, VolumeNudgePolicy.restoreDecision(currentIndex = 0, stepIndex = 0))
        for ((cur, step) in listOf(0 to 1, 2 to 1, 8 to 7, 6 to 7)) {
            assertEquals(
                "$cur/$step",
                VolumeNudgeRestoreDecision.ABORT_INTERVENED,
                VolumeNudgePolicy.restoreDecision(currentIndex = cur, stepIndex = step),
            )
        }
    }

    @Test
    fun `cancellazione con uscita attiva diversa - decisione rimandata al ritorno`() {
        // Lampo o instradamento sul ripiego: il volume letto è quello
        // dell'altra uscita e non decide nulla, né se per caso è
        // target - 1 (azzererebbe l'atteso perdendo la protezione di un
        // intervento precedente allo scollegamento) né se è diverso
        // (lascerebbe l'atteso bloccando il target al ritorno).
        for (fallback in listOf(7, 8, 6, 10, 0, null)) {
            assertEquals(
                "$fallback",
                VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN,
                VolumeNudgePolicy.cancelDecision(
                    activeIsPendingDevice = false, currentIndex = fallback, stepIndex = 7,
                ),
            )
        }
    }

    @Test
    fun `cancellazione sul dispositivo del pending - azzera solo dal passo`() {
        assertEquals(
            VolumeNudgeCancelDecision.CLEAR_EXPECTED,
            VolumeNudgePolicy.cancelDecision(
                activeIsPendingDevice = true, currentIndex = 7, stepIndex = 7,
            ),
        )
        // Intervento nel gap: atteso resta, il piano lo legge a mano.
        for (current in listOf(6, 8, 9, 10, 0)) {
            assertEquals(
                "$current",
                VolumeNudgeCancelDecision.KEEP_EXPECTED,
                VolumeNudgePolicy.cancelDecision(
                    activeIsPendingDevice = true, currentIndex = current, stepIndex = 7,
                ),
            )
        }
    }

    @Test
    fun `cancellazione con target zero - passo 1`() {
        assertEquals(
            VolumeNudgeCancelDecision.CLEAR_EXPECTED,
            VolumeNudgePolicy.cancelDecision(activeIsPendingDevice = true, currentIndex = 1, stepIndex = 1),
        )
        assertEquals(
            VolumeNudgeCancelDecision.KEEP_EXPECTED,
            VolumeNudgePolicy.cancelDecision(activeIsPendingDevice = true, currentIndex = 0, stepIndex = 1),
        )
    }

    @Test
    fun `intervento fuori tolleranza blocca anche con guardie cadute al ripristino`() {
        // Fuori tolleranza ±1: blocco imposizioni come dopo STOP_USER,
        // anche nell'uscita anticipata del ripristino (guardie cadute o
        // opt-in spento, finestra mai aperta), così «sempre» non reimpone.
        for (current in listOf(6, 10, 0, 15)) {
            assertTrue("$current", VolumeNudgePolicy.interventionBlocksApply(current, 8))
        }
        // Entro tolleranza nessun blocco: passo abbassato, target, +1.
        for (current in listOf(7, 8, 9)) {
            assertTrue("$current", !VolumeNudgePolicy.interventionBlocksApply(current, 8))
        }
    }

    @Test
    fun `volume cambiato nel gap - abort senza forzare`() {
        // Già tornato al target, salito sopra, sceso ancora, o azzerato:
        // in ogni caso non è più il passo abbassato.
        for (current in listOf(8, 9, 15, 6, 0)) {
            assertEquals(
                "$current",
                VolumeNudgeRestoreDecision.ABORT_INTERVENED,
                VolumeNudgePolicy.restoreDecision(currentIndex = current, stepIndex = 7),
            )
        }
    }
}
