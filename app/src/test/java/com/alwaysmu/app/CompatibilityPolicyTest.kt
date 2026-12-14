package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Controllo di compatibilità in sola lettura (Piano N° 21, Fase A): matrice
 * S N R B K L Q U per flavor, accesso e opt-in, sintesi senza punteggi, codec
 * `AMCOMP1` fail-closed e staleness per versione. Dichiarato o presente ora
 * non è mai «provato».
 */
class CompatibilityPolicyTest {

    private fun input(
        completa: Boolean = true,
        notificationAccess: Boolean = true,
        sessionStates: List<Int>? = emptyList(),
        notificationPlayPresent: Boolean? = false,
        browserDeclared: Boolean = false,
        mediaButtonDeclared: Boolean = false,
        launcherDeclared: Boolean = true,
        emptySearchDeclared: Boolean = false,
        emptySearchOptIn: Boolean = false,
        installedDetected: Boolean = true,
    ) = CompatibilityProbeInput(
        completa = completa,
        notificationAccess = notificationAccess,
        sessionStates = sessionStates,
        notificationPlayPresent = notificationPlayPresent,
        browserDeclared = browserDeclared,
        mediaButtonDeclared = mediaButtonDeclared,
        launcherDeclared = launcherDeclared,
        emptySearchDeclared = emptySearchDeclared,
        emptySearchOptIn = emptySearchOptIn,
        installedDetected = installedDetected,
    )

    private fun row(
        input: CompatibilityProbeInput,
        method: CompatibilityMethod,
    ): CompatibilityRow = CompatibilityPolicy.rows(input).first { it.method == method }

    private fun check(
        pkg: String = "com.esempio.app",
        epochMs: Long = 1_700_000_000_000L,
        completa: Boolean = true,
        versionCode: Long = 42L,
        rows: List<CompatibilityRow> = CompatibilityPolicy.rows(input()),
    ) = CompatibilityCheck(pkg, epochMs, completa, versionCode, rows)

    // ---------- Matrice righe ----------

    @Test
    fun `ordine righe S N R B K L Q U`() {
        assertEquals(
            listOf('S', 'N', 'R', 'B', 'K', 'L', 'Q', 'U'),
            CompatibilityPolicy.rows(input()).map { it.method.code },
        )
    }

    @Test
    fun `sessione completa con accesso presente con stato o assente`() {
        val presente = row(
            input(sessionStates = listOf(PlaybackPhases.STATE_PAUSED)),
            CompatibilityMethod.SESSION,
        )
        assertEquals(CompatibilityOutcome.PRESENTE_ORA, presente.outcome)
        assertEquals(CompatibilityDetail.SESSIONE_PAUSA, presente.detail)
        val assente = row(input(sessionStates = emptyList()), CompatibilityMethod.SESSION)
        assertEquals(CompatibilityOutcome.ASSENTE_ORA, assente.outcome)
        assertEquals(CompatibilityDetail.NESSUNA_SESSIONE, assente.detail)
        // Più sessioni: vince la riproduzione, solo codice di stato.
        val multi = row(
            input(
                sessionStates = listOf(
                    PlaybackPhases.STATE_STOPPED,
                    PlaybackPhases.STATE_PLAYING,
                    PlaybackPhases.STATE_PAUSED,
                ),
            ),
            CompatibilityMethod.SESSION,
        )
        assertEquals(CompatibilityDetail.SESSIONE_RIPRODUZIONE, multi.detail)
    }

    @Test
    fun `sessione completa senza accesso permesso mancante`() {
        val r = row(
            input(notificationAccess = false, sessionStates = null),
            CompatibilityMethod.SESSION,
        )
        assertEquals(CompatibilityOutcome.PERMESSO_MANCANTE, r.outcome)
        assertEquals(CompatibilityDetail.ACCESSO_NOTIFICHE_MANCANTE, r.detail)
    }

    @Test
    fun `sessione standard non verificabile mai assente`() {
        // Anche se arrivassero stati, nella standard non si guardano.
        for (states in listOf<List<Int>?>(null, emptyList(), listOf(PlaybackPhases.STATE_PLAYING))) {
            val r = row(
                input(completa = false, notificationAccess = false, sessionStates = states),
                CompatibilityMethod.SESSION,
            )
            assertEquals(CompatibilityOutcome.NON_VERIFICABILE, r.outcome)
            assertEquals(CompatibilityDetail.STANDARD_SENZA_ACCESSO, r.detail)
        }
    }

    @Test
    fun `Play dalla notifica senza opzione - completa con accesso guarda la notifica`() {
        val presente = row(input(notificationPlayPresent = true), CompatibilityMethod.NOTIFICATION)
        assertEquals(CompatibilityOutcome.PRESENTE_ORA, presente.outcome)
        assertEquals(CompatibilityDetail.PLAY_UNICO_PRESENTE, presente.detail)
        val assente = row(input(notificationPlayPresent = false), CompatibilityMethod.NOTIFICATION)
        assertEquals(CompatibilityOutcome.ASSENTE_ORA, assente.outcome)
        assertEquals(CompatibilityDetail.NESSUN_PLAY_UNICO, assente.detail)
        val senzaAccesso = row(
            input(notificationAccess = false, notificationPlayPresent = null), CompatibilityMethod.NOTIFICATION,
        )
        assertEquals(CompatibilityOutcome.PERMESSO_MANCANTE, senzaAccesso.outcome)
        assertEquals(CompatibilityDetail.ACCESSO_NOTIFICHE_MANCANTE, senzaAccesso.detail)
        // Mai «opzione spenta» per N: l'opzione per app non esiste più.
        for (access in listOf(false, true)) for (present in listOf(null, false, true)) {
            val r = row(input(notificationAccess = access, notificationPlayPresent = present), CompatibilityMethod.NOTIFICATION)
            assertTrue(r.outcome != CompatibilityOutcome.OPT_IN_SPENTO)
            assertTrue(r.detail != CompatibilityDetail.NOTIFICHE_NON_GUARDATE)
        }
    }

    @Test
    fun `notifica standard non applicabile mai guardata`() {
        val r = row(
            input(completa = false, notificationAccess = false, notificationPlayPresent = true),
            CompatibilityMethod.NOTIFICATION,
        )
        assertEquals(CompatibilityOutcome.NON_APPLICABILE, r.outcome)
        assertEquals(CompatibilityDetail.SOLO_COMPLETA, r.detail)
    }

    @Test
    fun `ripresa tasto apertura dichiarati o no`() {
        val dichiarati = CompatibilityPolicy.rows(
            input(browserDeclared = true, mediaButtonDeclared = true, launcherDeclared = true),
        )
        assertEquals(
            CompatibilityOutcome.DICHIARATO,
            dichiarati.first { it.method == CompatibilityMethod.BROWSER }.outcome,
        )
        assertEquals(
            CompatibilityOutcome.DICHIARATO,
            dichiarati.first { it.method == CompatibilityMethod.APP_BUTTON }.outcome,
        )
        assertEquals(
            CompatibilityOutcome.DICHIARATO,
            dichiarati.first { it.method == CompatibilityMethod.LAUNCH }.outcome,
        )
        val no = CompatibilityPolicy.rows(
            input(browserDeclared = false, mediaButtonDeclared = false, launcherDeclared = false),
        )
        assertEquals(
            CompatibilityOutcome.NON_DICHIARATO,
            no.first { it.method == CompatibilityMethod.BROWSER }.outcome,
        )
        assertEquals(
            CompatibilityOutcome.NON_DICHIARATO,
            no.first { it.method == CompatibilityMethod.APP_BUTTON }.outcome,
        )
        val launch = no.first { it.method == CompatibilityMethod.LAUNCH }
        assertEquals(CompatibilityOutcome.NON_DICHIARATO, launch.outcome)
        // Senza icona nel launcher, non «non installata».
        assertEquals(CompatibilityDetail.SENZA_ICONA_LAUNCHER, launch.detail)
    }

    @Test
    fun `tasto di sistema sempre possibile esito non garantito`() {
        for (completa in listOf(false, true)) {
            val r = row(input(completa = completa), CompatibilityMethod.SYSTEM_KEY)
            assertEquals(CompatibilityOutcome.SEMPRE_POSSIBILE, r.outcome)
            assertEquals(CompatibilityDetail.INVIABILE_NON_GARANTITO, r.detail)
        }
    }

    @Test
    fun `ricerca vuota dichiarata con dettaglio opt-in`() {
        val acceso = row(
            input(emptySearchDeclared = true, emptySearchOptIn = true),
            CompatibilityMethod.EMPTY_SEARCH,
        )
        assertEquals(CompatibilityOutcome.DICHIARATO, acceso.outcome)
        assertEquals(CompatibilityDetail.OPT_IN_ACCESO, acceso.detail)
        val spento = row(
            input(emptySearchDeclared = true, emptySearchOptIn = false),
            CompatibilityMethod.EMPTY_SEARCH,
        )
        assertEquals(CompatibilityOutcome.DICHIARATO, spento.outcome)
        assertEquals(CompatibilityDetail.OPT_IN_SPENTO, spento.detail)
        val nonDichiarata = row(
            input(emptySearchDeclared = false, emptySearchOptIn = true),
            CompatibilityMethod.EMPTY_SEARCH,
        )
        assertEquals(CompatibilityOutcome.NON_DICHIARATO, nonDichiarata.outcome)
        assertEquals(CompatibilityDetail.OPT_IN_ACCESO, nonDichiarata.detail)
    }

    @Test
    fun `predefinita senza launcher L non R e B validi`() {
        // Risolta senza icona: ripresa e tasto diretto restano dichiarati,
        // apertura no, ricerca vuota dichiarata ma non usabile senza launcher.
        val rows = CompatibilityPolicy.rows(
            input(
                browserDeclared = true,
                mediaButtonDeclared = true,
                launcherDeclared = false,
                emptySearchDeclared = true,
                emptySearchOptIn = true,
            ),
        )
        fun outcome(method: CompatibilityMethod) = rows.first { it.method == method }.outcome
        assertEquals(CompatibilityOutcome.DICHIARATO, outcome(CompatibilityMethod.BROWSER))
        assertEquals(CompatibilityOutcome.DICHIARATO, outcome(CompatibilityMethod.APP_BUTTON))
        assertEquals(CompatibilityOutcome.NON_DICHIARATO, outcome(CompatibilityMethod.LAUNCH))
        val search = rows.first { it.method == CompatibilityMethod.EMPTY_SEARCH }
        assertEquals(CompatibilityOutcome.DICHIARATO, search.outcome)
        assertEquals(CompatibilityDetail.OPT_IN_ACCESO_SENZA_LAUNCHER, search.detail)
        assertEquals(
            CompatibilitySynthesis.DICHIARA_SENZA_APERTURA_SENZA_LAUNCHER,
            CompatibilityPolicy.synthesis(rows, installedDetected = true),
        )
    }

    // ---------- Sintesi ----------

    @Test
    fun `sintesi dichiara modi senza aprirla`() {
        for (declared in listOf(
            input(browserDeclared = true),
            input(mediaButtonDeclared = true),
            input(sessionStates = listOf(PlaybackPhases.STATE_PAUSED)),
            input(notificationPlayPresent = true),
        )) {
            assertEquals(
                CompatibilitySynthesis.DICHIARA_SENZA_APERTURA,
                CompatibilityPolicy.synthesis(
                    CompatibilityPolicy.rows(declared), installedDetected = true,
                ),
            )
        }
    }

    @Test
    fun `sintesi nessun comando dichiarato restano tasto sistema e apertura`() {
        // Completa con accesso e opt-in: S e N assenti ora, R e B non
        // dichiarati. Il tasto di sistema sempre possibile non basta da solo
        // per «dichiara modi senza aprirla».
        assertEquals(
            CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(input()), installedDetected = true,
            ),
        )
        // Ricerca vuota dichiarata con opt-in acceso: si aggiunge, ma può
        // aprire l'app, quindi non è un modo senza apertura.
        assertEquals(
            CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_CON_RICERCA_VUOTA,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(
                    input(emptySearchDeclared = true, emptySearchOptIn = true),
                ),
                installedDetected = true,
            ),
        )
        // Senza launcher resta solo il tasto di sistema.
        assertEquals(
            CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_SENZA_LAUNCHER,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(input(launcherDeclared = false)),
                installedDetected = true,
            ),
        )
    }

    @Test
    fun `sintesi non verificabile in standard permesso o opt-in spento`() {
        assertEquals(
            CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(
                    input(completa = false, notificationAccess = false, sessionStates = null),
                ),
                installedDetected = true,
            ),
        )
        assertEquals(
            CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(
                    input(notificationAccess = false, sessionStates = null),
                ),
                installedDetected = true,
            ),
        )
        // Completa con accesso concesso: N non rende la sintesi «non verificabile».
        assertEquals(
            CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA,
            CompatibilityPolicy.synthesis(CompatibilityPolicy.rows(input()), installedDetected = true),
        )
    }

    @Test
    fun `sintesi non risulta installata o avviabile`() {
        assertEquals(
            CompatibilitySynthesis.NON_RILEVATA,
            CompatibilityPolicy.synthesis(
                CompatibilityPolicy.rows(
                    input(browserDeclared = true, installedDetected = false),
                ),
                installedDetected = false,
            ),
        )
    }

    // ---------- Codec ----------

    @Test
    fun `codec roundtrip formato AMCOMP1`() {
        val rows = CompatibilityPolicy.rows(
            input(
                sessionStates = listOf(PlaybackPhases.STATE_PAUSED),
                notificationPlayPresent = true,
                browserDeclared = true,
                emptySearchDeclared = true,
                emptySearchOptIn = true,
            ),
        )
        val original = check(rows = rows)
        val raw = CompatibilityChecksCodec.write(listOf(original))
        assertTrue(raw.startsWith("AMCOMP1\ncom.esempio.app;1700000000000;C;42;S=PRE.SPA,"))
        assertTrue(raw.contains("N=PRE.PUP"))
        assertTrue(raw.contains("Q=DIC.OAC"))
        assertEquals(listOf(original), CompatibilityChecksCodec.parse(raw))
        // Un controllo salvato da una versione con l'opzione per app (N=OPT.NNG) si legge ancora.
        val old = CompatibilityChecksCodec.parse(raw.replace("N=PRE.PUP", "N=OPT.NNG")).single()
        val oldN = old.rows.first { it.method == CompatibilityMethod.NOTIFICATION }
        assertEquals(CompatibilityOutcome.OPT_IN_SPENTO, oldN.outcome)
        assertEquals(CompatibilityDetail.NOTIFICHE_NON_GUARDATE, oldN.detail)
        // Flavor standard e versione ignota.
        val standard = check(completa = false, versionCode = -1L)
        val rawStandard = CompatibilityChecksCodec.write(listOf(standard))
        assertTrue(rawStandard.contains(";S;-1;"))
        assertEquals(listOf(standard), CompatibilityChecksCodec.parse(rawStandard))
    }

    @Test
    fun `codec intestazione sbagliata tabella vuota`() {
        assertEquals(emptyList<CompatibilityCheck>(), CompatibilityChecksCodec.parse(null))
        assertEquals(emptyList<CompatibilityCheck>(), CompatibilityChecksCodec.parse(""))
        assertEquals(
            emptyList<CompatibilityCheck>(),
            CompatibilityChecksCodec.parse("AMMETH1\ncom.esempio.app;1700000000000;C;42;S=PRE.SPA"),
        )
        assertEquals(
            emptyList<CompatibilityCheck>(),
            CompatibilityChecksCodec.parse("amcomp1\ncom.esempio.app;1700000000000;C;42;S=PRE.SPA"),
        )
    }

    @Test
    fun `codec riga corrotta scartata resto conservato`() {
        val good = check(pkg = "com.buona.app")
        val raw = CompatibilityChecksCodec.write(listOf(good)) +
            "\nriga-corrotta" +
            "\ncom.altra.app;non-un-numero;C;1;S=PRE.SPA" +
            "\ncom.altra.app;1700000000000;X;1;S=PRE.SPA" +
            "\ncom.altra.app;1700000000000;C;1;S=PRE.SPA;extra"
        assertEquals(listOf(good), CompatibilityChecksCodec.parse(raw))
    }

    @Test
    fun `codec codice sconosciuto ignorato resto conservato`() {
        val raw = "AMCOMP1\ncom.esempio.app;1700000000000;C;42;" +
            "S=PRE.SPA,N=ZZZ.NNG,R=DIC.XXX,X=DIC.SDI,B=NDI.NRV,rotto,K=SEM.ING"
        val parsed = CompatibilityChecksCodec.parse(raw)
        assertEquals(1, parsed.size)
        assertEquals(
            listOf(
                CompatibilityMethod.SESSION,
                CompatibilityMethod.APP_BUTTON,
                CompatibilityMethod.SYSTEM_KEY,
            ),
            parsed.single().rows.map { it.method },
        )
    }

    @Test
    fun `codec timestamp e versione fuori intervallo scartati`() {
        fun raw(epoch: String, version: String) =
            "AMCOMP1\ncom.esempio.app;$epoch;C;$version;S=ASS.NSE"
        assertEquals(0, CompatibilityChecksCodec.parse(raw("0", "1")).size)
        assertEquals(0, CompatibilityChecksCodec.parse(raw("99999999999999", "1")).size)
        assertEquals(0, CompatibilityChecksCodec.parse(raw("1700000000000", "-2")).size)
        assertEquals(0, CompatibilityChecksCodec.parse(raw("1700000000000", "9999999999999999")).size)
        assertEquals(1, CompatibilityChecksCodec.parse(raw("1700000000000", "-1")).size)
        assertEquals(1, CompatibilityChecksCodec.parse(raw("1700000000000", "0")).size)
    }

    @Test
    fun `codec pacchetto vuoto speciale o invalido rifiutati`() {
        for (pkg in listOf("", "@default_music_app", "senzapunti", "com.esempio app", "1com.app", "com..app")) {
            assertFalse(pkg, CompatibilityChecksCodec.isValidPackage(pkg))
            val raw = "AMCOMP1\n$pkg;1700000000000;C;1;S=ASS.NSE"
            assertEquals(pkg, 0, CompatibilityChecksCodec.parse(raw).size)
            // put non cambia la tabella esistente.
            val existing = listOf(check())
            assertEquals(existing, CompatibilityChecksCodec.put(existing, check(pkg = pkg)))
        }
        assertTrue(CompatibilityChecksCodec.isValidPackage("com.brave.browser"))
        assertFalse(CompatibilityChecksCodec.isValidPackage("a".repeat(101) + ".app"))
    }

    @Test
    fun `codec dedupe ultimo per pacchetto`() {
        val first = check(epochMs = 1_700_000_000_000L, versionCode = 1L)
        val second = check(epochMs = 1_700_000_100_000L, versionCode = 2L)
        val other = check(pkg = "com.altra.app", epochMs = 1_700_000_050_000L)
        val parsed = CompatibilityChecksCodec.parse(
            CompatibilityChecksCodec.write(listOf(first, other)) + "\n" +
                CompatibilityChecksCodec.write(listOf(second)).substringAfter('\n'),
        )
        assertEquals(listOf(other, second), parsed)
        assertEquals(listOf(other, second), CompatibilityChecksCodec.put(listOf(first, other), second))
    }

    @Test
    fun `codec tetto 32 via le piu vecchie`() {
        val checks = (0 until 40).map { i ->
            check(
                pkg = "com.esempio.app$i",
                epochMs = 1_700_000_000_000L + i * 1_000L,
            )
        }
        val parsed = CompatibilityChecksCodec.parse(CompatibilityChecksCodec.write(checks))
        assertEquals(CompatibilityChecksCodec.MAX_CHECKS, parsed.size)
        assertEquals("com.esempio.app8", parsed.first().pkg)
        assertEquals("com.esempio.app39", parsed.last().pkg)
        // put oltre il tetto toglie la più vecchia, non la prima in elenco.
        val shuffled = parsed.reversed()
        val updated = CompatibilityChecksCodec.put(
            shuffled,
            check(pkg = "com.nuova.app", epochMs = 1_700_000_500_000L),
        )
        assertEquals(CompatibilityChecksCodec.MAX_CHECKS, updated.size)
        assertFalse(updated.any { it.pkg == "com.esempio.app8" })
        assertTrue(updated.any { it.pkg == "com.nuova.app" })
    }

    @Test
    fun `codec solo pacchetti e codici niente etichette o titoli`() {
        val raw = CompatibilityChecksCodec.write(listOf(check()))
        for (vietato in listOf("Spotify", "titolo", "notifica", "Pixel", "Bluetooth")) {
            assertFalse(vietato, raw.contains(vietato, ignoreCase = true))
        }
    }

    // ---------- Staleness e ordine tabella ----------

    @Test
    fun `versione cambiata da ricontrollare solo se entrambe note`() {
        assertTrue(CompatibilityPolicy.isVersionChanged(41L, 42L))
        assertFalse(CompatibilityPolicy.isVersionChanged(42L, 42L))
        assertFalse(CompatibilityPolicy.isVersionChanged(-1L, 42L))
        assertFalse(CompatibilityPolicy.isVersionChanged(41L, -1L))
        assertFalse(CompatibilityPolicy.isVersionChanged(-1L, -1L))
    }

    @Test
    fun `tabella ordinata per etichetta o pacchetto`() {
        val spotify = check(pkg = "com.spotify.music")
        val brave = check(pkg = "com.brave.browser")
        val ignota = check(pkg = "zzz.esempio.app")
        val ordered = CompatibilityPolicy.sortedForTable(
            listOf(ignota, spotify, brave),
            mapOf("com.spotify.music" to "Spotify", "com.brave.browser" to "Brave Browser"),
        )
        assertEquals(
            listOf("com.brave.browser", "com.spotify.music", "zzz.esempio.app"),
            ordered.map { it.pkg },
        )
    }
}
