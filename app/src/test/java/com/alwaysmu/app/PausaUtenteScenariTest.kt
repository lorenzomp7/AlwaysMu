package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Scenari della pausa dell'utente (Piano N° 2 e 46) ripercorsi con le sole funzioni pure,
 * nello stesso ordine in cui le chiama MusicWatchdogService.
 */
class PausaUtenteScenariTest {

    private val min = 60_000L
    private val t0 = 10_000_000L

    /**
     * Come pauseConfirmRunnable: conferma e, se confermata, nuova pausa a tempo (fine e se automatica),
     * altrimenti null. [snoozeActionAt] = ultima azione di pausa dalla notifica (0 = nessuna).
     */
    private fun confirmAndRenew(
        untilMs: Long, untilReconnect: Boolean, isAuto: Boolean, pendingAt: Long, now: Long,
        snoozeActionAt: Long = 0L,
        autoMinutes: Int = SnoozePolicy.AUTO_DEFAULT_MIN,
        source: PauseSource = PauseSource.STREAM, screenOn: Boolean = true,
        lastEventAt: Long = 0L,
    ): SnoozePolicy.TimedSnooze? {
        val ok = SnoozePolicy.confirmAutoSnooze(
            source = source,
            autoMinutes = autoMinutes,
            alreadySnoozed = SnoozePolicy.blocksUserPause(untilReconnect, snoozeActionAt, pendingAt),
            busy = false,
            anyMusicPlaying = false,
            allowedOutputPresent = true,
            inCall = false,
            screenOn = screenOn,
            eventAtMs = lastEventAt,
            pendingAtMs = pendingAt,
            nowMs = now,
        )
        return if (ok) SnoozePolicy.onUserPause(untilMs, isAuto, now, autoMinutes) else null
    }

    @Test
    fun `a - pausa automatica, ripresa al minuto 9 e nuova pausa la rinnova`() {
        val d = PauseDetector()
        d.onPoll(true, true, false, t0 - 5 * min)
        assertTrue(d.onPoll(false, true, false, t0))
        val until = confirmAndRenew(0L, false, false, pendingAt = t0, now = t0 + SnoozePolicy.CONFIRM_MS)!!.untilMs
        // Al minuto 9 l'utente riprende, al minuto 9 e mezzo rimette in pausa.
        assertFalse(d.onPoll(true, true, false, t0 + 9 * min))
        val pauseAt = t0 + 9 * min + 30_000L
        assertTrue(d.onPoll(false, true, false, pauseAt))
        val now = pauseAt + SnoozePolicy.CONFIRM_MS
        assertTrue(SnoozePolicy.isActive(until, false, now))
        val renewed = confirmAndRenew(until, false, true, pendingAt = pauseAt, now = now)!!.untilMs
        assertEquals(now + 10 * min, renewed)
        // Nessun avvio al minuto 10: la pausa è ancora attiva.
        assertTrue(SnoozePolicy.isActive(renewed, false, t0 + 10 * min + 1))
    }

    @Test
    fun `b - fino alla connessione poi Android Auto, anche con altoparlante in mezzo`() {
        // A2DP sparisce prima (Bluetooth → altoparlante): la modalità auto non c'è ancora, poi entra.
        assertFalse(SnoozePolicy.isCarModeEntry(wasCarMode = false, carMode = false))
        assertTrue(SnoozePolicy.isCarModeEntry(wasCarMode = false, carMode = true))
        assertTrue(SnoozePolicy.clearOnConnect(untilReconnect = true, isAuto = false))
        // Modalità auto già attiva quando A2DP sparisce (Bluetooth → auto): nessuna connessione, la pausa resta.
        assertFalse(SnoozePolicy.isCarModeEntry(wasCarMode = true, carMode = true))
        // In modalità auto l'attesa dopo lo scollegamento non vale: si può avviare.
        // (Solo i primi 2 s dopo il noisy si aspetta il cambio d'instradamento.)
        assertTrue(OutputPolicy.mayStart(OutputKind.CAR, OutputSetting.EXTERNAL_ONLY, t0, t0 + 2_000L))
    }

    @Test
    fun `d - vocale di 3 s non e una pausa dell'utente`() {
        val d = PauseDetector()
        // Il controllo del flusso arriva 1 s dopo ogni cambio: inizio e fine spostati allo stesso modo.
        assertFalse(d.onPoll(true, true, false, t0 + 1_000L))
        assertFalse(d.onPoll(false, true, false, t0 + 4_000L))
    }

    @Test
    fun `e - pausa 15 min data da AlwaysMu non diventa pausa automatica`() {
        // Azione «Pausa 15 min» a t0, la musica si ferma 1 s dopo (pauseIfPlaying).
        val until = t0 + SnoozePolicy.SHORT_MS
        assertEquals(null, confirmAndRenew(until, false, false, pendingAt = t0 + 1_000L, now = t0 + 4_000L, snoozeActionAt = t0))
    }

    @Test
    fun `fino alla connessione non diventa pausa automatica`() {
        assertEquals(null, confirmAndRenew(0L, true, false, pendingAt = t0, now = t0 + SnoozePolicy.CONFIRM_MS, snoozeActionAt = t0 - 1_000L))
        // Anche molto dopo l'azione: la pausa «fino alla connessione» blocca sempre.
        assertEquals(null, confirmAndRenew(0L, true, false, pendingAt = t0 + 30 * min, now = t0 + 30 * min + 3_000L, snoozeActionAt = t0))
    }

    @Test
    fun `g - pausa di un boot precedente scartata anche se breve`() {
        // Salvata al boot 7 con fine a 18 min di uptime; ora boot 8 a 1 min di uptime.
        assertFalse(SnoozePolicy.isStale(18 * min, 1 * min))
        assertTrue(SnoozePolicy.fromOtherBoot(7, 8))
        // Boot sconosciuto ma fine lontanissima (uptime del boot precedente): scartata comunque.
        assertTrue(SnoozePolicy.isStale(5 * 60 * min, 1 * min))
    }

    @Test
    fun `h - musica ripartita da sola alle cuffie, la pausa dell'utente dal flusso e riconosciuta`() {
        val d = PauseDetector()
        val a = PauseArming()
        val connectedAt = t0
        // Spotify riprende da sola 2 s dopo la connessione (prima nota SELF): armato, senza regola rapida.
        val resumeAt = connectedAt + 2_000L
        assertTrue(a.onSelfResumeAfterConnect(connectedAt, resumeAt, graceMs = 10_000L))
        assertEquals(0L, a.commandStartAtMs)
        // Il servizio fa vedere «suona» al rilevatore appena arma.
        d.onPoll(true, true, false, resumeAt)
        // Una fermata dopo 3 s non è una pausa (niente regola rapida).
        assertTrue(PauseArming.streamAllowed(hasWatchedSession = false, armed = a.armed))
        assertFalse(d.onPoll(false, true, false, resumeAt + 3_000L, PauseArming.quickPause(a.commandStartAtMs, resumeAt + 3_000L)))
        // L'utente riprende e dopo 2 minuti mette in pausa: riconosciuta.
        d.onPoll(true, true, false, resumeAt + 10_000L)
        val pauseAt = resumeAt + 10_000L + 2 * min
        assertTrue(d.onPoll(false, true, false, pauseAt, PauseArming.quickPause(a.commandStartAtMs, pauseAt)))
        // Fuori dalla finestra dopo la connessione: la conferma non è bloccata da lei.
        assertFalse(ConnectGrace.coversPause(connectedAt, 10_000L, pauseAt, pauseAt + 3_000L, 1_000L))
    }

    @Test
    fun `i - Android Auto con finestra 0 s - dopo il noisy si riparte a fine attesa di 2 s, non dopo 30 s`() {
        val interval = 30_000L
        // Noisy a t0 (l'A2DP passa ad Android Auto); il controllo a +0,5 s vede già la modalità auto.
        val check = t0 + 500L
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.CAR, OutputSetting.EXTERNAL_ONLY, t0, check))
        val left = OutputPolicy.holdRemainingMs(OutputKind.CAR, t0, check)
        assertEquals(1_500L, left)
        val delay = OutputPolicy.checkDelayDuringHold(interval, left)
        assertEquals(1_500L, delay)
        // Al controllo successivo l'attesa è finita: con la finestra a 0 s si avvia subito.
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.CAR, OutputSetting.EXTERNAL_ONLY, t0, check + delay))
        assertTrue(ConnectGrace.shouldAct(t0, check + delay, 0L, musicPlaying = false))
    }
}
