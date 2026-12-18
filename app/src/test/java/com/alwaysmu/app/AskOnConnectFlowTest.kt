package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione di «Chiedi alla connessione» (Piano N° 25, Piano N° 69 passo 6.4): il codice
 * spostato da `MusicWatchdogService` gira qui con orologio, pianificatore e host finti. Due
 * dispositivi Bluetooth (A e B) e l'altoparlante; orologio da 100 000 ms. Non testato (non
 * raggiungibile): il primo controllo `now < askBlipUntilMs` di `onAskBlipExpired`, perché ogni
 * allungamento riprogramma la scadenza; il secondo, dopo `refreshOutput`, sì (un nuovo evento di
 * uscita dentro la rilettura allunga il lampo). I `assertFalse(askDeclinedNoNotif)` dove il
 * valore è già falso per costruzione (attesa che arma, risposta a una domanda presentata)
 * restano: `askDeclinedNoNotif` vero implica fase DECLINED, quindi lì non è raggiungibile.
 */
class AskOnConnectFlowTest {

    private val a = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AA:AA:AA:AA:00:01")
    private val b = DeviceKey(DeviceKind.BLUETOOTH, "Auto", "BB:BB:BB:BB:00:02")
    private val app = MusicApp("Musica", listOf("com.music"))
    private val token = AskOnConnectFlow.ASK_BLIP_TOKEN

    private val clock = FakeClock(100_000L)
    private val scheduler = ScriptedScheduler(clock)
    private val host = FakeAskOnConnectHost()
    private val f = AskOnConnectFlow(clock, scheduler, host)

    private fun active(key: DeviceKey?) {
        host.activeKey = key
    }

    /** Dispositivo attivo con episodio armato. */
    private fun armed(key: DeviceKey = a) {
        active(key)
        f.armAsk(key)
    }

    /** Dispositivo attivo con domanda presentata. */
    private fun presented(key: DeviceKey = a) {
        armed(key)
        f.askGateThenStart(host.effective(), app)
        host.events.clear()
        host.logs.clear()
    }

    /** Il dispositivo della domanda sparisce a un evento di uscita recente: lampo in corso. */
    private fun blip(before: DeviceKey = a) {
        active(null)
        host.lastOutputEventAt = clock.now - 1000L
        f.onAskOutputChanged(before, clock.now)
    }

    private fun log(detail: String) = listOf(LogType.ASK, "", detail, 0L)

    // 1. armAsk

    @Test
    fun connessioneDelAttivoConOptInArmaEpisodiCrescenti() {
        armed()
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
        f.armAsk(a)
        assertEquals(AskEpisode(AskPhase.ARMED, 2L), f.askEpisode)
        assertEquals(0, scheduler.pendingCount(token))
    }

    @Test
    fun senzaOptInODispositivoDisattivatoChiudeEToglieLaNotifica() {
        armed()
        host.events.clear()
        host.optOut.add(a)
        f.armAsk(a)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("cancelAsk"), host.events)
        host.optOut.clear()
        armed()
        host.deviceEnabled = false
        host.events.clear()
        f.armAsk(a)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("cancelAsk"), host.events)
    }

    // 2. DEFER, IGNORE e tetto

    @Test
    fun connessioneDiUnAltroLasciaIntattoLEpisodioEMetteInAttesa() {
        armed(a)
        f.armAsk(b)
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
        assertEquals(setOf(b), f.askPendingKeys)
    }

    @Test
    fun senzaOptInUnAltroSIgnoraEVieneTolto() {
        armed(a)
        f.armAsk(b)
        host.optOut.add(b)
        f.armAsk(b)
        assertTrue(f.askPendingKeys.isEmpty())
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
    }

    @Test
    fun oltreVentiAttesePiuVecchieEscono() {
        armed(a)
        val keys = (1..22).map { DeviceKey(DeviceKind.BLUETOOTH, "D$it", "CC:CC:CC:CC:00:%02d".format(it)) }
        keys.forEach { f.armAsk(it) }
        assertEquals(20, f.askPendingKeys.size)
        assertEquals(keys.drop(2), f.askPendingKeys.toList())
    }

    // 3. activatePendingAsk

    @Test
    fun attesaDiventaAttivaArmaERicontrolla() {
        active(a)
        f.armAsk(b)
        active(b)
        f.activatePendingAsk()
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
        assertTrue(f.askPendingKeys.isEmpty())
        assertFalse(f.askDeclinedNoNotif)
        assertEquals(1, host.count("postCheck"))
    }

    @Test
    fun attesaSenzaRicontrolloConServizioFermoOTentativoInCorso() {
        active(a)
        f.armAsk(b)
        active(b)
        host.serviceEnabled = false
        f.activatePendingAsk()
        assertEquals(AskPhase.ARMED, f.askEpisode.phase)
        assertEquals(0, host.count("postCheck"))
        active(a)
        f.armAsk(b)
        active(b)
        host.serviceEnabled = true
        host.attemptInProgress = true
        f.activatePendingAsk()
        assertEquals(0, host.count("postCheck"))
    }

    @Test
    fun conAltroEpisodioInCorsoLAttesaRestaEChiaveNonInAttesaNonFaNulla() {
        armed(a)
        f.armAsk(b)
        active(b)
        host.events.clear()
        f.activatePendingAsk()
        assertEquals(setOf(b), f.askPendingKeys)
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
        assertTrue(host.events.isEmpty())
        active(DeviceKey(DeviceKind.BLUETOOTH, "Altro", "DD:DD:DD:DD:00:03"))
        f.activatePendingAsk()
        assertTrue(host.events.isEmpty())
    }

    // 4. onAskOutputChanged

    @Test
    fun uscitaSparitaConEventoRecenteAspettaIlLampo() {
        armed()
        host.events.clear()
        blip()
        assertTrue(f.askBlipPending())
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(listOf("updateWakeLock"), host.events)
        // fine = evento (99 000) + 5000 = 104 000: la scadenza gira dopo 4000 ms, non prima.
        scheduler.advanceBy(3_999L)
        assertEquals(0, host.count("refreshOutput"))
        scheduler.advanceBy(1L)
        assertEquals(listOf("refreshOutput:104000"), host.events.filter { it.startsWith("refreshOutput") })
    }

    @Test
    fun uscitaSpostataSenzaEventoChiudeERicontrolla() {
        armed()
        host.events.clear()
        active(null)
        host.lastOutputEventAt = 0L
        f.onAskOutputChanged(a, clock.now)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("cancelAsk", "postCheck"), host.events)
    }

    @Test
    fun chiusuraSenzaRicontrolloConTentativoInCorso() {
        armed()
        host.events.clear()
        host.attemptInProgress = true
        active(null)
        f.onAskOutputChanged(a, clock.now)
        assertEquals(listOf("cancelAsk"), host.events)
    }

    @Test
    fun senzaEpisodioNonFaNulla() {
        active(a)
        f.onAskOutputChanged(null, clock.now)
        assertTrue(host.events.isEmpty())
    }

    // 5. Ritorno entro la finestra

    @Test
    fun ritornoEntroLaFinestraConservaLEpisodioPresentato() {
        presented()
        blip()
        host.events.clear()
        active(a)
        clock.advance(2_000L)
        f.armAsk(a)
        assertEquals(AskEpisode(AskPhase.PRESENTED, 1L), f.askEpisode)
        assertFalse(f.askBlipPending())
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(0, host.count("notifyAsk"))
        assertTrue(host.logs.isEmpty())
    }

    @Test
    fun lampoScadutoMaNonGiratoEUnaConnessioneNuova() {
        armed()
        blip()
        clock.now = 104_001L
        active(a)
        f.armAsk(a)
        assertEquals(AskEpisode(AskPhase.ARMED, 2L), f.askEpisode)
    }

    // 6. Scadenza del lampo

    @Test
    fun scadenzaConDispositivoNonTornatoChiudeERicontrolla() {
        armed()
        blip()
        host.events.clear()
        scheduler.advanceBy(4_000L)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("refreshOutput:104000", "cancelAsk", "postCheck", "updateWakeLock"), host.events)
    }

    @Test
    fun ritornoSilenziosoRicontrollaUnaVoltaSola() {
        armed()
        blip()
        host.events.clear()
        host.onRefreshOutput = { now ->
            active(a)
            f.onAskOutputChanged(null, now)
        }
        scheduler.advanceBy(4_000L)
        assertEquals(AskEpisode(AskPhase.ARMED, 1L), f.askEpisode)
        assertFalse(f.askBlipPending())
        assertEquals(listOf("refreshOutput:104000", "postCheck", "updateWakeLock"), host.events)
    }

    @Test
    fun ritornoSilenziosoSenzaRicontrolloConServizioFermo() {
        armed()
        blip()
        host.events.clear()
        host.serviceEnabled = false
        host.onRefreshOutput = { now ->
            active(a)
            f.onAskOutputChanged(null, now)
        }
        scheduler.advanceBy(4_000L)
        assertEquals(listOf("refreshOutput:104000", "updateWakeLock"), host.events)
    }

    @Test
    fun episodioChiusoNellaRiletturaNienteDoppione() {
        armed()
        blip()
        host.events.clear()
        host.onRefreshOutput = { f.clearAskEpisode() }
        scheduler.advanceBy(4_000L)
        assertEquals(listOf("refreshOutput:104000", "cancelAsk"), host.events)
    }

    @Test
    fun conServizioDistruttoLaScadenzaNonFaNulla() {
        armed()
        blip()
        host.events.clear()
        host.destroyed = true
        scheduler.advanceBy(4_000L)
        assertTrue(host.events.isEmpty())
        assertEquals(AskPhase.ARMED, f.askEpisode.phase)
    }

    @Test
    fun nuovoEventoDiUscitaNellaRiletturaAllungaIlLampo() {
        armed()
        blip()
        host.events.clear()
        var once = true
        host.onRefreshOutput = { now ->
            if (once) {
                once = false
                host.lastOutputEventAt = now
                f.onAskOutputChanged(a, now)
            }
        }
        scheduler.advanceBy(4_000L)
        // fine nuova = 104 000 + 5000 = 109 000: episodio ancora conservato, scadenza riprogrammata.
        assertEquals(AskPhase.ARMED, f.askEpisode.phase)
        assertTrue(f.askBlipPending())
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(0, host.count("postCheck"))
        scheduler.advanceBy(4_999L)
        assertTrue(f.askBlipPending())
        scheduler.advanceBy(1L)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(
            listOf("refreshOutput:104000", "updateWakeLock", "refreshOutput:109000", "cancelAsk", "postCheck", "updateWakeLock"),
            host.events,
        )
    }

    @Test
    fun rientranzaAttesaDiBArmataDentroLaRilettura() {
        armed(a)
        active(null)
        f.armAsk(b)
        assertEquals(setOf(b), f.askPendingKeys)
        host.lastOutputEventAt = clock.now - 1000L
        f.onAskOutputChanged(a, clock.now)
        host.events.clear()
        host.onRefreshOutput = { now ->
            f.clearAskEpisode()
            active(b)
            f.onAskOutputChanged(null, now)
            f.activatePendingAsk()
        }
        scheduler.advanceBy(4_000L)
        assertEquals(AskEpisode(AskPhase.ARMED, 2L), f.askEpisode)
        assertTrue(f.askPendingKeys.isEmpty())
        assertFalse(f.askBlipPending())
        assertTrue(f.sameAskDevice())
        // postCheck di activatePendingAsk, poi quello del ritorno silenzioso; nessuna chiusura dopo la rilettura.
        assertEquals(
            listOf("refreshOutput:104000", "cancelAsk", "postCheck", "postCheck", "updateWakeLock"),
            host.events,
        )
    }

    @Test
    fun rimandoSenzaPacchettoNonChiedeSeStaPartendo() {
        armed()
        host.phase = PlaybackPhase.STARTING
        host.packageByApp.clear()
        host.startingPackages.add("com.music")
        assertTrue(f.askGateThenStart(host.effective(), app))
        assertTrue(host.startingQueries.isEmpty())
        assertEquals("setStatus:STARTING_OTHER", host.events.first { it.startsWith("setStatus") })
    }

    @Test
    fun rimandoControllaIlPacchettoDellAppScelta() {
        armed()
        host.phase = PlaybackPhase.STARTING
        host.packageByApp["app"] = "com.altra"
        host.startingPackages.add("com.music")
        f.askGateThenStart(host.effective(), app)
        assertEquals(listOf("com.altra"), host.startingQueries)
        assertEquals("setStatus:STARTING_OTHER", host.events.first { it.startsWith("setStatus") })
    }

    // 7. onConnectGraceOpened

    @Test
    fun finestraDiToleranzaAllungaIlLampoESpostaLaScadenza() {
        armed()
        blip()
        f.onConnectGraceOpened(clock.now, 10_000L)
        // nuova fine = 100 000 + 10 000 + 1000 = 111 000
        scheduler.advanceBy(10_999L)
        assertEquals(0, host.count("refreshOutput"))
        assertEquals(1, scheduler.pendingCount(token))
        scheduler.advanceBy(1L)
        assertEquals(1, host.count("refreshOutput:111000"))
    }

    @Test
    fun finestraPiuCortaDelLampoNonLoAccorcia() {
        armed()
        blip()
        f.onConnectGraceOpened(clock.now, 1_000L)
        scheduler.advanceBy(4_000L)
        assertEquals(1, host.count("refreshOutput:104000"))
    }

    @Test
    fun senzaLampoNienteDaAllungare() {
        armed()
        host.events.clear()
        f.onConnectGraceOpened(clock.now, 10_000L)
        assertEquals(0, scheduler.pendingCount(token))
        assertTrue(host.events.isEmpty())
    }

    // 8. askGateThenStart

    @Test
    fun nelSilenzioStatoDelSilenzioENessunAvvio() {
        armed()
        host.quiet = true
        host.events.clear()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:QUIET"), host.events)
        assertEquals(AskPhase.ARMED, f.askEpisode.phase)
    }

    @Test
    fun predefinitaNonRisolvibileStatoDiRipiegoENessunAvvio() {
        armed()
        host.appKey = DefaultMusicAppPolicy.KEY
        host.resolution = DefaultMusicAppResolution(
            DefaultMusicAppDecision(DefaultMusicAppPolicy.KEY, null, DefaultMusicAppFallback.NONE_SET), null,
        )
        host.events.clear()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:FALLBACK:NONE_SET"), host.events)
    }

    @Test
    fun senzaEpisodioAvviaUnaVolta() {
        active(a)
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("startPlayback"), host.events)
    }

    @Test
    fun dispositivoDiversoChiudeEPoiAvvia() {
        armed(a)
        active(b)
        host.events.clear()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("cancelAsk", "startPlayback"), host.events)
    }

    @Test
    fun presentaLaDomandaNellOrdineGiusto() {
        armed()
        host.events.clear()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(AskEpisode(AskPhase.PRESENTED, 1L), f.askEpisode)
        assertEquals(
            listOf(
                "canPresent", "notifyAsk:1", "log:ASK,,SHOWN,0", "flushLog",
                "setStatus:WAITING:Musica", "updateWakeLock",
            ),
            host.events,
        )
    }

    @Test
    fun durantePresentataAspetta() {
        presented()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:WAITING:Musica"), host.events)
    }

    @Test
    fun duranteLampoSuAltroDispositivoStatoDiAttesaUscita() {
        presented()
        blip()
        host.events.clear()
        active(DeviceKey.SPEAKER)
        f.askGateThenStart(host.effective(), app)
        assertEquals(listOf("setStatus:WAIT_OUTPUT"), host.events)
    }

    @Test
    fun duranteLampoDopoUnNonOraStatoDelNonOra() {
        presented()
        f.onAskAnswer(1L, play = false)
        blip()
        host.events.clear()
        active(DeviceKey.SPEAKER)
        f.askGateThenStart(host.effective(), app)
        assertEquals(listOf("setStatus:DECLINED"), host.events)
    }

    @Test
    fun dopoUnNonOraSopprimeConStatoEWakeLock() {
        presented()
        f.onAskAnswer(1L, play = false)
        host.events.clear()
        assertFalse(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:DECLINED", "updateWakeLock"), host.events)
    }

    @Test
    fun musicaInPartenzaRimandaDiDueSecondi() {
        armed()
        host.phase = PlaybackPhase.STARTING
        host.startingPackages.add("com.music")
        host.events.clear()
        assertTrue(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:STARTING:Musica", "scheduleNext:2000"), host.events)
        host.startingPackages.clear()
        host.events.clear()
        assertTrue(f.askGateThenStart(host.effective(), app))
        assertEquals(listOf("setStatus:STARTING_OTHER", "scheduleNext:2000"), host.events)
    }

    // 9. presentAsk fail-closed

    @Test
    fun senzaNotificheDomandaRifiutataConStatoERegistro() {
        armed()
        host.canPresent = false
        host.events.clear()
        f.askGateThenStart(host.effective(), app)
        assertEquals(AskEpisode(AskPhase.DECLINED, 1L), f.askEpisode)
        assertTrue(f.askDeclinedNoNotif)
        assertEquals(
            listOf("canPresent", "log:ASK,,NONOTIF,0", "flushLog", "setStatus:DECLINED", "updateWakeLock"),
            host.events,
        )
        assertEquals(0, host.count("notifyAsk"))
    }

    @Test
    fun invioFallitoDaPresentataARifiutata() {
        armed()
        host.notifyResult = false
        host.events.clear()
        f.askGateThenStart(host.effective(), app)
        assertEquals(AskEpisode(AskPhase.DECLINED, 1L), f.askEpisode)
        assertTrue(f.askDeclinedNoNotif)
        assertEquals(
            listOf(
                "canPresent", "notifyAsk:1", "log:ASK,,NONOTIF,0", "flushLog", "setStatus:DECLINED",
                "updateWakeLock",
            ),
            host.events,
        )
        assertTrue(host.logs.none { it[2] == "SHOWN" })
    }

    // 10. onAskAnswer

    @Test
    fun rispostaSiChiudeLEpisodio() {
        presented()
        f.onAskAnswer(1L, play = true)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf(log("YES")), host.logs)
        assertEquals(listOf("log:ASK,,YES,0", "flushLog", "cancelAsk"), host.events)
    }

    @Test
    fun rispostaNonOraRifiutaCancellaLaNotificaEDiceNonOra() {
        presented()
        f.onAskAnswer(1L, play = false)
        assertEquals(AskEpisode(AskPhase.DECLINED, 1L), f.askEpisode)
        assertFalse(f.askDeclinedNoNotif)
        assertEquals(
            listOf("log:ASK,,NO,0", "flushLog", "cancelAskOnAnswer", "setStatus:DECLINED", "updateWakeLock"),
            host.events,
        )
    }

    @Test
    fun rispostaApriAppScriveOpenEPoiComeNonOra() {
        presented()
        f.onAskAnswer(1L, play = false, opened = true)
        assertEquals(listOf(log("OPEN")), host.logs)
        assertEquals(AskPhase.DECLINED, f.askEpisode.phase)
    }

    @Test
    fun rispostaConIdVecchioSIgnora() {
        presented()
        f.onAskAnswer(99L, play = true)
        assertTrue(host.events.isEmpty())
        assertEquals(AskEpisode(AskPhase.PRESENTED, 1L), f.askEpisode)
    }

    @Test
    fun nonOraSenzaEpisodioSuUscitaEsternaConOptInRifiutaChiuso() {
        active(a)
        host.outputKind = OutputKind.BLUETOOTH
        f.onAskAnswer(77L, play = false)
        assertEquals(AskEpisode(AskPhase.DECLINED, 77L), f.askEpisode)
        assertTrue(f.sameAskDevice())
        assertEquals(listOf("log:ASK,,NO,0", "flushLog", "setStatus:DECLINED", "updateWakeLock"), host.events)
    }

    @Test
    fun nonOraSenzaEpisodioSuAltoparlanteOSenzaOptInNonFaNulla() {
        active(a)
        host.outputKind = OutputKind.SPEAKER
        f.onAskAnswer(77L, play = false)
        host.outputKind = OutputKind.BLUETOOTH
        host.optOut.add(a)
        f.onAskAnswer(78L, play = false)
        f.onAskAnswer(79L, play = true)
        assertEquals(AskEpisode(), f.askEpisode)
        assertTrue(host.events.isEmpty())
    }

    // 11. clearAskEpisode

    @Test
    fun clearAzzeraTuttoCancellaIlTokenELaNotifica() {
        armed()
        host.canPresent = false
        f.askGateThenStart(host.effective(), app)
        assertTrue(f.askDeclinedNoNotif)
        blip()
        assertEquals(1, scheduler.pendingCount(token))
        host.events.clear()
        f.clearAskEpisode()
        assertEquals(AskEpisode(), f.askEpisode)
        assertFalse(f.askDeclinedNoNotif)
        assertFalse(f.askBlipPending())
        assertFalse(f.sameAskDevice())
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(listOf("cancelAsk"), host.events)
    }
}
