package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ri-sincronizzazione del volume Bluetooth (Piano N° 43): matrice pura. */
class VolumeNudgePolicyTest {

    private fun decide(
        kind: DeviceKind? = DeviceKind.BLUETOOTH,
        optIn: Boolean = true,
        fixedVolume: Boolean = false,
        targetIndex: Int = 8,
        maxIndex: Int = 15,
    ): VolumeNudgeDecision = VolumeNudgePolicy.decide(kind, optIn, fixedVolume, targetIndex, maxIndex)

    @Test
    fun `attesa tra passo giu e ripristino mezzo secondo`() {
        assertEquals(500L, VolumeNudgePolicy.STEP_GAP_MS)
    }

    @Test
    fun `bluetooth opt-in acceso - un passo giu sotto il target`() {
        assertEquals(VolumeNudgeDecision.Nudge(downIndex = 7), decide())
        // Target al massimo del flusso: si scende di uno, mai sopra il target.
        assertEquals(
            VolumeNudgeDecision.Nudge(downIndex = 14),
            decide(targetIndex = 15, maxIndex = 15),
        )
        // Target 1: giù a 0, poi ripristino a 1.
        assertEquals(
            VolumeNudgeDecision.Nudge(downIndex = 0),
            decide(targetIndex = 1, maxIndex = 15),
        )
        // Massimo 1 con target 1: l'unico passo possibile.
        assertEquals(
            VolumeNudgeDecision.Nudge(downIndex = 0),
            decide(targetIndex = 1, maxIndex = 1),
        )
    }

    @Test
    fun `passo giu sempre sotto il target e target mai sopra il massimo`() {
        for (max in 1..30) {
            for (target in 1..max) {
                val d = decide(targetIndex = target, maxIndex = max)
                assertTrue("$target/$max", d is VolumeNudgeDecision.Nudge)
                val down = (d as VolumeNudgeDecision.Nudge).downIndex
                assertTrue("$down < $target <= $max", down < target && target <= max)
                assertEquals(target - 1, down)
            }
        }
    }

    @Test
    fun `solo bluetooth - cablato auto altoparlante e ignoto saltano`() {
        for (kind in listOf(DeviceKind.WIRED, DeviceKind.CAR, DeviceKind.SPEAKER, null)) {
            assertEquals(
                "$kind",
                VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.NOT_BLUETOOTH),
                decide(kind = kind),
            )
        }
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
    fun `target zero salta - mai su poi giu`() {
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_ZERO),
            decide(targetIndex = 0),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_ZERO),
            decide(targetIndex = -1),
        )
    }

    @Test
    fun `massimo sotto uno o target sopra il massimo salta`() {
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(targetIndex = 0, maxIndex = 0),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(targetIndex = 1, maxIndex = 0),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX),
            decide(targetIndex = 1, maxIndex = -5),
        )
        assertEquals(
            VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_ABOVE_MAX),
            decide(targetIndex = 16, maxIndex = 15),
        )
    }

    @Test
    fun `ripristino solo dal passo abbassato esatto`() {
        assertEquals(
            VolumeNudgeRestoreDecision.RESTORE,
            VolumeNudgePolicy.restoreDecision(currentIndex = 7, targetIndex = 8),
        )
        assertEquals(
            VolumeNudgeRestoreDecision.RESTORE,
            VolumeNudgePolicy.restoreDecision(currentIndex = 0, targetIndex = 1),
        )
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
                    activeIsPendingDevice = false, currentIndex = fallback, targetIndex = 8,
                ),
            )
        }
    }

    @Test
    fun `cancellazione sul dispositivo del pending - azzera solo da target meno 1`() {
        assertEquals(
            VolumeNudgeCancelDecision.CLEAR_EXPECTED,
            VolumeNudgePolicy.cancelDecision(
                activeIsPendingDevice = true, currentIndex = 7, targetIndex = 8,
            ),
        )
        // Intervento nel gap: atteso resta, il piano lo legge a mano.
        for (current in listOf(6, 8, 9, 10, 0)) {
            assertEquals(
                "$current",
                VolumeNudgeCancelDecision.KEEP_EXPECTED,
                VolumeNudgePolicy.cancelDecision(
                    activeIsPendingDevice = true, currentIndex = current, targetIndex = 8,
                ),
            )
        }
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
                VolumeNudgePolicy.restoreDecision(currentIndex = current, targetIndex = 8),
            )
        }
    }
}
