package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sorveglianza del volume dopo la connessione (Piano N° 11): policy pura. */
class VolumeGuardPolicyTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")

    /** Massimo 15: l'autoradio salvata a 100% (indice 15) è il volume che il sistema ripristina. */
    private fun start(target: Int = 9, now: Long = 10_000L, systemIndex: Int? = 15) =
        VolumeGuardPolicy.start(
            connectionId = 3L, outputKey = car, targetIndex = target, nowMs = now, systemIndex = systemIndex,
        )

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
        // Anche un salto esatto in giù lontano dal target è del sistema.
        val down = VolumeGuardPolicy.onExactChange(state, 9, 3, 11_000L)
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
    fun `ripristini distanziati di almeno 500 ms - mai STOP_LIMIT`() {
        var state = start(target = 9)
        val first = VolumeGuardPolicy.onObserved(state, 15, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, first.action)
        state = first.state
        // Il sistema rimette 15 subito: troppo presto, si rimanda senza reimporre.
        val early = VolumeGuardPolicy.onObserved(state, 15, 11_100L)
        assertEquals(VolumeGuardAction.IGNORE, early.action)
        assertTrue(early.state.reapplyDue)
        // Riletture ancora troppo presto: nulla.
        val still = VolumeGuardPolicy.onObserved(early.state, 15, 11_300L)
        assertEquals(VolumeGuardAction.IGNORE, still.action)
        // Alla prima lettura utile (500 ms dall'ultima) si reimposta.
        val due = VolumeGuardPolicy.onObserved(still.state, 15, 11_500L)
        assertEquals(VolumeGuardAction.REAPPLY, due.action)
        assertFalse(due.state.reapplyDue)
        assertEquals(9, due.state.lastObservedIndex)
    }

    @Test
    fun `tasto poi salti del sistema - il volume del sistema non si salva`() {
        var state = start(target = 9)
        // Tasto dell'utente entro la tolleranza: passo visto.
        state = VolumeGuardPolicy.onObserved(state, 10, 11_000L).state
        assertTrue(state.stepChangeSeen)
        // Poi il sistema ripristina il suo volume: reimposto, e il passo
        // precedente non conta più.
        val jump = VolumeGuardPolicy.onObserved(state, 15, 11_200L)
        assertEquals(VolumeGuardAction.REAPPLY, jump.action)
        assertFalse(jump.state.stepChangeSeen)
        // Un secondo salto subito dopo resta in sospeso: il valore rimasto è
        // del sistema e non va salvato nel profilo.
        val again = VolumeGuardPolicy.onObserved(jump.state, 15, 11_300L)
        assertEquals(VolumeGuardAction.IGNORE, again.action)
        assertFalse(VolumeGuardPolicy.shouldSave(again.state, saveEnabled = true))
        // Un passo coi tasti dopo invece è dell'utente: si salva.
        val userStep = VolumeGuardPolicy.onObserved(again.state, 14, 11_400L)
        assertEquals(VolumeGuardAction.STOP_USER, userStep.action)
        assertTrue(userStep.state.stepChangeSeen)
        assertTrue(VolumeGuardPolicy.shouldSave(userStep.state, saveEnabled = true))
    }

    @Test
    fun `due pressioni rapide - eventi esatti 9 10 11 a 120 ms sono dell utente, mai reimposti`() {
        var state = start(target = 9)
        val one = VolumeGuardPolicy.onExactChange(state, 9, 10, 11_000L)
        assertEquals(VolumeGuardAction.IGNORE, one.action)
        assertTrue(one.state.stepChangeSeen)
        state = one.state
        val two = VolumeGuardPolicy.onExactChange(state, 10, 11, 11_120L)
        assertEquals(VolumeGuardAction.STOP_USER, two.action)
        assertTrue(two.state.userStopped)
        assertTrue(VolumeGuardPolicy.shouldSave(two.state, saveEnabled = true))
    }

    @Test
    fun `tasto tenuto - 9 10 11 12 13 esatti, nessuna reimpostazione e salvataggio`() {
        var state = start(target = 9)
        var last = 9
        for (to in 10..13) {
            val d = VolumeGuardPolicy.onExactChange(state, last, to, 11_000L + to * 50L)
            assertTrue(d.action != VolumeGuardAction.REAPPLY)
            state = d.state
            last = to
        }
        assertEquals(13, state.lastObservedIndex)
        assertTrue(VolumeGuardPolicy.shouldSave(state, saveEnabled = true))
    }

    @Test
    fun `lettura raggruppata a salti - del sistema solo se arriva al suo indice`() {
        // 9 -> 11 con il volume del sistema a 15: sono due pressioni, non il sistema.
        val user = VolumeGuardPolicy.onObserved(start(target = 9), 11, 11_000L)
        assertEquals(VolumeGuardAction.STOP_USER, user.action)
        // Un salto da una lettura raggruppata non è un passo: mai salvato.
        assertFalse(user.state.stepChangeSeen)
        assertFalse(VolumeGuardPolicy.shouldSave(user.state, saveEnabled = true))
        // 9 -> 15 (il suo indice): è il sistema che ripristina.
        val system = VolumeGuardPolicy.onObserved(start(target = 9), 15, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, system.action)
    }

    @Test
    fun `salto in giu da lettura raggruppata senza volume del sistema noto - del sistema`() {
        val d = VolumeGuardPolicy.onObserved(start(target = 9, systemIndex = null), 3, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, d.action)
        assertFalse(d.state.stepChangeSeen)
    }

    @Test
    fun `ultima lettura - la reimpostazione rimandata non si perde`() {
        val first = VolumeGuardPolicy.onObserved(start(target = 9), 15, 11_000L)
        val deferred = VolumeGuardPolicy.onObserved(first.state, 15, 11_100L)
        assertTrue(deferred.state.reapplyDue)
        // A fine finestra, anche entro i 500 ms, si reimposta comunque.
        val fin = VolumeGuardPolicy.onObserved(deferred.state, 15, 11_200L, final = true)
        assertEquals(VolumeGuardAction.REAPPLY, fin.action)
        // Anche un nuovo salto del sistema nell'ultima lettura.
        val jump = VolumeGuardPolicy.onObserved(first.state, 15, 11_100L, final = true)
        assertEquals(VolumeGuardAction.REAPPLY, jump.action)
    }

    @Test
    fun `evento esatto con salto - del sistema, reimposta`() {
        val d = VolumeGuardPolicy.onExactChange(start(target = 9), 9, 3, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, d.action)
        assertEquals(9, d.state.lastObservedIndex)
        val up = VolumeGuardPolicy.onExactChange(start(target = 9), 9, 15, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, up.action)
    }

    @Test
    fun `eco esatta della nostra applicazione - ignorata senza passo`() {
        val re = VolumeGuardPolicy.onObserved(start(target = 9), 15, 11_000L)
        assertEquals(VolumeGuardAction.REAPPLY, re.action)
        val echo = VolumeGuardPolicy.onExactChange(re.state, 15, 9, 11_050L)
        assertEquals(VolumeGuardAction.IGNORE, echo.action)
        assertFalse(echo.state.stepChangeSeen)
        assertFalse(echo.state.userStopped)
        assertTrue(echo.state.exactChannel)
    }

    @Test
    fun `lettura non spiegata con canale esatto - attesa di 500 ms prima di classificare`() {
        // Il canale esatto c'è (un evento già visto): una lettura a +2 aspetta.
        var state = VolumeGuardPolicy.onExactChange(start(target = 9), 9, 10, 11_000L).state
        val first = VolumeGuardPolicy.onObserved(state, 12, 11_100L)
        assertEquals(VolumeGuardAction.IGNORE, first.action)
        assertEquals(11_100L, first.state.unexplainedSinceMs)
        // Prima dei 500 ms ancora nulla.
        val wait = VolumeGuardPolicy.onObserved(first.state, 12, 11_400L)
        assertEquals(VolumeGuardAction.IGNORE, wait.action)
        // Gli eventi esatti arrivati nell'attesa decidono: sono dell'utente.
        val exact = VolumeGuardPolicy.onExactChange(wait.state, 11, 12, 11_450L)
        assertEquals(VolumeGuardAction.STOP_USER, exact.action)
        assertEquals(null, exact.state.unexplainedSinceMs)
        // Senza eventi che la spieghino, a +500 ms con il canale esatto attivo la lettura è del sistema.
        val late = VolumeGuardPolicy.onObserved(wait.state, 12, 11_600L)
        assertEquals(VolumeGuardAction.REAPPLY, late.action)
        assertFalse(VolumeGuardPolicy.shouldSave(late.state, saveEnabled = true))
        // Con final si classifica subito.
        val fin = VolumeGuardPolicy.onObserved(first.state.copy(unexplainedSinceMs = null), 15, 12_000L, final = true)
        assertEquals(VolumeGuardAction.REAPPLY, fin.action)
    }

    @Test
    fun `salti del sistema ogni 100 ms per 4 s - mai STOP_LIMIT, reimposti distanziati`() {
        var state = start(target = 9, now = 10_000L)
        val reapplyTimes = mutableListOf<Long>()
        var t = 10_100L
        while (t <= 14_000L) {
            val d = VolumeGuardPolicy.onObserved(state, 15, t)
            assertTrue(d.action == VolumeGuardAction.IGNORE || d.action == VolumeGuardAction.REAPPLY)
            if (d.action == VolumeGuardAction.REAPPLY) {
                reapplyTimes += t
                // Il sistema rimette subito il suo volume.
                state = d.state
                // (la lettura successiva è di nuovo 15)
            } else {
                state = d.state
            }
            assertFalse(state.userStopped)
            t += 100L
        }
        assertTrue(reapplyTimes.size in 1..9)
        reapplyTimes.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= VolumeGuardPolicy.REAPPLY_MIN_GAP_MS) }
    }

    @Test
    fun `estrazione degli extra del broadcast e impostazione per dispositivo`() {
        assertEquals(9 to 10, VolumeGuardPolicy.exactFromExtras(3, 9, 10))
        // Altro flusso o valori mancanti: nessun evento esatto.
        assertEquals(null, VolumeGuardPolicy.exactFromExtras(2, 9, 10))
        assertEquals(null, VolumeGuardPolicy.exactFromExtras(3, -1, 10))
        assertEquals(null, VolumeGuardPolicy.exactFromExtras(3, 9, -1))
        assertTrue(VolumeGuardPolicy.isMusicVolumeSetting("volume_music"))
        assertTrue(VolumeGuardPolicy.isMusicVolumeSetting("volume_music_bt_a2dp"))
        assertTrue(VolumeGuardPolicy.isMusicVolumeSetting("volume_music_speaker"))
        assertFalse(VolumeGuardPolicy.isMusicVolumeSetting("volume_ring"))
        assertFalse(VolumeGuardPolicy.isMusicVolumeSetting(null))
    }

    @Test
    fun `intervento nel gap del nudge - target meno 2 e piu 2 non sono salto del sistema`() {
        // Gap Piano N° 43: passo abbassato a target - 1 = 7 (target 8).
        // Un passo a mano in giù nel gap arriva a target - 2 = 6: con la
        // base al target si leggerebbe come salto (REAPPLY); con la base
        // a target - 1 e il cambio utente marcato si osserva soltanto.
        val down = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 8, stepIndex = 7,
            intervenedIndex = 6, nowMs = 10_000L,
        )
        assertEquals(7, down.lastObservedIndex)
        assertTrue(down.userStopped)
        val downDecision = VolumeGuardPolicy.onObserved(down, 6, 10_100L)
        assertEquals(VolumeGuardAction.IGNORE, downDecision.action)
        assertEquals(6, downDecision.state.lastObservedIndex)
        // Un passo dalla base: cambio a mano salvabile se l'opzione è accesa.
        assertTrue(downDecision.state.stepChangeSeen)
        assertTrue(VolumeGuardPolicy.shouldSave(downDecision.state, saveEnabled = true))
        // Altri passi in giù restano dell'utente, mai reimposti.
        assertEquals(
            VolumeGuardAction.IGNORE,
            VolumeGuardPolicy.onObserved(downDecision.state, 5, 10_300L).action,
        )

        // Passi in su nel gap fino a target + 2 = 10: stessa protezione,
        // mai REAPPLY; ma non è un passo dalla base, quindi non si salva
        // nel profilo come cambio a mano (indistinguibile da un salto).
        val up = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 8, stepIndex = 7,
            intervenedIndex = 10, nowMs = 10_000L,
        )
        assertEquals(7, up.lastObservedIndex)
        assertTrue(up.userStopped)
        val upDecision = VolumeGuardPolicy.onObserved(up, 10, 10_100L)
        assertEquals(VolumeGuardAction.IGNORE, upDecision.action)
        assertEquals(10, upDecision.state.lastObservedIndex)
        assertFalse(upDecision.state.stepChangeSeen)
        assertFalse(VolumeGuardPolicy.shouldSave(upDecision.state, saveEnabled = true))
        // Un passo successivo coi tasti invece accende il salvataggio.
        val upStep = VolumeGuardPolicy.onObserved(upDecision.state, 11, 10_300L)
        assertEquals(VolumeGuardAction.IGNORE, upStep.action)
        assertTrue(VolumeGuardPolicy.shouldSave(upStep.state, saveEnabled = true))
    }

    @Test
    fun `intervento nel gap del nudge entro tolleranza - classifica dalla base abbassata`() {
        // Tornato al target con un passo in su dal passo abbassato:
        // entro tolleranza, nessun blocco utente preimpostato.
        val back = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 8, stepIndex = 7,
            intervenedIndex = 8, nowMs = 10_000L,
        )
        assertEquals(7, back.lastObservedIndex)
        assertFalse(back.userStopped)
        val backDecision = VolumeGuardPolicy.onObserved(back, 8, 10_100L)
        assertEquals(VolumeGuardAction.IGNORE, backDecision.action)
        assertTrue(backDecision.state.stepChangeSeen)
        assertFalse(VolumeGuardPolicy.shouldSave(backDecision.state, saveEnabled = true))
        // Target + 1 entro tolleranza: mai reimposto.
        val plusOne = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 8, stepIndex = 7,
            intervenedIndex = 9, nowMs = 10_000L,
        )
        assertFalse(plusOne.userStopped)
        assertEquals(
            VolumeGuardAction.IGNORE,
            VolumeGuardPolicy.onObserved(plusOne, 9, 10_100L).action,
        )
    }

    @Test
    fun `intervento nel gap con target zero - base sul passo 1`() {
        // Target 0: il passo e 1. Intervento a 3 (fuori tolleranza): base 1, utente fermato.
        val up = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 0, stepIndex = 1,
            intervenedIndex = 3, nowMs = 10_000L,
        )
        assertEquals(1, up.lastObservedIndex)
        assertTrue(up.userStopped)
        // Intervento a 0 (il target, entro tolleranza): base 1, non fermato.
        val back = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 3L, outputKey = car, targetIndex = 0, stepIndex = 1,
            intervenedIndex = 0, nowMs = 10_000L,
        )
        assertEquals(1, back.lastObservedIndex)
        assertFalse(back.userStopped)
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

    // ---- voce 28, correzione dopo le revisioni ----

    @Test
    fun `finestra sul punto di partenza - base target meno 2, profilo sul target vero`() {
        val s = VolumeGuardPolicy.start(
            connectionId = 3L, outputKey = car, targetIndex = 8, nowMs = 10_000L, systemIndex = 15, rampTargetIndex = 10,
        )
        assertEquals(8, s.targetIndex)
        assertEquals(8, s.lastObservedIndex)
        assertEquals(10, s.rampTargetIndex)
        assertEquals(10, VolumeGuardPolicy.profileTargetIndex(s))
        assertEquals(8, VolumeGuardPolicy.profileTargetIndex(start(target = 8)))
    }

    @Test
    fun `finestra sul punto di partenza - il volume dell utente non si salva nel profilo`() {
        var s = VolumeGuardPolicy.start(3L, car, 8, 10_000L, systemIndex = 15, rampTargetIndex = 10)
        s = VolumeGuardPolicy.onExactChange(s, 8, 9, 10_500L).state
        s = VolumeGuardPolicy.onExactChange(s, 9, 10, 10_600L).state
        s = VolumeGuardPolicy.onExactChange(s, 10, 11, 10_700L).state
        assertTrue(s.stepChangeSeen)
        assertEquals(11, s.lastObservedIndex)
        assertFalse(VolumeGuardPolicy.shouldSave(s, saveEnabled = true))
        // La finestra normale con lo stesso cambio salva.
        var n = VolumeGuardPolicy.start(3L, car, 10, 10_000L, systemIndex = 15)
        n = VolumeGuardPolicy.onExactChange(n, 10, 11, 10_500L).state
        n = VolumeGuardPolicy.onExactChange(n, 11, 12, 10_600L).state
        assertTrue(VolumeGuardPolicy.shouldSave(n, saveEnabled = true))
    }
}
