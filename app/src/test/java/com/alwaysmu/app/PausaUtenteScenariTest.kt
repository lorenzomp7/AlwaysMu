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

    /** Come pauseConfirmRunnable: conferma e, se confermata, nuova fine della pausa automatica (altrimenti null). */
    private fun confirmAndRenew(
        untilMs: Long, untilReconnect: Boolean, isAuto: Boolean, pendingAt: Long, now: Long,
        autoMinutes: Int = SnoozePolicy.AUTO_DEFAULT_MIN, source: PauseSource = PauseSource.STREAM,
        screenOn: Boolean = true, lastEventAt: Long = 0L,
    ): Long? {
        val ok = SnoozePolicy.confirmAutoSnooze(
            source = source,
            autoMinutes = autoMinutes,
            alreadySnoozed = SnoozePolicy.blocksUserPause(untilMs, untilReconnect, isAuto, now),
            busy = false,
            anyMusicPlaying = false,
            allowedOutputPresent = true,
            inCall = false,
            screenOn = screenOn,
            eventAtMs = lastEventAt,
            pendingAtMs = pendingAt,
            nowMs = now,
        )
        return if (ok) SnoozePolicy.autoSnoozeUntil(untilMs, now, autoMinutes) else null
    }

    @Test
    fun `a - pausa automatica, ripresa al minuto 9 e nuova pausa la rinnova`() {
        val d = PauseDetector()
        d.onPoll(true, true, false, t0 - 5 * min)
        assertTrue(d.onPoll(false, true, false, t0))
        val until = confirmAndRenew(0L, false, false, pendingAt = t0, now = t0 + SnoozePolicy.CONFIRM_MS)!!
        // Al minuto 9 l'utente riprende, al minuto 9 e mezzo rimette in pausa.
        assertFalse(d.onPoll(true, true, false, t0 + 9 * min))
        val pauseAt = t0 + 9 * min + 30_000L
        assertTrue(d.onPoll(false, true, false, pauseAt))
        val now = pauseAt + SnoozePolicy.CONFIRM_MS
        assertTrue(SnoozePolicy.isActive(until, false, now))
        val renewed = confirmAndRenew(until, false, true, pendingAt = pauseAt, now = now)!!
        assertEquals(now + 10 * min, renewed)
        // Nessun avvio al minuto 10: la pausa è ancora attiva.
        assertTrue(SnoozePolicy.isActive(renewed, false, t0 + 10 * min + 1))
    }

    @Test
    fun `b - fino alla connessione poi Android Auto, anche con altoparlante in mezzo`() {
        // A2DP sparisce prima (Bluetooth → altoparlante), poi entra la modalità auto.
        assertFalse(SnoozePolicy.isConnectTransition(OutputKind.BLUETOOTH, OutputKind.SPEAKER))
        assertTrue(SnoozePolicy.isConnectTransition(OutputKind.SPEAKER, OutputKind.CAR))
        // Modalità auto già attiva quando A2DP sparisce (Bluetooth → auto).
        assertTrue(SnoozePolicy.isConnectTransition(OutputKind.BLUETOOTH, OutputKind.CAR))
        assertTrue(SnoozePolicy.clearOnConnect(untilReconnect = true, isAuto = false))
        // In modalità auto l'attesa dopo lo scollegamento non vale: si può avviare.
        assertTrue(OutputPolicy.mayStart(OutputKind.CAR, OutputSetting.EXTERNAL_ONLY, t0, t0 + 1_000L))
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
        val until = t0 + SnoozePolicy.SHORT_MS
        assertEquals(null, confirmAndRenew(until, false, false, pendingAt = t0 + 1_000L, now = t0 + 4_000L))
    }

    @Test
    fun `fino alla connessione non diventa pausa automatica`() {
        assertEquals(null, confirmAndRenew(0L, true, false, pendingAt = t0, now = t0 + SnoozePolicy.CONFIRM_MS))
    }

    @Test
    fun `g - pausa di un boot precedente scartata anche se breve`() {
        // Salvata al boot 7 con fine a 18 min di uptime; ora boot 8 a 1 min di uptime.
        assertFalse(SnoozePolicy.isStale(18 * min, 1 * min))
        assertTrue(SnoozePolicy.fromOtherBoot(7, 8))
        // Boot sconosciuto ma fine lontanissima (uptime del boot precedente): scartata comunque.
        assertTrue(SnoozePolicy.isStale(5 * 60 * min, 1 * min))
    }
}
