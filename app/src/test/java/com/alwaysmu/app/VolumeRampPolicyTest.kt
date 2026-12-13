package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRampPolicyTest {

    @Test
    fun `salita ampia - parte 2 passi sotto il target`() {
        assertEquals(listOf(8, 9, 10), VolumeRampPolicy.plan(0, 10, 15))
        assertEquals(listOf(8, 9, 10), VolumeRampPolicy.plan(7, 10, 15))
        assertEquals(listOf(9, 10), VolumeRampPolicy.plan(8, 10, 15))
        assertEquals(listOf(6, 7, 8), VolumeRampPolicy.plan(2, 8, 15))
        assertTrue(VolumeRampPolicy.isGradual(0, 10, 15))
        assertTrue(VolumeRampPolicy.isGradual(8, 10, 15))
    }

    @Test
    fun `salita di un solo indice immediata e non graduale`() {
        assertEquals(listOf(10), VolumeRampPolicy.plan(9, 10, 15))
        assertFalse(VolumeRampPolicy.isGradual(9, 10, 15))
    }

    @Test
    fun `discesa e gia al target senza passi`() {
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(10, 5, 15))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(15, 0, 15))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(7, 7, 15))
        assertFalse(VolumeRampPolicy.isGradual(10, 5, 15))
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
        assertEquals(listOf(6, 7, 8), VolumeRampPolicy.plan(5, 10, 8))
        assertEquals(listOf(13, 14, 15), VolumeRampPolicy.plan(12, 99, 15))
        assertEquals(listOf(1, 2, 3), VolumeRampPolicy.plan(-4, 3, 15))
    }

    @Test
    fun `massimo zero o uno nessun passo graduale`() {
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 0, 0))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 5, 0))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 5, -3))
        assertEquals(listOf(1), VolumeRampPolicy.plan(0, 1, 1))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(1, 0, 1))
        assertFalse(VolumeRampPolicy.isGradual(0, 1, 1))
    }

    @Test
    fun `proprieta - monotona al massimo tre passi e ultimo esattamente il target`() {
        for (max in listOf(1, 7, 15, 25, 30)) {
            for (from in 0..max) {
                for (to in 0..max) {
                    val steps = VolumeRampPolicy.plan(from, to, max)
                    if (to <= from) {
                        assertTrue("max=$max from=$from to=$to", steps.isEmpty())
                        continue
                    }
                    assertEquals("max=$max from=$from to=$to", to, steps.last())
                    assertTrue(steps.all { it in (from + 1)..max })
                    assertEquals(minOf(to - from, VolumeRampPolicy.START_BELOW_STEPS + 1), steps.size)
                    steps.zipWithNext().forEach { (a, b) -> assertEquals(a + 1, b) }
                }
            }
        }
    }

    @Test
    fun `passo ogni mezzo secondo e partenza due passi sotto`() {
        assertEquals(500L, VolumeRampPolicy.STEP_DELAY_MS)
        assertEquals(2, VolumeRampPolicy.START_BELOW_STEPS)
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
        // Rampa da 2 a 10: passi riusciti 8 e 9 sincronizzano l'indice atteso.
        var state = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2).state
        for (step in VolumeRampPolicy.plan(2, 10, 15).take(2)) {
            state = VolumeOverridePolicy.onRampStep(state, step)
        }
        assertEquals(9, state.expectedIndex)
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
        // Rampa da 2 a 10 con passi riusciti 8 e 9, poi il passo 10 rifiutato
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
        // Rampa da 2 a 10 fermata a metà (primi due passi riusciti) spegnendo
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

    @Test
    fun `prima del play solo il punto di partenza 2 passi sotto`() {
        assertEquals(8, VolumeRampPolicy.preStartIndex(0, 10, 15))
        assertEquals(8, VolumeRampPolicy.preStartIndex(7, 10, 15))
        assertEquals(9, VolumeRampPolicy.preStartIndex(9, 10, 15))
        assertEquals(6, VolumeRampPolicy.preStartIndex(6, 3, 15))
        assertEquals(6, VolumeRampPolicy.preStartIndex(2, 8, 8))
        assertEquals(4, VolumeRampPolicy.preStartIndex(4, 99, 0))
        // Dal punto di partenza la salita dopo PLAYING è [t-1, t].
        assertEquals(listOf(9, 10), VolumeRampPolicy.plan(VolumeRampPolicy.preStartIndex(0, 10, 15), 10, 15))
    }

    @Test
    fun `la rampa aspetta la musica nel tentativo`() {
        assertTrue(VolumeRampPolicy.holdsRamp(attemptInProgress = true, playingSeen = false))
        assertFalse(VolumeRampPolicy.holdsRamp(attemptInProgress = true, playingSeen = true))
        assertFalse(VolumeRampPolicy.holdsRamp(attemptInProgress = false, playingSeen = false))
    }

    @Test
    fun `ogni cambio dell utente oltre piu o meno 1 ferma la salita, in su e in giu`() {
        // Atteso 8 (anche subito dopo il salto iniziale): 7, 8 e 9 sono tolleranza Bluetooth.
        assertFalse(VolumeRampPolicy.shouldAbort(8, 7))
        assertFalse(VolumeRampPolicy.shouldAbort(8, 8))
        assertFalse(VolumeRampPolicy.shouldAbort(8, 9))
        // Abbassato o alzato dall'utente: la rampa si ferma e il suo volume resta.
        for (c in listOf(0, 2, 5, 6, 10, 15)) assertTrue("letto $c", VolumeRampPolicy.shouldAbort(8, c))
    }

    @Test
    fun `sequenza piano, punto di partenza, PLAYING, piano - la salita parte con solo all avvio e con sempre`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        for (enforce in listOf(false, true)) {
            // Inizio tentativo: volume 2, target 10.
            val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2, enforce)
            assertTrue(first.shouldApply)
            val pre = VolumeRampPolicy.preStartIndex(2, 10, 15)
            assertEquals(8, pre)
            var state = VolumeOverridePolicy.onRampPreStart(first.state, pre)
            // Un controllo durante l'attesa del play: resta in attesa, punto di partenza invariato.
            val during = VolumeOverridePolicy.plan(state, output, 1L, 10, pre, enforce)
            assertTrue("enforce=$enforce", during.shouldApply)
            state = VolumeOverridePolicy.onRampPreStart(during.state, VolumeRampPolicy.preStartIndex(pre, 10, 15))
            // PLAYING: il volume è ancora al punto di partenza, la salita va fatta.
            val playing = VolumeOverridePolicy.plan(state, output, 1L, 10, pre, enforce)
            assertTrue("enforce=$enforce", playing.shouldApply)
            assertFalse(playing.state.userOverride)
            assertEquals(listOf(9, 10), VolumeRampPolicy.plan(pre, 10, 15))
        }
    }

    @Test
    fun `punto di partenza poi volume cambiato a mano - con solo all avvio si rispetta`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2)
        val state = VolumeOverridePolicy.onRampPreStart(first.state, 8)
        val playing = VolumeOverridePolicy.plan(state, output, 1L, 10, 5)
        assertFalse(playing.shouldApply)
        assertTrue(playing.state.userOverride)
        assertFalse(playing.state.rampPending)
    }

    @Test
    fun `musica partita dopo la fine del tentativo - la salita in attesa riprende entro 30 s`() {
        assertEquals(30_000L, VolumeRampPolicy.PENDING_RAMP_WINDOW_MS)
        assertTrue(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, 0L))
        assertTrue(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, 30_000L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, 30_001L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, null))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, -1L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(false, true, false, true, 1_000L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, false, false, true, 1_000L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, true, true, 1_000L))
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, false, false, 1_000L))
        // Sequenza: punto di partenza, tentativo finito senza PLAYING, poi la musica parte:
        // il piano applica (la rampa sale) se il volume è ancora al punto di partenza.
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2)
        val state = VolumeOverridePolicy.onRampPreStart(first.state, 8)
        assertTrue(VolumeRampPolicy.resumesPendingRamp(state.rampPending, true, false, true, 9_000L))
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 10, 8).shouldApply)
    }

    @Test
    fun `punto di partenza riportato a pre piu o meno 1 dal Bluetooth - la salita parte comunque`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2)
        val state = VolumeOverridePolicy.onRampPreStart(first.state, 8)
        for (reported in listOf(7, 8, 9)) {
            val p = VolumeOverridePolicy.plan(state, output, 1L, 10, reported)
            assertTrue("letto $reported", p.shouldApply)
            assertFalse(p.state.userOverride)
        }
        // Oltre la tolleranza, o già al target o sopra: non si sale.
        assertFalse(VolumeOverridePolicy.plan(state, output, 1L, 10, 6).shouldApply)
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 10, 6).state.userOverride)
        val nearTarget = VolumeOverridePolicy.onRampPreStart(first.state, 9)
        val atTarget = VolumeOverridePolicy.plan(nearTarget, output, 1L, 10, 10)
        assertFalse(atTarget.shouldApply)
        assertFalse(atTarget.state.userOverride)
        assertEquals(10, atTarget.state.expectedIndex)
    }

    @Test
    fun `tetto, applicazione e stop riprovabile azzerano la salita in attesa`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2)
        val pending = VolumeOverridePolicy.onRampPreStart(first.state, 8)
        // Tentativo fallito (resta in attesa), l'utente alza a 14, il tetto (12) riporta giù.
        val capped = VolumeOverridePolicy.onCapped(pending, 12)
        assertFalse(capped.rampPending)
        // Tentativo dopo: il volume al tetto è dell'utente, non scende al target 10.
        assertFalse(VolumeOverridePolicy.plan(capped, output, 1L, 10, 12).shouldApply)
        assertFalse(VolumeOverridePolicy.onApplied(pending).rampPending)
        assertFalse(VolumeOverridePolicy.onRampRetryableStop(pending).rampPending)
    }

    @Test
    fun `la salita in attesa non riprende se suona un altra app`() {
        assertFalse(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, 1_000L, otherAppPlaying = true))
        assertTrue(VolumeRampPolicy.resumesPendingRamp(true, true, false, true, 1_000L, otherAppPlaying = false))
        // Permissiva: pacchetto ignoto (standard) non blocca; noto e diverso sì.
        assertFalse(VolumeRampPolicy.otherAppPlaying(null, "com.spotify.music"))
        assertFalse(VolumeRampPolicy.otherAppPlaying("", "com.spotify.music"))
        assertFalse(VolumeRampPolicy.otherAppPlaying("com.spotify.music", "com.spotify.music"))
        assertTrue(VolumeRampPolicy.otherAppPlaying("com.whatsapp", "com.spotify.music"))
        assertTrue(VolumeRampPolicy.otherAppPlaying("com.whatsapp", null))
    }

    @Test
    fun `ripresa dopo la fine del tentativo - pre meno 1 e un cambio a mano`() {
        val output = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:BB")
        val first = VolumeOverridePolicy.plan(VolumeOverrideState(), output, 1L, 10, 2)
        val state = VolumeOverridePolicy.onRampPreStart(first.state, 8)
        val resumed = VolumeOverridePolicy.plan(state, output, 1L, 10, 7, tolerantPending = false)
        assertFalse(resumed.shouldApply)
        assertTrue(resumed.state.userOverride)
        // Esattamente al punto di partenza: la salita riprende anche senza tolleranza.
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 10, 8, tolerantPending = false).shouldApply)
        // Nel tentativo (finishPlaying) la tolleranza resta.
        assertTrue(VolumeOverridePolicy.plan(state, output, 1L, 10, 7).shouldApply)
    }

    @Test
    fun `ripresa solo nello stesso ambito e col volume scelto invariato`() {
        assertTrue(VolumeRampPolicy.samePendingScope(true, true, 10, 10))
        assertFalse(VolumeRampPolicy.samePendingScope(true, true, 10, 9))
        assertFalse(VolumeRampPolicy.samePendingScope(true, true, null, 10))
        assertFalse(VolumeRampPolicy.samePendingScope(false, true, 10, 10))
        assertFalse(VolumeRampPolicy.samePendingScope(true, false, 10, 10))
    }

    /** Salita senza punto di partenza (fuori dal tentativo), Bluetooth che rimanda una volta il volume vecchio. */
    private fun simulateWithEcho(from: Int, target: Int, max: Int, touch: Int? = null): Pair<Boolean, Int> {
        var volume = from
        var echo: Int? = null
        var expected = from
        var pendingEchoRead: Int? = null
        for ((i, step) in VolumeRampPolicy.plan(from, target, max).withIndex()) {
            // Il tocco dell'utente (se c'è) arriva al posto della lettura dopo il salto.
            val read = if (touch != null && i == 1) touch else pendingEchoRead ?: volume
            pendingEchoRead = null
            if (VolumeRampPolicy.shouldAbortStep(expected, read, echo)) return false to read
            echo = VolumeRampPolicy.echoAfterStep(expected, step)
            if (echo != null) pendingEchoRead = expected // l'eco: alla prima lettura il volume vecchio
            volume = step
            expected = step
        }
        return true to volume
    }

    @Test
    fun `fuori dal tentativo - l eco del volume vecchio dopo il salto non ferma la salita`() {
        for (from in 0..12) for (target in (from + 2)..15) {
            val (ok, end) = simulateWithEcho(from, target, 15)
            assertTrue("from=$from target=$target", ok)
            assertEquals(target, end)
        }
        // Un tocco vero dopo il salto (valore diverso dall'eco, oltre ±1) la ferma.
        assertFalse(simulateWithEcho(0, 10, 15, touch = 4).first)
        assertFalse(simulateWithEcho(0, 10, 15, touch = 12).first)
        // L'eco si tollera solo alla prima lettura e solo esattamente.
        assertFalse(VolumeRampPolicy.shouldAbortStep(8, 0, 0))
        assertTrue(VolumeRampPolicy.shouldAbortStep(8, 1, 0))
        assertTrue(VolumeRampPolicy.shouldAbortStep(8, 0, null))
        assertEquals(0, VolumeRampPolicy.echoAfterStep(0, 8))
        assertEquals(null, VolumeRampPolicy.echoAfterStep(8, 9))
    }

    @Test
    fun `la tolleranza larga dopo il salto non esiste piu`() {
        // Se il servizio tornasse alla vecchia shouldAbortAfterJump non compilerebbe: la funzione
        // non c'è più nella policy (Piano N° 28, ogni tocco oltre ±1 ferma la rampa).
        assertTrue(VolumeRampPolicy::class.java.methods.none { it.name == "shouldAbortAfterJump" })
    }
}
