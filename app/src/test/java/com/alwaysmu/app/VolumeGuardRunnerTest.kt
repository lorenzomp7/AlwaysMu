package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Caratterizzazione della sorveglianza del volume (Piano N° 11, Piano N° 69 passo 4): il codice
 * spostato da `MusicWatchdogService` gira qui con orologio, pianificatore, volume, osservatore e
 * host finti. Volume massimo 15, target 10 (67 %), connessione 1, orologio da 1000 ms (finestra
 * fino a 5000). ContentObserver, broadcast e cadenza reale di 500 ms restano nel watcher
 * (`VolumeGuardWatcher`), non testabile in JVM: prova sul telefono.
 */
class VolumeGuardRunnerTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val token = VolumeGuardRunner.VOLUME_SETTLE_TOKEN

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 10, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val host = FakeVolumeGuardHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
    }
    private val observer = FakeVolumeObserver(scheduler, clock, host.events)
    private val r = VolumeGuardRunner(hw, clock, scheduler, observer, host).also { host.runner = it }

    private val wakeIdle = "wake:guard=false,pending=false"
    private val wakeOpen = "wake:guard=true,pending=false"

    private fun profile(save: Boolean = true, percent: Int = 67) =
        DeviceProfile(key = key, volumePercent = percent, enforceVolume = true, graceSec = 7, saveManualVolume = save)

    private fun exact(prev: Int, new: Int) = observer.onExact!!.invoke(prev, new)
    private fun reading(final: Boolean) = observer.onReading!!.invoke(final)

    /** Finestra scaduta: ultima lettura a fine finestra, con il volume [index]. */
    private fun expireAt(index: Int) {
        hw.index = index
        clock.now = r.volumeGuard!!.endsAtMs
        reading(true)
    }

    /** Eventi senza le domande a startDecision (che le guardie fanno a ogni osservazione). */
    private fun ev() = host.events.filterNot { it.startsWith("startDecision") }

    private fun blocks(conn: Long, k: DeviceKey?, target: Int) = VolumeGuardPolicy.blocksApply(
        r.guardStoppedConnectionId, r.guardStoppedKey, r.guardStoppedTargetIndex, conn, k, target,
    )

    // 1. Attesa di 1,5 s dalla connessione

    @Test
    fun attesaDiUnSecondoEMezzoPoiRicontrolloEApplicazione() {
        assertEquals(1500L, VolumeGuardPolicy.settleDelayMs(1000L, 1000L))
        r.schedulePendingVolumeApply(1500)
        val pending = r.pendingVolumeApply!!
        assertEquals(key, pending.key)
        assertEquals(1L, pending.connectionId)
        assertFalse(pending.atConnect)
        assertFalse(pending.atStart)
        assertEquals(listOf("wake:guard=false,pending=true"), host.events)
        assertEquals(1, scheduler.pendingCount(token))
        scheduler.advanceBy(1499)
        assertEquals(1, host.events.size)
        assertTrue(host.applies.isEmpty())
        scheduler.advanceBy(1)
        assertEquals(
            listOf(
                "wake:guard=false,pending=true",
                "wake:guard=false,pending=false",
                "refresh",
                "startDecision:2500,BLUETOOTH,$key",
                "apply:67,false,true,false,false,null",
            ),
            host.events,
        )
        assertNull(r.pendingVolumeApply)
    }

    // 2. e 3. atConnect e atStart

    @Test
    fun allaConnessioneSiSegnaELaPrimaApplicazioneEDaTentativoSiPartePerAvvio() {
        r.schedulePendingVolumeApply(1500, atConnect = true)
        assertNull(host.connectVolumeAppliedId)
        scheduler.advanceBy(1500)
        val a = host.applies.single()
        assertTrue(a.atConnect)
        assertTrue(a.atStart)
        assertTrue(a.bypassSettle)
        assertEquals(1L, a.connectAppliedId)
        assertEquals("apply:67,false,true,true,true,1", host.events.last())

        host.connectVolumeAppliedId = null
        host.attemptInProgress = true
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        val b = host.applies.last()
        assertFalse(b.atConnect)
        assertTrue(b.atStart)
        assertNull(b.connectAppliedId)
    }

    // 4. e 5. Sostituzione e annullamento

    @Test
    fun secondaProgrammazioneSostituisceLaPrimaEAnnullareNonFaNulla() {
        r.schedulePendingVolumeApply(1000)
        r.schedulePendingVolumeApply(2000)
        assertEquals(1, scheduler.pendingCount(token))
        scheduler.advanceBy(1000)
        assertTrue(host.applies.isEmpty())
        scheduler.advanceBy(1000)
        assertEquals(1, host.applies.size)

        r.schedulePendingVolumeApply(500)
        host.events.clear()
        r.cancelPendingVolumeApply()
        assertNull(r.pendingVolumeApply)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.events.isEmpty())
        scheduler.advanceBy(1000)
        assertEquals(1, host.applies.size)
    }

    // 6., 7. e 8. Alla scadenza

    @Test
    fun allaScadenzaRicontrollaTuttoDaCapo() {
        // 6. L'instradamento cambia durante refreshOutput: niente applicazione e niente postCheck.
        host.onRefresh = { host.volumeConnectionId = 2L }
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        assertEquals(1, host.refreshes)
        assertTrue(host.applies.isEmpty())
        assertEquals(0, host.postChecks)

        host.volumeConnectionId = 1L
        host.onRefresh = { host.activeKey = other }
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        assertEquals(2, host.refreshes)
        assertTrue(host.applies.isEmpty())
        assertEquals(0, host.postChecks)

        // 7. Guardie cadute (chiamata): postCheck, nessuna applicazione, connectVolumeAppliedId com'è.
        host.onRefresh = null
        host.activeKey = key
        hw.inCall = true
        r.schedulePendingVolumeApply(100, atConnect = true)
        scheduler.advanceBy(100)
        assertEquals(1, host.postChecks)
        assertTrue(host.applies.isEmpty())
        assertNull(host.connectVolumeAppliedId)

        // 8. Servizio distrutto o spento: solo il wake lock.
        hw.inCall = false
        host.destroyed = true
        host.events.clear()
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        assertEquals(listOf("wake:guard=false,pending=true", wakeIdle), host.events)
        host.destroyed = false
        host.serviceEnabled = false
        host.events.clear()
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        assertEquals(listOf("wake:guard=false,pending=true", wakeIdle), host.events)
    }

    // 9. Rientro dal servizio durante l'applicazione

    @Test
    fun conLApplicazioneInCorsoLaFinestraSiApreConIlPendingGiaTolto() {
        host.onApply = {
            host.events.add("inApply:pendingNull=${r.pendingVolumeApply == null}")
            r.armOrMarkVolumeGuard(10)
        }
        r.schedulePendingVolumeApply(100)
        scheduler.advanceBy(100)
        assertNull(r.pendingVolumeApply)
        assertNotNull(r.volumeGuard)
        val inApply = host.events.indexOf("inApply:pendingNull=true")
        assertTrue(inApply >= 0)
        assertTrue(host.events.indexOf("observer:start") > inApply)
        assertEquals(listOf(5100L), observer.starts)
    }

    // 10. Guardie

    @Test
    fun leGuardieSonoFalseOgniunaDaSolaEVereTutteInsiemeEPrimaSorveglianza() {
        fun pass() = r.volumeGuardGuardsPass(key, 1L)
        assertTrue(pass())
        assertTrue(host.events.contains("startDecision:1000,BLUETOOTH,$key"))

        fun falls(name: String, mutate: () -> Unit, restore: () -> Unit) {
            mutate()
            assertFalse(name, pass())
            restore()
            assertTrue("$name ripristinato", pass())
        }
        falls("distrutto", { host.destroyed = true }, { host.destroyed = false })
        falls("servizio spento", { host.serviceEnabled = false }, { host.serviceEnabled = true })
        falls("altra connessione", { host.volumeConnectionId = 2L }, { host.volumeConnectionId = 1L })
        falls("altro dispositivo riletto", { hw.routedKey = other }, { hw.routedKey = key })
        falls("chiamata", { hw.inCall = true }, { hw.inCall = false })
        falls("volume fisso", { hw.fixed = true }, { hw.fixed = false })
        falls("silenzio", { host.quiet = true }, { host.quiet = false })
        falls("domanda", { host.askEpisode = AskEpisode(phase = AskPhase.ARMED) }, { host.askEpisode = AskEpisode() })
        falls("uscita non ammessa", { host.decision = OutputDecision.WAIT_FOR_OUTPUT }, { host.decision = OutputDecision.ALLOW })

        // Stesso indirizzo con un altro nome: stesso dispositivo.
        hw.routedKey = key.copy(name = "Nuovo nome")
        assertTrue(pass())

        // 11. Prima applicazione da sorvegliare della connessione, solo sull'esterna.
        assertFalse(r.isFirstVolumeGuard(DeviceKey.SPEAKER))
        assertFalse(r.isFirstVolumeGuard(null))
        assertTrue(r.isFirstVolumeGuard(key))
        r.markVolumeGuarded(key)
        assertFalse(r.isFirstVolumeGuard(key))
        assertFalse(r.isFirstVolumeGuard(key.copy(name = "Rinominato")))
        host.volumeConnectionId = 2L
        assertTrue(r.isFirstVolumeGuard(key))
    }

    // 12. e 13. Guardie cadute e volume fisso

    @Test
    fun conLeGuardieCaduteESegnataFattaSenzaFinestraTardiva() {
        host.quiet = true
        r.armOrMarkVolumeGuard(10)
        assertEquals(1L, r.guardedConnectionId)
        assertEquals(key, r.guardedKey)
        assertNull(r.volumeGuard)
        assertTrue(observer.starts.isEmpty())
        host.quiet = false
        assertFalse(r.isFirstVolumeGuard(key))
        assertTrue(observer.starts.isEmpty())

        // 13. Volume fisso: segnato sorvegliato, nessuna finestra (il ramo isVolumeFixed di
        // applyVolumeWithOverride resta nel servizio).
        host.volumeConnectionId = 2L
        hw.fixed = true
        assertTrue(r.isFirstVolumeGuard(key))
        r.armOrMarkVolumeGuard(10)
        assertFalse(r.isFirstVolumeGuard(key))
        assertNull(r.volumeGuard)
        assertTrue(observer.starts.isEmpty())
    }

    // 14. Apertura della finestra

    @Test
    fun laFinestraSiApreConOsservatoreDiQuattroSecondiESiRichiudeSalvandoLaVecchia() {
        host.firstApplyFromIndex = 3
        r.startVolumeGuard(10)
        assertEquals(VolumeGuardPolicy.start(1L, key, 10, 1000L, systemIndex = 3), r.volumeGuard)
        assertEquals(listOf(5000L), observer.starts)
        assertEquals(1L, r.guardedConnectionId)
        assertEquals(key, r.guardedKey)
        assertEquals(listOf("observer:stop", wakeIdle, "observer:start", wakeOpen), host.events)

        // Finestra già aperta: prima stop e salvataggio della vecchia, poi start.
        host.seedProfiles(profile())
        exact(10, 11)
        host.events.clear()
        clock.advance(1000)
        r.startVolumeGuard(10)
        assertEquals(listOf("observer:stop", wakeIdle, "profileWrite", "observer:start", wakeOpen), host.events)
        assertEquals(73, host.profile(key)!!.volumePercent)
        assertEquals(listOf(5000L, 6000L), observer.starts)
    }

    // 15. e 16. Sul punto di partenza della salita e dopo il ritocco

    @Test
    fun suPuntoDiPartenzaNonSiConsumaELaFinestraDopoIlRitoccoUsaLaBase() {
        r.startVolumeGuard(8, rampTargetIndex = 10)
        assertNull(r.guardedConnectionId)
        assertNull(r.guardedKey)
        assertEquals(VolumeGuardPolicy.start(1L, key, 8, 1000L, rampTargetIndex = 10), r.volumeGuard)

        r.startVolumeGuard(10, intervenedIndex = 13, nudgeStepIndex = 9)
        assertEquals(VolumeGuardPolicy.startAfterNudgeIntervention(1L, key, 10, 9, 13, 1000L), r.volumeGuard)
        assertEquals(9, r.volumeGuard!!.lastObservedIndex)
        assertTrue(r.volumeGuard!!.userStopped)
        r.startVolumeGuard(10, intervenedIndex = 11, nudgeStepIndex = 9)
        assertFalse(r.volumeGuard!!.userStopped)

        try {
            r.startVolumeGuard(10, intervenedIndex = 13)
            fail("nudgeStepIndex null con intervento: serve l'eccezione")
        } catch (_: IllegalArgumentException) {
        }
    }

    // 17., 18. e 19. Finestra di 4 s e validazione

    @Test
    fun laFinestraRileggeOgniMezzoSecondoEValidaSoloAScadenzaPulita() {
        observer.autoPoll = true
        r.startVolumeGuard(10)
        host.events.clear()
        scheduler.advanceBy(4000)
        assertEquals(listOf(1500L, 2000L, 2500L, 3000L, 3500L, 4000L, 4500L, 5000L), host.observed.map { it.now })
        assertTrue(host.observed.all { it.index == 10 && it.key == key && it.connectionId == 1L })
        assertEquals(
            listOf("observed:10,5000", "observer:stop", wakeIdle, "validated:10"),
            ev().takeLast(4),
        )
        assertEquals(listOf(Triple(10, key, 1L)), host.validated)
        assertNull(r.volumeGuard)
        scheduler.advanceBy(2000)
        assertEquals(8, host.observed.size)

        // 18. Rilettura non finale oltre la fine: EXPIRED, con validazione.
        observer.autoPoll = false
        host.validated.clear()
        r.startVolumeGuard(10)
        val endsAt = r.volumeGuard!!.endsAtMs
        clock.now = endsAt + 1
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(1, host.validated.size)

        // 19. Niente validazione con un passo visto, un cambio dell'utente o l'ultimo osservato diverso.
        host.validated.clear()
        r.startVolumeGuard(10)
        exact(10, 11)
        exact(11, 10)
        expireAt(10)
        r.startVolumeGuard(10)
        exact(10, 11)
        exact(11, 12)
        expireAt(12)
        r.startVolumeGuard(10)
        exact(13, 11)
        expireAt(11)
        assertTrue(host.validated.isEmpty())
    }

    // 20., 21., 22. e 23. REAPPLY

    @Test
    fun ilSaltoDelSistemaSiReimpostaEUnaReimpostazioneRifiutataChiudeLaFinestra() {
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10)
        r.startVolumeGuard(10)
        host.events.clear()
        hw.index = 15
        exact(10, 15)
        assertEquals(listOf(10), hw.applied)
        assertEquals(listOf("observed:10,1000", "noteApplied:10"), ev())
        assertEquals(10, host.volumeOverride.expectedIndex)
        assertEquals(listOf(Triple(10, key, 1L)), host.noteApplied)
        assertEquals(1, r.volumeGuard!!.reapplies)

        // 21. Lettura raggruppata uguale a systemIndex, senza evento esatto; secondo salto rimandato.
        r.finishVolumeGuard()
        hw.applied.clear()
        host.firstApplyFromIndex = 15
        r.startVolumeGuard(10)
        hw.index = 15
        reading(false)
        assertEquals(listOf(10), hw.applied)
        hw.index = 15
        clock.advance(200)
        reading(false)
        assertEquals(listOf(10), hw.applied)
        clock.advance(300)
        reading(false)
        assertEquals(listOf(10, 10), hw.applied)
        assertNotNull(r.volumeGuard)

        // 22. Reimpostazione rifiutata: nessun cambio a mano, finestra chiusa senza salvataggio né validazione.
        r.finishVolumeGuard()
        hw.applied.clear()
        host.noteApplied.clear()
        host.firstApplyFromIndex = null
        hw.refuseApply = true
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10)
        host.seedProfiles(profile())
        val w0 = host.profileWrites
        r.startVolumeGuard(10)
        exact(10, 15)
        assertEquals(listOf(10), hw.applied)
        assertNull(host.volumeOverride.expectedIndex)
        assertFalse(host.volumeOverride.userOverride)
        assertNull(r.volumeGuard)
        assertTrue(host.noteApplied.isEmpty())
        assertTrue(host.validated.isEmpty())
        assertEquals(w0, host.profileWrites)

        // 23. Sul punto di partenza della salita il volume riapplicato resta in attesa della rampa.
        hw.refuseApply = false
        hw.applied.clear()
        host.volumeOverride = VolumeOverrideState()
        r.startVolumeGuard(8, rampTargetIndex = 10)
        exact(8, 15)
        assertEquals(listOf(8), hw.applied)
        assertEquals(VolumeOverridePolicy.onRampPreStart(VolumeOverrideState(), 8), host.volumeOverride)
    }

    // 24. e 25. STOP_USER

    @Test
    fun ilCambioDellUtenteBloccaLeImposizioniPerConnessioneDispositivoETarget() {
        r.startVolumeGuard(10)
        exact(10, 11)
        assertNull(r.guardStoppedConnectionId)
        assertFalse(host.volumeOverride.userOverride)
        exact(11, 12)
        assertEquals(1L, r.guardStoppedConnectionId)
        assertEquals(key, r.guardStoppedKey)
        assertEquals(10, r.guardStoppedTargetIndex)
        assertTrue(host.volumeOverride.userOverride)
        assertTrue(hw.applied.isEmpty())
        assertTrue(r.volumeGuard!!.userStopped)

        // Il ritorno anticipato di applyVolumeWithOverride (anche con «sempre») sta nel servizio:
        // qui si prova la condizione, che non legge enforce.
        assertTrue(blocks(1L, key, 10))
        assertTrue(blocks(1L, key.copy(name = "Rinominato"), 10))
        assertFalse(blocks(2L, key, 10))
        assertFalse(blocks(1L, key, 9))
        assertFalse(blocks(1L, other, 10))

        // 25. Sul punto di partenza della salita il blocco è sul target vero, non su target - 2.
        r.finishVolumeGuard()
        r.guardStoppedConnectionId = null
        r.guardStoppedKey = null
        r.guardStoppedTargetIndex = null
        r.startVolumeGuard(8, rampTargetIndex = 10)
        exact(8, 9)
        exact(9, 10)
        assertEquals(10, r.guardStoppedTargetIndex)
    }

    // 26. e 27. Salvataggio del volume a mano

    @Test
    fun ilVolumeCambiatoAManoSiSalvaSoloConLOpzioneEUnaPercentualeDiversa() {
        host.seedProfiles(profile())
        val before = host.profile(key)!!
        r.startVolumeGuard(10)
        exact(10, 11)
        exact(11, 12)
        expireAt(12)
        assertNull(r.volumeGuard)
        assertEquals(1, host.profileWrites)
        assertEquals(before.copy(volumePercent = 80), host.profile(key))
        assertEquals(1L, r.guardStoppedConnectionId)
        assertEquals(key, r.guardStoppedKey)
        assertEquals(12, r.guardStoppedTargetIndex)
        assertEquals(12, host.volumeOverride.targetIndex)
        assertEquals(12, host.volumeOverride.expectedIndex)
        assertTrue(host.volumeOverride.userOverride)
        assertTrue(hw.applied.isEmpty())

        fun userStepsThenExpire(from: Int = 10, to: Int = 12, target: Int = 10, ramp: Int? = null) {
            r.startVolumeGuard(target, rampTargetIndex = ramp)
            for (i in from until to) exact(i, i + 1)
            expireAt(to)
        }

        // Opzione spenta.
        host.seedProfiles(profile(save = false))
        var w = host.profileWrites
        userStepsThenExpire()
        assertEquals(w, host.profileWrites)

        // Profilo assente.
        host.seedProfiles()
        w = host.profileWrites
        userStepsThenExpire()
        assertEquals(w, host.profileWrites)

        // Altoparlante.
        host.seedProfiles(DeviceProfile(key = DeviceKey.SPEAKER, volumePercent = 67, saveManualVolume = true))
        host.activeKey = DeviceKey.SPEAKER
        hw.kind = OutputKind.SPEAKER
        hw.routedKey = DeviceKey.SPEAKER
        w = host.profileWrites
        userStepsThenExpire()
        assertEquals(w, host.profileWrites)
        host.activeKey = key
        hw.kind = OutputKind.BLUETOOTH
        hw.routedKey = key

        // Finestra sul punto di partenza della salita (target 8, vero 10).
        host.seedProfiles(profile())
        w = host.profileWrites
        userStepsThenExpire(from = 8, to = 10, target = 8, ramp = 10)
        assertEquals(w, host.profileWrites)

        // Stessa percentuale (tetto 67 su volume 100): nessuna scrittura, ma blocco e atteso aggiornati.
        host.seedProfiles(
            DeviceProfile(key = key, volumePercent = 100, maxVolumePercent = 67, saveManualVolume = true),
        )
        w = host.profileWrites
        r.startVolumeGuard(10)
        for (i in 10 until 15) exact(i, i + 1)
        r.guardStoppedConnectionId = null
        r.guardStoppedKey = null
        r.guardStoppedTargetIndex = null
        expireAt(15)
        assertEquals(w, host.profileWrites)
        assertEquals(1L, r.guardStoppedConnectionId)
        assertEquals(key, r.guardStoppedKey)
        assertEquals(10, r.guardStoppedTargetIndex)
        assertEquals(15, host.volumeOverride.expectedIndex)
        assertTrue(host.volumeOverride.userOverride)
    }

    // 28., 29. e 30. Chiusure anticipate

    @Test
    fun leChiusureAnticipateSalvanoSoloSeIlTargetNonECambiato() {
        fun openWithUserSteps() {
            host.seedProfiles(profile())
            r.startVolumeGuard(10)
            exact(10, 11)
            exact(11, 12)
        }

        // 28. Guardie cadute dopo un passo dell'utente: chiusura con salvataggio, senza validazione né observed.
        openWithUserSteps()
        var observed = host.observed.size
        var w = host.profileWrites
        host.quiet = true
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(observed, host.observed.size)
        assertTrue(host.validated.isEmpty())
        assertEquals(w + 1, host.profileWrites)
        assertEquals(80, host.profile(key)!!.volumePercent)
        host.quiet = false

        // 29. Target cambiato nelle impostazioni: chiusura senza salvataggio.
        openWithUserSteps()
        host.seedProfiles(profile(percent = 80))
        observed = host.observed.size
        w = host.profileWrites
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(w, host.profileWrites)
        assertEquals(observed, host.observed.size)
        assertEquals(80, host.profile(key)!!.volumePercent)

        // 30. Servizio distrutto o spento in finestra: chiusura con salvataggio.
        openWithUserSteps()
        observed = host.observed.size
        w = host.profileWrites
        host.destroyed = true
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(w + 1, host.profileWrites)
        assertEquals(observed, host.observed.size)
        assertTrue(host.validated.isEmpty())
        host.destroyed = false
        openWithUserSteps()
        w = host.profileWrites
        host.serviceEnabled = false
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(w + 1, host.profileWrites)
        assertTrue(host.validated.isEmpty())
    }

    // 31., 32. e 33. Eco, lambda dopo la chiusura, chiusura senza finestra

    @Test
    fun ecoLambdaTardiveEChiusuraSenzaFinestraNonFannoNulla() {
        // 31. L'eco della nostra applicazione (nuovo valore = ultimo osservato) è ignorato.
        r.startVolumeGuard(10)
        exact(9, 10)
        assertTrue(hw.applied.isEmpty())
        assertTrue(host.noteApplied.isEmpty())
        val state = r.volumeGuard!!
        assertEquals(10, state.lastObservedIndex)
        assertFalse(state.userStopped)
        assertTrue(state.exactChannel)

        // 32. Lambda catturate e chiamate dopo la chiusura: non fanno nulla.
        val onExact = observer.onExact!!
        val onReading = observer.onReading!!
        r.finishVolumeGuard()
        host.events.clear()
        onExact(10, 15)
        onReading(false)
        onReading(true)
        assertTrue(host.events.isEmpty())
        assertTrue(hw.applied.isEmpty())
        assertNull(r.volumeGuard)

        // 33. Chiusura senza finestra: un stop, un wake lock, nient'altro.
        val stops = observer.stops
        r.finishVolumeGuard()
        assertEquals(listOf("observer:stop", wakeIdle), host.events)
        assertEquals(stops + 1, observer.stops)
    }
}
