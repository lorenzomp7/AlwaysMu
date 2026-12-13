package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusAnnounceTest {

    @Test
    fun `simbolo iniziale e orario tolti dallo stato attivo e fermo`() {
        assertEquals(
            "Attivo\nMusica in riproduzione",
            StatusAnnounce.cleaned("● Attivo\n[12:34:56] Musica in riproduzione"),
        )
        assertEquals(
            "Fermo\nNessun controllo ancora eseguito",
            StatusAnnounce.cleaned("○ Fermo\nNessun controllo ancora eseguito"),
        )
    }

    @Test
    fun `orario tolto ovunque, anche piu di uno`() {
        assertEquals(
            "Controllo fatto, riprovo tra poco",
            StatusAnnounce.cleaned("Controllo [01:02:03] fatto, [04:05:06] riprovo tra poco"),
        )
        assertEquals("Musica in riproduzione", StatusAnnounce.cleaned("[23:59:59] Musica in riproduzione"))
        assertEquals("Musica in riproduzione", StatusAnnounce.cleaned("Musica in riproduzione [23:59:59]"))
    }

    @Test
    fun `stesso stato con orario nuovo si pulisce uguale`() {
        val first = StatusAnnounce.cleaned("● Attivo\n[12:00:00] In attesa di cuffie o auto")
        val second = StatusAnnounce.cleaned("● Attivo\n[12:00:30] In attesa di cuffie o auto")
        assertEquals(first, second)
    }

    @Test
    fun `simbolo non iniziale e orari senza secondi restano`() {
        assertEquals("Stato ● attivo", StatusAnnounce.cleaned("Stato ● attivo"))
        assertEquals("Pausa fino alle [12:30]", StatusAnnounce.cleaned("Pausa fino alle [12:30]"))
        assertEquals("Alle 12:34:56 riprovo", StatusAnnounce.cleaned("Alle 12:34:56 riprovo"))
    }

    @Test
    fun `titolo senza dettaglio stantio per la transizione enabled`() {
        // A un cambio di enabled il dettaglio è ancora quello vecchio: si annuncia
        // solo Attivo/Fermo, mai «Fermo» seguito dal dettaglio di quando era attivo.
        // Formato su una riga del Piano N° 61: si taglia al separatore « · ».
        assertEquals("Attivo", StatusAnnounce.heading("Attivo · Spotify in riproduzione"))
        assertEquals("Fermo", StatusAnnounce.heading("Fermo · [12:34:56] Musica in riproduzione"))
        assertEquals("Attivo", StatusAnnounce.heading("Attivo · Spotify: Uno · Due"))
        assertEquals("Attivo", StatusAnnounce.heading("Attivo"))
        assertEquals("", StatusAnnounce.heading(""))
    }

    @Test
    fun `annuncio pieno solo se cambia o conferma la transizione`() {
        val shown = "Attivo\nMusica in riproduzione"
        assertTrue(StatusAnnounce.shouldAnnounce("Attivo\nIn attesa di cuffie o auto", shown, false))
        assertTrue(StatusAnnounce.shouldAnnounce(shown, null, false))
        // Stesso testo pulito (solo orario nuovo): niente secondo annuncio.
        assertFalse(StatusAnnounce.shouldAnnounce(shown, shown, false))
        // Ma se conferma un Avvia/Ferma in attesa va detto una volta, anche a parità di testo.
        assertTrue(StatusAnnounce.shouldAnnounce(shown, shown, true))
    }

    @Test
    fun `transizione live generico non annuncia il dettaglio stantio`() {
        // Live nuovo (titolo Spotify, messaggio d'errore): si annuncia e si può
        // cancellare l'«Attivo/Fermo» in attesa.
        assertTrue(StatusAnnounce.shouldAnnounceLiveChange("[12:34:56] Spotify: Titolo"))
        // Live azzerato (stato generico, «Ferma» da app/notifica, clear in
        // onCreate/onDestroy): niente annuncio dal listener live e pending
        // intatto; annuncia il generico fresco da KEY_STATUS o l'heading ritardato.
        assertFalse(StatusAnnounce.shouldAnnounceLiveChange(null))
        // Sequenza live → generico → live: solo i live annunciano, una volta ciascuno.
        val sequenza = listOf("[12:00:00] Spotify: Uno", null, "[12:01:00] Spotify: Due")
        assertEquals(
            listOf(true, false, true),
            sequenza.map { StatusAnnounce.shouldAnnounceLiveChange(it) },
        )
    }

    @Test
    fun `cambio di enabled dopo il tocco non riannuncia Attivo o Fermo`() {
        val now = 100_000L
        // Nessun tocco (Ferma da notifica o tile): si annuncia.
        assertTrue(StatusAnnounce.announceAfterEnabledChange(null, now))
        // Tocco appena fatto o entro la finestra (confine incluso): no.
        assertFalse(StatusAnnounce.announceAfterEnabledChange(now, now))
        assertFalse(StatusAnnounce.announceAfterEnabledChange(now - 300L, now))
        assertFalse(
            StatusAnnounce.announceAfterEnabledChange(now - StatusAnnounce.TOGGLE_ENABLED_WINDOW_MS, now)
        )
        // Tocco vecchio (avvio negato e cambio arrivato da altrove): si annuncia.
        assertTrue(
            StatusAnnounce.announceAfterEnabledChange(now - StatusAnnounce.TOGGLE_ENABLED_WINDOW_MS - 1L, now)
        )
        // Istante nel futuro (orologio incoerente): si annuncia, nel dubbio.
        assertTrue(StatusAnnounce.announceAfterEnabledChange(now + 1L, now))
    }

    @Test
    fun `attesa dell'annuncio enabled breve ma non immediata`() {
        assertTrue(StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS in 300L..1500L)
    }

    @Test
    fun `testo vuoto o solo simbolo e orario`() {
        assertEquals("", StatusAnnounce.cleaned(""))
        assertEquals("", StatusAnnounce.cleaned("● [12:34:56]"))
        assertEquals("Attivo", StatusAnnounce.cleaned("  ●  Attivo  "))
    }
}
