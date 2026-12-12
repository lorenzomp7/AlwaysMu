package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sorveglianza del volume dopo la connessione (Piano N° 11): policy pura. */
class VolumeGuardPolicyTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")

    private fun start(target: Int = 9, now: Long = 10_000L) =
        VolumeGuardPolicy.start(connectionId = 3L, outputKey = car, targetIndex = target, nowMs = now)

    @Test
    fun `attesa di stabilizzazione - 1,5 s dalla connessione`() {
        assertEquals(1_500L, VolumeGuardPolicy.SETTLE_MS)
        assertEquals(4_000L, VolumeGuardPolicy.WINDOW_MS)
        assertEquals(1, VolumeGuardPolicy.TOLERANCE)
        // Nessuna connessione nota: nessuna attesa.
        assertEquals(0L, VolumeGuardPolicy.settleDelayMs(0L, 5_000L))
        // Appena connesso: attesa piena; a metà: il resto; oltre: zero.
        assertEquals(1_500L, VolumeGuardPolicy.settleDelayMs(5_000L, 5_000L))
        assertEquals(500L, VolumeGuardPolicy.settleDelayMs(5_000L, 6_000L))
        assertEquals(0L, VolumeGuardPolicy.settleDelayMs(5_000L, 6_500L))
        assertEquals(0L, VolumeGuardPolicy.settleDelayMs(5_000L, 60_000L))
        // Orologio indietro: nessuna attesa inventata.
        assertEquals(0L, VolumeGuardPolicy.settleDelayMs(5_000L, 4_000L))
    }

    @Test
    fun `salto del sistema - reimposta il target, esempio autoradio 100 contro profilo 60`() {
        // Massimo 15: profilo 60% = indice 9, autoradio salvata a 100% = indice 15.
        val state = start(target = 9)
        val decision = VolumeGuardPolicy.onObserved(state, observedIndex = 15, nowMs = 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, decision.action)
        assertEquals(9, decision.state.lastObservedIndex)
        assertEquals(1, decision.state.reapplies)
        assertFalse(decision.state.userStopped)
        // Il nostro ripristino osservato non fa nulla.
        val echo = VolumeGuardPolicy.onObserved(decision.state, 9, 11_100L)
        assertEquals(VolumeGuardAction.IGNORE, echo.action)
        // Anche un salto in giù lontano dal target è del sistema.
        val down = VolumeGuardPolicy.onObserved(state, 3, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, down.action)
    }

    @Test
    fun `tolleranza piu o meno 1 - mai reimposto`() {
        val state = start(target = 9)
        val up = VolumeGuardPolicy.onObserved(state, 10, 11_000L)
        assertEquals(VolumeGuardAction.IGNORE, up.action)
        assertEquals(10, up.state.lastObservedIndex)
        assertTrue(up.state.stepChangeSeen)
        val back = VolumeGuardPolicy.onObserved(up.state, 9, 11_200L)
        assertEquals(VolumeGuardAction.IGNORE, back.action)
        val down = VolumeGuardPolicy.onObserved(state, 8, 11_000L)
        assertEquals(VolumeGuardAction.IGNORE, down.action)
    }

    @Test
    fun `tasti dell utente a passi - si smette e non si reimpone piu`() {
        var state = start(target = 9)
        // Primo passo entro la tolleranza, secondo oltre: è l'utente.
        state = VolumeGuardPolicy.onObserved(state, 10, 11_000L).state
        val stop = VolumeGuardPolicy.onObserved(state, 11, 11_300L)
        assertEquals(VolumeGuardAction.STOP_USER, stop.action)
        assertTrue(stop.state.userStopped)
        // Altri passi: solo registrati, mai reimposti (anche un salto dopo).
        val more = VolumeGuardPolicy.onObserved(stop.state, 13, 11_600L)
        assertEquals(VolumeGuardAction.IGNORE, more.action)
        assertEquals(13, more.state.lastObservedIndex)
        // Anche in giù a passi.
        var down = start(target = 9)
        down = VolumeGuardPolicy.onObserved(down, 8, 11_000L).state
        assertEquals(
            VolumeGuardAction.STOP_USER,
            VolumeGuardPolicy.onObserved(down, 7, 11_300L).action,
        )
    }

    @Test
    fun `ripristini al massimo 3 - poi si smette di contendere`() {
        var state = start(target = 9)
        repeat(VolumeGuardPolicy.MAX_REAPPLIES) { i ->
            val d = VolumeGuardPolicy.onObserved(state, 15, 11_000L + i * 100L)
            assertEquals(VolumeGuardAction.REAPPLY, d.action)
            state = d.state
        }
        val giveUp = VolumeGuardPolicy.onObserved(state, 15, 11_500L)
        assertEquals(VolumeGuardAction.STOP_LIMIT, giveUp.action)
        assertTrue(giveUp.state.userStopped)
        assertFalse(giveUp.state.stepChangeSeen)
    }

    @Test
    fun `tasto poi salti del sistema - il volume del sistema non si salva`() {
        var state = start(target = 9)
        // Tasto dell'utente entro la tolleranza: passo visto.
        state = VolumeGuardPolicy.onObserved(state, 10, 11_000L).state
        assertTrue(state.stepChangeSeen)
        // Poi il sistema ripristina il suo volume a salti: reimposto ogni
        // volta, e il passo precedente non conta più.
        repeat(VolumeGuardPolicy.MAX_REAPPLIES) { i ->
            val d = VolumeGuardPolicy.onObserved(state, 15, 11_200L + i * 100L)
            assertEquals(VolumeGuardAction.REAPPLY, d.action)
            assertFalse(d.state.stepChangeSeen)
            state = d.state
        }
        // Ultimo salto oltre il limite: resta il volume del sistema, ma non
        // è un cambio a mano e non va salvato nel profilo.
        val giveUp = VolumeGuardPolicy.onObserved(state, 15, 11_600L)
        assertEquals(VolumeGuardAction.STOP_LIMIT, giveUp.action)
        assertEquals(15, giveUp.state.lastObservedIndex)
        assertFalse(giveUp.state.stepChangeSeen)
        assertFalse(VolumeGuardPolicy.shouldSave(giveUp.state, saveEnabled = true))
        // Un altro salto dopo il limite non riaccende il salvataggio.
        val moreJump = VolumeGuardPolicy.onObserved(giveUp.state, 12, 11_800L)
        assertEquals(VolumeGuardAction.IGNORE, moreJump.action)
        assertFalse(VolumeGuardPolicy.shouldSave(moreJump.state, saveEnabled = true))
        // Un passo coi tasti dopo il limite invece è dell'utente: si salva.
        val userStep = VolumeGuardPolicy.onObserved(giveUp.state, 14, 11_800L)
        assertEquals(VolumeGuardAction.IGNORE, userStep.action)
        assertTrue(userStep.state.stepChangeSeen)
        assertTrue(VolumeGuardPolicy.shouldSave(userStep.state, saveEnabled = true))
    }

    @Test
    fun `finestra scaduta - nessuna classificazione`() {
        val state = start(target = 9, now = 10_000L)
        assertEquals(14_000L, state.endsAtMs)
        val atEnd = VolumeGuardPolicy.onObserved(state, 15, 14_000L)
        assertEquals(VolumeGuardAction.REAPPLY, atEnd.action)
        val expired = VolumeGuardPolicy.onObserved(state, 15, 14_001L)
        assertEquals(VolumeGuardAction.EXPIRED, expired.action)
        assertEquals(state, expired.state)
    }

    @Test
    fun `salvataggio opzionale - solo cambio a passi con opzione accesa`() {
        var state = start(target = 9)
        // Nessun cambio: niente da salvare.
        assertFalse(VolumeGuardPolicy.shouldSave(state, saveEnabled = true))
        // Un passo entro la tolleranza: salvabile (valore finale diverso).
        state = VolumeGuardPolicy.onObserved(state, 10, 11_000L).state
        assertTrue(VolumeGuardPolicy.shouldSave(state, saveEnabled = true))
        assertFalse(VolumeGuardPolicy.shouldSave(state, saveEnabled = false))
        // Tornato al target: niente da salvare.
        val back = VolumeGuardPolicy.onObserved(state, 9, 11_200L).state
        assertFalse(VolumeGuardPolicy.shouldSave(back, saveEnabled = true))
        // Salto del sistema reimpostato: mai salvato.
        val jump = VolumeGuardPolicy.onObserved(start(target = 9), 15, 11_000L).state
        assertFalse(VolumeGuardPolicy.shouldSave(jump, saveEnabled = true))
        // Cambio a passi oltre la tolleranza: salvato al valore finale.
        var user = VolumeGuardPolicy.onObserved(start(target = 9), 10, 11_000L).state
        user = VolumeGuardPolicy.onObserved(user, 11, 11_300L).state
        user = VolumeGuardPolicy.onObserved(user, 12, 11_600L).state
        assertTrue(VolumeGuardPolicy.shouldSave(user, saveEnabled = true))
    }

    @Test
    fun `blocco imposizioni - stessa connessione dispositivo e target soltanto`() {
        assertTrue(VolumeGuardPolicy.blocksApply(3L, car, 9, 3L, car, 9))
        // Nuova connessione: si riprende.
        assertFalse(VolumeGuardPolicy.blocksApply(3L, car, 9, 4L, car, 9))
        // Target cambiato dall'utente: si riprende.
        assertFalse(VolumeGuardPolicy.blocksApply(3L, car, 9, 3L, car, 10))
        // Altro dispositivo o nessun blocco registrato.
        assertFalse(
            VolumeGuardPolicy.blocksApply(3L, car, 9, 3L, DeviceKey(DeviceKind.WIRED, "USB", ""), 9),
        )
        assertFalse(VolumeGuardPolicy.blocksApply(null, null, null, 3L, car, 9))
        // Stesso dispositivo rinominato (stessi ultimi 2 byte): blocca lo stesso.
        assertTrue(
            VolumeGuardPolicy.blocksApply(
                3L, car, 9, 3L, DeviceKey(DeviceKind.BLUETOOTH, "Autoradio nuova", "AB:CD"), 9,
            ),
        )
        // Stesso nome ma altro indirizzo, o indirizzo ignoto e nome diverso: no.
        assertFalse(
            VolumeGuardPolicy.blocksApply(
                3L, car, 9, 3L, DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "EF:01"), 9,
            ),
        )
        assertFalse(
            VolumeGuardPolicy.blocksApply(
                3L, DeviceKey(DeviceKind.WIRED, "USB", ""), 9,
                3L, DeviceKey(DeviceKind.WIRED, "Altra USB", ""), 9,
            ),
        )
    }
}
