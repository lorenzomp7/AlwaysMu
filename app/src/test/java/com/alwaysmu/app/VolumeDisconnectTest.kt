package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione del volume alla disconnessione (Piano N° 69, passo 2): il codice spostato da
 * `MusicWatchdogService` gira qui con orologio, pianificatore, volume e host finti.
 */
class VolumeDisconnectTest {

    private val phones = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val speaker = DeviceKey.SPEAKER
    private val token = VolumeDisconnect.VOLUME_DISCONNECT_TOKEN

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 4, kind = OutputKind.SPEAKER)
    private val host = FakeVolumeDisconnectHost()
    private val d = VolumeDisconnect(hw, clock, scheduler, host)

    private fun profile(key: DeviceKey, mode: DisconnectVolumeMode, percent: Int? = null) =
        DeviceProfile(key = key, volumePercent = percent, disconnectVolumeMode = mode)

    /** Altoparlante osservato a [pre], poi connessione vera di [key] con volume imposto [applied]. */
    private fun connect(key: DeviceKey, pre: Int = 4, applied: Int = 10) {
        host.activeKey = speaker
        hw.index = pre
        d.observeStableVolume(speaker, clock.now, false, false)
        clock.advance(100L)
        host.activeKey = key
        d.beginVolumeConnection(key, clock.now, true)
        hw.index = applied
        clock.advance(100L)
        d.noteAppliedVolume(applied, key, host.volumeConnectionId)
    }

    /** Scollegamento reale di [key] con ritorno all'altoparlante, che ha ereditato il volume. */
    private fun disconnect(key: DeviceKey) {
        clock.advance(1000L)
        d.noteDisconnectEvent(clock.now, setOf(key))
        host.activeKey = speaker
        hw.routedKey = speaker
        d.maybeScheduleVolumeDisconnect(key, clock.now, false)
    }

    private fun fire() = scheduler.advanceBy(3000L)

    // ---- 1. begin / snapshot -------------------------------------------------------------

    @Test
    fun connessioneVeraCongelaLoSnapshot() {
        host.activeKey = speaker
        d.observeStableVolume(speaker, clock.now, false, false)
        assertEquals(ObservedVolume(speaker, 4, 1000L), d.lastObservedVolume)
        clock.advance(500L)
        host.activeKey = phones
        d.beginVolumeConnection(phones, clock.now, true)
        val state = d.volumeConnectionState!!
        assertEquals(phones, state.key)
        assertEquals(1L, state.connectionId)
        assertEquals(VolumeDisconnectSnapshot(phones, 1L, speaker, 4, 1000L, 1500L), state.snapshot)
        assertNull(state.appliedIndex)
    }

    @Test
    fun lampoSulloStessoDispositivoNonSovrascrive() {
        connect(phones)
        val before = d.volumeConnectionState
        d.beginVolumeConnection(phones, clock.now + 50L, false)
        assertEquals(before, d.volumeConnectionState)
        d.beginVolumeConnection(phones.copy(name = "Rinominato"), clock.now + 60L, false)
        assertEquals(before, d.volumeConnectionState)
    }

    @Test
    fun avvioSenzaStatoCreaStatoSenzaSnapshotSoloSeAttivo() {
        host.activeKey = phones
        d.beginVolumeConnection(phones, clock.now, false)
        assertEquals(VolumeConnectionState(phones, 1L), d.volumeConnectionState)
        assertNull(d.volumeConnectionState!!.snapshot)
    }

    @Test
    fun avvioConChiaveDiversaDaAttivoNonCreaNulla() {
        host.activeKey = speaker
        d.beginVolumeConnection(phones, clock.now, false)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun altoparlanteENullConTrueAzzeranoLoStato() {
        connect(phones)
        d.beginVolumeConnection(speaker, clock.now, true)
        assertNull(d.volumeConnectionState)
        connect(phones)
        d.beginVolumeConnection(null, clock.now, true)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun altoparlanteENullConFalseNonToccanoLoStato() {
        connect(phones)
        val before = d.volumeConnectionState
        d.beginVolumeConnection(speaker, clock.now, false)
        d.beginVolumeConnection(null, clock.now, false)
        assertEquals(before, d.volumeConnectionState)
    }

    @Test
    fun osservazioneDellaStessaUscitaCheSiCollegaDaSnapshotNull() {
        host.activeKey = phones
        d.observeStableVolume(phones, clock.now, false, false)
        assertNotNull(d.lastObservedVolume)
        d.beginVolumeConnection(phones, clock.now + 10L, true)
        assertNull(d.volumeConnectionState!!.snapshot)
    }

    @Test
    fun beginAnnullaIlPendingDelloStessoDispositivoAncheRinominato() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        assertEquals(1, scheduler.pendingCount(token))
        d.beginVolumeConnection(phones.copy(name = "Nuovo nome"), clock.now, false)
        assertEquals(0, scheduler.pendingCount(token))
        assertFalse(d.hasPending)
    }

    @Test
    fun beginNonAnnullaIlPendingDiUnAltroDispositivo() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        d.beginVolumeConnection(car, clock.now, true)
        assertEquals(1, scheduler.pendingCount(token))
        assertTrue(d.hasPending)
    }

    // ---- 2. osservazione stabile ----------------------------------------------------------

    @Test
    fun osservazioneSaltataPerAttivoCambiatoGuardiaApplicazioneBloccoChiamataVolumeFisso() {
        host.activeKey = speaker
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        d.observeStableVolume(speaker, clock.now, true, false)
        assertNull(d.lastObservedVolume)
        d.observeStableVolume(speaker, clock.now, false, true)
        assertNull(d.lastObservedVolume)
        host.blocksObservation = true
        d.observeStableVolume(speaker, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        host.blocksObservation = false
        hw.inCall = true
        d.observeStableVolume(speaker, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        hw.inCall = false
        hw.fixed = true
        d.observeStableVolume(speaker, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        hw.fixed = false
        d.observeStableVolume(speaker, clock.now, false, false)
        assertNotNull(d.lastObservedVolume)
    }

    @Test
    fun uscitaEsternaInToleranzaSenzaEventoOSenzaVolumeApplicatoNonSiOsserva() {
        host.activeKey = phones
        host.connectedAt = 1000L
        host.graceMs = 60_000L
        clock.advance(1000L)
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        // evento proprio ma nessun volume applicato
        d.noteDisconnectEvent(clock.now - 500L, setOf(phones))
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        // volume applicato ma nessun evento proprio
        d.noteDisconnectEvent(0L, emptySet())
        d.noteAppliedVolume(10, phones, 1L)
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
    }

    @Test
    fun uscitaEsternaFuoriToleranzaSiOsservaEAggiornaLoStato() {
        host.activeKey = phones
        host.connectedAt = 1000L
        host.graceMs = 60_000L
        clock.advance(100_000L)
        hw.index = 9
        d.observeStableVolume(phones, clock.now, false, false)
        assertEquals(ObservedVolume(phones, 9, clock.now), d.lastObservedVolume)
        assertEquals(9, d.volumeConnectionState!!.lastObservedIndex)
        assertEquals(clock.now, d.volumeConnectionState!!.lastObservedAtMs)
    }

    @Test
    fun inToleranzaConEventoRealeProprioEVolumeApplicatoSiOsserva() {
        host.activeKey = phones
        host.connectedAt = 1000L
        host.graceMs = 60_000L
        clock.advance(1000L)
        d.noteAppliedVolume(10, phones, 1L)
        d.noteDisconnectEvent(clock.now - 1000L, setOf(phones))
        hw.index = 12
        d.observeStableVolume(phones, clock.now, false, false)
        assertEquals(ObservedVolume(phones, 12, clock.now), d.lastObservedVolume)
    }

    @Test
    fun inToleranzaConEventoVecchioODiAltroDispositivoNonSiOsserva() {
        host.activeKey = phones
        host.connectedAt = 1000L
        host.graceMs = 600_000L
        clock.advance(20_000L)
        d.noteAppliedVolume(10, phones, 1L)
        d.noteDisconnectEvent(clock.now - 10_001L, setOf(phones))
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
        d.noteDisconnectEvent(clock.now - 1000L, setOf(car))
        d.observeStableVolume(phones, clock.now, false, false)
        assertNull(d.lastObservedVolume)
    }

    @Test
    fun altoparlanteAggiornaLastObservedMaNonLoStato() {
        connect(phones)
        val state = d.volumeConnectionState
        host.activeKey = speaker
        hw.index = 6
        d.observeStableVolume(speaker, clock.now, false, false)
        assertEquals(ObservedVolume(speaker, 6, clock.now), d.lastObservedVolume)
        assertEquals(state, d.volumeConnectionState)
    }

    @Test
    fun passoDelNudgeNonRipristinatoNonSiOsserva() {
        host.activeKey = speaker
        host.unrestoredNudgeStep = true
        d.observeStableVolume(speaker, clock.now, false, false)
        assertNull(d.lastObservedVolume)
    }

    @Test
    fun connessioneInAttesaConservaLoStatoEAggiornaSoloLastObserved() {
        host.activeKey = car
        hw.index = 5
        d.observeStableVolume(car, clock.now, false, false)
        clock.advance(100L)
        d.beginVolumeConnection(phones, clock.now, true)
        // il dispositivo non è ancora instradato: l'attivo è ancora il suo ripiego
        assertEquals(phones, d.volumeConnectionState!!.key)
        assertEquals(car, d.volumeConnectionState!!.snapshot!!.fallbackKey)
        val before = d.volumeConnectionState
        hw.index = 7
        clock.advance(100L)
        d.observeStableVolume(car, clock.now, false, false)
        assertEquals(ObservedVolume(car, 7, clock.now), d.lastObservedVolume)
        assertEquals(before, d.volumeConnectionState)
    }

    @Test
    fun fallbackOnArrivalOsservaSeAncoraInstradatoSulRipiego() {
        host.activeKey = speaker
        hw.routedKey = speaker
        hw.index = 8
        d.observeFallbackOnArrival(phones, clock.now)
        assertEquals(ObservedVolume(speaker, 8, clock.now), d.lastObservedVolume)
    }

    @Test
    fun fallbackOnArrivalNonOsservaSeInstradatoAltroveBloccatoOSenzaNuovaChiave() {
        host.activeKey = speaker
        d.observeFallbackOnArrival(phones, clock.now)
        assertNull(d.lastObservedVolume)
        hw.routedKey = speaker
        host.blocksObservation = true
        d.observeFallbackOnArrival(phones, clock.now)
        assertNull(d.lastObservedVolume)
        host.blocksObservation = false
        d.observeFallbackOnArrival(null, clock.now)
        assertNull(d.lastObservedVolume)
        d.observeFallbackOnArrival(speaker, clock.now)
        assertNull(d.lastObservedVolume)
    }

    @Test
    fun fallbackOnArrivalEsternoInToleranzaNonSiOsserva() {
        host.activeKey = car
        host.connectedAt = 1000L
        host.graceMs = 60_000L
        hw.routedKey = car
        clock.advance(1000L)
        d.observeFallbackOnArrival(phones, clock.now)
        assertNull(d.lastObservedVolume)
        clock.advance(100_000L)
        d.observeFallbackOnArrival(phones, clock.now)
        assertNotNull(d.lastObservedVolume)
    }

    // ---- 3. updateConnectionObserved e noteAppliedVolume ----------------------------------

    @Test
    fun passoDelNudgeIgnorato() {
        host.nudgeStep = true
        d.updateConnectionObserved(phones, 1L, 5, clock.now)
        assertNull(d.volumeConnectionState)
        d.noteAppliedVolume(5, phones, 1L)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun altoparlanteENullIgnorati() {
        d.updateConnectionObserved(speaker, 1L, 5, clock.now)
        d.updateConnectionObserved(null, 1L, 5, clock.now)
        d.noteAppliedVolume(5, speaker, 1L)
        d.noteAppliedVolume(5, null, 1L)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun stessaChiaveEConnessioneCopiaConAppliedAtDalClock() {
        connect(phones)
        clock.advance(777L)
        d.noteAppliedVolume(12, phones.copy(name = "Rinominato"), 1L)
        val s = d.volumeConnectionState!!
        assertEquals(12, s.appliedIndex)
        assertEquals(12, s.lastObservedIndex)
        assertEquals(clock.now, s.appliedAtMs)
        assertEquals(clock.now, s.lastObservedAtMs)
        assertNotNull(s.snapshot)
        assertEquals(phones, s.key)
    }

    @Test
    fun connessioneDiversaDaStatoNuovoESnapshotPerso() {
        connect(phones)
        d.noteAppliedVolume(12, phones, 2L)
        val s = d.volumeConnectionState!!
        assertEquals(2L, s.connectionId)
        assertNull(s.snapshot)
        d.updateConnectionObserved(phones, 3L, 6, clock.now)
        assertEquals(3L, d.volumeConnectionState!!.connectionId)
        assertNull(d.volumeConnectionState!!.appliedIndex)
        assertEquals(6, d.volumeConnectionState!!.lastObservedIndex)
    }

    // ---- 4. noteValidatedVolume -----------------------------------------------------------

    @Test
    fun noteValidatedVolumeScriveAncheSeIlPassoDelNudgeSarebbeFiltrato() {
        host.nudgeStep = true
        d.noteAppliedVolume(9, phones, 1L)
        assertNull(d.volumeConnectionState)
        d.noteValidatedVolume(9, phones, 1L)
        val s = d.volumeConnectionState!!
        assertEquals(9, s.appliedIndex)
        assertEquals(9, s.lastObservedIndex)
        assertEquals(clock.now, s.appliedAtMs)
    }

    @Test
    fun noteValidatedVolumeIgnoraAltoparlanteENull() {
        d.noteValidatedVolume(9, speaker, 1L)
        d.noteValidatedVolume(9, null, 1L)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun noteValidatedVolumeConConnessioneDiversaCreaStatoNuovo() {
        connect(phones)
        d.noteValidatedVolume(9, phones, 5L)
        assertEquals(5L, d.volumeConnectionState!!.connectionId)
        assertNull(d.volumeConnectionState!!.snapshot)
    }

    // ---- 5. pending -----------------------------------------------------------------------

    @Test
    fun pendingNonArmatoDaBeforeNullAltoparlanteEnteredCarOUgualeAllAttivo() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        d.noteDisconnectEvent(clock.now, setOf(phones))
        val state = d.volumeConnectionState
        host.activeKey = speaker
        d.maybeScheduleVolumeDisconnect(null, clock.now, false)
        d.maybeScheduleVolumeDisconnect(speaker, clock.now, false)
        d.maybeScheduleVolumeDisconnect(phones, clock.now, true)
        host.activeKey = phones
        d.maybeScheduleVolumeDisconnect(phones.copy(name = "x"), clock.now, false)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(state, d.volumeConnectionState)
        assertEquals(0, host.wakeLockCalls)
    }

    @Test
    fun modoLeaveAzzeraLoStatoSenzaPending() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.LEAVE))
        disconnect(phones)
        assertEquals(0, scheduler.pendingCount(token))
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun modoLeaveSenzaProfiloAzzeraLoStato() {
        connect(phones)
        disconnect(phones)
        assertFalse(d.hasPending)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun eventoVecchioODiAltroDispositivoAzzeraSenzaPending() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        d.noteDisconnectEvent(clock.now, setOf(phones))
        clock.advance(10_001L)
        host.activeKey = speaker
        d.maybeScheduleVolumeDisconnect(phones, clock.now, false)
        assertFalse(d.hasPending)
        assertNull(d.volumeConnectionState)
        connect(phones)
        d.noteDisconnectEvent(clock.now, setOf(car))
        host.activeKey = speaker
        d.maybeScheduleVolumeDisconnect(phones, clock.now, false)
        assertFalse(d.hasPending)
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun restoreConEventoRealeArmaIlPendingEAggiornaIlWakeLock() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        assertEquals(1, scheduler.pendingCount(token))
        assertTrue(d.hasPending)
        assertEquals(1, host.wakeLockCalls)
        val p = d.pendingVolumeDisconnect!!
        assertEquals(phones, p.key)
        assertEquals(DisconnectVolumeMode.RESTORE, p.mode)
        assertEquals(speaker, p.fallbackKey)
        assertEquals(4, p.preIndex)
        assertEquals(clock.now + 3000L, p.deadlineMs)
    }

    @Test
    fun unSecondoScollegamentoSostituisceIlPrimo() {
        connect(phones)
        host.seedProfiles(
            profile(phones, DisconnectVolumeMode.RESTORE),
            profile(car, DisconnectVolumeMode.RESTORE),
        )
        disconnect(phones)
        clock.advance(500L)
        d.noteDisconnectEvent(clock.now, setOf(car))
        d.maybeScheduleVolumeDisconnect(car, clock.now, false)
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(car, d.pendingVolumeDisconnect!!.key)
        fire()
        assertEquals(1, host.logs.count { it.first == LogType.VOLUME })
        assertFalse(d.hasPending)
    }

    @Test
    fun senzaStatoLaConnessioneEQuellaDellHost() {
        host.volumeConnectionId = 7L
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        clock.advance(100L)
        d.noteDisconnectEvent(clock.now, setOf(phones))
        host.activeKey = speaker
        d.maybeScheduleVolumeDisconnect(phones, clock.now, false)
        assertEquals(7L, d.pendingVolumeDisconnect!!.connectionId)
    }

    // ---- 6. annullamento ------------------------------------------------------------------

    @Test
    fun cancelSenzaPendingNonFaNulla() {
        d.cancelVolumeDisconnect()
        d.cancelVolumeDisconnect(updateWake = false)
        assertEquals(0, host.wakeLockCalls)
    }

    @Test
    fun cancelConUpdateWakeFalseNonChiamaIlWakeLock() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        val before = host.wakeLockCalls
        d.cancelVolumeDisconnect(updateWake = false)
        assertEquals(before, host.wakeLockCalls)
        assertEquals(0, scheduler.pendingCount(token))
        assertFalse(d.hasPending)
        fire()
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun cancelConUpdateWakeTrueChiamaIlWakeLock() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        val before = host.wakeLockCalls
        d.cancelVolumeDisconnect()
        assertEquals(before + 1, host.wakeLockCalls)
        assertEquals(0, scheduler.pendingCount(token))
        fire()
        assertTrue(host.logs.isEmpty())
    }

    // ---- 7. fuoco a +3 s ------------------------------------------------------------------

    @Test
    fun ilFuocoScattaAlTreSecondiEsatti() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        scheduler.advanceBy(2999L)
        assertTrue(host.logs.isEmpty())
        assertTrue(d.hasPending)
        scheduler.advanceBy(1L)
        assertEquals(1, host.logs.size)
        assertFalse(d.hasPending)
    }

    @Test
    fun restoreRiportaIlRipiegoAlVolumePrecedente() {
        connect(phones, pre = 4, applied = 10)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        fire()
        assertEquals(listOf(4), hw.applied)
        assertEquals(listOf(Triple(LogType.VOLUME, "RESTORE", 4L)), host.logs)
        assertEquals(ObservedVolume(speaker, 4, clock.now), d.lastObservedVolume)
    }

    @Test
    fun restoreRifiutatoDaFailed() {
        connect(phones, pre = 4, applied = 10)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        hw.refuseApply = true
        val observed = d.lastObservedVolume
        fire()
        assertEquals(listOf(Triple(LogType.VOLUME, "FAILED", 4L)), host.logs)
        assertEquals(observed, d.lastObservedVolume)
    }

    @Test
    fun keptSeIlVolumeCorrenteNonEQuelloOsservatoENessunaScrittura() {
        connect(phones, pre = 4, applied = 10)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        hw.index = 7
        fire()
        assertTrue(hw.applied.isEmpty())
        assertEquals(listOf(Triple(LogType.VOLUME, "KEPT", 7L)), host.logs)
        assertEquals(ObservedVolume(speaker, 7, clock.now), d.lastObservedVolume)
    }

    private fun learnScenario(saved: Int?) {
        connect(phones, pre = 4, applied = 10)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.LEARN, saved))
        clock.advance(200L)
        d.updateConnectionObserved(phones, 1L, 15, clock.now)
        disconnect(phones)
    }

    @Test
    fun learnSalvaLaPercentualeInUnProfiloEsistente() {
        learnScenario(30)
        fire()
        assertEquals(60, host.profile(phones)!!.volumePercent)
        assertEquals(1, host.profileWrites)
        assertEquals(listOf(Triple(LogType.VOLUME, "LEARN", 60L)), host.logs)
        assertEquals(DisconnectVolumeMode.LEARN, host.profile(phones)!!.disconnectVolumeMode)
    }

    @Test
    fun learnConStessaPercentualeNonScriveMaRegistra() {
        learnScenario(60)
        fire()
        assertEquals(0, host.profileWrites)
        assertEquals(listOf(Triple(LogType.VOLUME, "LEARN", 60L)), host.logs)
    }

    @Test
    fun learnConScritturaFallitaDaFailed() {
        learnScenario(30)
        host.failProfileWrites = true
        fire()
        assertEquals(listOf(Triple(LogType.VOLUME, "FAILED", 60L)), host.logs)
        assertEquals(30, host.profile(phones)!!.volumePercent)
    }

    @Test
    fun skipCall() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        hw.inCall = true
        fire()
        assertEquals(listOf(Triple(LogType.VOLUME, "SKIP_CALL", 0L)), host.logs)
        assertTrue(hw.applied.isEmpty())
    }

    @Test
    fun skipSame() {
        connect(phones, pre = 4, applied = 10)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.LEARN, 30))
        disconnect(phones)
        fire()
        assertEquals(listOf(Triple(LogType.VOLUME, "SKIP_SAME", 0L)), host.logs)
        assertEquals(0, host.profileWrites)
    }

    @Test
    fun skipStaleSeIlModoCambiaIlServizioEFermoOIlVolumeEFisso() {
        // modo cambiato
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.LEARN))
        fire()
        assertEquals("SKIP_STALE", host.logs.last().second)
        // servizio fermo
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        host.serviceEnabled = false
        fire()
        assertEquals("SKIP_STALE", host.logs.last().second)
        // volume fisso
        host.serviceEnabled = true
        connect(phones)
        disconnect(phones)
        hw.fixed = true
        fire()
        assertEquals("SKIP_STALE", host.logs.last().second)
        assertEquals(listOf("SKIP_STALE", "SKIP_STALE", "SKIP_STALE"), host.logs.map { it.second })
    }

    @Test
    fun skipOutput() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        hw.routedKey = car
        fire()
        assertEquals(listOf(Triple(LogType.VOLUME, "SKIP_OUTPUT", 0L)), host.logs)
    }

    @Test
    fun ricollegatoSenzaRefreshNessunaRigaMaWakeLockAggiornato() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        hw.routedKey = phones.copy(name = "Rinominato")
        val wake = host.wakeLockCalls
        fire()
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushCalls)
        assertEquals(wake + 1, host.wakeLockCalls)
        assertFalse(d.hasPending)
        assertNotNull(d.volumeConnectionState)
    }

    @Test
    fun destroyedNessunaRigaNeWakeLockEPendingAzzerato() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        host.destroyed = true
        val wake = host.wakeLockCalls
        fire()
        assertTrue(host.logs.isEmpty())
        assertEquals(wake, host.wakeLockCalls)
        assertEquals(0, host.flushCalls)
        assertFalse(d.hasPending)
        assertTrue(hw.applied.isEmpty())
    }

    @Test
    fun unaSolaRigaPerFuocoSeguitaDaFlushEPoiWakeLock() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        host.events.clear()
        fire()
        assertEquals(1, host.logs.size)
        assertEquals(1, host.flushCalls)
        assertEquals(listOf("log", "flush", "wake"), host.events)
    }

    @Test
    fun loStatoSiAzzeraSoloConStessaChiaveEStessaConnessione() {
        // stato di un'altra connessione dello stesso dispositivo
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        d.updateConnectionObserved(phones, 2L, 5, clock.now)
        fire()
        assertEquals(2L, d.volumeConnectionState!!.connectionId)
        // stato di un altro dispositivo
        connect(phones)
        disconnect(phones)
        d.updateConnectionObserved(car, 1L, 5, clock.now)
        fire()
        assertEquals(car, d.volumeConnectionState!!.key)
        // stessa chiave e connessione
        connect(phones)
        disconnect(phones)
        fire()
        assertNull(d.volumeConnectionState)
    }

    @Test
    fun cancelPrimaDelNuovoPostEvitaDueFuochi() {
        connect(phones)
        host.seedProfiles(profile(phones, DisconnectVolumeMode.RESTORE))
        disconnect(phones)
        clock.advance(100L)
        d.noteDisconnectEvent(clock.now, setOf(phones))
        d.maybeScheduleVolumeDisconnect(phones, clock.now, false)
        assertEquals(1, scheduler.pendingCount(token))
    }

    // ---- QA: argomenti passati all'host (il finto prima li ignorava) ---------------------

    @Test
    fun isUnrestoredNudgeStepRiceveChiaveEIndiceCorrenteDelVolume() {
        host.activeKey = phones
        host.graceMs = 0L
        hw.index = 7
        d.observeStableVolume(phones, clock.now, false, false)
        assertEquals(listOf(phones to 7), host.unrestoredCalls)
        assertEquals(ObservedVolume(phones, 7, clock.now), d.lastObservedVolume)
    }

    @Test
    fun isNudgeStepRiceveChiaveConnessioneEIndiceNelleDueFunzioni() {
        d.updateConnectionObserved(phones, 5L, 9, clock.now)
        d.noteAppliedVolume(11, phones, 6L)
        assertEquals(
            listOf(Triple(phones, 5L, 9), Triple(phones, 6L, 11)),
            host.nudgeStepCalls,
        )
    }

    @Test
    fun noteValidatedVolumeNonInterrogaIlNudge() {
        d.noteValidatedVolume(8, phones, 3L)
        assertTrue(host.nudgeStepCalls.isEmpty())
    }
}
