package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione dell'avviso di ripartenza (Piano N° 39, Piano N° 69 passo 6): il codice
 * spostato da `MusicWatchdogService` gira qui con orologio, pianificatore, volume e host finti.
 * Tentativo 1, app `com.music` (etichetta «Musica»), orologio da 1000 ms. Le guardie di identità
 * di `onLaunchFallbackTimeout` (episodio diverso) non sono raggiungibili dal servizio e non sono
 * testate oltre ai casi sotto.
 */
class LaunchFallbackNotifierTest {

    private val pkg = "com.music"
    private val label = "EtichettaPrivata"
    private val token = LaunchFallbackNotifier.LAUNCH_FALLBACK_TOKEN
    private val timeout = LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware()
    private val host = FakeLaunchFallbackHost()
    private val n = LaunchFallbackNotifier(hw, clock, scheduler, host)

    private fun candidate(seq: Int = 1) =
        LaunchFallbackPolicy.Candidate(seq, pkg, label, LaunchFallbackReason.NO_PRIVILEGE)

    private fun log(detail: String, value: Long = 0L) = listOf(LogType.LAUNCH, pkg, detail, value)

    private fun arm(c: LaunchFallbackPolicy.Candidate = candidate()): LaunchFallbackPolicy.Candidate {
        n.launchFallbackCandidate = c
        return c
    }

    /** Arma e presenta a fine tentativo senza musica. */
    private fun present(): LaunchFallbackPolicy.Candidate {
        val c = arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        return c
    }

    private fun noEffects() {
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
        assertTrue(host.notified.isEmpty())
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(0, scheduler.pendingCount(token))
    }

    // 1. Presentazione

    @Test
    fun senzaCandidatoNienteNemmenoSyncEDropStaleSnooze() {
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertTrue(host.events.isEmpty())
        assertEquals(0, host.quietCalls)
        noEffects()
    }

    @Test
    fun presentaConEpisodioUnoStatoRigaShownFlushEScadenza() {
        val c = present()
        assertEquals(listOf(1L to c), host.notified)
        assertSame(c, host.notified[0].second)
        assertEquals(1L, n.launchFallbackSeq)
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(pkg, n.launchFallbackPkg)
        assertEquals(1000L, n.launchFallbackPresentedAtMs)
        assertEquals(listOf(log("SHOWN")), host.logs)
        assertEquals(1, host.flushes)
        assertEquals(1, scheduler.pendingCount(token))
        assertNull(n.launchFallbackCandidate)
    }

    @Test
    fun ordineDelleChiamateInPresentazione() {
        present()
        assertEquals(
            listOf(
                "dropStaleSnooze:1000", "startDecisionNow:1000", "canPresent", "notify:1",
                "log:LAUNCH,com.music,SHOWN,0", "flush",
            ),
            host.events,
        )
    }

    @Test
    fun laScadenzaScattaAlSessantesimoSecondo() {
        present()
        scheduler.advanceBy(timeout - 1)
        assertEquals(1L, n.launchFallbackEpisodeId)
        scheduler.advanceBy(1)
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(listOf(log("SHOWN"), log("TIMEOUT", timeout)), host.logs)
        assertEquals(2, host.flushes)
        assertEquals(1, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
    }

    @Test
    fun gliIdCrescono() {
        present()
        n.clearLaunchFallback()
        present()
        assertEquals(listOf(1L, 2L), host.notified.map { it.first })
        assertEquals(2L, n.launchFallbackEpisodeId)
        assertEquals(2L, n.launchFallbackSeq)
    }

    @Test
    fun ilRegistroNonContieneMaiLEtichetta() {
        // SHOWN e TAP
        present()
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        // SHOWN e DISMISS
        present()
        n.onLaunchFallbackDismiss(2L)
        // SHOWN e TIMEOUT
        present()
        scheduler.advanceBy(timeout)
        // NONOTIF: notifiche spente e invio rifiutato
        host.canPresent = false
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        host.canPresent = true
        host.notifyResult = false
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        val details = host.logs.map { it[2] }
        for (d in listOf("SHOWN", "TAP", "DISMISS", "TIMEOUT", "NONOTIF")) assertTrue(d, d in details)
        for (row in host.logs) assertFalse(row.toString(), row.toString().contains(label))
    }

    // 2. Notifica rifiutata

    @Test
    fun notificaRifiutataNonoNotifClearSenzaScadenzaEIdConsumato() {
        host.notifyResult = false
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(listOf(log("NONOTIF")), host.logs)
        assertEquals(1, host.flushes)
        assertEquals(1, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals("", n.launchFallbackPkg)
        assertEquals(1L, n.launchFallbackSeq)
        assertEquals(
            listOf(
                "dropStaleSnooze:1000", "startDecisionNow:1000", "canPresent", "notify:1",
                "cancel", "log:LAUNCH,com.music,NONOTIF,0", "flush",
            ),
            host.events,
        )
        // Il prossimo episodio riparte da 2: l'id non si riusa.
        host.notifyResult = true
        present()
        assertEquals(2L, n.launchFallbackEpisodeId)
    }

    // 3. Notifiche spente

    @Test
    fun notificheSpenteRigaNonotifSenzaStato() {
        host.canPresent = false
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(listOf(log("NONOTIF")), host.logs)
        assertEquals(1, host.flushes)
        assertTrue(host.notified.isEmpty())
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(0L, n.launchFallbackSeq)
        assertEquals(0, scheduler.pendingCount(token))
        assertNull(n.launchFallbackCandidate)
    }

    @Test
    fun canPresentChiamatoUnaVoltaAncheConBlocked() {
        host.phase = PlaybackPhase.PLAYING
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(1, host.canPresentCalls)
        noEffects()
    }

    // 4. BLOCKED per ogni guardia

    private fun assertBlocked(result: AttemptResult = AttemptResult.NO_MUSIC, c: LaunchFallbackPolicy.Candidate = candidate()) {
        arm(c)
        n.maybePresentLaunchFallback(result)
        noEffects()
        assertNull(n.launchFallbackCandidate)
    }

    @Test
    fun bloccatoSeEsitoNonNoMusic() {
        for (r in listOf(AttemptResult.PLAYING, AttemptResult.STILL_STARTING, AttemptResult.CANCELLED)) {
            assertBlocked(r)
        }
    }

    @Test
    fun bloccatoSeCandidatoDiAltroTentativo() = assertBlocked(c = candidate(seq = 2))

    @Test
    fun bloccatoSeFaseNonStopped() {
        host.phase = PlaybackPhase.STARTING
        assertBlocked()
    }

    @Test
    fun bloccatoSeMusicaInRiproduzione() {
        host.musicPlaying = true
        assertBlocked()
    }

    @Test
    fun bloccatoSeServizioFermo() {
        host.serviceEnabled = false
        assertBlocked()
    }

    @Test
    fun bloccatoSeServizioDistrutto() {
        host.destroyed = true
        assertBlocked()
    }

    @Test
    fun bloccatoInChiamata() {
        hw.inCall = true
        assertBlocked()
    }

    @Test
    fun bloccatoNelSilenzio() {
        host.quiet = true
        assertBlocked()
    }

    @Test
    fun bloccatoInPausaATempoEFinoAllaConnessione() {
        host.snoozeUntil = 5000L
        assertBlocked()
        host.snoozeUntil = 0L
        host.snoozeUntilReconnect = true
        assertBlocked()
    }

    @Test
    fun pausaScadutaNonBlocca() {
        host.snoozeUntil = 900L
        present()
        assertEquals(1L, n.launchFallbackEpisodeId)
    }

    @Test
    fun bloccatoConDomandaInAttesaORifiutata() {
        for (phase in listOf(AskPhase.ARMED, AskPhase.PRESENTED, AskPhase.DECLINED)) {
            host.askEpisode = AskEpisode(phase, 1L)
            assertBlocked()
        }
        host.askEpisode = AskEpisode()
        host.askPendingKeys.add(DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34"))
        assertBlocked()
    }

    @Test
    fun bloccatoConUscitaNonConsentita() {
        for (d in listOf(OutputDecision.WAIT_FOR_OUTPUT, OutputDecision.HOLD_AFTER_NOISY, OutputDecision.DEVICE_OFF)) {
            host.decision = d
            assertBlocked()
        }
    }

    @Test
    fun bloccatoConSessioneInErrore() {
        host.sessionErrorSince = 500L
        assertBlocked()
    }

    @Test
    fun bloccatoSeEpisodioGiaPresentato() {
        present()
        host.logs.clear()
        host.notified.clear()
        val flushes = host.flushes
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertTrue(host.notified.isEmpty())
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(1L, n.launchFallbackSeq)
        assertEquals(flushes, host.flushes)
        assertTrue(host.logs.isEmpty())
        assertEquals(1, scheduler.pendingCount(token))
        assertNull(n.launchFallbackCandidate)
    }

    // 5. Episodio vecchio scaduto durante il tentativo

    @Test
    fun episodioVecchioScadutoConsumatoPoiEpisodioDue() {
        present()
        clock.advance(timeout)
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(
            listOf(log("SHOWN"), log("TIMEOUT", timeout), log("SHOWN")),
            host.logs,
        )
        assertEquals(listOf(1L, 2L), host.notified.map { it.first })
        assertEquals(2L, n.launchFallbackEpisodeId)
        assertEquals(1, scheduler.pendingCount(token))
    }

    // 6. Sync

    @Test
    fun syncSenzaEpisodioNeFinestraRitornaSubitoSenzaLetture() {
        n.syncLaunchFallback()
        assertTrue(host.events.isEmpty())
        assertEquals(0, host.quietCalls)
        assertEquals(0, host.musicPlayingCalls)
        assertEquals(0, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
    }

    @Test
    fun syncConEpisodioScadutoTimeoutValoreSessantaFlushCancelETokenAnnullato() {
        present()
        host.logs.clear()
        host.events.clear()
        val flushes = host.flushes
        clock.advance(timeout)
        n.syncLaunchFallback()
        assertEquals(listOf(log("TIMEOUT", timeout)), host.logs)
        assertEquals(flushes + 1, host.flushes)
        assertEquals(1, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(listOf("dropStaleSnooze:61000", "startDecisionNow:61000", "log:LAUNCH,com.music,TIMEOUT,60000", "flush", "cancel"), host.events)
    }

    private fun assertCleared() {
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals("", n.launchFallbackPkg)
        assertEquals(0L, n.launchFallbackPresentedAtMs)
        assertEquals(0L, n.launchFallbackTapUntilMs)
        assertEquals("", n.launchFallbackTapPkg)
        assertEquals(1, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
    }

    private fun syncSilent(setup: () -> Unit) {
        val h = host
        present()
        h.logs.clear()
        val flushes = h.flushes
        setup()
        n.syncLaunchFallback()
        assertTrue(h.logs.isEmpty())
        assertEquals(flushes, h.flushes)
        assertCleared()
    }

    @Test
    fun syncClearSilenziosoConMusica() = syncSilent { host.musicPlaying = true }

    @Test
    fun syncClearSilenziosoInChiamata() = syncSilent { hw.inCall = true }

    @Test
    fun syncClearSilenziosoNelSilenzio() = syncSilent { host.quiet = true }

    @Test
    fun syncClearSilenziosoInPausa() = syncSilent { host.snoozeUntilReconnect = true }

    @Test
    fun syncClearSilenziosoConServizioFermo() = syncSilent { host.serviceEnabled = false }

    @Test
    fun syncClearSilenziosoConUscitaNonConsentita() = syncSilent { host.decision = OutputDecision.DEVICE_OFF }

    @Test
    fun syncSenzaCambiNonToccaNulla() {
        present()
        host.logs.clear()
        n.syncLaunchFallback()
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(0, host.cancelCalls)
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun syncConSoloFinestraDelToccoEMusicaAzzeraLaFinestraMaNonIlResto() {
        present()
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        n.launchFallbackTapAttemptSeq = 1
        n.launchFallbackCandidate = candidate()
        assertEquals(11_000L, n.launchFallbackTapUntilMs)
        host.musicPlaying = true
        host.logs.clear()
        host.cancelCalls = 0
        n.syncLaunchFallback()
        assertEquals(0L, n.launchFallbackTapUntilMs)
        assertEquals("", n.launchFallbackTapPkg)
        assertEquals(1, n.launchFallbackTapAttemptSeq)
        assertEquals(candidate(), n.launchFallbackCandidate)
        assertEquals(1L, n.launchFallbackSeq)
        assertTrue(host.logs.isEmpty())
        assertEquals(1, host.cancelCalls)
    }

    // 7. Tocco

    @Test
    fun toccoValidoConPiRigheTapELnchEFinestra() {
        present()
        clock.advance(2000)
        host.events.clear()
        val flushes = host.flushes
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        assertEquals(
            listOf("log:LAUNCH,com.music,TAP,2000", "flush", "cancel", "log:LAUNCH,com.music,PI,34"),
            host.events,
        )
        assertEquals(flushes + 1, host.flushes)
        assertEquals(13_000L, n.launchFallbackTapUntilMs)
        assertEquals(pkg, n.launchFallbackTapPkg)
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(-1, n.launchFallbackTapAttemptSeq)
    }

    @Test
    fun toccoValidoConDirectEValoreSdk() {
        host.sdkInt = 33
        present()
        n.onLaunchFallbackTap(1L, LaunchDispatch.DIRECT)
        assertEquals(log("DIRECT", 33L), host.logs.last())
        assertEquals(11_000L, n.launchFallbackTapUntilMs)
    }

    @Test
    fun tapAttemptSeqAggiornatoSoloConTentativoInCorso() {
        present()
        host.attemptInProgress = true
        host.attemptSeq = 7
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        assertEquals(7, n.launchFallbackTapAttemptSeq)
    }

    @Test
    fun invioFallitoOMancanteSoloTapSenzaFinestra() {
        for (d in listOf(LaunchDispatch.FAILED, null)) {
            present()
            host.logs.clear()
            n.onLaunchFallbackTap(n.launchFallbackEpisodeId, d)
            assertEquals(listOf(log("TAP", 0L)), host.logs)
            assertEquals(0L, n.launchFallbackTapUntilMs)
            assertEquals("", n.launchFallbackTapPkg)
            assertEquals(-1, n.launchFallbackTapAttemptSeq)
        }
    }

    @Test
    fun toccoNonValidoNessunEffetto() {
        present()
        host.logs.clear()
        val flushes = host.flushes
        n.onLaunchFallbackTap(2L, LaunchDispatch.PI)
        n.onLaunchFallbackTap(0L, LaunchDispatch.PI)
        n.onLaunchFallbackTap(-1L, LaunchDispatch.PI)
        assertTrue(host.logs.isEmpty())
        assertEquals(flushes, host.flushes)
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(0L, n.launchFallbackTapUntilMs)
        assertEquals(1, scheduler.pendingCount(token))
    }

    @Test
    fun toccoScadutoNessunEffetto() {
        present()
        clock.advance(timeout)
        host.logs.clear()
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        assertTrue(host.logs.isEmpty())
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(0L, n.launchFallbackTapUntilMs)
    }

    @Test
    fun secondoToccoNessunEffettoELaFinestraDelPrimoResta() {
        present()
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        val logs = host.logs.size
        clock.advance(3000)
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        assertEquals(logs, host.logs.size)
        assertEquals(11_000L, n.launchFallbackTapUntilMs)
        assertEquals(pkg, n.launchFallbackTapPkg)
    }

    // 8. Chiusura

    @Test
    fun chiusuraDellEpisodioPresentatoRigaDismissValoreZero() {
        present()
        clock.advance(5000)
        host.logs.clear()
        assertTrue(n.onLaunchFallbackDismiss(1L))
        assertEquals(listOf(log("DISMISS", 0L)), host.logs)
        assertEquals(1, host.flushes - 1)
        assertCleared()
    }

    @Test
    fun chiusuraVecchiaConAltroEpisodioPresentatoNonToccaNulla() {
        present()
        host.logs.clear()
        val flushes = host.flushes
        assertTrue(n.onLaunchFallbackDismiss(9L))
        assertTrue(host.logs.isEmpty())
        assertEquals(flushes, host.flushes)
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(0, host.cancelCalls)
    }

    @Test
    fun chiusuraSenzaEpisodioClearSilenziosoERitornaFalse() {
        assertFalse(n.onLaunchFallbackDismiss(1L))
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
        assertEquals(1, host.cancelCalls)
    }

    // 9. Scadenza

    @Test
    fun scadenzaConServizioDistruttoNonFaNiente() {
        present()
        host.destroyed = true
        host.logs.clear()
        scheduler.advanceBy(timeout)
        assertTrue(host.logs.isEmpty())
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertEquals(0, host.cancelCalls)
    }

    @Test
    fun scadenzaAnticipataDalPianificatoreRiprogrammaConRemaining() {
        val c = FakeClock(1000L)
        val s = object : Scheduler {
            val tasks = mutableListOf<Triple<Any, Long, () -> Unit>>()
            override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) {
                tasks.add(Triple(token, delayMs, block))
            }

            override fun cancel(token: Any) {
                tasks.removeAll { it.first === token }
            }
        }
        val h = FakeLaunchFallbackHost()
        val notifier = LaunchFallbackNotifier(hw, c, s, h)
        notifier.launchFallbackCandidate = candidate()
        notifier.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(listOf(timeout), s.tasks.map { it.second })
        // Fuoco in anticipo: sono passati solo 45 s dalla presentazione.
        c.now = 1000L + 45_000L
        val first = s.tasks.single()
        s.tasks.clear()
        first.third()
        assertEquals(1L, notifier.launchFallbackEpisodeId)
        assertEquals(listOf(15_000L), s.tasks.map { it.second })
        c.now = 1000L + timeout
        s.tasks.single().third()
        assertEquals(0L, notifier.launchFallbackEpisodeId)
        assertEquals(log("TIMEOUT", timeout), h.logs.last())
    }

    @Test
    fun nuovoEpisodioUnSoloTaskPerToken() {
        present()
        n.clearLaunchFallback()
        present()
        assertEquals(1, scheduler.pendingCount(token))
    }

    @Test
    fun scadenzaDelloEpisodioVecchioNonConsumaIlNuovo() {
        present()
        n.clearLaunchFallback()
        clock.advance(100)
        present()
        scheduler.advanceBy(timeout - 1)
        assertEquals(2L, n.launchFallbackEpisodeId)
        scheduler.advanceBy(1)
        assertEquals(0L, n.launchFallbackEpisodeId)
        assertEquals(log("TIMEOUT", timeout), host.logs.last())
    }

    // 10. clearLaunchFallback

    @Test
    fun clearSenzaEpisodioNessunaRigaMaCancelETokenAnnullato() {
        n.clearLaunchFallback("X")
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.flushes)
        assertEquals(1, host.cancelCalls)
        assertEquals(0, scheduler.pendingCount(token))
    }

    @Test
    fun clearConEpisodioAnnullaIlTokenEAzzeraLaFinestraDelTocco() {
        present()
        n.onLaunchFallbackTap(1L, LaunchDispatch.PI)
        present()
        assertEquals(1, scheduler.pendingCount(token))
        n.clearLaunchFallback()
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(0L, n.launchFallbackTapUntilMs)
        assertEquals("", n.launchFallbackTapPkg)
    }

    @Test
    fun clearSilenziosoNonScriveRigheConEpisodio() {
        present()
        host.logs.clear()
        val flushes = host.flushes
        n.clearLaunchFallback()
        assertTrue(host.logs.isEmpty())
        assertEquals(flushes, host.flushes)
        assertEquals(0L, n.launchFallbackEpisodeId)
    }

    @Test
    fun ilCandidatoSopravviveAClearEdETapAttemptSeqAncheDopoIlTocco() {
        present()
        n.launchFallbackCandidate = candidate()
        n.clearLaunchFallback("TAP")
        assertEquals(candidate(), n.launchFallbackCandidate)
        assertEquals(-1, n.launchFallbackTapAttemptSeq)
    }

    @Test
    fun syncALaScadenzaMenoUnMillisecondoNonToccaLEpisodio() {
        present()
        host.logs.clear()
        clock.advance(timeout - 1)
        n.syncLaunchFallback()
        assertEquals(1L, n.launchFallbackEpisodeId)
        assertTrue(host.logs.isEmpty())
        assertEquals(0, host.cancelCalls)
        assertEquals(1, scheduler.pendingCount(token))
    }

    @Test
    fun syncClearSilenziosoConPausaATempo() = syncSilent { host.snoozeUntil = 1_000_000L }

    @Test
    fun clearConOrologioIndietroScriveValoreZeroNonNegativo() {
        present()
        host.logs.clear()
        clock.now = 500L
        n.clearLaunchFallback("TAP")
        assertEquals(listOf(log("TAP", 0L)), host.logs)
    }

    @Test
    fun scadenzaAnticipataDiUnSoloMillisecondoRiprogrammaAUnMillisecondo() {
        val c = FakeClock(1000L)
        val s = object : Scheduler {
            val tasks = mutableListOf<Triple<Any, Long, () -> Unit>>()
            override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) {
                tasks.add(Triple(token, delayMs, block))
            }

            override fun cancel(token: Any) {
                tasks.removeAll { it.first === token }
            }
        }
        val h = FakeLaunchFallbackHost()
        val notifier = LaunchFallbackNotifier(hw, c, s, h)
        notifier.launchFallbackCandidate = candidate()
        notifier.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        c.now = 1000L + timeout - 1
        val first = s.tasks.single()
        s.tasks.clear()
        first.third()
        assertEquals(1L, notifier.launchFallbackEpisodeId)
        assertEquals(listOf(1L), s.tasks.map { it.second })
        assertTrue(h.logs.none { it[2] == "TIMEOUT" })
    }

    @Test
    fun ordineDelleChiamateConEpisodioVecchioScaduto_syncPoiDropStaleSnoozePoiDecisione() {
        present()
        clock.advance(timeout)
        host.events.clear()
        arm()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertEquals(
            listOf(
                "dropStaleSnooze:61000", "startDecisionNow:61000", "log:LAUNCH,com.music,TIMEOUT,60000", "flush", "cancel",
                "dropStaleSnooze:61000", "startDecisionNow:61000",
            ),
            host.events.take(7),
        )
    }

    @Test
    fun senzaCandidatoUnEpisodioScadutoNonVieneToccatoDallaPresentazione() {
        present()
        clock.advance(timeout)
        host.logs.clear()
        host.events.clear()
        n.maybePresentLaunchFallback(AttemptResult.NO_MUSIC)
        assertTrue(host.events.isEmpty())
        assertEquals(1L, n.launchFallbackEpisodeId)
    }
}
