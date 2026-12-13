package com.alwaysmu.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * QA dell'ondata 2 di main_muse (commit ea24450): rampa del volume (28), apprendimento «apri
 * prima l'app» (24), rete per app (26), AttemptNotice e CheckSchedule (55, 60), ore di silenzio
 * per profilo (16), azione senza niente da riprendere e URI della playlist (13), AMDEV8,
 * DeviceRows (keptChoice, summary), SnackbarPolicy, StatusAnnounce, SnoozePolicy.restoreAfterUndo
 * e IntervalSteps. Bordi e combinazioni non coperti dai test esistenti (QaOndata1Test compreso).
 * I tre test che erano «GUASTO» (limite dell'URI, surrogati, riassunto con URI non valido)
 * passano con le correzioni di B; le attese sugli URI seguono l'elenco chiuso di schemi.
 */
class QaOndata2Test {

    private val spotify = "com.spotify.music"

    private val ownListeners = mutableListOf<() -> Unit>()

    @After
    fun tearDown() {
        for (l in ownListeners) {
            CheckSchedule.removeListener(l)
            AttemptNotice.removeListener(l)
        }
        ownListeners.clear()
        CheckSchedule.clear()
    }

    private fun track(l: () -> Unit): () -> Unit = l.also { ownListeners += it }

    private fun bt(name: String = "Cuffie", addr: String = "AB:CD") = DeviceKey(DeviceKind.BLUETOOTH, name, addr)
    private fun wired(name: String = "USB") = DeviceKey(DeviceKind.WIRED, name, "")
    private val car = DeviceKey(DeviceKind.CAR, "", "")
    private val allKeys get() = listOf(bt(), wired(), car, DeviceKey.SPEAKER)

    private fun roundTrip(p: DeviceProfile): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(DeviceProfileCodec.write(listOf(p))), p.key)

    // ------------------------------------------------------------------
    // 28 VolumeRampPolicy
    // ------------------------------------------------------------------

    @Test
    fun `28 preStartIndex - proprieta su tutte le terne piccole`() {
        for (max in 1..25) for (from in -2..max + 2) for (to in -2..max + 2) {
            val f = from.coerceIn(0, max)
            val t = to.coerceIn(0, max)
            val pre = VolumeRampPolicy.preStartIndex(from, to, max)
            val msg = "from=$from to=$to max=$max pre=$pre"
            assertTrue(msg, pre in 0..max)
            if (t <= f) {
                // Discesa o già al target: si resta dove si è (mai una discesa prima del play).
                assertEquals(msg, f, pre)
                continue
            }
            // Mai sotto il volume attuale né sopra il target; esattamente 2 sotto se c'è spazio.
            assertTrue(msg, pre in f..t)
            assertEquals(msg, if (t - f >= VolumeRampPolicy.START_BELOW_STEPS) t - 2 else f, pre)
            assertTrue(msg, pre < t)
            // Dopo PLAYING la salita da pre: al massimo 2 passi, ultimo = target, mai sopra.
            val plan = VolumeRampPolicy.plan(pre, to, max)
            assertTrue(msg, plan.isNotEmpty())
            assertEquals(msg, t, plan.last())
            assertTrue(msg, plan.size <= VolumeRampPolicy.START_BELOW_STEPS)
            assertTrue(msg, plan.all { it in (pre + 1)..t })
        }
    }

    @Test
    fun `28 preStartIndex - target 0, target massimo e corrente sopra il target`() {
        // Target 0: niente da alzare, nessun cambio.
        assertEquals(5, VolumeRampPolicy.preStartIndex(5, 0, 15))
        assertEquals(0, VolumeRampPolicy.preStartIndex(0, 0, 15))
        // Target = massimo.
        assertEquals(13, VolumeRampPolicy.preStartIndex(0, 15, 15))
        assertEquals(14, VolumeRampPolicy.preStartIndex(14, 15, 15))
        assertEquals(listOf(15), VolumeRampPolicy.plan(14, 15, 15))
        // Target sopra il massimo: limitato al massimo.
        assertEquals(13, VolumeRampPolicy.preStartIndex(0, 99, 15))
        // Corrente sopra il target (es. l'utente ha alzato): nessuna discesa prima del play.
        assertEquals(12, VolumeRampPolicy.preStartIndex(12, 8, 15))
        assertTrue(VolumeRampPolicy.plan(12, 8, 15).isEmpty())
        // Massimo non valido: il corrente com'è (il servizio non applica nulla se pre = corrente).
        assertEquals(7, VolumeRampPolicy.preStartIndex(7, 3, 0))
        assertEquals(7, VolumeRampPolicy.preStartIndex(7, 3, -1))
    }

    @Test
    fun `28 holdsRamp - tabella completa`() {
        for (attempt in listOf(false, true)) for (playing in listOf(false, true)) {
            assertEquals("$attempt $playing", attempt && !playing, VolumeRampPolicy.holdsRamp(attempt, playing))
        }
    }

    @Test
    fun `28 shouldAbortAfterJump - senza salto o con passo di uno coincide con shouldAbort`() {
        for (e in -2..20) for (c in -5..25) for (j in listOf<Int?>(null, e, e - 1, e + 3)) {
            assertEquals(
                "e=$e c=$c j=$j",
                VolumeRampPolicy.shouldAbort(e, c),
                VolumeRampPolicy.shouldAbortAfterJump(e, c, j),
            )
        }
    }

    @Test
    fun `28 shouldAbortAfterJump - dopo un salto tollera solo tra la partenza e il passo, verso l alto sempre 1`() {
        for (e in 0..20) for (c in -2..25) for (j in -2..(e - 2)) {
            val a = VolumeRampPolicy.shouldAbortAfterJump(e, c, j)
            val msg = "e=$e c=$c j=$j"
            // Verso l'alto la tolleranza resta ±1 qualunque sia il salto.
            if (c > e + VolumeRampPolicy.TOLERANCE) assertTrue(msg, a)
            // Tra il volume di partenza e l'atteso (+1): la rampa continua.
            if (c in j..(e + VolumeRampPolicy.TOLERANCE)) assertFalse(msg, a)
            // Sotto il volume di partenza: abbassato a mano, si ferma.
            if (c < j) assertTrue(msg, a)
        }
    }

    /** Simula i passi del servizio con un dispositivo che riporta il volume con [lag] letture di ritardo. */
    private fun simulateRamp(from: Int, target: Int, max: Int, lag: Int): Pair<Boolean, List<Int>> {
        val set = mutableListOf(from)
        fun read(): Int = set[maxOf(0, set.size - 1 - lag)]
        val pre = VolumeRampPolicy.preStartIndex(from, target, max)
        if (pre != from) set += pre
        // finishPlaying: si rilegge il volume e si pianifica da lì.
        val current = read()
        val steps = VolumeRampPolicy.plan(current, target, max)
        var expected = current
        var jumpFrom: Int? = null
        for (step in steps) {
            val now = read()
            if (VolumeRampPolicy.shouldAbortAfterJump(expected, now, jumpFrom)) return false to set
            if (now >= target) return true to set
            set += step
            jumpFrom = expected.takeIf { step - it > 1 }
            expected = step
        }
        return true to set
    }

    @Test
    fun `28 salita simulata con Bluetooth in ritardo di 1 o 2 letture - nessuna interruzione, mai sopra il target`() {
        for (max in listOf(15, 25, 100)) for (from in 0..max) for (target in 0..max) for (lag in 0..2) {
            val (ok, set) = simulateRamp(from, target, max, lag)
            val msg = "from=$from target=$target max=$max lag=$lag set=$set"
            assertTrue(msg, ok)
            if (target > from) {
                assertEquals(msg, target, set.last())
                // Mai sopra il target, monotona dalla prima impostazione.
                assertTrue(msg, set.drop(1).all { it <= target })
                assertEquals(msg, set.drop(1), set.drop(1).sorted())
            } else {
                assertEquals(msg, listOf(from), set)
            }
        }
    }

    // ------------------------------------------------------------------
    // 24 CallLikeLearnPolicy
    // ------------------------------------------------------------------

    @Test
    fun `24 candidate - tabella di verita completa con la finestra dopo la chiamata ai bordi`() {
        val now = 1_000_000L
        val win = CallLikeLearnPolicy.AFTER_CALL_EXCLUDE_MS
        // callEndedAt e se la finestra lo esclude.
        val endings = listOf(
            0L to false, -1L to false, Long.MIN_VALUE to false,
            now to true, now - 1 to true, now - win + 1 to true,
            now - win to false, now - win - 1 to false, 1L to false,
            now + 5_000 to true, // fine chiamata «nel futuro»: fail-closed, non si impara
        )
        val kinds = listOf<DeviceKind?>(null) + DeviceKind.entries
        var learned = 0
        for (callLike in listOf(false, true)) for (inCall in listOf(false, true)) for (kind in kinds)
            for (open in listOf<Boolean?>(null, true, false)) for (commanded in listOf(false, true))
                for ((ended, excluded) in endings) {
                    val expected = callLike && !inCall && kind == DeviceKind.BLUETOOTH && open == null &&
                        commanded && !excluded
                    val got = CallLikeLearnPolicy.candidate(callLike, inCall, kind, open, commanded, now, ended)
                    assertEquals("$callLike $inCall $kind $open $commanded $ended", expected, got)
                    if (got) learned++
                }
        // Solo la riga Bluetooth senza scelta, comandata, fuori finestra: 6 finali validi.
        assertEquals(6, learned)
    }

    @Test
    fun `24 candidate - telefono appena acceso senza chiamate e finestra esatta di 30 s`() {
        // Pochi secondi dopo il boot, nessuna chiamata vista (0): si impara.
        assertTrue(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, null, true, 5_000L, 0L))
        // Chiamata finita all'istante 1 e adesso 30 001: esattamente 30 s dopo, si impara.
        assertTrue(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, null, true, 30_001L, 1L))
        assertFalse(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, null, true, 30_000L, 1L))
        // Orologio enorme: nessun overflow che riapra la finestra.
        assertTrue(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, null, true, Long.MAX_VALUE, 1L))
    }

    @Test
    fun `24 confirm - tabella di verita completa e seconda lettura dopo una scelta manuale`() {
        var count = 0
        for (callLike in listOf(false, true)) for (inCall in listOf(false, true)) for (same in listOf(false, true))
            for (playing in listOf(false, true)) for (open in listOf<Boolean?>(null, true, false)) {
                val got = CallLikeLearnPolicy.confirm(callLike, inCall, same, playing, open)
                assertEquals("$callLike $inCall $same $playing $open", callLike && !inCall && same && playing && open == null, got)
                if (got) count++
            }
        assertEquals(1, count)
        // Prima lettura sì, poi nei 500 ms l'utente sceglie «no» in «Dispositivi»: non si impara.
        assertTrue(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, null, true, 100_000L, 0L))
        assertFalse(CallLikeLearnPolicy.confirm(true, false, sameKey = true, musicPlaying = true, profileOpenFirst = false))
        // Dopo l'apprendimento (true) né prima né seconda lettura scattano di nuovo.
        assertFalse(CallLikeLearnPolicy.candidate(true, false, DeviceKind.BLUETOOTH, true, true, 100_000L, 0L))
        assertFalse(CallLikeLearnPolicy.confirm(true, false, sameKey = true, musicPlaying = true, profileOpenFirst = true))
        assertEquals(500L, CallLikeLearnPolicy.CONFIRM_DELAY_MS)
    }

    // ------------------------------------------------------------------
    // 26 NetworkPolicy per app e chiave delle preferenze
    // ------------------------------------------------------------------

    @Test
    fun `26 waitsForNetwork con blocksStart e shouldRecheck - un app con contenuti scaricati non aspetta mai`() {
        for (offline in listOf(false, true)) for (state in NetworkState.entries) {
            val waits = NetworkPolicy.waitsForNetwork(offline)
            assertEquals(!offline, waits)
            val blocks = NetworkPolicy.blocksStart(waits, state)
            assertEquals("$offline $state", !offline && state == NetworkState.OFFLINE, blocks)
        }
        // Sequenza: rete persa → tornata. Senza contenuti scaricati si blocca e poi si ricontrolla.
        var prev: NetworkState? = null
        val seq = listOf(NetworkState.ONLINE, NetworkState.OFFLINE, NetworkState.UNKNOWN, NetworkState.ONLINE,
            NetworkState.OFFLINE, NetworkState.ONLINE)
        val rechecks = mutableListOf<Int>()
        for ((i, s) in seq.withIndex()) {
            if (NetworkPolicy.shouldRecheck(prev, s)) rechecks += i
            prev = s
        }
        // OFFLINE → UNKNOWN → ONLINE non ricontrolla subito (solo OFFLINE → ONLINE diretto).
        assertEquals(listOf(5), rechecks)
    }

    @Test
    fun `26 Prefs withPackage - copia nuova, idempotente, l originale non cambia e chiave propria`() {
        val original = setOf("a.b", spotify)
        val on = Prefs.withPackage(original, "c.d", true)
        assertEquals(setOf("a.b", spotify, "c.d"), on)
        assertEquals(setOf("a.b", spotify), original)
        assertEquals(on, Prefs.withPackage(on, "c.d", true))
        val off = Prefs.withPackage(on, spotify, false)
        assertEquals(setOf("a.b", "c.d"), off)
        assertEquals(off, Prefs.withPackage(off, spotify, false))
        assertTrue(Prefs.withPackage(emptySet(), "x.y", false).isEmpty())
        // La chiave speciale della predefinita non è mai la chiave usata dal servizio (si usa il
        // pacchetto risolto): un set con solo la speciale non vale per il pacchetto.
        val special = Prefs.withPackage(emptySet(), DefaultMusicAppPolicy.KEY, true)
        assertFalse(spotify in special)
        assertEquals("offline_content_pkgs", Prefs.KEY_OFFLINE_CONTENT)
        assertFalse(Prefs.KEY_OFFLINE_CONTENT == Prefs.KEY_PLAY_FROM_SEARCH)
    }

    // ------------------------------------------------------------------
    // 60 AttemptNotice
    // ------------------------------------------------------------------

    @Test
    fun `60 failureLabel - spazi, segnaposto della predefinita e nomi validi`() {
        assertEquals("Spotify", AttemptNotice.failureLabel("Spotify"))
        assertEquals("Spotify", AttemptNotice.failureLabel("  Spotify\t"))
        assertEquals("YouTube Music", AttemptNotice.failureLabel("YouTube Music"))
        assertNull(AttemptNotice.failureLabel(""))
        assertNull(AttemptNotice.failureLabel("   "))
        assertNull(AttemptNotice.failureLabel("\n\t"))
        assertNull(AttemptNotice.failureLabel(" "))
        assertNull(AttemptNotice.failureLabel(DefaultMusicAppPolicy.KEY))
        assertNull(AttemptNotice.failureLabel("  ${DefaultMusicAppPolicy.KEY} "))
        // Varianti che non sono il segnaposto si mostrano (non è mai un nome di dispositivo).
        assertEquals("@default_music_app2", AttemptNotice.failureLabel("@default_music_app2"))
    }

    @Test
    fun `60 failure - istantanea atomica con uno scrittore e lettori concorrenti`() {
        val base = AttemptNotice.failure.seq
        val writes = 20_000
        val stop = AtomicBoolean(false)
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val readers = (0 until 3).map {
            Thread {
                var last = base
                while (!stop.get()) {
                    val f = AttemptNotice.failure
                    if (f.seq > base && f.appLabel != "L${f.seq}") errors += "seq=${f.seq} label=${f.appLabel}"
                    if (f.seq < last) errors += "seq tornato indietro: $last → ${f.seq}"
                    last = f.seq
                }
            }.apply { start() }
        }
        // Un solo scrittore: il seq di ogni fallimento è noto in anticipo.
        for (i in 1..writes) AttemptNotice.onFailure("L${base + i}")
        stop.set(true)
        readers.forEach { it.join(10_000) }
        assertTrue(errors.take(5).toString(), errors.isEmpty())
        assertEquals(base + writes, AttemptNotice.failureSeq)
        assertEquals("L${base + writes}", AttemptNotice.failureAppLabel)
    }

    @Test
    fun `60 notifyEach - eccezioni di ogni tipo non fermano gli altri, conteggio dei falliti`() {
        val called = mutableListOf<Int>()
        val listeners = listOf<() -> Unit>(
            { called += 0; throw IllegalStateException("x") },
            { called += 1 },
            { called += 2; throw java.io.IOException("checked") },
            { called += 3; error("kotlin error()") },
            { called += 4 },
            { called += 5; throw UnsupportedOperationException() },
        )
        assertEquals(4, notifyEach(listeners))
        assertEquals(listOf(0, 1, 2, 3, 4, 5), called)
        assertEquals(0, notifyEach(emptyList()))
    }

    @Test
    fun `60 notifyEach - un Error non e un eccezione e si propaga (comportamento documentato)`() {
        val after = AtomicInteger()
        try {
            notifyEach(listOf<() -> Unit>({ throw NotImplementedError("TODO()") }, { after.incrementAndGet(); Unit }))
            fail("atteso NotImplementedError")
        } catch (_: NotImplementedError) {
            // atteso: catch (Exception) non prende gli Error (TODO(), StackOverflowError…)
        }
        assertEquals(0, after.get())
    }

    @Test
    fun `60 AttemptNotice - un ascoltatore che lancia non blocca gli altri ne i contatori`() {
        val seen = AtomicInteger()
        AttemptNotice.addListener(track { throw RuntimeException("rotto") })
        AttemptNotice.addListener(track { seen.incrementAndGet(); Unit })
        val f0 = AttemptNotice.failureSeq
        val s0 = AttemptNotice.successSeq
        AttemptNotice.onFailure("Spotify")
        AttemptNotice.onSuccess()
        assertEquals(2, seen.get())
        assertEquals(f0 + 1, AttemptNotice.failureSeq)
        assertEquals(s0 + 1, AttemptNotice.successSeq)
        assertEquals("Spotify", AttemptNotice.failureAppLabel)
    }

    @Test
    fun `60 AttemptNotice - scrittori concorrenti mentre altri thread aggiungono e tolgono ascoltatori`() {
        val f0 = AttemptNotice.failureSeq
        val s0 = AttemptNotice.successSeq
        val threads = 4
        val per = 2_000
        val start = CountDownLatch(1)
        val errors = AtomicReference<Throwable?>(null)
        val calls = AtomicInteger()
        val stable = track { calls.incrementAndGet(); Unit }
        AttemptNotice.addListener(stable)
        val writers = (0 until threads).map { t ->
            Thread {
                try {
                    start.await()
                    repeat(per) { i -> if ((i + t) % 2 == 0) AttemptNotice.onFailure("A$t") else AttemptNotice.onSuccess() }
                } catch (e: Throwable) {
                    errors.compareAndSet(null, e)
                }
            }.apply { start() }
        }
        val churn = Thread {
            try {
                start.await()
                repeat(5_000) {
                    val l: () -> Unit = { throw IllegalStateException("effimero") }
                    AttemptNotice.addListener(l)
                    AttemptNotice.removeListener(l)
                }
            } catch (e: Throwable) {
                errors.compareAndSet(null, e)
            }
        }.apply { start() }
        start.countDown()
        writers.forEach { it.join(30_000) }
        churn.join(30_000)
        assertNull(errors.get()?.toString(), errors.get())
        val total = threads * per
        assertEquals(total.toLong(), (AttemptNotice.failureSeq - f0) + (AttemptNotice.successSeq - s0))
        assertEquals((threads * per / 2).toLong(), AttemptNotice.failureSeq - f0)
        // L'ascoltatore stabile ha visto ogni scrittura, nessuna persa per gli effimeri che lanciano.
        assertEquals(total, calls.get())
        assertTrue(AttemptNotice.failureAppLabel in (0 until threads).map { "A$it" })
    }

    // ------------------------------------------------------------------
    // 55 CheckSchedule
    // ------------------------------------------------------------------

    @Test
    fun `55 nextAt - saturazione e proprieta su valori estremi`() {
        val values = listOf(
            Long.MIN_VALUE, Long.MIN_VALUE + 1, -1_000_000L, -1L, 0L, 1L, 30_000L,
            Long.MAX_VALUE / 2, Long.MAX_VALUE - 1, Long.MAX_VALUE,
        )
        for (now in values) for (delay in values) {
            val got = CheckSchedule.nextAt(now, delay)
            val d = maxOf(0L, delay)
            val expected = try {
                Math.addExact(now, d)
            } catch (_: ArithmeticException) {
                Long.MAX_VALUE
            }
            assertEquals("now=$now delay=$delay", expected, got)
            // Mai prima di adesso, mai negativo se adesso non lo è.
            assertTrue("now=$now delay=$delay", got >= now)
        }
    }

    @Test
    fun `55 CheckSchedule - valori estremi pubblicati saturati e ciclo completo`() {
        val seen = AtomicInteger()
        CheckSchedule.addListener(track { seen.incrementAndGet(); Unit })
        CheckSchedule.onCheckStarted(Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.onScheduled(Long.MAX_VALUE, Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onScheduled(5L, Long.MIN_VALUE)
        assertEquals(5L, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onCancelled()
        assertNull(CheckSchedule.nextCheckAtMs)
        assertEquals(Long.MAX_VALUE, CheckSchedule.lastCheckAtMs)
        CheckSchedule.clear()
        assertNull(CheckSchedule.lastCheckAtMs)
        assertEquals(5, seen.get())
    }

    // ------------------------------------------------------------------
    // 16 QuietHoursPolicy.appliesTo per profilo
    // ------------------------------------------------------------------

    @Test
    fun `16 appliesTo - tabella e valore per profilo da resolve, per ogni tipo`() {
        assertFalse(QuietHoursPolicy.appliesTo(quiet = false, ignoreQuietHours = false))
        assertFalse(QuietHoursPolicy.appliesTo(quiet = false, ignoreQuietHours = true))
        assertTrue(QuietHoursPolicy.appliesTo(quiet = true, ignoreQuietHours = false))
        assertFalse(QuietHoursPolicy.appliesTo(quiet = true, ignoreQuietHours = true))
        val g = GlobalSettings(spotify, 50, false, 0, speakerEnabled = true, openAppFirst = false)
        for (key in allKeys) for (ignore in listOf(false, true)) for (quiet in listOf(false, true)) {
            val p = DeviceProfile(key, ignoreQuietHours = ignore)
            val eff = DeviceProfiles.resolve(p, key, g)
            assertEquals("$key $ignore $quiet", quiet && !ignore, QuietHoursPolicy.appliesTo(quiet, eff.ignoreQuietHours))
            // Il valore sopravvive al salvataggio.
            assertEquals("$key", ignore, roundTrip(p)?.ignoreQuietHours ?: false)
        }
        // Senza profilo valgono sempre (nessun «ignora» generale).
        for (key in allKeys) assertTrue(QuietHoursPolicy.appliesTo(true, DeviceProfiles.resolve(null, key, g).ignoreQuietHours))
    }

    // ------------------------------------------------------------------
    // 13 EmptyResumePolicy e PlaylistUriPolicy
    // ------------------------------------------------------------------

    private val badUris = listOf(
        "spotify:\nx", "spotify:x\ny", "spotify:\rx", "spotify:\tx", "spotify:\u0000x", "spotify:\u007Fx",
        "spotify:\u0085x", "spotify:a b", "spotify:a b", "spotify:a b",
        "INTENT:#Intent;end", "Intent:#Intent;end", "intent:#Intent;end", "file:/x", "content:x",
        "javascript:x", "data:x", "http:x", "http://a.b/c", "android-app:x",
        "a:x", "-abc:x", "+abc:x", "1abc:x", ":x", "spotify", "spotify:", "s" + "p".repeat(32) + ":x",
        "https:", "https://", "https://exa mple.com/x", "https://example.com/é", "https://user:pw@example.com/",
        "https://example.com:0/", "https://example.com:99999/", "https://example.com/%zz",
        "spotify:" + "y".repeat(505),
    )

    @Test
    fun `13 validate - URI malformati, schemi vietati, controlli e lunghezza`() {
        for (bad in badUris) assertNull(bad, PlaylistUriPolicy.validate(bad))
    }

    @Test
    fun `13 validate - casi ai bordi (barra verticale, elenco chiuso di schemi, spazi esterni)`() {
        // «|» non è vietato: nel formato AMDEV8 l'URI va in base64url (vedi andata e ritorno).
        assertEquals("spotify:a|b", PlaylistUriPolicy.validate("spotify:a|b"))
        // Elenco chiuso di schemi (revisione dell'ondata 2): schemi sconosciuti rifiutati.
        val scheme32 = "s" + "p".repeat(31)
        assertNull(PlaylistUriPolicy.validate("$scheme32:x"))
        assertNull(PlaylistUriPolicy.validate("ab:x"))
        assertNull(PlaylistUriPolicy.validate("intent+x:y"))
        assertEquals("spotify::", PlaylistUriPolicy.validate("spotify::"))
        // Spazi esterni (anche NBSP e a capo) tolti prima della lunghezza; limite = campo euri.
        val max = "spotify:" + "y".repeat(PlaylistUriPolicy.MAX_CHARS - 8)
        assertEquals(max, PlaylistUriPolicy.validate(" \u00A0 \n$max\t "))
        assertNull(PlaylistUriPolicy.validate(max + "y"))
        assertEquals("vnd.youtube:abc", PlaylistUriPolicy.validate("vnd.youtube:abc"))
    }

    @Test
    fun `13 resolve - URI malformati con la playlist non ripiegano mai sulla ricerca`() {
        for (optIn in listOf(false, true)) for (bad in badUris + listOf<String?>(null, "", "  ")) {
            assertEquals("$optIn $bad", EmptyResume.None, EmptyResumePolicy.resolve(EmptyAction.PLAYLIST, optIn, bad))
            // NOTHING e PLAY_SOMETHING ignorano l'URI e l'opt-in dell'app.
            assertEquals(EmptyResume.None, EmptyResumePolicy.resolve(EmptyAction.NOTHING, optIn, bad))
            assertEquals(EmptyResume.Search, EmptyResumePolicy.resolve(EmptyAction.PLAY_SOMETHING, optIn, bad))
        }
        // https si normalizza (schema e host minuscoli) prima di aprire.
        assertEquals(
            EmptyResume.Playlist("https://open.spotify.com/playlist/x"),
            EmptyResumePolicy.resolve(EmptyAction.PLAYLIST, false, " HTTPS://OPEN.SPOTIFY.COM/playlist/x "),
        )
    }

    @Test
    fun `13 ogni URI accettato da PlaylistUriPolicy si salva identico in AMDEV8`() {
        // Limite unico (DeviceProfileCodec.MAX_URI_BYTES) e solo ASCII: oltre, o con accenti,
        // validate rifiuta invece di far sparire la playlist al salvataggio.
        assertNull(PlaylistUriPolicy.validate("spotify:playlist:" + "y".repeat(400)))
        assertNull(PlaylistUriPolicy.validate("spotify:playlist:" + "é".repeat(200)))
        val longest = "spotify:playlist:" + "y".repeat(PlaylistUriPolicy.MAX_CHARS - 17)
        for (uri in listOf(longest, "spotify:playlist:x|y", "https://open.spotify.com/playlist/x")) {
            assertEquals(uri, PlaylistUriPolicy.validate(uri))
            val p = DeviceProfile(bt(), emptyAction = EmptyAction.PLAYLIST, playlistUri = uri)
            val back = roundTrip(p)
            assertNotNull(back)
            assertEquals("len=${uri.length}: la playlist scelta sparisce dopo il salvataggio", EmptyAction.PLAYLIST, back!!.emptyAction)
            assertEquals(uri, back.playlistUri)
        }
    }

    @Test
    fun `13 surrogato isolato rifiutato da validate`() {
        val raw = "spotify:a\uD800b"
        val valid = PlaylistUriPolicy.validate(raw)
        val back = valid?.let { roundTrip(DeviceProfile(bt(), emptyAction = EmptyAction.PLAYLIST, playlistUri = it))?.playlistUri }
        // O validate lo rifiuta (UTF-16 non valido) o il salvataggio lo conserva identico.
        assertTrue(
            "validate=${valid?.map { it.code }} salvato=${back?.map { it.code }}",
            valid == null || back == valid,
        )
        assertNull(valid)
    }

    // ------------------------------------------------------------------
    // AMDEV8 DeviceProfileCodec
    // ------------------------------------------------------------------

    @Test
    fun `AMDEV8 tutte le combinazioni dei campi nuovi per ogni tipo - andata e ritorno`() {
        val uri = "spotify:playlist:x|y"
        var count = 0
        for (key in allKeys) for (ramp in listOf<Boolean?>(null, true, false)) for (home in listOf<Boolean?>(null, true, false))
            for (quiet in listOf(false, true)) for (empty in listOf<EmptyAction?>(null) + EmptyAction.entries) {
                val p = DeviceProfile(
                    key, gradualVolume = ramp, homeReturn = home, ignoreQuietHours = quiet, emptyAction = empty,
                    playlistUri = if (empty == EmptyAction.PLAYLIST) uri else null,
                )
                val raw = DeviceProfileCodec.write(listOf(p))
                val amdev8 = ramp != null || home != null || quiet || empty != null
                assertEquals("$p", amdev8, raw.startsWith(DeviceProfileCodec.HEADER_V8))
                assertEquals("$p", p, roundTrip(p))
                // Riscrittura stabile byte per byte.
                assertEquals(raw, DeviceProfileCodec.write(DeviceProfileCodec.parse(raw)))
                count++
            }
        assertEquals(4 * 3 * 3 * 2 * 4, count)
    }

    @Test
    fun `AMDEV8 un URI senza la playlist non si scrive e non alza il formato`() {
        for (empty in listOf<EmptyAction?>(null, EmptyAction.NOTHING, EmptyAction.PLAY_SOMETHING)) {
            val p = DeviceProfile(bt(), emptyAction = empty, playlistUri = "spotify:x")
            val raw = DeviceProfileCodec.write(listOf(p))
            assertFalse(raw.contains(DeviceProfileCodec.encodeUri("spotify:x")!!))
            assertEquals(empty != null, raw.startsWith(DeviceProfileCodec.HEADER_V8))
            assertEquals(p.copy(playlistUri = null), roundTrip(p))
        }
    }

    @Test
    fun `AMDEV8 righe con campi in meno, in piu e euri malformati`() {
        val head = "B|AB:CD|1|-|-|-|-|-|0|-|0|0|0"
        fun parse(tail: String) = DeviceProfileCodec.parse("AMDEV8\n$head|$tail")
        // 18 campi: riga scartata.
        assertTrue(parse("-|-|0|-|Cuffie").isEmpty())
        // Un campo in più finisce nel nome (limite dello split): per B resta un nome valido.
        assertEquals("x|Cuffie", parse("-|-|0|-|-|x|Cuffie").single().key.name)
        // Per l'auto il nome deve essere vuoto: la riga si scarta.
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nC||1|-|-|-|-|-|0|-|0|0|0|-|-|0|-|-|x|").isEmpty())
        // euri con padding, alfabeto classico o lunghezza impossibile: solo l'azione cade.
        val good = DeviceProfileCodec.encodeUri("spotify:x")!!
        for (bad in listOf("$good=", "ab+/", "a", "abcde", "é", " $good")) {
            val p = parse("-|-|0|2|$bad|Cuffie").singleOrNull()
            assertNotNull(bad, p)
            assertNull(bad, p!!.emptyAction)
            assertNull(bad, p.playlistUri)
        }
        // euri valido con un'azione diversa dalla playlist: azione tenuta, URI scartato.
        val keep = parse("-|-|0|1|$good|Cuffie").single()
        assertEquals(EmptyAction.PLAY_SOMETHING, keep.emptyAction)
        assertNull(keep.playlistUri)
        // Valori fuori intervallo: riga scartata.
        for (tail in listOf("2|-|0|-|-|Cuffie", "-|x|0|-|-|Cuffie", "-|-|-|-|-|Cuffie", "-|-|2|-|-|Cuffie",
            "-|-|0|3|-|Cuffie", "-|-|0|22|-|Cuffie")) {
            assertTrue(tail, parse(tail).isEmpty())
        }
        // Intestazioni sconosciute: niente.
        for (h in listOf("AMDEV9", "amdev8", "AMDEV8 ", "AMDEV0")) {
            assertTrue(h, DeviceProfileCodec.parse("$h\n$head|-|-|1|-|-|Cuffie").isEmpty())
        }
    }

    @Test
    fun `AMDEV8 resolve - playlist dal profilo solo con l azione playlist, generali per rampa e Home`() {
        for (gRamp in listOf(false, true)) for (gHome in listOf(false, true)) {
            val g = GlobalSettings(spotify, 50, false, 0, true, false, gradualVolume = gRamp, homeReturn = gHome)
            for (key in allKeys) for (ramp in listOf<Boolean?>(null, true, false)) for (home in listOf<Boolean?>(null, true, false)) {
                val p = DeviceProfile(key, gradualVolume = ramp, homeReturn = home)
                val eff = DeviceProfiles.resolve(p, key, g)
                assertEquals(ramp ?: gRamp, eff.gradualVolume)
                assertEquals(home ?: gHome, eff.homeReturn)
            }
            val eff = DeviceProfiles.resolve(
                DeviceProfile(bt(), emptyAction = EmptyAction.NOTHING, playlistUri = "spotify:x"), bt(), g,
            )
            assertNull(eff.playlistUri)
            assertEquals(EmptyResume.None, EmptyResumePolicy.resolve(eff.emptyAction, true, eff.playlistUri))
            // Senza profilo: l'opt-in dell'app decide.
            val none = DeviceProfiles.resolve(null, bt(), g)
            assertEquals(EmptyResume.Search, EmptyResumePolicy.resolve(none.emptyAction, true, none.playlistUri))
        }
    }

    // ------------------------------------------------------------------
    // DeviceRows keptChoice e summary
    // ------------------------------------------------------------------

    @Test
    fun `keptChoice - tabella completa con null, uguali e diversi`() {
        val values = listOf<Boolean?>(null, true, false)
        for (start in values) for (chosen in values) for (base in values) {
            val got = DeviceRows.keptChoice(start, chosen, base)
            assertEquals("$start $chosen $base", if (chosen != start) chosen else base, got)
        }
        assertEquals(3, DeviceRows.keptChoice(1, 1, 3))
        assertEquals(2, DeviceRows.keptChoice(1, 2, 3))
        assertEquals(EmptyAction.NOTHING, DeviceRows.keptChoice(null, null, EmptyAction.NOTHING))
    }

    @Test
    fun `keptChoice in sequenza - il servizio impara a finestra aperta, le scelte non toccate restano`() {
        val start = DeviceProfile(bt(), openAppFirst = null, gradualVolume = null, homeReturn = true, ignoreQuietHours = false)
        // Nel frattempo il servizio impara «apri prima l'app» e il file ha una rampa accesa altrove.
        val base = start.copy(openAppFirst = true, gradualVolume = true, emptyAction = EmptyAction.PLAY_SOMETHING)
        fun save(open: Boolean?, ramp: Boolean?, home: Boolean?, quiet: Boolean) = DeviceRows.edited(
            base, null, false, 0, false, null,
            DeviceRows.keptChoice(start.openAppFirst, open, base.openAppFirst),
            gradualVolume = DeviceRows.keptChoice(start.gradualVolume, ramp, base.gradualVolume),
            homeReturn = DeviceRows.keptChoice(start.homeReturn, home, base.homeReturn),
            ignoreQuietHours = DeviceRows.keptChoice(start.ignoreQuietHours, quiet, base.ignoreQuietHours),
        )
        // Nessun tocco: restano i valori del file.
        val untouched = save(null, null, true, false)
        assertEquals(true, untouched.openAppFirst)
        assertEquals(true, untouched.gradualVolume)
        assertEquals(true, untouched.homeReturn)
        assertEquals(EmptyAction.PLAY_SOMETHING, untouched.emptyAction)
        // Scelte dell'utente: vincono sul file.
        val chosen = save(false, false, null, true)
        assertEquals(false, chosen.openAppFirst)
        assertEquals(false, chosen.gradualVolume)
        assertNull(chosen.homeReturn)
        assertTrue(chosen.ignoreQuietHours)
        assertEquals(EmptyAction.PLAY_SOMETHING, chosen.emptyAction)
    }

    @Test
    fun `summary - rampa, Home, ore di silenzio e azione rendono la riga non generale, una per volta`() {
        for (key in allKeys) {
            val variants = listOf(
                DeviceProfile(key, gradualVolume = true), DeviceProfile(key, gradualVolume = false),
                DeviceProfile(key, homeReturn = true), DeviceProfile(key, homeReturn = false),
                DeviceProfile(key, ignoreQuietHours = true),
                DeviceProfile(key, emptyAction = EmptyAction.NOTHING),
                DeviceProfile(key, emptyAction = EmptyAction.PLAY_SOMETHING),
                DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:x"),
            )
            for (p in variants) {
                val row = DeviceRows.build(listOf(p), null, speakerEnabled = true).first { it.key == key }
                val s = DeviceRows.summary(row)
                assertFalse("$p", s.isGlobal)
                assertFalse("$p", s.off)
                assertEquals(p.gradualVolume, s.gradualVolume)
                assertEquals(p.homeReturn, s.homeReturn)
                assertEquals(p.ignoreQuietHours, s.ignoreQuietHours)
                assertEquals(p.emptyAction, s.emptyAction)
            }
            // La playlist senza URI non è una scelta da mostrare.
            val noUri = DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST)
            val s = DeviceRows.summary(DeviceRows.build(listOf(noUri), null, true).first { it.key == key })
            assertNull(s.emptyAction)
        }
    }

    @Test
    fun `summary non mostra la playlist quando EmptyResumePolicy non aprira nulla`() {
        // Il codec rilegge qualsiasi URI ben codificato: un file vecchio o scritto da un'altra
        // versione può portare un URI che PlaylistUriPolicy rifiuta.
        val bad = "javascript:alert(1)"
        val raw = "AMDEV8\nB|AB:CD|1|-|-|-|-|-|0|-|0|0|0|-|-|0|2|${DeviceProfileCodec.encodeUri(bad)}|Cuffie"
        val p = DeviceProfileCodec.parse(raw).single()
        val g = GlobalSettings(spotify, 50, false, 0, true, false)
        val eff = DeviceProfiles.resolve(p, p.key, g)
        val action = EmptyResumePolicy.resolve(eff.emptyAction, true, eff.playlistUri)
        assertEquals(EmptyResume.None, action)
        val s = DeviceRows.summary(DeviceRows.build(listOf(p), null, true).first { it.key == p.key })
        // Il riassunto non promette una playlist che all'avvio non si aprirebbe.
        assertNull("riassunto=${s.emptyAction} azione=$action", s.emptyAction)
    }

    // ------------------------------------------------------------------
    // 60 SnackbarPolicy: serie dei fallimenti
    // ------------------------------------------------------------------

    @Test
    fun `60 serie dei fallimenti - sequenze casuali, invarianti`() {
        val rnd = Random(2026)
        repeat(300) { run ->
            var f = rnd.nextLong(0, 5)
            var s = rnd.nextLong(0, 5)
            var series = FailureSeries(f, s)
            var displayedInSeries = false
            var pendingFailure = false
            repeat(60) {
                when (rnd.nextInt(6)) {
                    0, 1 -> { f++; pendingFailure = true }
                    2 -> { s++; displayedInSeries = false; pendingFailure = false }
                    3 -> { series = SnackbarPolicy.onRetry(series); displayedInSeries = false }
                    else -> {
                        val before = series
                        val n = SnackbarPolicy.onAttemptSeqs(series, f, s)
                        series = n.series
                        // Mai senza un fallimento nuovo; contatori sempre aggiornati e monotoni.
                        if (n.show) assertTrue("run=$run", f > before.failureSeq)
                        assertEquals(maxOf(f, before.failureSeq), series.failureSeq)
                        assertEquals(maxOf(s, before.successSeq), series.successSeq)
                        if (n.show) {
                            // Mai due «non risponde» nella stessa serie.
                            assertFalse("run=$run", displayedInSeries)
                            if (rnd.nextInt(4) == 0) {
                                series = SnackbarPolicy.notDisplayed(series)
                            } else {
                                displayedInSeries = true
                            }
                        } else if (pendingFailure && !displayedInSeries && f > before.failureSeq &&
                            s == before.successSeq
                        ) {
                            fail("run=$run fallimento nuovo non mostrato in una serie senza avvisi")
                        }
                        pendingFailure = false
                        assertEquals(displayedInSeries, series.shown)
                    }
                }
            }
        }
    }

    @Test
    fun `60 notDisplayed e onRetry non toccano i contatori, lo stesso fallimento non si ripete`() {
        val shown = SnackbarPolicy.onAttemptSeqs(FailureSeries(3, 1), 4, 1)
        assertTrue(shown.show)
        val hidden = SnackbarPolicy.notDisplayed(shown.series)
        assertEquals(FailureSeries(4, 1, false), hidden)
        // Stessi contatori: niente di nuovo da mostrare.
        assertFalse(SnackbarPolicy.onAttemptSeqs(hidden, 4, 1).show)
        // Al fallimento successivo ricompare.
        assertTrue(SnackbarPolicy.onAttemptSeqs(hidden, 5, 1).show)
        assertEquals(FailureSeries(4, 1, false), SnackbarPolicy.onRetry(shown.series))
        // Contatori più vecchi (mai attesi): nessun avviso, la serie tiene i massimi.
        val old = SnackbarPolicy.onAttemptSeqs(FailureSeries(10, 10, true), 2, 2)
        assertFalse(old.show)
        assertEquals(FailureSeries(10, 10, true), old.series)
    }

    @Test
    fun `60 fallimento e successo nello stesso aggiornamento - si mostra (ordine non noto, comportamento documentato)`() {
        val n = SnackbarPolicy.onAttemptSeqs(FailureSeries(1, 1, shown = true), 2, 2)
        assertTrue(n.show)
        assertTrue(n.series.shown)
    }

    // ------------------------------------------------------------------
    // 62 StatusAnnounce.announceAfterEnabledChange
    // ------------------------------------------------------------------

    @Test
    fun `62 announceAfterEnabledChange - bordi della finestra e istanti incoerenti`() {
        val w = StatusAnnounce.TOGGLE_ENABLED_WINDOW_MS
        assertTrue(StatusAnnounce.announceAfterEnabledChange(null, 0L))
        assertTrue(StatusAnnounce.announceAfterEnabledChange(null, Long.MAX_VALUE))
        for (t in listOf(0L, 1L, 1_000_000L, Long.MAX_VALUE - w - 1)) {
            assertFalse(StatusAnnounce.announceAfterEnabledChange(t, t))
            assertFalse(StatusAnnounce.announceAfterEnabledChange(t, t + 1))
            assertFalse(StatusAnnounce.announceAfterEnabledChange(t, t + w))
            assertTrue(StatusAnnounce.announceAfterEnabledChange(t, t + w + 1))
        }
        // Tocco «nel futuro» (orologio incoerente): si annuncia.
        assertTrue(StatusAnnounce.announceAfterEnabledChange(1_000L, 999L))
        assertTrue(StatusAnnounce.announceAfterEnabledChange(Long.MAX_VALUE, 0L))
        assertEquals(5_000L, w)
    }

    // ------------------------------------------------------------------
    // 60 SnoozePolicy.restoreAfterUndo
    // ------------------------------------------------------------------

    @Test
    fun `60 restoreAfterUndo - tabella su boot, tipo, scadenza e pausa stantia`() {
        val now = 10_000_000L
        val max = maxOf(SnoozePolicy.LONG_MS, SnoozePolicy.MAX_SNOOZE_MS)
        val untils = listOf(
            0L to false, now - 1 to false, now to false, now + 1 to true,
            now + SnoozePolicy.SHORT_MS to true, now + max to true, now + max + 1 to false,
            Long.MAX_VALUE to false,
        )
        for (saved in listOf(-1, 3)) for (current in listOf(-1, 3, 4)) {
            val otherBoot = saved >= 0 && current >= 0 && saved != current
            for (auto in listOf(false, true)) {
                val rec = SnoozeSnapshot(0L, untilReconnect = true, isAuto = auto, boot = saved)
                assertEquals("$saved $current", if (otherBoot) null else rec, SnoozePolicy.restoreAfterUndo(rec, now, current))
                for ((until, valid) in untils) {
                    val timed = SnoozeSnapshot(until, untilReconnect = false, isAuto = auto, boot = saved)
                    val expected = if (!otherBoot && valid) timed else null
                    assertEquals("$saved $current $until", expected, SnoozePolicy.restoreAfterUndo(timed, now, current))
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 58 IntervalSteps
    // ------------------------------------------------------------------

    @Test
    fun `58 dal minimo al massimo e ritorno col contatore si passa da tutte le chip`() {
        val up = mutableListOf(Prefs.MIN_INTERVAL_S)
        while (up.last() < Prefs.MAX_INTERVAL_S) {
            val n = IntervalSteps.next(up.last())
            assertTrue("${up.last()} → $n", n > up.last())
            up += n
            assertTrue(up.size < 1_000)
        }
        assertEquals(Prefs.MAX_INTERVAL_S, IntervalSteps.next(Prefs.MAX_INTERVAL_S))
        assertTrue(up.containsAll(IntervalSteps.PRESETS_SECONDS))
        val down = mutableListOf(Prefs.MAX_INTERVAL_S)
        while (down.last() > Prefs.MIN_INTERVAL_S) {
            val p = IntervalSteps.prev(down.last())
            assertTrue("${down.last()} → $p", p < down.last())
            down += p
        }
        assertEquals(up, down.reversed())
        assertEquals(Prefs.MIN_INTERVAL_S, IntervalSteps.prev(Prefs.MIN_INTERVAL_S))
        for (s in IntervalSteps.PRESETS_SECONDS) assertTrue(IntervalSteps.isPreset(s))
        assertFalse(IntervalSteps.isPreset(45))
    }
}
