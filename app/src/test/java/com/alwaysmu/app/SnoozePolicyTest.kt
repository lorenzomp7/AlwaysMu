package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pausa temporanea: scadenza, «fino alla connessione», pausa dell'utente da confermare. */
class SnoozePolicyTest {

    private val now = 10_000_000L

    // ---------- isActive ----------

    @Test
    fun `nessuna pausa impostata non e attiva`() {
        assertFalse(SnoozePolicy.isActive(0L, false, 1_000L))
    }

    @Test
    fun `pausa a tempo attiva fino alla scadenza esclusa`() {
        assertTrue(SnoozePolicy.isActive(now + 1, false, now))
        assertFalse(SnoozePolicy.isActive(now, false, now))
    }

    @Test
    fun `pausa fino alla connessione sempre attiva`() {
        assertTrue(SnoozePolicy.isActive(0L, true, now))
        assertTrue(SnoozePolicy.isActive(now - 60_000L, true, now))
    }

    // ---------- nextCheckDelayMs ----------

    @Test
    fun `senza pausa il controllo segue l'intervallo`() {
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(0L, false, now, 30_000L, 10_000L))
    }

    @Test
    fun `pausa lunga con intervallo breve controlla a ogni intervallo`() {
        // Cadenza pianificata delle eccezioni periodiche (Piano N° 18): senza eccezioni
        // decide IdleCheckPolicy, che con l'allarme armato non programma controlli.
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(now + 5 * 60_000L, false, now, 30_000L, 10_000L))
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(now + SnoozePolicy.MAX_SNOOZE_MS, false, now, 30_000L, 10_000L))
    }

    @Test
    fun `pausa lunga il ritardo resta sotto il timeout del wake lock`() {
        for (interval in listOf(10_000L, 30_000L, 60_000L, 3_600_000L)) {
            val d = SnoozePolicy.nextCheckDelayMs(now + SnoozePolicy.MAX_SNOOZE_MS, false, now, interval, 10_000L)
            assertTrue(d <= interval * 2 + 60_000L)
        }
    }

    @Test
    fun `pausa che scade prima dell'intervallo controlla alla scadenza`() {
        assertEquals(20_000L, SnoozePolicy.nextCheckDelayMs(now + 20_000L, false, now, 3_600_000L, 10_000L))
    }

    @Test
    fun `pausa quasi scaduta rispetta l'intervallo minimo`() {
        assertEquals(10_000L, SnoozePolicy.nextCheckDelayMs(now + 3_000L, false, now, 30_000L, 10_000L))
    }

    @Test
    fun `pausa fino alla connessione segue l'intervallo`() {
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(0L, true, now, 30_000L, 10_000L))
    }

    // ---------- allarme di fine pausa (Piano N° 18) ----------

    @Test
    fun `allarme alla scadenza della pausa a tempo`() {
        assertEquals(now + SnoozePolicy.SHORT_MS, SnoozePolicy.alarmAtMs(now + SnoozePolicy.SHORT_MS, false, now))
        assertEquals(now + SnoozePolicy.LONG_MS, SnoozePolicy.alarmAtMs(now + SnoozePolicy.LONG_MS, false, now))
        assertEquals(now + 1, SnoozePolicy.alarmAtMs(now + 1, false, now))
        // Il massimo possibile (pausa automatica di 120 min) si arma ancora.
        assertEquals(
            now + SnoozePolicy.MAX_SNOOZE_MS,
            SnoozePolicy.alarmAtMs(now + SnoozePolicy.MAX_SNOOZE_MS, false, now),
        )
    }

    @Test
    fun `nessun allarme senza pausa a tempo attiva`() {
        // Assente, scaduta, in scadenza adesso: nessun allarme, il controllo decide subito.
        assertNull(SnoozePolicy.alarmAtMs(0L, false, now))
        assertNull(SnoozePolicy.alarmAtMs(now - 1, false, now))
        assertNull(SnoozePolicy.alarmAtMs(now, false, now))
        // «Fino alla connessione»: la risveglia la connessione, mai un allarme, anche
        // con una scadenza a tempo residua salvata.
        assertNull(SnoozePolicy.alarmAtMs(0L, true, now))
        assertNull(SnoozePolicy.alarmAtMs(now + SnoozePolicy.SHORT_MS, true, now))
        // Oltre il massimo possibile è stantia (altro boot): non si arma, si scarta.
        assertNull(SnoozePolicy.alarmAtMs(now + SnoozePolicy.MAX_SNOOZE_MS + 1, false, now))
    }

    @Test
    fun `riarma solo se listante voluto cambia o e sconosciuto`() {
        val until = now + SnoozePolicy.SHORT_MS
        // Stato sconosciuto (mai deciso o allarme consegnato): riprogramma sempre.
        assertTrue(SnoozePolicy.shouldRearm(SnoozePolicy.ALARM_UNKNOWN_MS, until))
        assertTrue(SnoozePolicy.shouldRearm(SnoozePolicy.ALARM_UNKNOWN_MS, null))
        assertEquals(-1L, SnoozePolicy.ALARM_UNKNOWN_MS)
        // Nessun allarme -> pausa a tempo: arma. Pausa tolta o scaduta: cancella.
        assertTrue(SnoozePolicy.shouldRearm(null, until))
        assertTrue(SnoozePolicy.shouldRearm(until, null))
        // Stesso istante o nessun allarme voluto e nessuno programmato: idempotente.
        assertFalse(SnoozePolicy.shouldRearm(until, until))
        assertFalse(SnoozePolicy.shouldRearm(null, null))
        // Pausa allungata o accorciata (nuova pausa manuale): sposta l'allarme.
        assertTrue(SnoozePolicy.shouldRearm(until, until + 60_000L))
        assertTrue(SnoozePolicy.shouldRearm(until, until - 60_000L))
    }

    @Test
    fun `allarme armato solo alla scadenza attiva`() {
        val until = now + SnoozePolicy.SHORT_MS
        assertTrue(SnoozePolicy.isAlarmArmed(until, until, false, now))
        // Sconosciuto, nessuno, o programmato a un altro istante: non si può dormire.
        assertFalse(SnoozePolicy.isAlarmArmed(SnoozePolicy.ALARM_UNKNOWN_MS, until, false, now))
        assertFalse(SnoozePolicy.isAlarmArmed(null, until, false, now))
        assertFalse(SnoozePolicy.isAlarmArmed(until - 60_000L, until, false, now))
        assertFalse(SnoozePolicy.isAlarmArmed(until + 60_000L, until, false, now))
        // «Fino alla connessione», scaduta o stantia: mai armato.
        assertFalse(SnoozePolicy.isAlarmArmed(until, until, true, now))
        assertFalse(SnoozePolicy.isAlarmArmed(until, until, false, until))
        assertFalse(SnoozePolicy.isAlarmArmed(now + SnoozePolicy.MAX_SNOOZE_MS + 1, now + SnoozePolicy.MAX_SNOOZE_MS + 1, false, now))
    }

    @Test
    fun `pausa allungata dalla pausa dellutente sposta lallarme senza avviare`() {
        // Pausa manuale di 15 min, allarme armato; a 14 min l'utente mette in pausa:
        // la scadenza si allunga e il vecchio allarme non vale più (alla consegna il
        // controllo riarma alla nuova scadenza invece di avviare la musica).
        val t0 = now
        val programmed = t0 + SnoozePolicy.SHORT_MS
        val extended = SnoozePolicy.onUserPause(programmed, currentIsAuto = false, nowMs = t0 + 14 * 60_000L, minutes = 10)
        assertEquals(t0 + 24 * 60_000L, extended.untilMs)
        val wanted = SnoozePolicy.alarmAtMs(extended.untilMs, false, t0 + 14 * 60_000L)
        assertEquals(extended.untilMs, wanted)
        assertTrue(SnoozePolicy.shouldRearm(programmed, wanted))
        assertFalse(SnoozePolicy.isAlarmArmed(programmed, extended.untilMs, false, t0 + 14 * 60_000L))
        // Dopo il riarma è armato alla nuova scadenza, anche oltre la vecchia.
        assertTrue(SnoozePolicy.isAlarmArmed(wanted, extended.untilMs, false, programmed))
        assertFalse(SnoozePolicy.shouldRearm(wanted, SnoozePolicy.alarmAtMs(extended.untilMs, false, programmed)))
    }

    @Test
    fun `pausa automatica rinnovata sposta lallarme`() {
        val programmed = now + 2 * 60_000L
        val renewed = SnoozePolicy.onUserPause(programmed, currentIsAuto = true, nowMs = now, minutes = 10)
        assertTrue(SnoozePolicy.shouldRearm(programmed, SnoozePolicy.alarmAtMs(renewed.untilMs, false, now)))
        assertTrue(SnoozePolicy.isAlarmArmed(renewed.untilMs, renewed.untilMs, false, now))
    }

    // ---------- clearOnConnect ----------

    @Test
    fun `la connessione toglie la pausa fino alla connessione e quella automatica`() {
        assertTrue(SnoozePolicy.clearOnConnect(untilReconnect = true, isAuto = false))
        assertTrue(SnoozePolicy.clearOnConnect(untilReconnect = false, isAuto = true))
    }

    @Test
    fun `la connessione non toglie la pausa a tempo scelta dall'utente`() {
        assertFalse(SnoozePolicy.clearOnConnect(untilReconnect = false, isAuto = false))
    }

    // ---------- clampAutoMinutes ----------

    @Test
    fun `minuti della pausa automatica tra 0 e 120`() {
        assertEquals(0, SnoozePolicy.clampAutoMinutes(-5))
        assertEquals(0, SnoozePolicy.clampAutoMinutes(0))
        assertEquals(10, SnoozePolicy.clampAutoMinutes(10))
        assertEquals(120, SnoozePolicy.clampAutoMinutes(500))
    }

    @Test
    fun `predefiniti coerenti con il piano`() {
        assertEquals(15 * 60_000L, SnoozePolicy.SHORT_MS)
        assertEquals(60 * 60_000L, SnoozePolicy.LONG_MS)
        assertEquals(10, SnoozePolicy.AUTO_DEFAULT_MIN)
        assertEquals(120, SnoozePolicy.AUTO_MAX_MIN)
    }

    // ---------- confirmAutoSnooze ----------

    private fun confirm(
        source: PauseSource = PauseSource.STREAM,
        autoMinutes: Int = 10,
        alreadySnoozed: Boolean = false,
        busy: Boolean = false,
        anyMusicPlaying: Boolean = false,
        allowedOutputPresent: Boolean = true,
        inCall: Boolean = false,
        screenOn: Boolean = true,
        eventAtMs: Long = 0L,
        pendingAtMs: Long = now,
        nowMs: Long = pendingAtMs + SnoozePolicy.CONFIRM_MS,
        quiet: Boolean = false,
    ): Boolean = SnoozePolicy.confirmAutoSnooze(
        source,
        autoMinutes, alreadySnoozed, busy, anyMusicPlaying, allowedOutputPresent,
        inCall, screenOn, eventAtMs, pendingAtMs, nowMs, quiet,
    )

    @Test
    fun `pausa dell'utente confermata nel caso base`() {
        assertTrue(confirm())
    }

    @Test
    fun `pausa automatica disattivata con 0 minuti`() {
        assertFalse(confirm(autoMinutes = 0))
        assertFalse(confirm(autoMinutes = -1))
    }

    @Test
    fun `pausa gia attiva non diventa pausa dell'utente`() {
        // Es. «Pausa 15 min» dalla notifica: la pausa l'ha data AlwaysMu.
        assertFalse(confirm(alreadySnoozed = true))
    }

    @Test
    fun `tentativo di avvio in corso non conta come pausa dell'utente`() {
        assertFalse(confirm(busy = true))
    }

    @Test
    fun `chiamata in corso non conta come pausa dell'utente`() {
        assertFalse(confirm(inCall = true))
    }

    @Test
    fun `uscita non ammessa non conta come pausa dell'utente`() {
        // Es. pausa data da AlwaysMu dopo la perdita di cuffie o auto.
        assertFalse(confirm(allowedOutputPresent = false))
    }

    @Test
    fun `musica ripartita non conta come pausa dell'utente`() {
        assertFalse(confirm(anyMusicPlaying = true))
    }

    @Test
    fun `pausa subito dopo uno scollegamento ignorata`() {
        assertFalse(confirm(eventAtMs = now - 2_000L))
        assertTrue(confirm(eventAtMs = now - 6_000L))
    }

    @Test
    fun `scollegamento arrivato dopo la rilevazione blocca la conferma`() {
        // Es. cuffie Bluetooth staccate con cuffie a filo collegate: la fermata è vista prima dell'evento.
        assertFalse(confirm(eventAtMs = now + 1_000L))
        assertFalse(confirm(eventAtMs = now + 2_000L))
    }

    @Test
    fun `scollegamento all'istante della conferma la blocca`() {
        assertFalse(confirm(eventAtMs = now + SnoozePolicy.CONFIRM_MS, nowMs = now + SnoozePolicy.CONFIRM_MS))
    }

    @Test
    fun `scollegamento dopo l'istante della conferma non conta`() {
        assertTrue(confirm(eventAtMs = now + SnoozePolicy.CONFIRM_MS + 1, nowMs = now + SnoozePolicy.CONFIRM_MS))
    }

    @Test
    fun `pausa della sessione viene confermata a schermo spento`() {
        assertTrue(confirm(source = PauseSource.SESSION, screenOn = false))
        assertTrue(confirm(source = PauseSource.SESSION, screenOn = true))
    }

    @Test
    fun `pausa del flusso audio viene confermata a schermo spento`() {
        assertTrue(confirm(source = PauseSource.STREAM, screenOn = false))
    }

    // ---------- blocksUserPause / onUserPause / autoSnoozeUntil ----------

    @Test
    fun `fermata 1 s dopo un'azione di pausa della notifica e di AlwaysMu`() {
        assertTrue(SnoozePolicy.blocksUserPause(false, now, now + 1_000L))
    }

    @Test
    fun `fermata 5 s dopo l'azione e ancora di AlwaysMu, 5,001 s dopo no`() {
        assertTrue(SnoozePolicy.blocksUserPause(false, now, now + SnoozePolicy.OWN_PAUSE_MS))
        assertFalse(SnoozePolicy.blocksUserPause(false, now, now + SnoozePolicy.OWN_PAUSE_MS + 1))
        assertEquals(5_000L, SnoozePolicy.OWN_PAUSE_MS)
    }

    @Test
    fun `nessuna azione di pausa non blocca la conferma`() {
        assertFalse(SnoozePolicy.blocksUserPause(false, 0L, now))
    }

    @Test
    fun `pausa fino alla connessione blocca sempre la conferma`() {
        assertTrue(SnoozePolicy.blocksUserPause(true, 0L, now))
        assertTrue(SnoozePolicy.blocksUserPause(true, now - 60 * 60_000L, now))
    }

    @Test
    fun `fermata prima dell'azione di pausa non e di AlwaysMu`() {
        assertFalse(SnoozePolicy.blocksUserPause(false, now, now - 1_000L))
    }

    @Test
    fun `pausa dell'utente durante la pausa manuale di 15 min la allunga e resta manuale`() {
        val min = 60_000L
        val t0 = now
        val s = SnoozePolicy.onUserPause(t0 + 15 * min, currentIsAuto = false, nowMs = t0 + 14 * min, minutes = 10)
        assertEquals(t0 + 24 * min, s.untilMs)
        assertFalse(s.isAuto)
    }

    @Test
    fun `pausa dell'utente durante la pausa di 1 h non la accorcia`() {
        val min = 60_000L
        val s = SnoozePolicy.onUserPause(now + 60 * min, currentIsAuto = false, nowMs = now + 5 * min, minutes = 10)
        assertEquals(now + 60 * min, s.untilMs)
        assertFalse(s.isAuto)
    }

    @Test
    fun `pausa dell'utente durante la pausa automatica la rinnova da adesso`() {
        val s = SnoozePolicy.onUserPause(now + 2 * 60_000L, currentIsAuto = true, nowMs = now, minutes = 10)
        assertEquals(SnoozePolicy.TimedSnooze(now + 10 * 60_000L, true), s)
    }

    @Test
    fun `pausa dell'utente senza pausa o con pausa scaduta e automatica`() {
        assertEquals(SnoozePolicy.TimedSnooze(now + 10 * 60_000L, true), SnoozePolicy.onUserPause(0L, false, now, 10))
        assertEquals(SnoozePolicy.TimedSnooze(now + 10 * 60_000L, true), SnoozePolicy.onUserPause(now - 1_000L, false, now, 10))
        assertEquals(SnoozePolicy.TimedSnooze(now + 10 * 60_000L, true), SnoozePolicy.onUserPause(now, false, now, 10))
    }

    @Test
    fun `pausa automatica rinnovata dall'ora della nuova pausa`() {
        assertEquals(now + 10 * 60_000L, SnoozePolicy.autoSnoozeUntil(now + 2 * 60_000L, now, 10))
    }

    @Test
    fun `pausa automatica rinnovata non si accorcia`() {
        assertEquals(now + 30 * 60_000L, SnoozePolicy.autoSnoozeUntil(now + 30 * 60_000L, now, 10))
    }

    @Test
    fun `pausa automatica nuova senza pausa precedente`() {
        assertEquals(now + 10 * 60_000L, SnoozePolicy.autoSnoozeUntil(0L, now, 10))
    }

    // ---------- isCarModeEntry (Android Auto) ----------

    @Test
    fun `ingresso in modalita auto conta come una connessione`() {
        assertTrue(SnoozePolicy.isCarModeEntry(wasCarMode = false, carMode = true))
    }

    @Test
    fun `restare in modalita auto o uscirne non e una connessione`() {
        assertFalse(SnoozePolicy.isCarModeEntry(true, true))
        assertFalse(SnoozePolicy.isCarModeEntry(true, false))
        assertFalse(SnoozePolicy.isCarModeEntry(false, false))
    }

    // ---------- clearReconnectAtStartup (J) ----------

    @Test
    fun `pausa fino alla connessione di un altro boot tolta con un'uscita esterna all'avvio`() {
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 20 * 60_000L, savedBoot = 7, currentBoot = 8))
    }

    @Test
    fun `pausa fino alla connessione dello stesso boot resta`() {
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 40_000L, savedBoot = 8, currentBoot = 8))
    }

    @Test
    fun `boot sconosciuto decide l'avvio recente del telefono`() {
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 40_000L, savedBoot = -1, currentBoot = 8))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 6 * 60_000L, savedBoot = -1, currentBoot = 8))
    }

    @Test
    fun `senza pausa fino alla connessione o senza uscita esterna nulla da togliere`() {
        assertFalse(SnoozePolicy.clearReconnectAtStartup(false, true, 40_000L, 7, 8))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, false, 40_000L, 7, 8))
    }

    // ---------- pausa salvata non più valida ----------

    @Test
    fun `pausa piu lunga del massimo possibile e stantia`() {
        val max = SnoozePolicy.MAX_SNOOZE_MS
        assertEquals(120 * 60_000L, max)
        assertFalse(SnoozePolicy.isStale(now + max, now))
        assertTrue(SnoozePolicy.isStale(now + max + 1, now))
    }

    @Test
    fun `pausa assente o scaduta non e stantia`() {
        assertFalse(SnoozePolicy.isStale(0L, now))
        assertFalse(SnoozePolicy.isStale(now - 1, now))
    }

    @Test
    fun `pausa di un altro boot non vale`() {
        assertTrue(SnoozePolicy.fromOtherBoot(savedBoot = 3, currentBoot = 4))
        assertFalse(SnoozePolicy.fromOtherBoot(savedBoot = 4, currentBoot = 4))
    }

    @Test
    fun `boot sconosciuto non scarta la pausa`() {
        assertFalse(SnoozePolicy.fromOtherBoot(savedBoot = -1, currentBoot = 4))
        assertFalse(SnoozePolicy.fromOtherBoot(savedBoot = 3, currentBoot = -1))
    }

    // ---------- casi limite aggiunti dal QA ----------

    @Test
    fun `scollegamento recente fino a 5 s esclusi`() {
        assertFalse(confirm(eventAtMs = now - (SnoozePolicy.NOISY_IGNORE_MS - 1)))
        assertTrue(confirm(eventAtMs = now - SnoozePolicy.NOISY_IGNORE_MS))
        assertFalse(confirm(eventAtMs = now))
    }

    @Test
    fun `scollegamento con istante nel futuro non blocca la pausa dell'utente`() {
        // Valore di un boot precedente non ancora azzerato: non è uno scollegamento recente.
        assertTrue(confirm(eventAtMs = now + 60_000L))
    }

    @Test
    fun `nessuno scollegamento subito dopo l'avvio del telefono`() {
        assertTrue(confirm(eventAtMs = 0L, pendingAtMs = 1_000L))
    }

    @Test
    fun `attese della pausa dell'utente coerenti con il piano`() {
        assertEquals(3_000L, SnoozePolicy.CONFIRM_MS)
        assertEquals(5_000L, SnoozePolicy.NOISY_IGNORE_MS)
    }

    @Test
    fun `ore di silenzio pausa automatica soppressa`() {
        // Piano N° 16: pausa a mano nella fascia, nessuna attesa automatica.
        assertFalse(confirm(quiet = true))
        assertFalse(confirm(source = PauseSource.SESSION, quiet = true))
        assertTrue(confirm(quiet = false))
    }
}
