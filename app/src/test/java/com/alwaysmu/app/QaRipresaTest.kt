package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import com.alwaysmu.app.v1012.EventLog as EventLog1012
import com.alwaysmu.app.v1012.EventLogFormat as EventLogFormat1012
import com.alwaysmu.app.v1012.MethodRanker as MethodRanker1012
import com.alwaysmu.app.v1012.MethodStatsCodec as MethodStatsCodec1012
import com.alwaysmu.app.v1012.StartMethod as StartMethod1012

/**
 * QA indipendente del gruppo C (Piano N° 8 e 50): ripresa senza aprire l'app con MediaBrowser ed
 * EXTRA_RECENT. Attacca la logica pura (BrowserPicker, BrowserResume, AttemptBudget con RESUME,
 * MethodRanker con R, registro BRW), la compatibilità con la 1.0.12 (codice vero del tag in
 * QaV1012Sim.kt) e l'interazione con PauseArming/PauseDetector.
 */
class QaRipresaTest {

    private val pkg = "com.spotify.music"
    private val C = BrowserPicker.ACTION_CLASSIC
    private val ML = BrowserPicker.ACTION_MEDIA3_LIBRARY
    private val MS = BrowserPicker.ACTION_MEDIA3_SESSION

    private val S = StartMethod.SESSION
    private val N = StartMethod.NOTIFICATION
    private val R = StartMethod.BROWSER
    private val B = StartMethod.APP_BUTTON
    private val K = StartMethod.SYSTEM_KEY
    private val L = StartMethod.LAUNCH

    private fun cand(cls: String, action: String, p: String = pkg, exp: Boolean = true, perm: String? = null) =
        BrowserCandidate(p, cls, exp, perm, action)

    private fun play(m: PlayMethod) = AttemptStep(StartCommand.PLAY, m)
    private val launch = AttemptStep(StartCommand.LAUNCH, null)
    private val resume = AttemptStep(StartCommand.RESUME, null)
    private val pp = AttemptStep(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)

    private fun outcome(result: AttemptResult, vararg steps: AttemptStep) = AttemptOutcome(
        result, steps.count { it.cmd == StartCommand.PLAY }, steps.count { it.cmd == StartCommand.PLAY_PAUSE },
        steps.count { it.cmd == StartCommand.LAUNCH }, steps.mapNotNull { it.method }, 0L, 1L, steps.toList(), pkg,
        steps.count { it.cmd == StartCommand.RESUME },
    )

    // =====================================================================================
    // BrowserPicker.pick
    // =====================================================================================

    @Test
    fun `pick pacchetti mescolati solo quello richiesto e mai un prefisso`() {
        val list = listOf(
            cand("a.Other", C, p = "com.other.app"),
            cand("x.Svc", C, p = "com.spotify.musicx"),
            cand("x.Svc2", C, p = "com.spotify"),
            cand("s.Lib", ML),
            cand("o.Lib", ML, p = "com.other.app"),
            cand("s.Classic", C),
        )
        val out = BrowserPicker.pick(list, pkg)
        assertEquals(listOf("s.Classic", "s.Lib"), out.map { it.className })
        assertTrue(out.all { it.pkg == pkg })
        assertEquals(listOf(BrowserKind.CLASSIC, BrowserKind.MEDIA3_LIBRARY), out.map { it.kind })
    }

    @Test
    fun `pick doppioni stessa classe e stessa azione un solo servizio`() {
        val out = BrowserPicker.pick(listOf(cand("s.A", C), cand("s.A", C), cand("s.A", C)), pkg)
        assertEquals(listOf(BrowserTarget(pkg, "s.A", BrowserKind.CLASSIC)), out)
        val out2 = BrowserPicker.pick(listOf(cand("s.B", MS), cand("s.B", MS)), pkg)
        assertEquals(listOf(BrowserTarget(pkg, "s.B", BrowserKind.MEDIA3_SESSION)), out2)
    }

    @Test
    fun `pick permesso vuoto vale come assente e qualsiasi permesso esclude`() {
        assertEquals(1, BrowserPicker.pick(listOf(cand("s.A", C, perm = "")), pkg).size)
        assertEquals(1, BrowserPicker.pick(listOf(cand("s.A", C, perm = null)), pkg).size)
        for (p in listOf("android.permission.BIND_MEDIA_BROWSER", " ", "x")) {
            assertTrue(p, BrowserPicker.pick(listOf(cand("s.A", C, perm = p)), pkg).isEmpty())
        }
        // Una voce protetta non contamina una classe diversa senza permesso.
        val out = BrowserPicker.pick(listOf(cand("s.P", C, perm = "x"), cand("s.Free", ML)), pkg)
        assertEquals(listOf("s.Free"), out.map { it.className })
    }

    @Test
    fun `pick classe con tutte e tre le azioni CM e library piu session ML`() {
        val out = BrowserPicker.pick(
            listOf(cand("s.All", MS), cand("s.LS", ML), cand("s.All", ML), cand("s.LS", MS), cand("s.All", C)), pkg,
        )
        assertEquals(
            listOf(BrowserTarget(pkg, "s.All", BrowserKind.CLASSIC_MEDIA3), BrowserTarget(pkg, "s.LS", BrowserKind.MEDIA3_LIBRARY)),
            out,
        )
    }

    @Test
    fun `pick una voce non esportata della stessa classe non cambia il tipo`() {
        // Dati incoerenti: la classica non esportata, la Media3 sì → solo ML.
        val out = BrowserPicker.pick(listOf(cand("s.X", C, exp = false), cand("s.X", ML)), pkg)
        assertEquals(listOf(BrowserTarget(pkg, "s.X", BrowserKind.MEDIA3_LIBRARY)), out)
    }

    @Test
    fun `pick ordine C e CM a pari merito poi ML poi MS e tetto di 2`() {
        val list = listOf(
            cand("s.Ms", MS), cand("s.Ml", ML), cand("s.C1", C), cand("s.Cm", ML), cand("s.Cm", C), cand("s.C2", C),
        )
        val out = BrowserPicker.pick(list, pkg)
        // Ordinamento stabile per prima comparsa della classe: C1 (posizione 2) prima di Cm (posizione 3,
        // tipo CM a pari merito con C) → C1, Cm; C2, Ml, Ms oltre il tetto.
        assertEquals(listOf("s.C1", "s.Cm"), out.map { it.className })
        assertEquals(BrowserPicker.MAX_TARGETS, out.size)
        // Solo Media3: ML prima di MS anche se MS compare prima.
        assertEquals(
            listOf(BrowserKind.MEDIA3_LIBRARY, BrowserKind.MEDIA3_SESSION),
            BrowserPicker.pick(listOf(cand("a", MS), cand("b", ML)), pkg).map { it.kind },
        )
        // Tre classiche: le prime due nell'ordine di Android.
        assertEquals(
            listOf("c1", "c2"),
            BrowserPicker.pick(listOf(cand("c1", C), cand("c2", C), cand("c3", C)), pkg).map { it.className },
        )
    }

    @Test
    fun `pick azioni sconosciute o quasi uguali ignorate`() {
        val weird = listOf(
            "android.media.browse.MediaBrowserService ", "ANDROID.MEDIA.BROWSE.MEDIABROWSERSERVICE",
            "androidx.media3.session.MediaSessionService2", "android.intent.action.MEDIA_BUTTON", "",
            "android.support.v4.media.session.MediaButtonReceiver",
        )
        assertTrue(BrowserPicker.pick(weird.map { cand("s.W", it) }, pkg).isEmpty())
        // Sconosciuta + classica sulla stessa classe → C (la sconosciuta non la rende CM).
        val out = BrowserPicker.pick(listOf(cand("s.W", "foo.bar"), cand("s.W", C)), pkg)
        assertEquals(listOf(BrowserTarget(pkg, "s.W", BrowserKind.CLASSIC)), out)
    }

    @Test
    fun `pick lista vuota o pacchetto vuoto`() {
        assertTrue(BrowserPicker.pick(emptyList(), pkg).isEmpty())
        assertTrue(BrowserPicker.pick(listOf(cand("s.A", C)), "").isEmpty())
    }

    // =====================================================================================
    // BrowserResume
    // =====================================================================================

    @Test
    fun `onConnected tutte le 48 combinazioni`() {
        val b = listOf(false, true)
        var n = 0
        for (inCall in b) for (active in b) for (same in b) for (out in b) for (ph in PlaybackPhase.entries) {
            val d = BrowserResume.onConnected(inCall, active, same, out, ph)
            val expected = when {
                inCall || !active || !same || !out -> ConnectDecision.CLOSE
                ph == PlaybackPhase.STOPPED -> ConnectDecision.PLAY
                else -> ConnectDecision.SKIP_PLAY
            }
            assertEquals("call=$inCall active=$active same=$same out=$out phase=$ph", expected, d)
            // Mai PLAY in chiamata, con l'uscita non ammessa o fuori dal tentativo.
            if (inCall || !active || !same || !out) assertTrue(d == ConnectDecision.CLOSE)
            n++
        }
        assertEquals(48, n)
    }

    @Test
    fun `after e keepsConnection coerenti per ogni esito`() {
        for (o in BrowserOutcome.entries) {
            val keep = BrowserResume.keepsConnection(o)
            assertEquals(o.name, if (keep) AfterBrowser.VERIFY else AfterBrowser.NEXT, BrowserResume.after(o))
            assertEquals(o.name, o == BrowserOutcome.PLAY_SENT || o == BrowserOutcome.NO_PLAY_NEEDED, keep)
        }
    }

    @Test
    fun `nextTarget confini di 1,5 s e di 4 s`() {
        val r = BrowserOutcome.REFUSED
        // Rimangono esattamente 1 500 ms: si prova il secondo.
        assertEquals(1, BrowserResume.nextTarget(2, 0, r, 2_500L))
        // 1 ms in meno: no.
        assertNull(BrowserResume.nextTarget(2, 0, r, 2_501L))
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.ERROR, 0L))
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.LOST, 2_499L))
        // A 4 s e oltre: nulla.
        assertNull(BrowserResume.nextTarget(2, 0, r, 4_000L))
        assertNull(BrowserResume.nextTarget(2, 0, r, Long.MAX_VALUE))
        // Mai dopo esiti non ripetibili, anche con tempo pieno.
        for (o in listOf(BrowserOutcome.TIMEOUT, BrowserOutcome.CANCELLED, BrowserOutcome.PLAY_SENT, BrowserOutcome.NO_PLAY_NEEDED)) {
            assertNull(o.name, BrowserResume.nextTarget(2, 0, o, 0L))
        }
        // Ultimo indice, un solo servizio, indice fuori misura.
        assertNull(BrowserResume.nextTarget(2, 1, r, 0L))
        assertNull(BrowserResume.nextTarget(1, 0, r, 0L))
        assertNull(BrowserResume.nextTarget(0, 0, r, 0L))
        assertNull(BrowserResume.nextTarget(2, 5, r, 0L))
    }

    @Test
    fun `remainingMs confini`() {
        assertEquals(4_000L, BrowserResume.remainingMs(0L))
        assertEquals(1L, BrowserResume.remainingMs(3_999L))
        assertEquals(0L, BrowserResume.remainingMs(4_000L))
        assertEquals(0L, BrowserResume.remainingMs(4_001L))
        assertEquals(0L, BrowserResume.remainingMs(Long.MAX_VALUE))
    }

    /**
     * Guasto minore corretto (punto 5 della revisione): con un tempo trascorso negativo (non dovrebbe
     * succedere con elapsedRealtime, ma la funzione è pubblica e pura) il tempo rimasto resta entro 4 s.
     */
    @Test
    fun `remainingMs con tempo negativo non supera il tetto di 4 s`() {
        assertEquals(BrowserResume.CONNECT_TIMEOUT_MS, BrowserResume.remainingMs(-1_000L))
        assertTrue(
            "remainingMs(-1000) = ${BrowserResume.remainingMs(-1_000L)}",
            BrowserResume.remainingMs(-1_000L) <= BrowserResume.CONNECT_TIMEOUT_MS,
        )
    }

    @Test
    fun `remainingMs con Long MIN_VALUE non va in overflow verso un tetto enorme`() {
        // 4000 - MIN_VALUE va in overflow: oggi il risultato è 0 (per caso), non un valore enorme.
        assertTrue(BrowserResume.remainingMs(Long.MIN_VALUE) in 0..BrowserResume.CONNECT_TIMEOUT_MS)
    }

    @Test
    fun `tetti coerenti tra collegamento verifica e tenuta`() {
        assertTrue(BrowserResume.MIN_LEFT_FOR_NEXT_MS < BrowserResume.CONNECT_TIMEOUT_MS)
        // Caso peggiore reale: collegamento 4 s + verifica fino a 8 s + un passo di 500 ms in ritardo.
        assertTrue(
            BrowserResume.HOLD_MAX_MS >= BrowserResume.CONNECT_TIMEOUT_MS + StartupVerify.MAX_MS + StartupVerify.STEP_MS,
        )
    }

    @Test
    fun `logDetail tutte le combinazioni valide e andata e ritorno`() {
        val seen = mutableSetOf<String>()
        for (o in BrowserOutcome.entries) for (k in BrowserKind.entries) {
            val d = BrowserResume.logDetail(o, k)
            assertTrue(d, d.length <= 16)
            assertTrue(d, EventLog.isValidDetail(d))
            assertEquals(d, o to k, BrowserResume.parseDetail(d))
            // Sopravvive alla ripulitura e alla scrittura del registro.
            assertEquals(d, LogEvent(1L, LogType.BROWSER, pkg, d, 5L).sanitized().detail)
            assertTrue("doppione $d", seen.add(d))
        }
        assertEquals(BrowserOutcome.entries.size * BrowserKind.entries.size, seen.size)
        // Nessun codice contiene il separatore: parseDetail non può essere ambiguo.
        assertTrue(BrowserOutcome.entries.none { '_' in it.code } && BrowserKind.entries.none { '_' in it.code })
    }

    @Test
    fun `parseDetail input malevoli o rovinati`() {
        val bad = listOf(
            "", "_", "__", "PLAY", "PLAY_", "_CM", "PLAY__CM", "PLAY_CM_", "PLAY_CM_X", " PLAY_CM", "PLAY_CM ",
            "PLAY_CM\n", "play_cm", "Play_Cm", "PLAY_С" /* C cirillica */, "PLAY_CM|1", "PLAY-CM", "PLAY_CMX",
            "SKIP_ML\u0000", "TIMEOUT_" + "M".repeat(10_000), "REFUSED_MS;rm", "CMD_R", "PLAY_SENT_C", "CANCELLED_C",
        )
        for (d in bad) assertNull("[$d]", BrowserResume.parseDetail(d))
        // I nomi degli enum non sono codici: «PLAY_SENT» non si legge.
        assertNull(BrowserResume.parseDetail("PLAY_SENT"))
    }

    // =====================================================================================
    // Registro BRW
    // =====================================================================================

    @Test
    fun `riga BRW con dettaglio malevolo ripulita e testo generico`() {
        val raw = EventLog.write(
            listOf(LogEvent(1_700_000_000_000L, LogType.BROWSER, pkg, "PLAY_CM|x\nCLR", 400L)),
        )
        val back = EventLog.parse(raw)
        assertEquals(1, back.size)
        assertEquals("", back[0].detail)
        assertEquals("Ripresa senza aprire l'app", EventLogFormat.text(back[0]))
        // Riga a mano con un dettaglio ben formato ma sconosciuto: letta, testo generico.
        val hand = EventLog.parse("AMLOG1\n1|BRW|$pkg|FOO_BAR|3")
        assertEquals(1, hand.size)
        assertEquals("Ripresa senza aprire l'app", EventLogFormat.text(hand[0]))
        // Nome di classe nel dettaglio (minuscole e punti): la riga si scarta.
        assertTrue(EventLog.parse("AMLOG1\n1|BRW|$pkg|com.spotify.Svc|3").isEmpty())
    }

    @Test
    fun `testi BRW per ogni esito e tipo nominano l'app e la durata`() {
        for (o in BrowserOutcome.entries) for (k in BrowserKind.entries) {
            val t = EventLogFormat.text(LogEvent(1L, LogType.BROWSER, pkg, BrowserResume.logDetail(o, k), 412L))
            assertTrue(t, t.startsWith("Ripresa senza aprire Spotify: "))
            assertTrue(t, t.endsWith(", 412 ms)"))
        }
    }

    @Test
    fun `CMD R e TRY SRBKL leggibili`() {
        val cmd = EventLogFormat.text(LogEvent(1L, LogType.COMMAND, pkg, "R"))
        assertEquals("Comando a Spotify: ripresa senza aprire l'app", cmd)
        val tr = EventLogFormat.text(LogEvent(1L, LogType.ATTEMPT, pkg, "SRBKL"))
        assertTrue(tr, tr.contains("sessione → ripresa senza aprire l'app → tasto all'app"))
    }

    // =====================================================================================
    // AttemptBudget con RESUME
    // =====================================================================================

    private fun AttemptBudget.ok(cmd: StartCommand, pp: Boolean = true) =
        allows(cmd, PlaybackPhase.STOPPED, inCall = false, playPauseEnabled = pp)

    @Test
    fun `tetto totale 5 comandi con ripresa PLAY apertura e riserva`() {
        val b = AttemptBudget()
        assertTrue(b.ok(StartCommand.RESUME))
        // La ripresa da sola non abilita la riserva.
        b.record(StartCommand.RESUME)
        assertFalse(b.ok(StartCommand.PLAY_PAUSE))
        assertFalse(b.ok(StartCommand.RESUME))
        assertTrue(b.ok(StartCommand.PLAY)); b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        assertTrue(b.ok(StartCommand.LAUNCH)); b.record(StartCommand.LAUNCH)
        assertTrue(b.ok(StartCommand.PLAY)); b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertTrue(b.ok(StartCommand.PLAY_PAUSE)); b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        for (c in StartCommand.entries) assertFalse(c.name, b.ok(c))
        assertEquals(5, b.steps.size)
        val o = b.outcome(AttemptResult.NO_MUSIC, 9L)
        assertEquals(listOf(1, 2, 1, 1), listOf(o.resumes, o.plays, o.launches, o.playPauses))
        assertEquals(listOf(PlayMethod.APP_BUTTON, PlayMethod.SYSTEM_KEY, PlayMethod.SYSTEM_KEY), o.methods)
        assertEquals(StartCommand.RESUME, o.steps.first().cmd)
        assertNull(o.steps.first().method)
    }

    @Test
    fun `ripresa dopo PLAY e apertura resta disponibile una volta`() {
        val b = AttemptBudget()
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        b.record(StartCommand.LAUNCH)
        assertTrue(b.ok(StartCommand.RESUME))
        b.record(StartCommand.RESUME)
        assertFalse(b.ok(StartCommand.RESUME))
    }

    @Test
    fun `ripresa mai in chiamata o con musica in partenza o che suona`() {
        val b = AttemptBudget()
        for (ph in PlaybackPhase.entries) for (call in listOf(false, true)) {
            val ok = b.allows(StartCommand.RESUME, ph, call)
            assertEquals("$ph call=$call", ph == PlaybackPhase.STOPPED && !call, ok)
        }
        assertFalse(AttemptBudget(maxResumes = 0).ok(StartCommand.RESUME))
    }

    @Test
    fun `record RESUME con un metodo lo ignora`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME, PlayMethod.SESSION)
        assertTrue(b.methods.isEmpty())
        assertEquals(listOf(AttemptStep(StartCommand.RESUME, null)), b.steps)
        assertEquals(0, b.plays)
        assertEquals(null, MediaKeys.keyFor(StartCommand.RESUME))
    }

    @Test
    fun `fasi STARTING e PLAYING bloccano tutti i comandi anche dopo la ripresa`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        for (c in StartCommand.entries) for (ph in listOf(PlaybackPhase.STARTING, PlaybackPhase.PLAYING)) {
            assertFalse("$c $ph", b.allows(c, ph, false, playPauseEnabled = true))
        }
    }

    // =====================================================================================
    // MethodRanker con R
    // =====================================================================================

    private fun judge(r: AttemptResult, vararg s: AttemptStep, m: Boolean? = null) = MethodRanker.judge(outcome(r, *s), m)

    @Test
    fun `judge R in ogni posizione`() {
        val bt = play(PlayMethod.APP_BUTTON)
        assertEquals(listOf(R to true), judge(AttemptResult.PLAYING, resume))
        assertEquals(listOf(R to false), judge(AttemptResult.NO_MUSIC, resume))
        assertEquals(listOf(R to false, B to true), judge(AttemptResult.PLAYING, resume, bt))
        assertEquals(listOf(B to false, R to true), judge(AttemptResult.PLAYING, bt, resume))
        assertEquals(
            listOf(B to false, R to false, L to true),
            judge(AttemptResult.PLAYING, bt, resume, launch, bt),
        )
        assertEquals(listOf(R to false, L to true), judge(AttemptResult.PLAYING, resume, launch))
        // Dopo l'apertura la ripresa non conta (appartiene all'apertura).
        assertEquals(listOf(L to true), judge(AttemptResult.PLAYING, launch, resume))
        assertEquals(listOf(B to false, L to false), judge(AttemptResult.NO_MUSIC, bt, launch, resume))
        // Riserva per ultima: nessun successo.
        assertEquals(listOf(R to false, B to false), judge(AttemptResult.PLAYING, resume, bt, pp))
        // Doppia R (impossibile col tetto): una voce sola.
        assertEquals(listOf(R to true), judge(AttemptResult.PLAYING, resume, resume))
    }

    @Test
    fun `judge R con un'altra app che suona e senza verdetti`() {
        assertTrue(judge(AttemptResult.PLAYING, resume, m = false).isEmpty())
        assertEquals(
            listOf(B to false), judge(AttemptResult.PLAYING, play(PlayMethod.APP_BUTTON), resume, m = false),
        )
        assertTrue(judge(AttemptResult.CANCELLED, resume).isEmpty())
        assertTrue(judge(AttemptResult.STILL_STARTING, resume, play(PlayMethod.SESSION)).isEmpty())
        // Verdetti vuoti: statistiche invariate (nessun tentativo contato).
        val s = AppMethodStats(R, 3, mapOf(R to MethodCount(1, 0, 0, 1)))
        assertEquals(s, MethodRanker.update(s, emptyList()))
    }

    @Test
    fun `resumeBeforeLaunch casi`() {
        val all = setOf(R)
        assertTrue(MethodRanker.resumeBeforeLaunch(MethodRanker.DEFAULT_ORDER, all))
        assertFalse(MethodRanker.resumeBeforeLaunch(MethodRanker.DEFAULT_ORDER, emptySet()))
        assertFalse(MethodRanker.resumeBeforeLaunch(listOf(S, B, K, L, R), all))
        assertTrue(MethodRanker.resumeBeforeLaunch(listOf(S, B, K, R), all))
        assertFalse(MethodRanker.resumeBeforeLaunch(listOf(S, B, K, L), all))
        assertFalse(MethodRanker.resumeBeforeLaunch(emptyList(), all))
        assertTrue(MethodRanker.resumeBeforeLaunch(listOf(L, R).reversed(), all))
    }

    @Test
    fun `R rifiutata 3 volte di fila mentre l'apertura riesce va dopo l'apertura e l'apertura passa per prima`() {
        var s: AppMethodStats? = null
        repeat(3) {
            s = MethodRanker.update(s, judge(AttemptResult.PLAYING, resume, play(PlayMethod.APP_BUTTON), launch, play(PlayMethod.APP_BUTTON)))
        }
        val st = s!!
        assertEquals(L, st.preferred)
        assertEquals(3, st.counts[R]!!.streakKo)
        val plan = MethodRanker.order(st)
        assertEquals(listOf(L, S, N, K, R, B), plan)
        assertFalse(MethodRanker.resumeBeforeLaunch(plan, setOf(R)))
        assertTrue(MethodRanker.launchFirst(plan, setOf(R, B, K, L), noSession = true, openAppFirst = false, stats = st))
        // Esplorazione: ordine standard, R di nuovo prima dell'apertura e niente apertura per prima.
        val explore = st.copy(attempts = 9)
        assertTrue(MethodRanker.isExploration(explore))
        val p2 = MethodRanker.order(explore)
        assertEquals(MethodRanker.DEFAULT_ORDER, p2)
        assertTrue(MethodRanker.resumeBeforeLaunch(p2, setOf(R)))
        assertFalse(MethodRanker.launchFirst(p2, setOf(R, B, K, L), true, false, explore))
        assertEquals(R, MethodRanker.first(p2, setOf(R, B, K, L)))
    }

    @Test
    fun `R e apertura entrambe fallite 3 volte R resta prima dell'apertura`() {
        // Nessun preferito: i falliti in fondo nell'ordine standard, quindi R ancora prima di L.
        var s: AppMethodStats? = null
        repeat(3) {
            s = MethodRanker.update(s, judge(AttemptResult.NO_MUSIC, resume, play(PlayMethod.APP_BUTTON), launch, play(PlayMethod.APP_BUTTON)))
        }
        val plan = MethodRanker.order(s)
        assertNull(s!!.preferred)
        assertEquals(listOf(S, N, K, R, B, L), plan)
        assertTrue(MethodRanker.resumeBeforeLaunch(plan, setOf(R)))
    }

    @Test
    fun `R riuscita diventa il preferito e va per prima`() {
        val s = MethodRanker.update(null, judge(AttemptResult.PLAYING, resume))
        assertEquals(R, s.preferred)
        val plan = MethodRanker.order(s)
        assertEquals(R, plan.first())
        assertEquals(R, MethodRanker.first(plan, setOf(R, B, K)))
        // Con la sessione disponibile (completa) R non è disponibile: primo S.
        assertEquals(S, MethodRanker.first(plan, setOf(S, B, K)))
        assertEquals(
            listOf(PlayMethod.SESSION, PlayMethod.NOTIFICATION, PlayMethod.APP_BUTTON, PlayMethod.SYSTEM_KEY),
            MethodRanker.playOrder(plan),
        )
        assertFalse(MethodRanker.launchFirst(plan, setOf(R, L), true, false, s))
    }

    @Test
    fun `apertura con 2 successi di fila ma R prima nel piano niente apertura per prima`() {
        val st = AppMethodStats(
            preferred = R, attempts = 4,
            counts = mapOf(R to MethodCount(1, 0, 0, 1), L to MethodCount(2, 0, 0, 2)),
        )
        val plan = MethodRanker.order(st)
        assertFalse(MethodRanker.launchFirst(plan, setOf(R, L), true, false, st))
        // Senza R disponibile (pacchetto senza servizio) l'apertura è prima tra i disponibili? No: S,B,K vengono prima.
        assertEquals(B, MethodRanker.first(plan, setOf(B, L)))
    }

    /**
     * Regressione (rischio 5 del piano, correzione 1 della revisione): se l'app ferma la musica quando
     * AlwaysMu chiude il collegamento a fine tentativo, ogni tentativo finisce PLAYING; il controllo
     * 3 s dopo la chiusura ([BrowserResume.DROP_CHECK_MS]) cambia il verdetto di R in fallimento
     * ([MethodRanker.afterDrop]): dopo 3 tentativi di fila R va dopo l'apertura e il ciclo finisce.
     */
    @Test
    fun `regressione R declassata dopo la fermata alla chiusura nessun ciclo infinito`() {
        var s: AppMethodStats? = null
        repeat(3) {
            val rBefore = s?.counts?.get(R)
            s = MethodRanker.update(s, judge(AttemptResult.PLAYING, resume))
            assertEquals(R, s!!.preferred)
            s = MethodRanker.afterDrop(s, rBefore)
        }
        val st = s!!
        assertNull(st.preferred)
        assertEquals(3, st.counts[R]!!.streakKo)
        assertEquals(0, st.counts[R]!!.ok)
        assertEquals(3, st.counts[R]!!.ko)
        val plan = MethodRanker.order(st)
        assertEquals(listOf(S, N, B, K, L, R), plan)
        assertFalse(MethodRanker.resumeBeforeLaunch(plan, setOf(R)))
    }

    // =====================================================================================
    // Compatibilità con la 1.0.12 (testi letterali e codice vero del tag)
    // =====================================================================================

    private val ameth1012 = "AMMETH1\ncom.spotify.music;L;12;S=0,4,4,0;B=1,2,0,0;K=0,1,1,0;L=8,1,0,3"

    @Test
    fun `AMMETH1 della 1_0_12 letto e riscritto byte per byte senza voce R`() {
        val book = MethodStatsCodec.parse(ameth1012)
        assertEquals(ameth1012, MethodStatsCodec.write(book))
        assertFalse(MethodStatsCodec.write(book).contains("R="))
        assertEquals(listOf(L, StartMethod.NOTIFICATION, R, B, K, S), MethodRanker.order(book[pkg]))
        // La 1.0.12 vera legge lo stesso testo allo stesso modo.
        assertEquals(ameth1012, MethodStatsCodec1012.write(MethodStatsCodec1012.parse(ameth1012)))
    }

    @Test
    fun `AMMETH1 della 1_0_12 con voci a 3 numeri`() {
        val old = "AMMETH1\ncom.spotify.music;S;3;S=2,0,0;B=0,1,1"
        val back = MethodStatsCodec.parse(old)[pkg]!!
        assertEquals(MethodCount(2, 0, 0, 0), back.counts[S])
        assertEquals("AMMETH1\ncom.spotify.music;S;3;S=2,0,0,0;B=0,1,1,0", MethodStatsCodec.write(MethodStatsCodec.parse(old)))
    }

    @Test
    fun `la 1_0_12 legge dati con R scarta R e il preferito R senza perdere la riga`() {
        val withR = "AMMETH1\ncom.spotify.music;R;7;S=0,4,4,0;R=5,1,0,3;B=1,2,0,0;L=2,0,0,1\ncom.aspiro.tidal;B;2;R=0,3,3,0;B=2,0,0,2"
        // Nuova versione: andata e ritorno esatto.
        assertEquals(withR, MethodStatsCodec.write(MethodStatsCodec.parse(withR)))
        val old = MethodStatsCodec1012.parse(withR)
        assertEquals(listOf(pkg, "com.aspiro.tidal"), old.keys.toList())
        val sp = old[pkg]!!
        assertNull("preferito R scartato dalla 1.0.12", sp.preferred)
        assertEquals(7, sp.attempts)
        assertEquals(setOf("SESSION", "APP_BUTTON", "LAUNCH"), sp.counts.keys.map { it.name }.toSet())
        assertEquals(StartMethod1012.APP_BUTTON, old["com.aspiro.tidal"]!!.preferred)
        // La 1.0.12 senza preferito usa l'ordine standard con i falliti in fondo: S (3 fallimenti) in fondo.
        assertEquals("BKLS", MethodRanker1012.codes(MethodRanker1012.order(sp)))
        // Se la 1.0.12 riscrive, le voci R spariscono (perdita accettabile in un ritorno alla 1.0.12).
        val rewritten = MethodStatsCodec1012.write(old)
        assertFalse(rewritten.contains("R="))
        assertTrue(rewritten.contains("com.spotify.music;-;7;"))
        // E la nuova versione rilegge il testo della 1.0.12 senza errori.
        assertNull(MethodStatsCodec.parse(rewritten)[pkg]!!.preferred)
    }

    private val amlog1012 = listOf(
        "AMLOG1",
        "1764000000000|ON|||0",
        "1764000001000|OUT+||BLUETOOTH_A2DP|0",
        "1764000002000|GRACE|||5000",
        "1764000010000|TRY|com.spotify.music|SBKL|0",
        "1764000010100|CMD|com.spotify.music|S|0",
        "1764000013200|CMD|com.spotify.music|L|0",
        "1764000019300|CMD|com.spotify.music|PP|0",
        "1764000021000|RES|com.spotify.music|PLAYING|11000",
        "1764000021001|NOTE||CMD|20001",
    ).joinToString("\n")

    @Test
    fun `AMLOG1 della 1_0_12 letto e formattato come nella 1_0_12`() {
        val zone = ZoneId.of("Europe/Rome")
        val now = EventLog.parse(amlog1012)
        val old = EventLog1012.parse(amlog1012)
        assertEquals(9, now.size)
        assertEquals(amlog1012, EventLog.write(now))
        // Uguale alla 1.0.12 salvo la prima nota, che dal Piano N° 7 è in ms esatti.
        val before = EventLogFormat1012.lines(old, zone)
        val after = EventLogFormat.lines(now, zone)
        assertEquals(before.dropLast(1), after.dropLast(1))
        assertEquals("17:00:21.001  Prima nota 20001 ms dopo la connessione (dopo un comando di AlwaysMu)", after.last())
    }

    @Test
    fun `la 1_0_12 legge un registro nuovo scarta BRW e mostra CMD R come comando generico`() {
        val fresh = EventLog.write(
            listOf(
                LogEvent(1764000010000L, LogType.ATTEMPT, pkg, "SRBKL"),
                LogEvent(1764000010100L, LogType.COMMAND, pkg, "R"),
                LogEvent(1764000010500L, LogType.BROWSER, pkg, "PLAY_ML", 400L),
                LogEvent(1764000013000L, LogType.RESULT, pkg, "PLAYING", 3000L),
            ),
        )
        val old = EventLog1012.parse(fresh)
        assertEquals(3, old.size)
        val texts = old.map { EventLogFormat1012.text(it) }
        assertTrue(texts[0], texts[0].contains("sessione → tasto all'app → tasto di sistema → apertura dell'app"))
        assertEquals("Comando a Spotify: comando", texts[1])
        // La 1.0.12 che riscrive perde la riga BRW, il resto resta identico.
        val rewritten = EventLog1012.write(old)
        assertFalse(rewritten.contains("|BRW|"))
        assertEquals(3, EventLog.parse(rewritten).size)
    }

    // =====================================================================================
    // Interazione con PauseArming / PauseDetector / FirstNote
    // =====================================================================================

    @Test
    fun `ripresa riuscita arma il flusso e la prima nota e di AlwaysMu`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        // Come finishPlaying: steps non vuoti → onStartedByCommand.
        assertTrue(b.steps.isNotEmpty())
        val arming = PauseArming()
        if (b.steps.isNotEmpty()) arming.onStartedByCommand(1_000L)
        assertTrue(arming.armed)
        assertEquals("CMD", FirstNote.who(b.steps.isNotEmpty(), false))
        // Anche una ripresa con «musica già in partenza» (nessun play inviato) conta come comando.
        assertEquals("CMD", FirstNote.who(true, false))
    }

    @Test
    fun `chiusura dopo la ripresa la musica tagliata entro 1 s non e una pausa e vista dopo 30 s la copre il DROP`() {
        // Ordine reale in finishPlaying → finishAttempt: onStartedByCommand, poi closeBrowser → onStopSeen.
        val t = 5_000_000L
        val arming = PauseArming()
        val det = PauseDetector()
        det.onPoll(true, true, false, t)
        arming.onStartedByCommand(t)
        arming.onStopSeen()
        // Fermata vista dal callback del flusso dopo ~1 s: non è una pausa.
        val d1 = PauseDetector().apply { onPoll(true, true, false, t) }
        assertFalse(d1.onPoll(false, true, false, t + 1_200L, PauseArming.quickPause(arming.commandStartAtMs, t + 1_200L)))
        // Fermata vista dal callback entro 10 s dalla chiusura: silenziosa anche per la conferma.
        assertTrue(BrowserResume.quietAfterClose(closedAt = t, stopSeenAt = t + 1_200L))
        // Vista solo dal controllo periodico dopo 30 s: non è più «vicina alla chiusura» (una pausa vera
        // dell'utente a t+25 s deve contare). La copre il controllo DROP a 3 s dalla chiusura
        // ([BrowserResume.DROP_CHECK_MS]), che azzera il rilevatore: qui lo si simula.
        assertFalse(BrowserResume.quietAfterClose(closedAt = t, stopSeenAt = t + 30_000L))
        assertTrue(BrowserResume.DROP_CHECK_MS < BrowserResume.CLOSE_QUIET_MS)
        assertTrue(BrowserResume.dropConfirmed(PlaybackPhase.STOPPED, true, false, false, true, false, true))
        det.reset()
        assertFalse(det.onPoll(false, true, false, t + 30_000L, PauseArming.quickPause(arming.commandStartAtMs, t + 30_000L)))
    }

    @Test
    fun `chiusura senza collegamento tenuto non tocca la regola rapida`() {
        // closeBrowser() del servizio chiama onStopSeen solo se il controller c'era (true). Simula false.
        val arming = PauseArming()
        arming.onStartedByCommand(10_000L)
        val closedWithController = false
        if (closedWithController) arming.onStopSeen()
        assertTrue(PauseArming.quickPause(arming.commandStartAtMs, 12_000L))
    }

    // =====================================================================================
    // Fase della riproduzione vista dal controller della ripresa (standard)
    // =====================================================================================

    /**
     * Regressione (correzione 6 della revisione, solo standard): la sessione dell'app riporta PLAYING ma
     * suona altrove (Spotify Connect, Cast). Lo snapshot del controller della ripresa conta solo se è in
     * partenza, o se suona con il flusso locale attivo: niente falso successo, si invia il play.
     */
    @Test
    fun `sessione remota che suona nessun falso successo della ripresa nella standard`() {
        val now = 100_000L
        val remote = SessionSnapshot(pkg, PlaybackPhases.STATE_PLAYING, now - 1_000L)
        val kept = listOfNotNull(BrowserResume.resumeSnapshot(remote, localActive = false))
        val phase = PlaybackPhases.of(streamActive = false, sessions = kept, nowMs = now)
        assertEquals(PlaybackPhase.STOPPED, phase)
        assertEquals(ConnectDecision.PLAY, BrowserResume.onConnected(false, true, true, true, phase))
        assertEquals(VerifyResult.STOPPED, StartupVerify.next(phase, 4_000L, 4_000L).result)
        // Con la musica sul telefono lo snapshot vale.
        assertEquals(remote, BrowserResume.resumeSnapshot(remote, localActive = true))
    }

    @Test
    fun `sessione in caricamento senza orario non blocca il play`() {
        val now = 100_000L
        val s = listOf(SessionSnapshot(pkg, PlaybackPhases.STATE_BUFFERING, 0L))
        val phase = PlaybackPhases.of(false, s, now)
        assertEquals(PlaybackPhase.STOPPED, phase)
        assertEquals(ConnectDecision.PLAY, BrowserResume.onConnected(false, true, true, true, phase))
        val fresh = PlaybackPhases.of(false, listOf(SessionSnapshot(pkg, PlaybackPhases.STATE_CONNECTING, now - 500)), now)
        assertEquals(ConnectDecision.SKIP_PLAY, BrowserResume.onConnected(false, true, true, true, fresh))
        assertNotNull(fresh)
    }
}
