package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test aggiunti dal QA (G15) per uccidere mutazioni sopravvissute su [AskOnConnectFlow].
 * Stessi dispositivi e orologio di [AskOnConnectFlowTest].
 */
class AskOnConnectFlowQaTest {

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

    private fun armed(key: DeviceKey = a) {
        active(key)
        f.armAsk(key)
    }

    private fun presented(key: DeviceKey = a) {
        armed(key)
        f.askGateThenStart(host.effective(), app)
        host.events.clear()
        host.logs.clear()
    }

    private fun blip(before: DeviceKey = a) {
        active(null)
        host.lastOutputEventAt = clock.now - 1000L
        f.onAskOutputChanged(before, clock.now)
    }

    /** Nuova connessione dello stesso dispositivo a lampo scaduto: ARM, con pulizia completa dell'episodio vecchio. */
    @Test
    fun armDopoLampoScadutoPulisceLampoTokenENotifica() {
        armed()
        blip()
        clock.now = 104_001L
        active(a)
        host.events.clear()
        f.armAsk(a)
        assertEquals(AskEpisode(AskPhase.ARMED, 2L), f.askEpisode)
        assertFalse(f.askBlipPending())
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(1, host.count("cancelAsk"))
    }

    /** Dopo la chiusura dell'episodio il lampo non resta armato per l'episodio successivo. */
    @Test
    fun clearAzzeraLaFineDelLampoPerIlProssimoEpisodio() {
        armed()
        blip()
        f.clearAskEpisode()
        armed(a)
        assertFalse(f.askBlipPending())
    }

    /** Dopo la chiusura il dispositivo dell'episodio è dimenticato: un'altra connessione va in attesa. */
    @Test
    fun clearDimenticaIlDispositivoDellEpisodio() {
        armed(a)
        f.clearAskEpisode()
        active(b)
        f.armAsk(a)
        assertEquals(setOf(a), f.askPendingKeys)
    }

    /** Lampo con fine uguale a adesso: già scaduto, nessuna scadenza programmata. */
    @Test
    fun lampoGiaScadutoNonProgrammaNulla() {
        armed()
        blip()
        clock.now = 104_000L
        f.onAskOutputChanged(a, clock.now)
        assertEquals(0, scheduler.pendingCount(token))
    }

    /** L'ora si rilegge dopo `refreshOutput`: la scadenza allungata dalla rilettura è già passata. */
    @Test
    fun oraRilettaDopoLaRilettura() {
        armed()
        blip()
        host.onRefreshOutput = { now ->
            host.onRefreshOutput = null
            host.lastOutputEventAt = 104_500L
            clock.now = 110_000L
            f.onAskOutputChanged(a, now)
        }
        scheduler.advanceBy(4_000L)
        assertEquals(AskEpisode(), f.askEpisode)
    }

    /** Episodio sostituito nella rilettura (altro dispositivo): niente ricontrollo e niente wake lock in più. */
    @Test
    fun episodioSostituitoNellaRiletturaNienteDoppione() {
        armed()
        blip()
        host.events.clear()
        host.onRefreshOutput = {
            active(b)
            f.armAsk(b)
            active(null)
        }
        scheduler.advanceBy(4_000L)
        assertEquals(listOf("refreshOutput:104000", "cancelAsk"), host.events)
    }

    @Test
    fun ritornoSilenziosoConTentativoInCorsoNonRicontrollaMaAggiornaIlWakeLock() {
        armed()
        blip()
        host.events.clear()
        host.attemptInProgress = true
        host.onRefreshOutput = { now ->
            active(a)
            f.onAskOutputChanged(null, now)
        }
        scheduler.advanceBy(4_000L)
        assertEquals(listOf("refreshOutput:104000", "updateWakeLock"), host.events)
    }

    @Test
    fun scadenzaConTentativoInCorsoChiudeSenzaRicontrollare() {
        armed()
        blip()
        host.events.clear()
        host.attemptInProgress = true
        scheduler.advanceBy(4_000L)
        assertEquals(AskEpisode(), f.askEpisode)
        assertEquals(listOf("refreshOutput:104000", "cancelAsk", "updateWakeLock"), host.events)
    }

    /** La finestra di tolleranza riprogramma la scadenza all'istante nuovo (fine + 1 s), non la lascia alla vecchia. */
    @Test
    fun finestraDiToleranzaRiprogrammaLaScadenzaAllIstanteNuovo() {
        val delays = mutableListOf<Long>()
        val rec = object : Scheduler {
            override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) {
                delays.add(delayMs)
                scheduler.postDelayed(token, delayMs, block)
            }

            override fun cancel(token: Any) = scheduler.cancel(token)
        }
        val g = AskOnConnectFlow(clock, rec, host)
        active(a)
        g.armAsk(a)
        active(null)
        host.lastOutputEventAt = clock.now - 1000L
        g.onAskOutputChanged(a, clock.now)
        delays.clear()
        g.onConnectGraceOpened(clock.now, 10_000L)
        assertEquals(listOf(11_000L), delays)
    }

    /** Lampo in corso ma il dispositivo è già tornato attivo: il cancello mostra l'attesa di risposta. */
    @Test
    fun conLampoPendenteEDispositivoTornatoIlCancelloDiceAttesaDiRisposta() {
        presented()
        blip()
        active(a)
        f.askGateThenStart(host.effective(), app)
        assertEquals("WAITING:Musica", host.statuses.last())
    }

    /** «Non ora» senza episodio: rifiuto fail-closed, mai «notifiche spente». */
    @Test
    fun nonOraSenzaEpisodioNonSegnaNotificheSpente() {
        active(a)
        f.onAskAnswer(7L, play = false)
        assertEquals(AskEpisode(AskPhase.DECLINED, 7L), f.askEpisode)
        assertFalse(f.askDeclinedNoNotif)
    }

    /** Dispositivo attivo non in attesa: `activatePendingAsk` non arma nulla. */
    @Test
    fun attivoNonInAttesaNonArmaNulla() {
        active(b)
        host.events.clear()
        f.activatePendingAsk()
        assertEquals(AskEpisode(), f.askEpisode)
        assertTrue(host.events.isEmpty())
    }

    /** Attesa con opt-in spento nel frattempo: consumata senza domanda. */
    @Test
    fun attesaConOptInSpentoVieneScartata() {
        armed(a)
        f.armAsk(b)
        assertEquals(setOf(b), f.askPendingKeys)
        f.clearAskEpisode()
        host.optOut.add(b)
        active(b)
        f.activatePendingAsk()
        assertTrue(f.askPendingKeys.isEmpty())
        assertEquals(AskEpisode(), f.askEpisode)
    }
}
