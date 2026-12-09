package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA indipendente: guasti che nascevano dall'interazione tra i gruppi del Piano, corretti nel commit
 * delle correzioni della revisione (lettere A–L). Regressioni: devono passare.
 * (Le funzioni pure sono combinate come in MusicWatchdogService.)
 */
class QaGuastiTest {

    private val sdk = 34
    private val t0 = 50_000_000L
    private val min = 60_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val SCO = OutputPolicy.TYPE_BLUETOOTH_SCO
    private val ext = OutputSetting.EXTERNAL_ONLY

    /** Come pauseConfirmRunnable; [snoozeActionAt] = ultima azione di pausa dalla notifica (0 = nessuna). */
    private fun confirm(pendingAt: Long, now: Long, snoozeActionAt: Long = 0L, busy: Boolean = false) =
        SnoozePolicy.confirmAutoSnooze(
            source = PauseSource.STREAM,
            autoMinutes = SnoozePolicy.AUTO_DEFAULT_MIN,
            alreadySnoozed = SnoozePolicy.blocksUserPause(false, snoozeActionAt, pendingAt),
            busy = busy, anyMusicPlaying = false, allowedOutputPresent = true, inCall = false,
            screenOn = true,
            eventAtMs = 0L, pendingAtMs = pendingAt, nowMs = now,
        )

    /**
     * GUASTO 1 (Importante) – Android Auto: già in modalità auto, l'A2DP dell'auto sparisce (cambio
     * sorgente sull'autoradio, Android Auto che prende l'audio): l'uscita passa da BLUETOOTH a CAR e
     * refreshOutput lo tratta come «ingresso in modalità auto» = nuova connessione. Toglie la pausa
     * «fino alla connessione» e quella automatica, riapre la finestra e annulla il tentativo.
     */
    @Test
    fun `G1 - in modalita auto la perdita dell'A2DP non e una nuova connessione`() {
        val before = OutputPolicy.currentKind(listOf(A2DP, SCO, SPK), sdk, carMode = true)
        val after = OutputPolicy.currentKind(listOf(SCO, SPK), sdk, carMode = true)
        assertEquals(OutputKind.BLUETOOTH, before)
        assertEquals(OutputKind.CAR, after)
        // L'utente aveva scelto «Fino alla prossima connessione» durante il viaggio.
        val reconnectSnooze = true
        // La modalità auto era già attiva: nessun ingresso.
        val clears = SnoozePolicy.isCarModeEntry(wasCarMode = true, carMode = true) &&
            SnoozePolicy.clearOnConnect(reconnectSnooze, isAuto = false)
        assertFalse("la pausa «fino alla connessione» viene tolta da un semplice cambio di sorgente in auto", clears)
        // E se l'A2DP dell'auto ricompare in modalità auto: né connessione né finestra.
        val added = ConnectGrace.classifyAdded(inCarReappear = true, accepted = true, blip = false)
        assertEquals(AddedOutput.IN_CAR_MODE, added)
        assertFalse(ConnectGrace.endsSnooze(added))
    }

    /**
     * GUASTO 2 (Importante) – L'utente mette in pausa subito dopo che AlwaysMu ha fatto partire la
     * musica (entro 5 s, il caso più comune: «non la voglio adesso»). finishPlaying chiama
     * pauseDetector.onPoll(true) all'esito PLAYING, poi la pausa a +3 s non supera MIN_PLAY_MS:
     * nessuna pausa automatica e al controllo successivo (≤ 30 s) AlwaysMu rimanda PLAY.
     */
    @Test
    fun `G2 - pausa dell'utente 3 s dopo l'avvio di AlwaysMu viene rispettata`() {
        val pd = PauseDetector()
        val arming = PauseArming()
        val started = t0 // finishPlaying dopo un comando
        pd.onPoll(true, true, false, started)
        arming.onStartedByCommand(started)
        val paused = pd.onPoll(false, true, false, started + 3_000, PauseArming.quickPause(arming.commandStartAtMs, started + 3_000))
        assertTrue(paused)
        // Fuori dalla finestra dopo la connessione: confermata, pausa automatica.
        assertTrue(confirm(started + 3_000, started + 6_000))
        val snooze = SnoozePolicy.onUserPause(0L, false, started + 6_000, SnoozePolicy.AUTO_DEFAULT_MIN)
        assertTrue(SnoozePolicy.isActive(snooze.untilMs, false, started + 30_000))
        // Ora: nessuna pausa → al prossimo controllo l'uscita è ammessa e si riparte.
        val restartsAt30s = !paused && OutputPolicy.mayStart(OutputKind.BLUETOOTH, ext, 0L, started + 30_000) &&
            !SnoozePolicy.isActive(snooze.untilMs, false, started + 30_000)
        assertFalse("AlwaysMu riavvia la musica 30 s dopo che l'utente l'ha fermata", restartsAt30s)
    }

    /**
     * GUASTO 3 (Importante, versione completa) – Lo stream si interrompe per un errore di rete
     * (galleria: sessione BUFFERING poi ERROR). PlaybackPhases mappa ERROR → STOPPED, probeStream lo passa
     * al PauseDetector come «ferma» e la conferma (sorgente STREAM, schermo non richiesto) mette la pausa
     * automatica di 10 min: proprio quando AlwaysMu dovrebbe far ripartire la musica.
     */
    @Test
    fun `G3 - errore di rete della sessione non e una pausa dell'utente`() {
        val pd = PauseDetector()
        // Sessione seguita (versione completa): PLAYING, poi BUFFERING (ignorato) e ERROR (azzera).
        assertEquals(SessionPauseEvent.PLAYING, PauseDetector.sessionEvent(PlaybackPhases.STATE_PLAYING))
        pd.onPoll(true, true, false, t0)
        assertEquals(SessionPauseEvent.IGNORE, PauseDetector.sessionEvent(PlaybackPhases.STATE_BUFFERING))
        assertEquals(SessionPauseEvent.RESET, PauseDetector.sessionEvent(PauseDetector.STATE_ERROR))
        pd.reset()
        // Con una sessione seguita il flusso audio non decide, anche se armato.
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = true, armed = true))
        val detected = pd.onPoll(false, true, false, t0 + 5 * min + 21_000)
        val autoSnooze = detected && confirm(t0 + 5 * min + 21_000, t0 + 5 * min + 24_000)
        assertFalse("l'errore di rete diventa una pausa automatica di 10 minuti", autoSnooze)
    }

    /**
     * GUASTO 3b (Importante) – Stesso meccanismo: un vocale WhatsApp o un video di 20 s (flusso audio di
     * un'altra app, la musica scelta era ferma) finisce. probeStream guarda il flusso di qualsiasi app:
     * fermata dopo ≥ 5 s = pausa dell'utente → 10 min senza avvii. MIN_PLAY_MS esclude solo i vocali < 5 s.
     */
    @Test
    fun `G3b - fine di un vocale di 20 s di un'altra app non blocca AlwaysMu per 10 minuti`() {
        val pd = PauseDetector()
        // La musica scelta non l'ha avviata AlwaysMu: rilevatore non armato, il flusso non decide.
        val arming = PauseArming()
        val spotifyPaused = listOf(SessionSnapshot("com.spotify.music", PlaybackPhases.STATE_PAUSED, t0 - 10 * min))
        fun probe(active: Boolean, now: Long): Boolean {
            if (!PauseArming.streamAllowed(hasWatchedSession = false, armed = arming.armed)) return false
            return pd.onPoll(PauseDetector.phaseSignal(PlaybackPhases.of(active, spotifyPaused, now))!!, true, false, now)
        }
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = false, armed = false))
        probe(true, t0)
        val detected = probe(false, t0 + 20_000)
        val autoSnooze = detected && confirm(t0 + 20_000, t0 + 23_000)
        assertFalse("la fine di un vocale/video di un'altra app mette la pausa automatica", autoSnooze)
    }

    /**
     * GUASTO 4 (Minore) – «Pausa 15 min» dalla notifica, l'utente fa ripartire la musica a mano e la
     * rimette in pausa al minuto 14: blocksUserPause (pausa manuale attiva) scarta la conferma; al
     * minuto 15 la pausa scade e AlwaysMu riavvia la musica un minuto dopo la pausa dell'utente.
     */
    @Test
    fun `G4 - pausa dell'utente durante una pausa a tempo della notifica viene ricordata`() {
        // «Pausa 15 min» dalla notifica a t0.
        val until = t0 + SnoozePolicy.SHORT_MS
        val pd = PauseDetector()
        pd.onPoll(true, true, false, t0 + 5 * min)
        assertTrue(pd.onPoll(false, true, false, t0 + 14 * min))
        assertFalse(SnoozePolicy.blocksUserPause(false, t0, t0 + 14 * min))
        val now = t0 + 14 * min + 3_000
        assertTrue(confirm(t0 + 14 * min, now, snoozeActionAt = t0))
        val s = SnoozePolicy.onUserPause(until, currentIsAuto = false, nowMs = now, minutes = SnoozePolicy.AUTO_DEFAULT_MIN)
        assertEquals(now + 10 * min, s.untilMs)
        assertFalse(s.isAuto)
        val activeAt16 = SnoozePolicy.isActive(s.untilMs, false, t0 + 16 * min)
        assertTrue("al minuto 16 AlwaysMu riparte nonostante la pausa dell'utente del minuto 14", activeAt16)
    }

    /**
     * GUASTO 5 (Minore) – Due uscite Bluetooth collegate (cuffie + auto, o cuffie + cassa): si spengono le
     * cuffie attive, Android manda il noisy e l'audio passa all'altra uscita Bluetooth. Il noisy salva
     * lastNoisyAt; clearsNoisyHold(BLUETOOTH, BLUETOOTH) è false (stesso tipo) e decide() applica
     * comunque l'attesa: 5 minuti senza avvii con un'uscita ammessa collegata.
     */
    @Test
    fun `G5 - noisy con un'altra uscita Bluetooth ancora collegata non blocca per 5 minuti`() {
        val noisyAt = t0
        val before = OutputKind.BLUETOOTH
        val after = OutputPolicy.currentKind(listOf(A2DP, SPK), sdk)
        val lastNoisy = if (OutputPolicy.clearsNoisyHold(before, after)) 0L else noisyAt
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(after, ext, lastNoisy, noisyAt + min))
    }
}
