package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRampPolicyTest {

    @Test
    fun `salita ampia - un indice alla volta fino al target`() {
        assertEquals(listOf(3, 4, 5, 6, 7, 8), VolumeRampPolicy.plan(2, 8, 15))
        assertEquals(listOf(1, 2, 3), VolumeRampPolicy.plan(0, 3, 15))
        assertTrue(VolumeRampPolicy.isGradual(2, 8, 15))
    }

    @Test
    fun `salita di un solo indice immediata`() {
        assertEquals(listOf(6), VolumeRampPolicy.plan(5, 6, 15))
        assertFalse(VolumeRampPolicy.isGradual(5, 6, 15))
    }

    @Test
    fun `discesa immediata in un passo solo`() {
        assertEquals(listOf(3), VolumeRampPolicy.plan(12, 3, 15))
        assertEquals(listOf(0), VolumeRampPolicy.plan(15, 0, 15))
        assertFalse(VolumeRampPolicy.isGradual(12, 3, 15))
    }

    @Test
    fun `gia al target nessun passo`() {
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(7, 7, 15))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 0, 15))
        assertFalse(VolumeRampPolicy.isGradual(7, 7, 15))
    }

    @Test
    fun `mai sopra min scelto tetto ne sopra il massimo del flusso`() {
        // Come il servizio: il target è già min(scelto, tetto) (Piano N° 29).
        val chosen = VolumeMath.indexFor(80, 15)
        val cap = VolumeMath.indexFor(50, 15)
        val target = minOf(chosen, cap)
        val steps = VolumeRampPolicy.plan(1, target, 15)
        assertEquals(target, steps.last())
        assertTrue(steps.all { it <= cap })
        // Target fuori scala limitato al massimo del flusso, partenza negativa a 0.
        assertEquals(listOf(14, 15), VolumeRampPolicy.plan(13, 99, 15))
        assertEquals(listOf(1, 2, 3), VolumeRampPolicy.plan(-4, 3, 15))
    }

    @Test
    fun `massimo zero o uno nessun passo graduale`() {
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 0, 0))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 5, 0))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 5, -3))
        assertEquals(listOf(1), VolumeRampPolicy.plan(0, 1, 1))
        assertEquals(listOf(0), VolumeRampPolicy.plan(1, 0, 1))
        assertFalse(VolumeRampPolicy.isGradual(0, 1, 1))
    }

    @Test
    fun `proprieta - monotona passi di uno e ultimo esattamente il target`() {
        for (max in listOf(1, 7, 15, 25, 30)) {
            for (from in 0..max) {
                for (to in 0..max) {
                    val steps = VolumeRampPolicy.plan(from, to, max)
                    if (from == to) {
                        assertTrue("max=$max from=$from to=$to", steps.isEmpty())
                        continue
                    }
                    assertEquals("max=$max from=$from to=$to", to, steps.last())
                    assertTrue(steps.all { it in 0..max })
                    if (to > from + 1) {
                        // Salita graduale: ogni passo sale di esattamente un indice.
                        assertEquals(to - from, steps.size)
                        var previous = from
                        for (step in steps) {
                            assertEquals(previous + 1, step)
                            previous = step
                        }
                    } else {
                        // Discesa o un solo indice: immediato.
                        assertEquals(listOf(to), steps)
                    }
                }
            }
        }
    }

    @Test
    fun `passo circa un secondo`() {
        assertEquals(1_000L, VolumeRampPolicy.STEP_DELAY_MS)
    }

    @Test
    fun `shouldAbort - tolleranza di un indice per il ritardo Bluetooth`() {
        // Atteso 5: letto 4, 5 o 6 è ritardo di riporto, la salita continua.
        assertFalse(VolumeRampPolicy.shouldAbort(5, 4))
        assertFalse(VolumeRampPolicy.shouldAbort(5, 5))
        assertFalse(VolumeRampPolicy.shouldAbort(5, 6))
        // Oltre ±1 è un cambio a mano, in giù o in su: si interrompe.
        assertTrue(VolumeRampPolicy.shouldAbort(5, 3))
        assertTrue(VolumeRampPolicy.shouldAbort(5, 0))
        assertTrue(VolumeRampPolicy.shouldAbort(5, 7))
        assertTrue(VolumeRampPolicy.shouldAbort(5, 15))
    }

    @Test
    fun `cambio manuale durante la salita - abort e nessuna ripresa nello stesso ambito`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        // Rampa da 2 a 10: passi riusciti 3 e 4 sincronizzano l'indice atteso.
        var state = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2).state
        for (step in VolumeRampPolicy.plan(2, 10, 15).take(2)) {
            state = VolumeOverridePolicy.onRampStep(state, step)
        }
        assertEquals(4, state.expectedIndex)
        // L'utente abbassa a 1: oltre la tolleranza, abort; il servizio segna
        // il cambio a mano e lascia il volume com'è.
        assertTrue(VolumeRampPolicy.shouldAbort(state.expectedIndex!!, 1))
        state = state.copy(userOverride = true)
        assertFalse(VolumeOverridePolicy.plan(state, output, 1L, 10, 1).shouldApply)
        // Nessuna ripresa finché non cambia connessione o target.
        assertFalse(VolumeOverridePolicy.plan(state, output, 1L, 10, 4).shouldApply)
        assertTrue(VolumeOverridePolicy.plan(state, output, 2L, 10, 1).shouldApply)
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 12, 1).shouldApply)
    }

    @Test
    fun `passo fallito - nessun cambio manuale, il prossimo controllo riprova`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        // Rampa da 2 a 10 con passi riusciti 3 e 4, poi il passo 5 rifiutato
        // da Android: non è un cambio a mano, l'atteso si azzera.
        var state = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2).state
        for (step in VolumeRampPolicy.plan(2, 10, 15).take(2)) {
            state = VolumeOverridePolicy.onRampStep(state, step)
        }
        state = VolumeOverridePolicy.onRampRetryableStop(state)
        assertNull(state.expectedIndex)
        assertFalse(state.userOverride)
        assertEquals(10, state.targetIndex)
        // Prossimo controllo/tentativo nello stesso ambito: riapplica il
        // target dal volume corrente, come un'applicazione immediata fallita.
        val retry = VolumeOverridePolicy.plan(state, output, 1L, 10, 4)
        assertTrue(retry.shouldApply)
        assertFalse(retry.state.userOverride)
        // Anche il primo passo fallito (atteso già nullo) resta riprovabile.
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2).state
        val stopped = VolumeOverridePolicy.onRampRetryableStop(first)
        assertNull(stopped.expectedIndex)
        assertFalse(stopped.userOverride)
        assertTrue(VolumeOverridePolicy.plan(stopped, output, 1L, 10, 2).shouldApply)
        // Se nel frattempo il volume è già al target: osservato, niente apply.
        val atTarget = VolumeOverridePolicy.plan(state, output, 1L, 10, 10)
        assertFalse(atTarget.shouldApply)
        assertEquals(10, atTarget.state.expectedIndex)
        assertFalse(atTarget.state.userOverride)
    }

    @Test
    fun `opt-in spento a rampa in corso - stop riprovabile, poi immediato`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        // Rampa da 2 a 10 fermata a metà (passi 3 e 4 riusciti) spegnendo
        // l'opt-in: stesso stop riprovabile del passo fallito, nessun
        // userOverride permanente col target non raggiunto.
        var state = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2).state
        for (step in VolumeRampPolicy.plan(2, 10, 15).take(2)) {
            state = VolumeOverridePolicy.onRampStep(state, step)
        }
        state = VolumeOverridePolicy.onRampRetryableStop(state)
        assertNull(state.expectedIndex)
        assertFalse(state.userOverride)
        // Il prossimo controllo riapplica; con l'opt-in spento il servizio
        // applica subito invece che a passi.
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 10, 4).shouldApply)
    }

    @Test
    fun `guardia target per indice - cambio percentuale stesso indice non ferma`() {
        // La guardia del servizio confronta solo
        // volumeIndexFor(percentuale effettiva) col targetIndex: su max 15
        // il 53% e il 55% cadono sullo stesso indice, il 60% no.
        val targetIndex = VolumeMath.indexFor(53, 15)
        assertEquals(targetIndex, VolumeMath.indexFor(55, 15))
        assertTrue(VolumeMath.indexFor(60, 15) != targetIndex)
    }

    @Test
    fun `onRampStep sincronizza solo l'indice atteso`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val state = VolumeOverrideState(output, 3L, targetIndex = 10, expectedIndex = 2)
        val stepped = VolumeOverridePolicy.onRampStep(state, 3)
        assertEquals(3, stepped.expectedIndex)
        assertEquals(10, stepped.targetIndex)
        assertEquals(output, stepped.outputKey)
        assertEquals(3L, stepped.connectionId)
        assertFalse(stepped.userOverride)
        // Ultimo passo: atteso = target, come onApplied.
        assertEquals(
            VolumeOverridePolicy.onApplied(state),
            VolumeOverridePolicy.onRampStep(state, 10),
        )
    }
}
