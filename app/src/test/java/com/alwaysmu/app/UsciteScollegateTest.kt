package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Piano N° 4: uscite che si scollegano durante un tentativo e connessioni ravvicinate di due dispositivi.
 * Solo AudioDeviceCallback (nessun receiver ACL né BLUETOOTH_CONNECT): le funzioni pure sono combinate come in
 * MusicWatchdogService (onOutputsRemoved → refreshOutput: `if (attemptInProgress && decision != ALLOW)
 * cancelAttempt`; noisyReceiver annulla sempre; il controllo della fermata usa `decide(...) == ALLOW`).
 */
class UsciteScollegateTest {

    private val sdk = 34
    private val t0 = 50_000_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val WIRED = OutputPolicy.TYPE_WIRED_HEADPHONES
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val ext = OutputSetting.EXTERNAL_ONLY
    private val any = OutputSetting.ALSO_SPEAKER

    /** Come refreshOutput: il tentativo in corso si annulla solo se la decisione non è ALLOW. */
    private fun attemptContinues(kind: OutputKind, setting: OutputSetting, lastNoisy: Long, now: Long) =
        OutputPolicy.decide(kind, setting, lastNoisy, now) == OutputDecision.ALLOW

    @Test
    fun `una delle due uscite esterne si scollega - il tentativo continua`() {
        val before = OutputPolicy.currentKind(listOf(A2DP, WIRED, SPK), sdk)
        val after = OutputPolicy.currentKind(listOf(WIRED, SPK), sdk)
        assertEquals(OutputKind.BLUETOOTH, before)
        assertEquals(OutputKind.WIRED, after)
        assertFalse(OutputPolicy.isLoss(before, after))
        assertFalse(OutputPolicy.lostAllowedOutput(before, after, ext))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(after, ext, 0L, t0))
        assertTrue(attemptContinues(after, ext, 0L, t0))
    }

    @Test
    fun `tutte le uscite scollegate con solo cuffie e auto - tentativo annullato`() {
        val before = OutputPolicy.currentKind(listOf(A2DP, SPK), sdk)
        val after = OutputPolicy.currentKind(listOf(SPK), sdk)
        assertEquals(OutputKind.BLUETOOTH, before)
        assertEquals(OutputKind.SPEAKER, after)
        assertTrue(OutputPolicy.isLoss(before, after))
        assertTrue(OutputPolicy.lostAllowedOutput(before, after, ext))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(after, ext, 0L, t0))
        assertFalse(attemptContinues(after, ext, 0L, t0))
    }

    @Test
    fun `tutte scollegate con anche altoparlante e noisy - tentativo annullato`() {
        // Il noisyReceiver annulla comunque il tentativo; anche refreshOutput lo farebbe.
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0 + 1_000))
        assertFalse(attemptContinues(OutputKind.SPEAKER, any, t0, t0 + 1_000))
    }

    @Test
    fun `tutte scollegate con anche altoparlante senza noisy - il tentativo continua per scelta dell'utente`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.SPEAKER, any, 0L, t0))
        assertFalse(OutputPolicy.lostAllowedOutput(OutputKind.BLUETOOTH, OutputKind.SPEAKER, any))
        assertTrue(attemptContinues(OutputKind.SPEAKER, any, 0L, t0))
    }

    @Test
    fun `controllo della fermata dopo la perdita non confermato`() {
        val allowed = OutputPolicy.decide(OutputKind.SPEAKER, ext, 0L, t0) == OutputDecision.ALLOW
        assertFalse(allowed)
        assertFalse(
            BrowserResume.dropConfirmed(
                PlaybackPhase.STOPPED, sameAttempt = true, attemptActive = false, inCall = false,
                outputAllowed = allowed, snoozed = false, enabled = true,
            )
        )
    }

    @Test
    fun `due dispositivi diversi a 1 s - la finestra riparte dalla seconda e un solo controllo`() {
        val dedupe = ConnectDedupe()
        assertTrue(dedupe.accept("A", t0))
        assertTrue(dedupe.accept("B", t0 + 1_000))
        val graceMs = 10_000L
        // La finestra si riapre dalla seconda connessione: niente controllo a t0 + 10 s.
        val connectedAt = t0 + 1_000
        assertFalse(ConnectGrace.shouldAct(connectedAt, t0 + 10_000, graceMs, false))
        assertTrue(ConnectGrace.shouldAct(connectedAt, t0 + 11_000, graceMs, false))
    }
    @Test
    fun `instradamento lento - ricontrolli a 500 ms, 1,5 s e 3 s dalla rimozione finche il tipo non cambia`() {
        val bt = OutputKind.BLUETOOTH
        assertEquals(listOf(500L, 1_500L, 3_000L), OutputPolicy.ROUTING_RETRY_DELAYS_MS)
        assertTrue(OutputPolicy.ROUTING_RETRY_DELAYS_MS.all { it <= OutputPolicy.LOSS_EVENT_MS })
        // Alla rimozione: primo ricontrollo a 500 ms.
        assertEquals(500L, OutputPolicy.nextRoutingRetryDelay(t0, t0, bt, bt))
        // Il Handler arriva qualche ms dopo: il prossimo resta ancorato alla rimozione.
        assertEquals(997L, OutputPolicy.nextRoutingRetryDelay(t0, t0 + 503, bt, bt))
        assertEquals(1_500L, OutputPolicy.nextRoutingRetryDelay(t0, t0 + 1_500, bt, bt))
        // Dopo il terzo: basta.
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(t0, t0 + 3_002, bt, bt))
        // Il tipo è cambiato: basta (refreshOutput ha già gestito la perdita).
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(t0, t0 + 503, bt, OutputKind.SPEAKER))
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(t0, t0 + 503, bt, OutputKind.WIRED))
        // Rimozione sconosciuta o nel futuro: nessun ricontrollo.
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(0L, t0, bt, bt))
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(t0 + 1, t0, bt, bt))
    }
}
