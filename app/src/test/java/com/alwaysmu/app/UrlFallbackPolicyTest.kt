package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pagina scelta da aprire al posto dell'app (Piano N° 33, metodo U):
 * validazione https stretta, codec `AMURL1`, decisione dell'apertura,
 * budget condiviso con L, giudice che non classifica U, riga di
 * compatibilità U, registro CMD U e sorgente Home SENT_U. L'indirizzo
 * non compare mai in esiti, righe o registro: solo codici chiusi.
 */
class UrlFallbackPolicyTest {

    private fun error(raw: String?): UrlValidationError? = UrlFallbackPolicy.validate(raw).error

    private fun ok(raw: String): String {
        val v = UrlFallbackPolicy.validate(raw)
        assertNull("errore inatteso per ingresso valido: ${v.error}", v.error)
        return v.url!!
    }

    // ---------- Validazione ----------

    @Test
    fun `https valido normalizzato schema e host minuscoli percorso esatto`() {
        assertEquals(
            "https://radio.esempio.it/Playlist/%C3%A9?x=1&y=A%20B#Parte",
            ok("  HTTPS://Radio.Esempio.IT/Playlist/%C3%A9?x=1&y=A%20B#Parte  "),
        )
        assertEquals("https://esempio.it", ok("https://esempio.it"))
        assertEquals("https://esempio.it?canale=1", ok("https://esempio.it?canale=1"))
        assertEquals("https://esempio.it#diretta", ok("https://esempio.it#diretta"))
        assertEquals(
            "https://sotto.dominio.esempio.co.uk/a;b:c@d,e+f~g",
            ok("https://sotto.dominio.esempio.co.uk/a;b:c@d,e+f~g"),
        )
    }

    @Test
    fun `http valido normalizzato con la porta 80 tolta`() {
        assertEquals("http://radio.esempio.it/x", ok("HTTP://Radio.Esempio.IT:80/x"))
        assertEquals("http://esempio.it:8080/", ok("http://esempio.it:8080/"))
        assertEquals("http://esempio.it:443/", ok("http://esempio.it:443/"))
        assertEquals("https://esempio.it:80/", ok("https://esempio.it:80/"))
        assertEquals("https://esempio.it/", ok("https://esempio.it:443/"))
    }

    @Test
    fun `altri schemi rifiutati`() {
        assertEquals(UrlValidationError.SCHEME, error("ftp://esempio.it/"))
        assertEquals(UrlValidationError.SCHEME, error("httpx://a.it/"))
        assertEquals(UrlValidationError.SCHEME, error("http:/a.it"))
        assertEquals(UrlValidationError.SCHEME, error("javascript:alert(1)"))
        assertEquals(UrlValidationError.SCHEME, error("//esempio.it/"))
        assertEquals(UrlValidationError.SCHEME, error("esempio.it/"))
        assertEquals(UrlValidationError.SCHEME, error("https:/esempio.it/"))
        assertEquals(UrlValidationError.SCHEME, error("https:esempio.it"))
    }

    @Test
    fun `vuoto e troppo lungo`() {
        assertEquals(UrlValidationError.EMPTY, error(null))
        assertEquals(UrlValidationError.EMPTY, error(""))
        assertEquals(UrlValidationError.EMPTY, error("   \t\n "))
        val base = "https://esempio.it/"
        val atLimit = base + "a".repeat(UrlFallbackPolicy.MAX_URL_CHARS - base.length)
        assertEquals(UrlFallbackPolicy.MAX_URL_CHARS, atLimit.length)
        assertEquals(atLimit, ok(atLimit))
        assertEquals(UrlValidationError.TOO_LONG, error(atLimit + "a"))
    }

    @Test
    fun `spazi controlli interni backslash e non ascii rifiutati`() {
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a b"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esem pio.it/"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/\u0001"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/\u007F"))
        assertEquals(UrlValidationError.CHARACTERS, error("https:\\\\esempio.it/"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it\\a"))
        // Host Unicode e percorso non ASCII: solo ASCII, niente IDN.
        assertEquals(UrlValidationError.CHARACTERS, error("https://città.esempio.it/"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/città"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/<script>"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a|b"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a^b"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a`b"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a\"b"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/a#b#c"))
    }

    @Test
    fun `percentuali solo triplette valide senza decodifica`() {
        assertEquals("https://esempio.it/%2f%2F%41", ok("https://esempio.it/%2f%2F%41"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/%"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/%1"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/%zz"))
        assertEquals(UrlValidationError.CHARACTERS, error("https://esempio.it/100%"))
    }

    @Test
    fun `host dns localhost ipv4 ipv6`() {
        assertEquals("https://localhost:8443/radio", ok("https://LOCALHOST:8443/radio"))
        assertEquals("https://192.168.1.20/radio", ok("https://192.168.1.20/radio"))
        assertEquals("https://[::1]/radio", ok("https://[::1]/radio"))
        assertEquals("https://[2001:db8::1]:8443/", ok("https://[2001:DB8::1]:8443/"))
        assertEquals("https://[::ffff:192.168.1.1]/", ok("https://[::ffff:192.168.1.1]/"))
        assertEquals(
            "https://[1:2:3:4:5:6:7:8]/",
            ok("https://[1:2:3:4:5:6:7:8]/"),
        )
    }

    @Test
    fun `host invalidi rifiutati`() {
        for (raw in listOf(
            "https:///radio",
            "https://-esempio.it/",
            "https://esempio-.it/",
            "https://esempio..it/",
            "https://.esempio.it/",
            "https://esempio.it./",
            "https://esem_pio.it/",
            "https://esempio%2eit/",
            "https://xn--citt-2ya.esempio.it/",
            "https://XN--esempio.it/",
            "https://256.168.1.1/",
            "https://192.168.01.1/",
            "https://192.168.1/",
            "https://192.168.1.1.1/",
            "https://123.456/",
            "https://esempio.123/",
            "https://::1/",
            "https://[::1/",
            "https://[::1]x/",
            "https://[1:2:3:4:5:6:7]/",
            "https://[1:2:3:4:5:6:7:8:9]/",
            "https://[::ffff:999.1.1.1]/",
            "https://[fe80::1%25eth0]/",
            "https://[gggg::1]/",
            "https://" + "a".repeat(64) + ".it/",
        )) {
            assertEquals(raw, UrlValidationError.HOST, error(raw))
        }
    }

    @Test
    fun `credenziali rifiutate`() {
        assertEquals(UrlValidationError.CREDENTIALS, error("https://utente@esempio.it/"))
        assertEquals(
            UrlValidationError.CREDENTIALS,
            error("https://utente:segreta@esempio.it/"),
        )
        assertEquals(UrlValidationError.CREDENTIALS, error("https://@esempio.it/"))
    }

    @Test
    fun `porta valida 443 tolta altre conservate`() {
        assertEquals("https://esempio.it/radio", ok("https://esempio.it:443/radio"))
        assertEquals("https://esempio.it:8443/radio", ok("https://esempio.it:8443/radio"))
        assertEquals("https://esempio.it:1/", ok("https://esempio.it:1/"))
        assertEquals("https://esempio.it:65535/", ok("https://esempio.it:65535/"))
        for (raw in listOf(
            "https://esempio.it:0/",
            "https://esempio.it:65536/",
            "https://esempio.it:99999/",
            "https://esempio.it:/",
            "https://esempio.it:abc/",
            "https://esempio.it:0443/",
            "https://esempio.it:-1/",
            "https://[::1]:0/",
        )) {
            assertEquals(raw, UrlValidationError.PORT, error(raw))
        }
    }

    // ---------- Codec ----------

    @Test
    fun `codec giro completo ordinato per chiave`() {
        val book = mapOf(
            "com.brave.browser" to "https://radio.esempio.it/diretta",
            "com.spotify.music" to "https://esempio.it/playlist",
        )
        val raw = BrowserUrlCodec.write(book)
        assertEquals(
            "AMURL1\ncom.brave.browser\thttps://radio.esempio.it/diretta" +
                "\ncom.spotify.music\thttps://esempio.it/playlist",
            raw,
        )
        assertEquals(book, BrowserUrlCodec.parse(raw))
        assertEquals(emptyMap<String, String>(), BrowserUrlCodec.parse("AMURL1"))
        assertEquals("AMURL1", BrowserUrlCodec.write(emptyMap()))
    }

    @Test
    fun `codec intestazione o tipo corrotto nessuna pagina`() {
        assertEquals(emptyMap<String, String>(), BrowserUrlCodec.parse(null))
        assertEquals(emptyMap<String, String>(), BrowserUrlCodec.parse(""))
        assertEquals(
            emptyMap<String, String>(),
            BrowserUrlCodec.parse("AMURL2\ncom.brave.browser\thttps://esempio.it/"),
        )
        assertEquals(
            emptyMap<String, String>(),
            BrowserUrlCodec.parse("com.brave.browser\thttps://esempio.it/"),
        )
        assertEquals(
            emptyMap<String, String>(),
            BrowserUrlCodec.parse("AMURL1" + "x".repeat(BrowserUrlCodec.MAX_RAW_CHARS)),
        )
    }

    @Test
    fun `codec riga corrotta duplicata o invalida scartata da sola`() {
        val raw = listOf(
            "AMURL1",
            "com.brave.browser\thttps://radio.esempio.it/",
            "riga-senza-tab",
            "com.brave.browser\thttps://altra.esempio.it/",
            "@default_music_app\thttps://esempio.it/",
            "com.esempio.app\tftp://esempio.it/",
            "com.esempio.altra\thttps://utente@esempio.it/",
            "",
            "deezer.android.app\tHTTPS://Esempio.IT:443/Radio",
            "troppi\tcampi\tqui",
        ).joinToString("\n")
        assertEquals(
            mapOf(
                "com.brave.browser" to "https://radio.esempio.it/",
                "deezer.android.app" to "https://esempio.it/Radio",
            ),
            BrowserUrlCodec.parse(raw),
        )
    }

    @Test
    fun `codec AMURL1 vecchio letto identico e riga http ora valida`() {
        val vecchio = "AMURL1\ncom.brave.browser\thttps://radio.esempio.it/diretta" +
            "\ncom.spotify.music\thttps://esempio.it/playlist"
        assertEquals(
            mapOf(
                "com.brave.browser" to "https://radio.esempio.it/diretta",
                "com.spotify.music" to "https://esempio.it/playlist",
            ),
            BrowserUrlCodec.parse(vecchio),
        )
        assertEquals(
            mapOf("com.esempio.app" to "http://esempio.it/"),
            BrowserUrlCodec.parse("AMURL1\ncom.esempio.app\thttp://esempio.it:80/"),
        )
    }

    @Test
    fun `codec salva e cancella conserva altre anche non installate`() {
        val book = mapOf("com.vecchia.app" to "https://esempio.it/vecchia")
        val added = BrowserUrlCodec.put(book, "com.brave.browser", "HTTPS://Radio.Esempio.IT/")
        assertEquals(
            mapOf(
                "com.brave.browser" to "https://radio.esempio.it/",
                "com.vecchia.app" to "https://esempio.it/vecchia",
            ),
            added,
        )
        assertEquals(book, BrowserUrlCodec.remove(added!!, "com.brave.browser"))
        assertEquals(book, BrowserUrlCodec.remove(book, "com.assente.app"))
        assertNull(BrowserUrlCodec.put(book, "@default_music_app", "https://esempio.it/"))
        assertNull(BrowserUrlCodec.put(book, "com.brave.browser", "ftp://esempio.it/"))
    }

    @Test
    fun `codec oltre 32 rifiuta nuovo senza sfratto sostituzione ammessa`() {
        val full = (1..UrlFallbackPolicy.MAX_PAGES).associate {
            "com.esempio.app$it" to "https://esempio.it/$it"
        }
        assertNull(BrowserUrlCodec.put(full, "com.nuova.app", "https://esempio.it/nuova"))
        val replaced = BrowserUrlCodec.put(full, "com.esempio.app1", "https://esempio.it/cambiata")
        assertEquals(UrlFallbackPolicy.MAX_PAGES, replaced!!.size)
        assertEquals("https://esempio.it/cambiata", replaced["com.esempio.app1"])
        assertEquals("https://esempio.it/32", replaced["com.esempio.app32"])
        // Grezzo con più righe valide del tetto: le eccedenti si scartano.
        val raw = BrowserUrlCodec.write(full) + "\ncom.nuova.app\thttps://esempio.it/nuova"
        assertEquals(UrlFallbackPolicy.MAX_PAGES, BrowserUrlCodec.parse(raw).size)
        assertFalse("com.nuova.app" in BrowserUrlCodec.parse(raw))
    }

    // ---------- Decisione ----------

    private fun decide(
        snapshotPresent: Boolean = true,
        freshMatchesSnapshot: Boolean = true,
        canOpenApp: Boolean = true,
        guardsPass: Boolean = true,
        backoffCanLaunch: Boolean = true,
        hasPrivilege: Boolean = true,
        budgetAllowsOpening: Boolean = true,
        targetPresent: Boolean? = true,
        networkOptIn: Boolean = false,
        networkOfflineCertain: Boolean = false,
    ) = UrlFallbackPolicy.decide(
        snapshotPresent, freshMatchesSnapshot, canOpenApp, guardsPass,
        backoffCanLaunch, hasPrivilege, budgetAllowsOpening, targetPresent,
        networkOptIn, networkOfflineCertain,
    )

    @Test
    fun `decisione tutto a posto apre la pagina`() {
        assertEquals(UrlOpenDecision.URL, decide())
        // Opt-in rete spento: U come L anche offline.
        assertEquals(UrlOpenDecision.URL, decide(networkOfflineCertain = true))
    }

    @Test
    fun `decisione senza pagina o snapshot diverso apre app`() {
        assertEquals(UrlOpenDecision.LAUNCH, decide(snapshotPresent = false))
        assertEquals(UrlOpenDecision.LAUNCH, decide(freshMatchesSnapshot = false))
        assertEquals(
            UrlOpenDecision.LAUNCH,
            decide(snapshotPresent = false, freshMatchesSnapshot = false),
        )
    }

    @Test
    fun `decisione nessun gestore o query fallita ripiega su L`() {
        assertEquals(UrlOpenDecision.LAUNCH, decide(targetPresent = false))
        assertEquals(UrlOpenDecision.LAUNCH, decide(targetPresent = null))
        // Il ripiego L ricontrolla backoff e privilegio nel suo ramo.
        assertEquals(
            UrlOpenDecision.LAUNCH,
            decide(targetPresent = false, backoffCanLaunch = false, hasPrivilege = false),
        )
    }

    @Test
    fun `decisione guardie cadute o app non apribile bloccata`() {
        assertEquals(UrlOpenDecision.BLOCKED, decide(guardsPass = false))
        assertEquals(UrlOpenDecision.BLOCKED, decide(canOpenApp = false))
    }

    @Test
    fun `decisione offline certo con opt-in salta senza ripiego`() {
        assertEquals(
            UrlOpenDecision.SKIP_OFFLINE,
            decide(networkOptIn = true, networkOfflineCertain = true),
        )
        assertEquals(
            UrlOpenDecision.SKIP_OFFLINE,
            decide(
                networkOptIn = true, networkOfflineCertain = true,
                targetPresent = false,
            ),
        )
        assertEquals(
            UrlOpenDecision.URL,
            decide(networkOptIn = true, networkOfflineCertain = false),
        )
    }

    @Test
    fun `decisione backoff privilegio budget negano mai alla cieca`() {
        assertEquals(UrlOpenDecision.BLOCKED, decide(backoffCanLaunch = false))
        assertEquals(UrlOpenDecision.BLOCKED, decide(hasPrivilege = false))
        assertEquals(UrlOpenDecision.BLOCKED, decide(budgetAllowsOpening = false))
    }

    @Test
    fun `apertura anticipata rinviata con pagina tranne tocco`() {
        assertTrue(UrlFallbackPolicy.deferLaunchFirst(true, tapWindowActive = false, canOpenApp = true))
        assertFalse(UrlFallbackPolicy.deferLaunchFirst(true, tapWindowActive = true, canOpenApp = true))
        assertFalse(UrlFallbackPolicy.deferLaunchFirst(false, tapWindowActive = false, canOpenApp = true))
        assertFalse(UrlFallbackPolicy.deferLaunchFirst(true, tapWindowActive = false, canOpenApp = false))
    }

    // ---------- Budget ----------

    @Test
    fun `budget URL condivide tetto apertura con L`() {
        val b = AttemptBudget()
        assertFalse(
            b.allows(StartCommand.URL, PlaybackPhase.STOPPED, inCall = false),
        )
        assertTrue(
            b.allows(
                StartCommand.URL, PlaybackPhase.STOPPED, inCall = false,
                urlConfigured = true, openingAvailable = true,
            ),
        )
        b.record(StartCommand.URL)
        assertEquals(1, b.urls)
        assertEquals(0, b.launches)
        assertFalse(b.allows(StartCommand.LAUNCH, PlaybackPhase.STOPPED, inCall = false))
        assertFalse(
            b.allows(
                StartCommand.URL, PlaybackPhase.STOPPED, inCall = false,
                urlConfigured = true, openingAvailable = true,
            ),
        )
        val o = b.outcome(AttemptResult.NO_MUSIC, 1_000L)
        assertEquals(1, o.urls)
        assertEquals(listOf(AttemptStep(StartCommand.URL, null)), o.steps)
        assertTrue(o.methods.isEmpty())
    }

    @Test
    fun `budget L prima esclude URL e Q dopo U esclusa`() {
        val launched = AttemptBudget()
        launched.record(StartCommand.LAUNCH)
        assertFalse(
            launched.allows(
                StartCommand.URL, PlaybackPhase.STOPPED, inCall = false,
                urlConfigured = true, openingAvailable = true,
            ),
        )
        assertTrue(
            launched.allows(
                StartCommand.SEARCH, PlaybackPhase.STOPPED, inCall = false,
                searchEnabled = true,
            ),
        )
        val paged = AttemptBudget()
        paged.record(StartCommand.URL)
        assertFalse(
            paged.allows(
                StartCommand.SEARCH, PlaybackPhase.STOPPED, inCall = false,
                searchEnabled = true,
            ),
        )
        // Totale invariato: PLAY, N, R, U, PLAY, PP senza Q.
        val total = AttemptBudget()
        total.record(StartCommand.PLAY, PlayMethod.SESSION)
        total.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        total.record(StartCommand.RESUME)
        total.record(StartCommand.URL)
        total.record(StartCommand.PLAY, PlayMethod.SESSION)
        total.record(StartCommand.PLAY_PAUSE, PlayMethod.SESSION)
        assertEquals(6, total.steps.size)
        assertEquals(
            listOf(PlayMethod.SESSION, PlayMethod.NOTIFICATION, PlayMethod.SESSION, PlayMethod.SESSION),
            total.methods,
        )
    }

    @Test
    fun `budget URL negata in chiamata o musica non ferma`() {
        val b = AttemptBudget()
        assertFalse(
            b.allows(
                StartCommand.URL, PlaybackPhase.PLAYING, inCall = false,
                urlConfigured = true, openingAvailable = true,
            ),
        )
        assertFalse(
            b.allows(
                StartCommand.URL, PlaybackPhase.STOPPED, inCall = true,
                urlConfigured = true, openingAvailable = true,
            ),
        )
        assertNull(MediaKeys.keyFor(StartCommand.URL))
    }

    // ---------- Giudice metodi ricordati ----------

    private fun outcome(result: AttemptResult, vararg steps: AttemptStep) = AttemptOutcome(
        result = result, plays = 0, playPauses = 0, launches = 0,
        methods = emptyList(), startedAtMs = 0L, endedAtMs = 1L,
        steps = steps.toList(), pkg = "com.brave.browser",
    )

    private fun play(m: PlayMethod) = AttemptStep(StartCommand.PLAY, m)
    private val url = AttemptStep(StartCommand.URL, null)
    private val pp = AttemptStep(StartCommand.PLAY_PAUSE, PlayMethod.SESSION)

    @Test
    fun `giudice successo dopo U non premia L ne metodi dopo apertura`() {
        val o = outcome(
            AttemptResult.PLAYING,
            play(PlayMethod.SESSION), play(PlayMethod.NOTIFICATION),
            AttemptStep(StartCommand.RESUME, null), url, play(PlayMethod.SESSION),
        )
        assertEquals(
            listOf(
                StartMethod.SESSION to false,
                StartMethod.NOTIFICATION to false,
                StartMethod.BROWSER to false,
            ),
            MethodRanker.judge(o, appMatches = true),
        )
        // Solo U riuscita: nessun verdetto, statistiche intatte.
        assertTrue(MethodRanker.judge(outcome(AttemptResult.PLAYING, url), true).isEmpty())
        assertTrue(
            MethodRanker.judge(outcome(AttemptResult.PLAYING, url, pp), true).isEmpty(),
        )
    }

    @Test
    fun `giudice fallimento con U non penalizza L`() {
        val o = outcome(
            AttemptResult.NO_MUSIC,
            play(PlayMethod.SESSION), url, play(PlayMethod.APP_BUTTON), pp,
        )
        assertEquals(
            listOf(StartMethod.SESSION to false),
            MethodRanker.judge(o, appMatches = null),
        )
        assertTrue(MethodRanker.judge(outcome(AttemptResult.NO_MUSIC, url), null).isEmpty())
        // Ordine standard invariato, U mai nel piano ricordato.
        assertEquals("SNRBKL", MethodRanker.codes(MethodRanker.order(null, true)))
        assertEquals("SRBKL", MethodRanker.codes(MethodRanker.order(null, false)))
    }

    // ---------- Compatibilità ----------

    private fun compatInput(urlPageSet: Boolean, urlHandlerDeclared: Boolean) =
        CompatibilityProbeInput(
            completa = true, notificationAccess = true, sessionStates = emptyList(),
            notificationPlayPresent = false, browserDeclared = false,
            mediaButtonDeclared = false, launcherDeclared = true,
            emptySearchDeclared = false, emptySearchOptIn = false,
            installedDetected = true,
            urlPageSet = urlPageSet, urlHandlerDeclared = urlHandlerDeclared,
        )

    @Test
    fun `compatibilita riga U dopo Q tre casi`() {
        val none = CompatibilityPolicy.rows(compatInput(false, false))
        assertEquals(
            listOf('S', 'N', 'R', 'B', 'K', 'L', 'Q', 'U'),
            none.map { it.method.code },
        )
        val rowNone = none.last()
        assertEquals(CompatibilityOutcome.OPT_IN_SPENTO, rowNone.outcome)
        assertEquals(CompatibilityDetail.PAGINA_NON_IMPOSTATA, rowNone.detail)

        val declared = CompatibilityPolicy.rows(compatInput(true, true)).last()
        assertEquals(CompatibilityOutcome.DICHIARATO, declared.outcome)
        assertEquals(
            CompatibilityDetail.PAGINA_IMPOSTATA_GESTORE_DICHIARATO, declared.detail,
        )

        val noHandler = CompatibilityPolicy.rows(compatInput(true, false)).last()
        assertEquals(CompatibilityOutcome.NON_DICHIARATO, noHandler.outcome)
        assertEquals(
            CompatibilityDetail.PAGINA_IMPOSTATA_NESSUN_GESTORE, noHandler.detail,
        )
    }

    @Test
    fun `compatibilita sintesi invariata e codec AMCOMP1 con U`() {
        val without = CompatibilityPolicy.rows(compatInput(false, false))
        val with = CompatibilityPolicy.rows(compatInput(true, true))
        assertEquals(
            CompatibilityPolicy.synthesis(without, installedDetected = true),
            CompatibilityPolicy.synthesis(with, installedDetected = true),
        )
        val check = CompatibilityCheck(
            pkg = "com.brave.browser", epochMs = 1_700_000_000_000L,
            completa = true, versionCode = 1L, rows = with,
        )
        val raw = CompatibilityChecksCodec.write(listOf(check))
        assertTrue(raw.contains("U=DIC.PGD"))
        assertFalse(raw.contains("https"))
        assertEquals(with, CompatibilityChecksCodec.parse(raw).single().rows)
        // Tabella vecchia senza U: si legge com'è, nessuna riga U inventata.
        val oldRaw = "AMCOMP1\ncom.brave.browser;1700000000000;C;1;S=ASS.NSE,L=DIC.ILA,Q=NDI.OSP"
        val old = CompatibilityChecksCodec.parse(oldRaw).single()
        assertEquals(listOf('S', 'L', 'Q'), old.rows.map { it.method.code })
    }

    // ---------- Registro e Home ----------

    @Test
    fun `registro CMD U generico senza host TRY invariato`() {
        val cmd = EventLogFormat.text(
            LogEvent(0L, LogType.COMMAND, "com.brave.browser", "U"),
        )
        assertEquals("Comando a Brave Browser: apertura della pagina scelta", cmd)
        val attempt = EventLogFormat.text(
            LogEvent(0L, LogType.ATTEMPT, "com.brave.browser", "SNRBKL"),
        )
        assertFalse(attempt.contains("pagina"))
        assertEquals("SENT_U", HomeReturnPolicy.Source.URL.sentDetail)
        val home = EventLogFormat.text(
            LogEvent(0L, LogType.HOME, "com.brave.browser", "SENT_U", 2_000L),
        )
        assertEquals("Home richiesta dopo l'avvio (2,0 s dall'apertura)", home)
    }
}
