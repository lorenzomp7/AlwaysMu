package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeOverridePolicyTest {

    private val output = DeviceKey.CAR
    private val connectionId = 1L
    private val target = 8

    @Test
    fun `prima osservazione applica il target e memorizza l'indice solo dopo il successo`() {
        val plan = VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, 4)

        assertTrue(plan.shouldApply)
        assertNull(plan.state.expectedIndex)

        val applied = VolumeOverridePolicy.onApplied(plan.state)
        assertEquals(target, applied.expectedIndex)
        assertFalse(VolumeOverridePolicy.plan(applied, output, connectionId, target, target).shouldApply)
    }

    @Test
    fun `cambio manuale del volume interrompe il mantenimento per la connessione attiva`() {
        val applied = VolumeOverridePolicy.onApplied(
            VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, 4).state
        )

        val changed = VolumeOverridePolicy.plan(applied, output, connectionId, target, 5)
        assertFalse(changed.shouldApply)
        assertTrue(changed.state.userOverride)
        assertFalse(VolumeOverridePolicy.plan(changed.state, output, connectionId, target, 6).shouldApply)
    }

    @Test
    fun `volume gia al target viene osservato e il successivo cambio manuale e rispettato`() {
        val observed = VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, target)
        assertFalse(observed.shouldApply)
        assertEquals(target, observed.state.expectedIndex)

        val changed = VolumeOverridePolicy.plan(observed.state, output, connectionId, target, 3)
        assertFalse(changed.shouldApply)
        assertTrue(changed.state.userOverride)
    }

    @Test
    fun `nuova connessione o nuovo target riabilita il mantenimento`() {
        val applied = VolumeOverridePolicy.onApplied(
            VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, 4).state
        )
        val overridden = VolumeOverridePolicy.plan(applied, output, connectionId, target, 5)

        val reconnected = VolumeOverridePolicy.plan(overridden.state, output, connectionId + 1, target, 5)
        assertTrue(reconnected.shouldApply)
        assertFalse(reconnected.state.userOverride)

        val changedOutput = VolumeOverridePolicy.plan(
            overridden.state,
            DeviceKey(DeviceKind.WIRED, "USB", ""),
            connectionId,
            target,
            5,
        )
        assertTrue(changedOutput.shouldApply)
        assertFalse(changedOutput.state.userOverride)

        val changedTarget = VolumeOverridePolicy.plan(applied, output, connectionId, target + 1, target)
        assertTrue(changedTarget.shouldApply)
        assertFalse(changedTarget.state.userOverride)
    }

    @Test
    fun `con Mantieni il volume viene imposto sempre anche dopo un cambio a mano`() {
        var st = VolumeOverridePolicy.onApplied(
            VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, 4, enforceVolume = true).state
        )
        // L'utente abbassa a 5: al controllo successivo si torna a 8.
        val p = VolumeOverridePolicy.plan(st, output, connectionId, target, 5, enforceVolume = true)
        assertTrue(p.shouldApply)
        assertFalse(p.state.userOverride)
        st = VolumeOverridePolicy.onApplied(p.state)
        assertFalse(VolumeOverridePolicy.plan(st, output, connectionId, target, target, enforceVolume = true).shouldApply)
        // Anche uno stato già in override (Mantieni appena acceso) torna a imporre il volume.
        val overridden = VolumeOverrideState(output, connectionId, target, target, userOverride = true)
        assertTrue(VolumeOverridePolicy.plan(overridden, output, connectionId, target, 3, enforceVolume = true).shouldApply)
        assertFalse(VolumeOverridePolicy.plan(overridden, output, connectionId, target, 3, enforceVolume = false).shouldApply)
    }

    // ---------- ri-sincronizzazione Bluetooth annullata (Piano N° 43) ----------

    @Test
    fun `nudge annullato al passo abbassato - atteso azzerato e target riapplicabile stesso ambito`() {
        val bt = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        // Nel gap del nudge l'atteso è sincronizzato al passo abbassato.
        val inGap = VolumeOverridePolicy.onRampStep(
            VolumeOverrideState(bt, connectionId, target, target), target - 1,
        )
        assertEquals(target - 1, inGap.expectedIndex)
        // Senza azzeramento, sullo stesso ambito atteso e corrente a
        // target - 1 si confermerebbero: il target non tornerebbe mai
        // (lampo senza nuova connessione, instradamento che torna sullo
        // stesso dispositivo, «Ferma» poi «Avvia»).
        val stuck = VolumeOverridePolicy.plan(inGap, bt, connectionId, target, target - 1)
        assertFalse(stuck.shouldApply)
        assertFalse(stuck.state.userOverride)
        // La cancellazione del nudge, col volume ancora a target - 1,
        // azzera l'atteso senza cambio a mano permanente: il prossimo
        // controllo sullo stesso ambito riapplica il target.
        val cancelled = VolumeOverridePolicy.onRampRetryableStop(inGap)
        assertNull(cancelled.expectedIndex)
        assertFalse(cancelled.userOverride)
        assertEquals(bt, cancelled.outputKey)
        assertEquals(connectionId, cancelled.connectionId)
        assertEquals(target, cancelled.targetIndex)
        val reapply = VolumeOverridePolicy.plan(cancelled, bt, connectionId, target, target - 1)
        assertTrue(reapply.shouldApply)
        assertFalse(reapply.state.userOverride)
        // Se nel frattempo il volume è già tornato al target, il piano lo
        // osserva senza applicare e senza segnare un cambio a mano.
        val backAtTarget = VolumeOverridePolicy.plan(cancelled, bt, connectionId, target, target)
        assertFalse(backAtTarget.shouldApply)
        assertEquals(target, backAtTarget.state.expectedIndex)
        assertFalse(backAtTarget.state.userOverride)
    }

    @Test
    fun `cancellazione rimandata - al ritorno da lampo o routing il target e riapplicabile`() {
        val bt = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        // Nel gap atteso a target - 1; lampo/instradamento sul ripiego:
        // la lettura del ripiego non decide e un controllo lì può aver
        // sovrascritto lo stato con l'ambito dell'altoparlante.
        val onFallback = VolumeOverrideState(
            DeviceKey(DeviceKind.SPEAKER, "", ""), connectionId, 4, 4,
        )
        assertEquals(4, onFallback.expectedIndex)
        // Al ritorno del dispositivo il suo volume è ancora target - 1:
        // atteso azzerato nell'ambito del pending, target riapplicabile
        // sullo stesso ambito senza cambio a mano permanente.
        val returned = VolumeOverridePolicy.afterCancelledNudgeReturn(
            bt, connectionId, target, target - 1,
        )
        assertNull(returned.expectedIndex)
        assertFalse(returned.userOverride)
        assertEquals(bt, returned.outputKey)
        assertEquals(connectionId, returned.connectionId)
        assertEquals(target, returned.targetIndex)
        val reapply = VolumeOverridePolicy.plan(returned, bt, connectionId, target, target - 1)
        assertTrue(reapply.shouldApply)
        assertFalse(reapply.state.userOverride)
    }

    @Test
    fun `cancellazione rimandata - intervento pre-scollegamento resta protetto al ritorno`() {
        val bt = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        // Intervento a mano nel gap prima del lampo (target - 2 o
        // target + 2): al ritorno il volume è diverso da target - 1,
        // l'atteso resta target - 1 nell'ambito del pending anche se lo
        // stato era stato sovrascritto sul ripiego, e il piano lo legge
        // come cambio a mano senza riapplicare il target.
        for (intervened in listOf(target - 2, target + 2)) {
            val returned = VolumeOverridePolicy.afterCancelledNudgeReturn(
                bt, connectionId, target, intervened,
            )
            assertEquals("$intervened", target - 1, returned.expectedIndex)
            assertFalse(returned.userOverride)
            val plan = VolumeOverridePolicy.plan(returned, bt, connectionId, target, intervened)
            assertFalse("$intervened", plan.shouldApply)
            assertTrue("$intervened", plan.state.userOverride)
        }
    }

    // ---------- tetto al volume (Piano N° 29) ----------

    @Test
    fun `onCapped - indice atteso diventa quello del tetto, resto invariato`() {
        val capIndex = 5
        val applied = VolumeOverridePolicy.onApplied(
            VolumeOverridePolicy.plan(VolumeOverrideState(), output, connectionId, target, 4).state
        )
        // L'utente alza a mano sopra il tetto (12): il tetto abbassa a 5 e sincronizza.
        val capped = VolumeOverridePolicy.onCapped(applied, capIndex)
        assertEquals(capIndex, capped.expectedIndex)
        assertEquals(target, capped.targetIndex)
        assertEquals(output, capped.outputKey)
        assertEquals(connectionId, capped.connectionId)
        assertFalse(capped.userOverride)
        // Al tetto il tentativo non riapplica e non segna un cambio a mano.
        val atCap = VolumeOverridePolicy.plan(capped, output, connectionId, target, capIndex)
        assertFalse(atCap.shouldApply)
        assertFalse(atCap.state.userOverride)
        // Sotto il tetto un cambio a mano resta rispettato (override dal prossimo piano).
        val lowered = VolumeOverridePolicy.plan(capped, output, connectionId, target, 3)
        assertFalse(lowered.shouldApply)
        assertTrue(lowered.state.userOverride)
    }

    @Test
    fun `onCapped - con override manuale in corso il tetto sincronizza senza riabilitare il target`() {
        val overridden = VolumeOverrideState(output, connectionId, target, target, userOverride = true)
        val capped = VolumeOverridePolicy.onCapped(overridden, 5)
        assertEquals(5, capped.expectedIndex)
        assertTrue(capped.userOverride)
        // Sotto il tetto il volume manuale resta; sopra lo riabbassa il tetto, non il piano.
        assertFalse(VolumeOverridePolicy.plan(capped, output, connectionId, target, 3).shouldApply)
        assertFalse(VolumeOverridePolicy.plan(capped, output, connectionId, target, 12).shouldApply)
        // Nuova connessione o nuovo target: il piano torna ad applicare (già col tetto).
        assertTrue(VolumeOverridePolicy.plan(capped, output, connectionId + 1, target, 3).shouldApply)
    }

    @Test
    fun `onCapped - stato fresco senza target, il tentativo successivo applica lo scelto col tetto`() {
        val capped = VolumeOverridePolicy.onCapped(VolumeOverrideState(), 5)
        assertEquals(5, capped.expectedIndex)
        assertNull(capped.targetIndex)
        assertTrue(VolumeOverridePolicy.plan(capped, output, connectionId, target, 5).shouldApply)
    }
}
