package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione del ritorno alla Home (Piano N° 40, Piano N° 69 passo 6): il codice spostato
 * da `MusicWatchdogService` gira qui con orologio, pianificatore, volume e host finti. Tentativo 1,
 * dispositivo Bluetooth `key`, app `com.music`, orologio da 1000 ms. La guardia
 * `homeReturnPending !== pending` del fuoco non è raggiungibile (ogni nuovo pending cancella il
 * token precedente) e non è testata.
 */
class HomeReturnRunnerTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val pkg = "com.music"
    private val token = HomeReturnRunner.HOME_TOKEN

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(kind = OutputKind.BLUETOOTH, routedKey = key)
    private val host = FakeHomeReturnHost().also {
        it.attemptKey = key
        it.lastConnectedKey = key
    }
    private val r = HomeReturnRunner(hw, clock, scheduler, host)

    private fun log(detail: String, value: Long) = listOf(LogType.HOME, pkg, detail, value)

    /** Apre a [clock] (LAUNCH) e programma subito: candidato consumato, pending in attesa. */
    private fun armAndSchedule(source: HomeReturnPolicy.Source = HomeReturnPolicy.Source.LAUNCH) {
        r.armHomeReturn(source, pkg)
        r.scheduleHomeReturn(pkg)
    }

    /** Apre, programma e lascia scattare il fuoco a +1500 ms. */
    private fun fire(source: HomeReturnPolicy.Source = HomeReturnPolicy.Source.LAUNCH) {
        armAndSchedule(source)
        scheduler.advanceBy(HomeReturnPolicy.HOME_DELAY_MS)
    }

    // 1. Armamento

    @Test
    fun armamentoConOptInSchermoAccesoSbloccato() {
        r.armHomeReturn(HomeReturnPolicy.Source.SEARCH, pkg)
        assertEquals(HomeReturnPolicy.Candidate(1, pkg, HomeReturnPolicy.Source.SEARCH, 1000L), r.homeReturnCandidate)
        assertEquals(listOf<DeviceKey?>(key), host.effectiveKeys)
    }

    @Test
    fun armamentoLeggeLOptInConLaChiaveDelTentativo() {
        host.attemptKey = other
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        assertEquals(listOf<DeviceKey?>(other), host.effectiveKeys)
    }

    @Test
    fun armamentoSenzaCandidatoConOptInSpento() {
        host.optIn = false
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        assertNull(r.homeReturnCandidate)
    }

    @Test
    fun armamentoSenzaCandidatoConSchermoSpento() {
        host.interactive = false
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        assertNull(r.homeReturnCandidate)
    }

    @Test
    fun armamentoSenzaCandidatoConTelefonoBloccato() {
        host.keyguardLocked = true
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        assertNull(r.homeReturnCandidate)
    }

    @Test
    fun armamentoSenzaCandidatoConPacchettoVuoto() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, "")
        assertNull(r.homeReturnCandidate)
    }

    @Test
    fun lUltimaAperturaSostituisceIlCandidato() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.advance(200)
        r.armHomeReturn(HomeReturnPolicy.Source.SEARCH, "com.other")
        assertEquals(
            HomeReturnPolicy.Candidate(1, "com.other", HomeReturnPolicy.Source.SEARCH, 1200L),
            r.homeReturnCandidate,
        )
    }

    @Test
    fun lUltimaAperturaConGuardieCaduteAzzeraIlCandidato() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        assertNotNull(r.homeReturnCandidate)
        host.keyguardLocked = true
        r.armHomeReturn(HomeReturnPolicy.Source.SEARCH, pkg)
        assertNull(r.homeReturnCandidate)
    }

    // 2. Programmazione

    @Test
    fun senzaCandidatoLaProgrammazioneNonFaNiente() {
        r.scheduleHomeReturn(pkg)
        assertNull(r.homeReturnPending)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
        assertTrue(host.effectiveKeys.isEmpty())
    }

    @Test
    fun candidatoDiUnAltroTentativoConsumatoInSilenzio() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        host.attemptSeq = 2
        clock.advance(30_000)
        r.scheduleHomeReturn(pkg)
        assertNull(r.homeReturnCandidate)
        assertNull(r.homeReturnPending)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    @Test
    fun candidatoDiUnAltroPacchettoConsumatoInSilenzio() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.advance(30_000)
        r.scheduleHomeReturn("com.other")
        assertNull(r.homeReturnCandidate)
        assertNull(r.homeReturnPending)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun playingEntroVentiSecondiConfineIncluso() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.advance(HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS)
        r.scheduleHomeReturn(pkg)
        val pending = r.homeReturnPending!!
        assertEquals(21_000L, pending.scheduledAtElapsedMs)
        assertEquals(pkg, pending.candidate.pkg)
        assertNull(r.homeReturnCandidate)
        assertEquals(1, scheduler.pendingCount(token))
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun ilFuocoSiProgrammaAUnSecondoEMezzo() {
        armAndSchedule()
        scheduler.advanceBy(1499)
        assertEquals(0, host.goHomeCalls)
        scheduler.advanceBy(1)
        assertEquals(1, host.goHomeCalls)
    }

    @Test
    fun oltreVentiSecondiConOptInRigaSkipStaleEFlush() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.advance(HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS + 1)
        r.scheduleHomeReturn(pkg)
        assertNull(r.homeReturnPending)
        assertNull(r.homeReturnCandidate)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(listOf(log("SKIP_STALE", 20_001L)), host.logs)
        assertEquals(1, host.flushes)
    }

    @Test
    fun oltreVentiSecondiConOptInSpentoNessunaRiga() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.advance(HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS + 1)
        host.optIn = false
        r.scheduleHomeReturn(pkg)
        assertNull(r.homeReturnPending)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    @Test
    fun orologioALRitrosoSkipStaleConValoreZero() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        clock.now = 500L
        r.scheduleHomeReturn(pkg)
        assertNull(r.homeReturnPending)
        assertEquals(listOf(log("SKIP_STALE", 0L)), host.logs)
        assertEquals(1, host.flushes)
    }

    @Test
    fun laNuovaProgrammazioneCancellaIlTokenPrecedente() {
        armAndSchedule()
        val first = r.homeReturnPending
        clock.advance(500)
        armAndSchedule()
        assertEquals(1, scheduler.pendingCount(token))
        assertTrue(first !== r.homeReturnPending)
        scheduler.advanceBy(HomeReturnPolicy.HOME_DELAY_MS)
        assertEquals(1, host.goHomeCalls)
    }

    // 3. Fuoco: invio

    @Test
    fun fuocoConInvioRiuscitoScriveLaRigaPerSorgente() {
        val expected = mapOf(
            HomeReturnPolicy.Source.LAUNCH to "SENT_L",
            HomeReturnPolicy.Source.SEARCH to "SENT_Q",
            HomeReturnPolicy.Source.TAP to "SENT_TAP",
            HomeReturnPolicy.Source.URL to "SENT_U",
        )
        for ((source, detail) in expected) {
            val c = FakeClock(1000L)
            val s = ScriptedScheduler(c)
            val h = FakeHomeReturnHost().also { it.attemptKey = key; it.lastConnectedKey = key }
            val runner = HomeReturnRunner(hw, c, s, h)
            runner.armHomeReturn(source, pkg)
            runner.scheduleHomeReturn(pkg)
            s.advanceBy(HomeReturnPolicy.HOME_DELAY_MS)
            assertEquals(detail, listOf(log(detail, 1500L)), h.logs)
            assertEquals(detail, 1, h.goHomeCalls)
            assertEquals(detail, 1, h.flushes)
        }
    }

    @Test
    fun ilValoreEDellaSecondaLetturaDellOrologio() {
        host.onGoHome = { clock.advance(300) }
        fire()
        assertEquals(listOf(log("SENT_L", 1800L)), host.logs)
        assertEquals(2800L, r.homeReturnLastSentAtMs)
        assertNull(r.homeReturnPending)
        assertEquals(0, scheduler.pendingCount(token))
    }

    @Test
    fun ordineDelFuocoDropStaleSnoozeDecisioneInvioRigaFlush() {
        fire()
        assertEquals(
            listOf("dropStaleSnooze:2500", "startDecision", "goHome", "log:HOME,com.music,SENT_L,1500", "flush"),
            host.events,
        )
    }

    @Test
    fun invioRifiutatoRigaFailedEcooldownNonArmato() {
        host.homeResult = LaunchDispatch.FAILED
        fire()
        assertEquals(listOf(log("FAILED", 1500L)), host.logs)
        assertEquals(1, host.flushes)
        assertNull(r.homeReturnLastSentAtMs)
        host.homeResult = LaunchDispatch.PI
        fire()
        assertEquals(2, host.goHomeCalls)
        assertEquals(log("SENT_L", 1500L), host.logs.last())
    }

    @Test
    fun invioDirectEPiSonoAccettati() {
        host.homeResult = LaunchDispatch.DIRECT
        fire()
        assertEquals(listOf(log("SENT_L", 1500L)), host.logs)
    }

    // 4. Cooldown

    @Test
    fun cooldownSessantaSecondiPoiInvio() {
        fire()
        assertEquals(2500L, r.homeReturnLastSentAtMs)
        fire()
        assertEquals(1, host.goHomeCalls)
        assertEquals(log("SKIP_COOLDOWN", 1500L), host.logs.last())
        clock.advance(60_000)
        fire()
        assertEquals(2, host.goHomeCalls)
        assertEquals("SENT_L", host.logs.last()[2])
    }

    // 5. Ogni SKIP con il suo valore

    private fun assertSkip(detail: String, value: Long = 1500L) {
        assertEquals(0, host.goHomeCalls)
        assertEquals(listOf(log(detail, value)), host.logs)
        assertEquals(1, host.flushes)
        assertNull(r.homeReturnLastSentAtMs)
    }

    @Test
    fun skipScreen() {
        armAndSchedule()
        host.interactive = false
        scheduler.advanceBy(1500)
        assertSkip("SKIP_SCREEN")
    }

    @Test
    fun skipLocked() {
        armAndSchedule()
        host.keyguardLocked = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_LOCKED")
    }

    @Test
    fun skipCallInChiamata() {
        armAndSchedule()
        hw.inCall = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CALL")
    }

    @Test
    fun skipCallConAudioDaChiamata() {
        armAndSchedule()
        host.callLikeAudio = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CALL")
    }

    @Test
    fun skipQuiet() {
        armAndSchedule()
        host.quiet = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_QUIET")
    }

    @Test
    fun skipSnoozeATempo() {
        armAndSchedule()
        host.snoozeUntil = 10_000L
        scheduler.advanceBy(1500)
        assertSkip("SKIP_SNOOZE")
    }

    @Test
    fun skipSnoozeFinoAllaConnessione() {
        armAndSchedule()
        host.snoozeUntilReconnect = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_SNOOZE")
    }

    @Test
    fun pausaScadutaNonBloccaIlFuoco() {
        armAndSchedule()
        host.snoozeUntil = 2000L
        scheduler.advanceBy(1500)
        assertEquals(1, host.goHomeCalls)
    }

    @Test
    fun skipChangedConPacchettoEfficaceDiverso() {
        armAndSchedule()
        host.effectivePkg = "com.other"
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipChangedConPacchettoEfficaceNullo() {
        armAndSchedule()
        host.effectivePkg = null
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipChangedConUscitaNonConsentita() {
        armAndSchedule()
        host.decision = OutputDecision.WAIT_FOR_OUTPUT
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipChangedConChiaveCambiata() {
        armAndSchedule()
        hw.routedKey = other
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun chiaveRinominataEStessoDispositivo() {
        armAndSchedule()
        hw.routedKey = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie nuove", "12:34")
        scheduler.advanceBy(1500)
        assertEquals(1, host.goHomeCalls)
    }

    @Test
    fun skipChangedConAlwaysMuInPrimoPiano() {
        armAndSchedule()
        host.ownForeground = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipChangedConTentativoInCorso() {
        armAndSchedule()
        host.attemptInProgress = true
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipChangedConTentativoCambiato() {
        armAndSchedule()
        host.attemptSeq = 2
        scheduler.advanceBy(1500)
        assertSkip("SKIP_CHANGED")
    }

    @Test
    fun skipNotPlayingInFaseStarting() {
        armAndSchedule()
        host.phase = PlaybackPhase.STARTING
        scheduler.advanceBy(1500)
        assertSkip("SKIP_NOT_PLAYING")
    }

    @Test
    fun skipNotPlayingConAccessoEPacchettoCheSuonaDiverso() {
        host.hasMediaListener = true
        host.notificationAccess = true
        host.playingPkg = "com.other"
        armAndSchedule()
        scheduler.advanceBy(1500)
        assertSkip("SKIP_NOT_PLAYING")
    }

    @Test
    fun completaConAccessoEStessoPacchettoInvia() {
        host.hasMediaListener = true
        host.notificationAccess = true
        host.playingPkg = pkg
        fire()
        assertEquals(1, host.goHomeCalls)
        assertEquals(listOf(log("SENT_L", 1500L)), host.logs)
    }

    @Test
    fun skipStaleAlFuocoConRitardoOltreQuattroSecondi() {
        armAndSchedule()
        clock.advance(6000)
        scheduler.advanceBy(0)
        assertSkip("SKIP_STALE", 6000L)
    }

    @Test
    fun fuocoConRitardoDiQuattroSecondiConfineIncluso() {
        armAndSchedule()
        clock.advance(HomeReturnPolicy.MAX_FIRE_LATE_MS)
        scheduler.advanceBy(0)
        assertEquals(1, host.goHomeCalls)
    }

    // 6. SKIP silenziosi al fuoco

    @Test
    fun conOptInSpentoAlFuocoNessunaRigaNeInvio() {
        armAndSchedule()
        host.optIn = false
        scheduler.advanceBy(1500)
        assertEquals(0, host.goHomeCalls)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    @Test
    fun conServizioFermoAlFuocoNessunaRiga() {
        armAndSchedule()
        host.serviceEnabled = false
        scheduler.advanceBy(1500)
        assertEquals(0, host.goHomeCalls)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    @Test
    fun conServizioDistruttoAlFuocoNessunaRiga() {
        armAndSchedule()
        host.destroyed = true
        scheduler.advanceBy(1500)
        assertEquals(0, host.goHomeCalls)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    // 7. Letture fresche

    @Test
    fun ilFuocoRileggeLeGuardieSenzaCache() {
        hw.routedKey = null
        fire()
        assertEquals(listOf(Triple(2500L, OutputKind.BLUETOOTH, key as DeviceKey?)), host.decisionArgs)
        assertEquals(listOf(2500L), host.staleSnoozeNows)
        // una lettura dell'opt-in all'armamento e una al fuoco (la programmazione non lo legge se non è scaduto),
        // sempre con la chiave del tentativo
        assertEquals(2, host.effectiveKeys.size)
        assertTrue(host.effectiveKeys.all { it == key })
    }

    @Test
    fun laChiaveFrescaEQuellaDellUscitaAttiva() {
        hw.routedKey = other
        host.attemptKey = other
        host.lastConnectedKey = key
        fire()
        assertEquals(listOf(Triple(2500L, OutputKind.BLUETOOTH, other as DeviceKey?)), host.decisionArgs)
        assertEquals(1, host.goHomeCalls)
    }

    @Test
    fun laChiaveFrescaSenzaUscitaInstradataUsaLUltimaConnessaENonQuellaDelTentativo() {
        hw.routedKey = null
        host.attemptKey = other
        host.lastConnectedKey = key
        fire()
        assertEquals(listOf(Triple(2500L, OutputKind.BLUETOOTH, key as DeviceKey?)), host.decisionArgs)
        assertEquals(0, host.goHomeCalls)
        assertEquals(listOf(log("SKIP_CHANGED", 1500L)), host.logs)
    }

    @Test
    fun senzaListenerNonSiLeggeNeAccessoNePacchettoCheSuona() {
        host.hasMediaListener = false
        host.notificationAccess = true
        host.playingPkg = "com.other"
        fire()
        assertEquals(0, host.accessCalls)
        assertEquals(0, host.playingPackageCalls)
        assertEquals(1, host.goHomeCalls)
    }

    @Test
    fun conListenerSenzaAccessoNonSiLeggeIlPacchettoCheSuona() {
        host.hasMediaListener = true
        host.notificationAccess = false
        host.playingPkg = "com.other"
        fire()
        assertEquals(1, host.accessCalls)
        assertEquals(0, host.playingPackageCalls)
        assertEquals(1, host.goHomeCalls)
    }

    // 8. clearHomeReturn

    @Test
    fun clearAzzeraCandidatoEPendingEIlFuocoNonScatta() {
        armAndSchedule()
        assertNotNull(r.homeReturnPending)
        r.clearHomeReturn()
        assertNull(r.homeReturnCandidate)
        assertNull(r.homeReturnPending)
        assertEquals(0, scheduler.pendingCount(token))
        scheduler.advanceBy(10_000)
        assertEquals(0, host.goHomeCalls)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
    }

    @Test
    fun clearAzzeraIlCandidatoNonArmatoAncoraProgrammato() {
        r.armHomeReturn(HomeReturnPolicy.Source.LAUNCH, pkg)
        r.clearHomeReturn()
        assertNull(r.homeReturnCandidate)
        r.scheduleHomeReturn(pkg)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun clearNonToccaIlCooldown() {
        fire()
        val sentAt = r.homeReturnLastSentAtMs
        assertNotNull(sentAt)
        r.clearHomeReturn()
        assertEquals(sentAt, r.homeReturnLastSentAtMs)
        fire()
        assertEquals(log("SKIP_COOLDOWN", 1500L), host.logs.last())
    }
}
