package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Chiedi alla connessione» per dispositivo (Piano N° 25): armamento, cancello, risposte, scadenza. */
class AskOnConnectPolicyTest {

    private val armed = AskEpisode(AskPhase.ARMED, episodeId = 7L)
    private val presented = AskEpisode(AskPhase.PRESENTED, episodeId = 7L, presentedAtMs = 10_000L)
    private val declined = AskEpisode(AskPhase.DECLINED, episodeId = 7L, presentedAtMs = 10_000L)

    @Test
    fun `timeout di 120 secondi`() {
        assertEquals(120_000L, AskOnConnectPolicy.TIMEOUT_MS)
    }

    @Test
    fun `arm - solo opt-in acceso e dispositivo attivo`() {
        assertEquals(AskEpisode(AskPhase.ARMED, 7L), AskOnConnectPolicy.arm(true, true, 7L))
        for ((ask, enabled) in listOf(false to true, true to false, false to false)) {
            assertEquals("$ask $enabled", AskEpisode(), AskOnConnectPolicy.arm(ask, enabled, 7L))
        }
    }

    @Test
    fun `onConnect - secondo dispositivo non attivo non tocca episodio di A, in ogni fase`() {
        // A attivo con episodio armato, presentato o rifiutato; B si collega ma non è attivo:
        // mai sostituzione, con o senza opt-in, anche durante un lampo di A.
        for (ep in listOf(armed, presented, declined)) {
            for (blip in listOf(false, true)) {
                assertEquals(
                    "$ep blip=$blip opt-in", AskConnect.DEFER,
                    AskOnConnectPolicy.onConnect(
                        sameDevice = false, newIsActive = false, blipPending = blip,
                        askEnabled = true, deviceEnabled = true,
                    ),
                )
                for ((ask, enabled) in listOf(false to true, true to false, false to false)) {
                    assertEquals(
                        "$ep blip=$blip $ask $enabled", AskConnect.IGNORE,
                        AskOnConnectPolicy.onConnect(
                            sameDevice = false, newIsActive = false, blipPending = blip,
                            askEnabled = ask, deviceEnabled = enabled,
                        ),
                    )
                }
            }
            // L'episodio di A resta quello che decide sul dispositivo attivo A.
            assertEquals(
                "$ep cancello su A",
                when (ep.phase) {
                    AskPhase.ARMED -> AskGate.PRESENT
                    AskPhase.PRESENTED -> AskGate.WAIT
                    else -> AskGate.SUPPRESSED
                },
                AskOnConnectPolicy.gate(ep, true, true, true, 20_000L),
            )
        }
    }

    @Test
    fun `scenario - A rifiutato, B si collega non attivo, su A non parte nulla`() {
        // «Non ora» su A, poi B (opt-in o no) si collega mentre A resta attivo: episodio di A
        // conservato, cancello ancora soppresso su A; B opt-in resta in attesa.
        var ep = AskOnConnectPolicy.presented(armed, 10_000L)
        ep = AskOnConnectPolicy.answer(ep, 7L, play = false)!!
        assertEquals(
            AskConnect.DEFER,
            AskOnConnectPolicy.onConnect(false, newIsActive = false, blipPending = false, true, true),
        )
        assertEquals(declined, ep)
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(ep, true, true, true, 30_000L))
        assertEquals(
            AskConnect.IGNORE,
            AskOnConnectPolicy.onConnect(false, newIsActive = false, blipPending = false, false, true),
        )
        assertEquals(declined, ep)
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(ep, true, true, true, 30_000L))
    }

    @Test
    fun `scenario - B opt-in non attivo poi attivo per instradamento, domanda prima dell avvio`() {
        // B collegato mentre A era attivo (DEFER), A rifiutato; instradamento su B già
        // collegata senza nuova connessione: episodio di A chiuso dal cambio instradamento,
        // attesa di B armata e domanda presentata al cancello invece dell'avvio.
        assertEquals(
            AskConnect.DEFER,
            AskOnConnectPolicy.onConnect(false, newIsActive = false, blipPending = false, true, true),
        )
        assertEquals(
            AskDetach.CLOSE,
            AskOnConnectPolicy.detach(declined, true, false, false, 0L, 50_000L),
        )
        assertEquals(
            AskActivation.ARM,
            AskOnConnectPolicy.onActive(true, AskEpisode(), sameDevice = false, true, true),
        )
        val epB = AskOnConnectPolicy.arm(askEnabled = true, deviceEnabled = true, episodeId = 8L)
        assertEquals(AskGate.PRESENT, AskOnConnectPolicy.gate(epB, true, true, true, 50_000L))
        // Opt-in spento o dispositivo disattivato mentre B aspettava: attesa consumata, avvio
        // come sempre sul nuovo attivo.
        for ((ask, enabled) in listOf(false to true, true to false, false to false)) {
            assertEquals(
                "$ask $enabled", AskActivation.DISCARD,
                AskOnConnectPolicy.onActive(true, AskEpisode(), sameDevice = false, ask, enabled),
            )
        }
        assertEquals(AskGate.START, AskOnConnectPolicy.gate(AskEpisode(), true, false, true, 50_000L))
    }

    @Test
    fun `onActive - attesa conservata durante lampo di A, armata alla sua chiusura`() {
        // A sparisce (lampo) e l'instradamento cade su B in attesa: niente domanda né avvio su
        // B finché A può tornare; scaduto il lampo l'episodio di A si chiude e B si arma anche
        // senza un nuovo cambio di dispositivo attivo.
        for (ep in listOf(armed, presented, declined)) {
            assertEquals(
                "$ep", AskActivation.WAIT,
                AskOnConnectPolicy.onActive(true, ep, sameDevice = false, true, true),
            )
        }
        assertEquals(
            AskActivation.ARM,
            AskOnConnectPolicy.onActive(true, AskEpisode(), sameDevice = false, true, true),
        )
        // Nessuna attesa o episodio già del dispositivo attivo: niente da armare.
        assertEquals(
            AskActivation.NONE,
            AskOnConnectPolicy.onActive(false, AskEpisode(), sameDevice = false, true, true),
        )
        assertEquals(
            AskActivation.DISCARD,
            AskOnConnectPolicy.onActive(true, presented, sameDevice = true, true, true),
        )
    }

    @Test
    fun `onConnect - B attivo sostituisce A non piu attivo, con e senza opt-in`() {
        // B si collega ed è subito attivo (A non lo è più): sostituisce in ogni fase di A.
        for (blip in listOf(false, true)) {
            assertEquals(
                "blip=$blip opt-in", AskConnect.ARM,
                AskOnConnectPolicy.onConnect(false, newIsActive = true, blipPending = blip, true, true),
            )
            for ((ask, enabled) in listOf(false to true, true to false, false to false)) {
                assertEquals(
                    "blip=$blip $ask $enabled", AskConnect.CLEAR,
                    AskOnConnectPolicy.onConnect(false, newIsActive = true, blipPending = blip, ask, enabled),
                )
            }
        }
    }

    @Test
    fun `onConnect - stesso dispositivo, lampo conserva e connessione vera riarma`() {
        // Ritorno entro il lampo, attivo o non ancora instradato: episodio com'era.
        for (active in listOf(true, false)) {
            assertEquals(
                "lampo attivo=$active", AskConnect.KEEP,
                AskOnConnectPolicy.onConnect(true, newIsActive = active, blipPending = true, true, true),
            )
            // Opt-in spento o dispositivo disattivato durante il lampo: si chiude, avvio normale.
            assertEquals(
                "lampo spento attivo=$active", AskConnect.CLEAR,
                AskOnConnectPolicy.onConnect(true, newIsActive = active, blipPending = true, false, true),
            )
        }
        // Connessione vera dello stesso dispositivo attivo, fuori dal lampo: nuovo episodio.
        assertEquals(
            AskConnect.ARM,
            AskOnConnectPolicy.onConnect(true, newIsActive = true, blipPending = false, true, true),
        )
        assertEquals(
            AskConnect.CLEAR,
            AskOnConnectPolicy.onConnect(true, newIsActive = true, blipPending = false, false, true),
        )
        // Stesso dispositivo non attivo fuori dal lampo (secondo profilo): episodio conservato.
        assertEquals(
            AskConnect.KEEP,
            AskOnConnectPolicy.onConnect(true, newIsActive = false, blipPending = false, true, true),
        )
    }

    @Test
    fun `optInOffClears - spento sul dispositivo attivo chiude subito, in ogni fase`() {
        for (ep in listOf(armed, presented, declined)) {
            assertTrue("$ep", AskOnConnectPolicy.optInOffClears(ep, sameDevice = true, askEnabledNow = false))
            assertFalse("$ep acceso", AskOnConnectPolicy.optInOffClears(ep, true, askEnabledNow = true))
            // Durante un lampo non è attivo: decide il ritorno o la scadenza, non lo spegnimento.
            assertFalse("$ep lampo", AskOnConnectPolicy.optInOffClears(ep, false, askEnabledNow = false))
        }
        assertFalse(AskOnConnectPolicy.optInOffClears(AskEpisode(), true, askEnabledNow = false))
    }

    @Test
    fun `gate - nessun episodio si avvia come sempre, anche se sta partendo`() {
        for (same in listOf(true, false)) for (ask in listOf(true, false)) for (stopped in listOf(true, false)) {
            assertEquals(
                "$same $ask $stopped", AskGate.START,
                AskOnConnectPolicy.gate(AskEpisode(), same, ask, stopped, 0L),
            )
        }
    }

    @Test
    fun `gate - armato e fermo presenta, in partenza rimanda`() {
        assertEquals(AskGate.PRESENT, AskOnConnectPolicy.gate(armed, true, true, true, 0L))
        assertEquals(AskGate.DEFER, AskOnConnectPolicy.gate(armed, true, true, false, 0L))
    }

    @Test
    fun `gate - dispositivo diverso o opzione spenta chiude e avvia, in ogni fase`() {
        for (ep in listOf(armed, presented, declined)) {
            assertEquals("$ep diverso", AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, false, true, true, 0L))
            assertEquals("$ep spenta", AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, true, false, true, 0L))
            // Anche mentre la musica sta partendo: l'episodio non riguarda più questo avvio.
            assertEquals("$ep diverso partenza", AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, false, true, false, 0L))
            assertEquals("$ep spenta partenza", AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, true, false, false, 0L))
        }
    }

    @Test
    fun `gate - presentato aspetta, scaduto sopprime, rifiutato sopprime`() {
        assertEquals(AskGate.WAIT, AskOnConnectPolicy.gate(presented, true, true, true, 10_000L))
        assertEquals(
            AskGate.WAIT,
            AskOnConnectPolicy.gate(presented, true, true, true, 10_000L + AskOnConnectPolicy.TIMEOUT_MS - 1),
        )
        assertEquals(
            AskGate.SUPPRESSED,
            AskOnConnectPolicy.gate(presented, true, true, true, 10_000L + AskOnConnectPolicy.TIMEOUT_MS),
        )
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(declined, true, true, true, 999_999L))
    }

    @Test
    fun `gate - presentato o rifiutato con musica in partenza rimanda`() {
        assertEquals(AskGate.DEFER, AskOnConnectPolicy.gate(presented, true, true, false, 20_000L))
        assertEquals(AskGate.DEFER, AskOnConnectPolicy.gate(declined, true, true, false, 20_000L))
        // Scaduto ma in partenza: prima si vede se parte da sola, poi sopprime.
        assertEquals(
            AskGate.DEFER,
            AskOnConnectPolicy.gate(presented, true, true, false, 10_000L + AskOnConnectPolicy.TIMEOUT_MS),
        )
    }

    @Test
    fun `presented - solo da armato, con ora di presentazione`() {
        assertEquals(presented, AskOnConnectPolicy.presented(armed, 10_000L))
        for (ep in listOf(AskEpisode(), presented, declined)) {
            assertEquals("$ep", ep, AskOnConnectPolicy.presented(ep, 99_000L))
        }
    }

    @Test
    fun `answer - avvia chiude, non ora rifiuta, stesso episodio`() {
        assertEquals(AskEpisode(), AskOnConnectPolicy.answer(presented, 7L, play = true))
        assertEquals(declined, AskOnConnectPolicy.answer(presented, 7L, play = false))
    }

    @Test
    fun `answer - episodio vecchio o non presentato si ignora`() {
        for (play in listOf(true, false)) {
            assertNull(AskOnConnectPolicy.answer(presented, 6L, play))
            assertNull(AskOnConnectPolicy.answer(presented, 8L, play))
            assertNull(AskOnConnectPolicy.answer(armed, 7L, play))
            assertNull(AskOnConnectPolicy.answer(declined, 7L, play))
            assertNull(AskOnConnectPolicy.answer(AskEpisode(), 0L, play))
        }
    }

    @Test
    fun `declined - presentazione impossibile da armato o presentato, altre fasi invariate`() {
        assertEquals(AskEpisode(AskPhase.DECLINED, 7L), AskOnConnectPolicy.declined(armed))
        assertEquals(declined, AskOnConnectPolicy.declined(presented))
        assertEquals(AskEpisode(), AskOnConnectPolicy.declined(AskEpisode()))
        assertEquals(declined, AskOnConnectPolicy.declined(declined))
    }

    @Test
    fun `expire - solo presentato e solo a scadenza raggiunta`() {
        assertEquals(presented, AskOnConnectPolicy.expire(presented, 10_000L))
        assertEquals(
            presented,
            AskOnConnectPolicy.expire(presented, 10_000L + AskOnConnectPolicy.TIMEOUT_MS - 1),
        )
        assertEquals(
            declined,
            AskOnConnectPolicy.expire(presented, 10_000L + AskOnConnectPolicy.TIMEOUT_MS),
        )
        assertEquals(declined, AskOnConnectPolicy.expire(presented, 999_999L))
        // Orologio indietro rispetto alla presentazione: non è scaduto.
        assertEquals(presented, AskOnConnectPolicy.expire(presented, 5_000L))
        assertFalse(AskOnConnectPolicy.isExpired(presented, 5_000L))
        for (ep in listOf(AskEpisode(), armed, declined)) {
            assertEquals("$ep", ep, AskOnConnectPolicy.expire(ep, 999_999L))
            assertFalse("$ep", AskOnConnectPolicy.isExpired(ep, 999_999L))
        }
    }

    @Test
    fun `askHold - solo presentato e rifiutato, armato segue la cadenza normale`() {
        assertFalse(AskOnConnectPolicy.askHold(AskEpisode()))
        assertFalse(AskOnConnectPolicy.askHold(armed))
        assertTrue(AskOnConnectPolicy.askHold(presented))
        assertTrue(AskOnConnectPolicy.askHold(declined))
    }

    @Test
    fun `detach - sparito a evento recente aspetta il lampo, in ogni fase`() {
        for (ep in listOf(armed, presented, declined)) {
            // Rimozione/noisy adesso: episodio conservato, anche dopo un «Non ora».
            assertEquals(
                "$ep", AskDetach.WAIT_BLIP,
                AskOnConnectPolicy.detach(ep, true, false, false, 50_000L, 50_000L),
            )
            assertEquals(
                "$ep entro finestra", AskDetach.WAIT_BLIP,
                AskOnConnectPolicy.detach(
                    ep, true, false, false, 50_000L, 50_000L + ConnectGrace.RECONNECT_BLIP_MS - 1,
                ),
            )
            // Lampo già in corso: si continua ad aspettare, la scadenza non si ricalcola qui.
            assertEquals(
                "$ep lampo in corso", AskDetach.WAIT_BLIP,
                AskOnConnectPolicy.detach(ep, false, false, true, 50_000L, 99_000L),
            )
        }
    }

    @Test
    fun `detach - cambio instradamento senza evento recente chiude subito`() {
        for (ep in listOf(armed, presented, declined)) {
            // Audio spostato su altoparlante/altro già collegato: nessun evento, o evento vecchio.
            assertEquals(
                "$ep nessun evento", AskDetach.CLOSE,
                AskOnConnectPolicy.detach(ep, true, false, false, 0L, 50_000L),
            )
            assertEquals(
                "$ep evento a fine finestra", AskDetach.CLOSE,
                AskOnConnectPolicy.detach(
                    ep, true, false, false, 50_000L, 50_000L + ConnectGrace.RECONNECT_BLIP_MS,
                ),
            )
            assertEquals(
                "$ep evento vecchio", AskDetach.CLOSE,
                AskOnConnectPolicy.detach(ep, true, false, false, 10_000L, 50_000L),
            )
        }
    }

    @Test
    fun `detach - ancora lui o mai stato lui resta, nessun episodio resta`() {
        for (ep in listOf(armed, presented, declined)) {
            assertEquals("$ep lui", AskDetach.KEEP, AskOnConnectPolicy.detach(ep, true, true, false, 50_000L, 50_000L))
            assertEquals("$ep tornato", AskDetach.KEEP, AskOnConnectPolicy.detach(ep, false, true, true, 50_000L, 52_000L))
            // Armato per un dispositivo non attivo: decide il cancello, non il distacco.
            assertEquals("$ep mai lui", AskDetach.KEEP, AskOnConnectPolicy.detach(ep, false, false, false, 50_000L, 50_000L))
        }
        assertEquals(
            AskDetach.KEEP,
            AskOnConnectPolicy.detach(AskEpisode(), true, false, false, 50_000L, 50_000L),
        )
    }

    @Test
    fun `gate - durante il lampo non avvia altrove e non chiude, in ogni fase`() {
        for (ep in listOf(armed, presented, declined)) {
            assertEquals(
                "$ep", AskGate.WAIT,
                AskOnConnectPolicy.gate(ep, false, true, true, 52_000L, blipPending = true),
            )
            // Anche con l'opt-in dell'uscita di ripiego spento: decide la fine del lampo.
            assertEquals(
                "$ep ripiego senza ask", AskGate.WAIT,
                AskOnConnectPolicy.gate(ep, false, false, true, 52_000L, blipPending = true),
            )
            // Fuori dal lampo lo stesso cambio chiude e avvia (cambio instradamento).
            assertEquals(
                "$ep fuori lampo", AskGate.CLEAR_START,
                AskOnConnectPolicy.gate(ep, false, true, true, 52_000L, blipPending = false),
            )
        }
        // Tornato lui durante il lampo: cancello normale, fase conservata.
        assertEquals(AskGate.PRESENT, AskOnConnectPolicy.gate(armed, true, true, true, 52_000L, blipPending = true))
        assertEquals(AskGate.WAIT, AskOnConnectPolicy.gate(presented, true, true, true, 52_000L, blipPending = true))
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(declined, true, true, true, 52_000L, blipPending = true))
    }

    @Test
    fun `lampo intero - non ora conservato, scadenza originale, poi sopprime`() {
        // Presentata a 10 s, «Non ora», rimozione a 20 s, ricollegamento entro 5 s: resta rifiutato.
        var ep = AskOnConnectPolicy.presented(armed, 10_000L)
        ep = AskOnConnectPolicy.answer(ep, 7L, play = false)!!
        assertEquals(AskDetach.WAIT_BLIP, AskOnConnectPolicy.detach(ep, true, false, false, 20_000L, 20_000L))
        assertEquals(AskGate.WAIT, AskOnConnectPolicy.gate(ep, false, true, true, 22_000L, blipPending = true))
        assertEquals(AskDetach.KEEP, AskOnConnectPolicy.detach(ep, false, true, true, 20_000L, 24_000L))
        assertEquals(declined, ep)
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(ep, true, true, true, 24_000L))
        // Presentata senza risposta: il lampo non allunga la scadenza originale.
        val shown = AskOnConnectPolicy.presented(armed, 10_000L)
        assertEquals(AskDetach.WAIT_BLIP, AskOnConnectPolicy.detach(shown, true, false, false, 20_000L, 20_000L))
        assertFalse(AskOnConnectPolicy.isExpired(shown, 10_000L + AskOnConnectPolicy.TIMEOUT_MS - 1))
        assertTrue(AskOnConnectPolicy.isExpired(shown, 10_000L + AskOnConnectPolicy.TIMEOUT_MS))
    }

    @Test
    fun `askHold - durante il lampo anche da armato, senza episodio no`() {
        assertTrue(AskOnConnectPolicy.askHold(armed, blipPending = true))
        assertTrue(AskOnConnectPolicy.askHold(presented, blipPending = true))
        assertTrue(AskOnConnectPolicy.askHold(declined, blipPending = true))
        assertFalse(AskOnConnectPolicy.askHold(AskEpisode(), blipPending = true))
        assertFalse(AskOnConnectPolicy.askHold(armed, blipPending = false))
    }

    @Test
    fun `ritorno silenzioso a scadenza lampo - ricontrollo in ogni fase, stato e wake coerenti`() {
        // Instradamento tornato su di lui senza eventi, scoperto solo alla scadenza del lampo:
        // l'attesa è cancellata ma i periodici erano fermi, quindi un ricontrollo immediato.
        // Il controllo poi presenta (ARMED, wake tenuto: askHold falso), rimette l'attesa
        // (PRESENTED) o il «Non ora» (DECLINED), con askHold vero e wake rilasciabile.
        val expected = listOf(
            Triple(armed, AskGate.PRESENT, false),
            Triple(presented, AskGate.WAIT, true),
            Triple(declined, AskGate.SUPPRESSED, true),
        )
        for ((ep, gate, hold) in expected) {
            assertTrue(
                "$ep", AskOnConnectPolicy.recheckOnBlipReturn(ep, true, enabled = true, attemptInProgress = false),
            )
            assertEquals("$ep cancello", gate, AskOnConnectPolicy.gate(ep, true, true, true, 20_000L))
            assertEquals("$ep askHold", hold, AskOnConnectPolicy.askHold(ep, blipPending = false))
            // Servizio fermo o tentativo in corso: niente ricontrollo postato.
            assertFalse(
                "$ep fermo", AskOnConnectPolicy.recheckOnBlipReturn(ep, true, enabled = false, attemptInProgress = false),
            )
            assertFalse(
                "$ep tentativo", AskOnConnectPolicy.recheckOnBlipReturn(ep, true, enabled = true, attemptInProgress = true),
            )
            // Dispositivo diverso: ha già deciso la rilettura (chiusura col suo ricontrollo).
            assertFalse(
                "$ep diverso", AskOnConnectPolicy.recheckOnBlipReturn(ep, false, enabled = true, attemptInProgress = false),
            )
        }
        // Nessun episodio rimasto (chiuso o sostituito nella rilettura): niente secondo controllo.
        assertFalse(
            AskOnConnectPolicy.recheckOnBlipReturn(AskEpisode(), true, enabled = true, attemptInProgress = false),
        )
    }

    @Test
    fun `episodio intero - arma, presenta una volta, non ora sopprime finche collegato`() {
        var ep = AskOnConnectPolicy.arm(askEnabled = true, deviceEnabled = true, episodeId = 1L)
        assertEquals(AskGate.PRESENT, AskOnConnectPolicy.gate(ep, true, true, true, 1_000L))
        ep = AskOnConnectPolicy.presented(ep, 1_000L)
        // Secondo controllo: non si ripresenta.
        assertEquals(AskGate.WAIT, AskOnConnectPolicy.gate(ep, true, true, true, 2_000L))
        ep = AskOnConnectPolicy.answer(ep, 1L, play = false)!!
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(ep, true, true, true, 3_000L))
        assertEquals(AskGate.SUPPRESSED, AskOnConnectPolicy.gate(ep, true, true, true, 3_600_000L))
        // Uscite: dispositivo diverso o opzione spenta chiudono e avviano.
        assertEquals(AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, false, true, true, 3_600_000L))
        assertEquals(AskGate.CLEAR_START, AskOnConnectPolicy.gate(ep, true, false, true, 3_600_000L))
    }

    @Test
    fun `apri app - solo un pacchetto valido`() {
        org.junit.Assert.assertEquals("com.spotify.music", AskOnConnectPolicy.openPackage("com.spotify.music"))
        org.junit.Assert.assertNull(AskOnConnectPolicy.openPackage(null))
        org.junit.Assert.assertNull(AskOnConnectPolicy.openPackage(""))
        org.junit.Assert.assertNull(AskOnConnectPolicy.openPackage("@default_music_app"))
        org.junit.Assert.assertNull(AskOnConnectPolicy.openPackage("non un pacchetto"))
    }
}
