package com.alwaysmu.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * QA dell'ondata 1 di main_muse (voci 55, 58, 60, 61, 62, 24, 28, 40, AMDEV8, 63, 64, 66):
 * valori ai bordi, sequenze casuali con proprietà invarianti, concorrenza sui due oggetti
 * condivisi (CheckSchedule, AttemptNotice) e dati salvati da versioni vecchie.
 * I quattro test che erano «GUASTO» (overflow di CheckSchedule, «Annulla» AMDEV8 due volte,
 * formato AMDEV8 instabile) ora passano con le correzioni di B.
 */
class QaOndata1Test {

    private val spotify = "com.spotify.music"
    private val ytm = "com.google.android.apps.youtube.music"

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

    // ------------------------------------------------------------------
    // 58 IntervalSteps
    // ------------------------------------------------------------------

    private fun onGrid(s: Int): Boolean = if (s < 60) s % 10 == 0 else s % 60 == 0

    @Test
    fun `58 tabella del piano per next e prev`() {
        val next = mapOf(
            5 to 20, 10 to 20, 45 to 50, 50 to 60, 60 to 120, 65 to 120, 90 to 120, 3540 to 3600, 3600 to 3600,
        )
        for ((input, out) in next) assertEquals("next($input)", out, IntervalSteps.next(input))
        val prev = mapOf(
            10 to 10, 20 to 10, 45 to 40, 60 to 50, 65 to 60, 90 to 60, 120 to 60, 3600 to 3540,
        )
        for ((input, out) in prev) assertEquals("prev($input)", out, IntervalSteps.prev(input))
    }

    @Test
    fun `58 valori fuori intervallo e estremi Int restano nei limiti`() {
        for (s in listOf(Int.MIN_VALUE, -1, 0, 1, 9, 3601, 100_000, Int.MAX_VALUE)) {
            assertTrue("next($s)", IntervalSteps.next(s) in Prefs.MIN_INTERVAL_S..Prefs.MAX_INTERVAL_S)
            assertTrue("prev($s)", IntervalSteps.prev(s) in Prefs.MIN_INTERVAL_S..Prefs.MAX_INTERVAL_S)
        }
        assertEquals(3600, IntervalSteps.next(Int.MAX_VALUE))
        assertEquals(3540, IntervalSteps.prev(Int.MAX_VALUE))
        assertEquals(20, IntervalSteps.next(Int.MIN_VALUE))
        assertEquals(10, IntervalSteps.prev(Int.MIN_VALUE))
    }

    @Test
    fun `58 proprieta su tutti i valori da -50 a 4000`() {
        for (s in -50..4000) {
            val c = s.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
            val n = IntervalSteps.next(s)
            val p = IntervalSteps.prev(s)
            // Sempre sulla griglia dei passi e nei limiti.
            assertTrue("next($s)=$n fuori griglia", onGrid(n))
            assertTrue("prev($s)=$p fuori griglia", onGrid(p))
            // Monotonia stretta salvo ai limiti.
            if (c < Prefs.MAX_INTERVAL_S) assertTrue("next($s)=$n non sale", n > c) else assertEquals(c, n)
            if (c > Prefs.MIN_INTERVAL_S) assertTrue("prev($s)=$p non scende", p < c) else assertEquals(c, p)
            // Scendendo da sopra il minuto mai sotto 60 in un passo.
            if (c > 60) assertTrue("prev($s)=$p sotto 60", p >= 60)
            // Mai salti di griglia: il passo è il primo multiplo sopra/sotto.
            if (c < 60) assertTrue("next($s)=$n salta", n - c <= 10 || n == 60 && c >= 50)
        }
    }

    @Test
    fun `58 andata e ritorno sui valori della griglia`() {
        val grid = (10..50 step 10) + (60..3600 step 60)
        for (g in grid) {
            if (g < 3600) assertEquals("prev(next($g))", g, IntervalSteps.prev(IntervalSteps.next(g)))
            if (g > 10) assertEquals("next(prev($g))", g, IntervalSteps.next(IntervalSteps.prev(g)))
        }
        // Da 10 a 3600 col solo «+»: passa per tutte le chip, 64 tocchi.
        var s = 10
        val seen = mutableListOf(s)
        while (s < 3600) {
            s = IntervalSteps.next(s)
            seen += s
        }
        assertEquals(65, seen.size)
        assertTrue(seen.containsAll(IntervalSteps.PRESETS_SECONDS))
    }

    @Test
    fun `58 chip del piano e valori salvati dalle versioni vecchie diventano Personalizza`() {
        assertEquals(listOf(30, 60, 300, 900, 3600), IntervalSteps.PRESETS_SECONDS)
        // Vecchi preset di IntervalPolicy che non sono più chip.
        for (old in listOf(10, 15, 120, 600, 1800, 45, 65)) assertFalse("$old", IntervalSteps.isPreset(old))
        // Un 15 o 45 salvato prima si rimette sulla griglia al primo tocco.
        assertEquals(20, IntervalSteps.next(15))
        assertEquals(10, IntervalSteps.prev(15))
    }

    @Test
    fun `58 sequenze casuali di piu e meno restano sulla griglia e nei limiti`() {
        val rnd = Random(58)
        repeat(200) {
            var s = rnd.nextInt(-100, 5000)
            repeat(300) {
                s = if (rnd.nextBoolean()) IntervalSteps.next(s) else IntervalSteps.prev(s)
                assertTrue(s in 10..3600)
                assertTrue(onGrid(s))
            }
        }
    }

    // ------------------------------------------------------------------
    // 55 CheckTimesPolicy
    // ------------------------------------------------------------------

    @Test
    fun `55 casi del piano`() {
        assertEquals(CheckTimes(null, null), CheckTimesPolicy.describe(10_000L, null, null))
        assertTrue(CheckTimesPolicy.isEmpty(CheckTimesPolicy.describe(10_000L, null, null)))
        assertEquals(5L, CheckTimesPolicy.describe(10_000L, 5_000L, null).lastAgoS)
        assertEquals(28L, CheckTimesPolicy.describe(10_000L, null, 38_000L).nextInS)
        assertEquals(0L, CheckTimesPolicy.describe(10_000L, null, 9_000L).nextInS)
        assertNull(CheckTimesPolicy.describe(10_000L, 10_001L, null).lastAgoS)
        assertFalse(CheckTimesPolicy.isEmpty(CheckTimes(null, 0L)))
    }

    @Test
    fun `55 bordi - stesso istante, arrotondamento per difetto, ultimo nel futuro`() {
        val t = CheckTimesPolicy.describe(1_000L, 1_000L, 1_000L)
        assertEquals(0L, t.lastAgoS)
        assertEquals(0L, t.nextInS)
        assertEquals(0L, CheckTimesPolicy.describe(1_999L, 1_000L, null).lastAgoS)
        assertEquals(1L, CheckTimesPolicy.describe(2_000L, 1_000L, null).lastAgoS)
        assertEquals(0L, CheckTimesPolicy.describe(1_000L, null, 1_999L).nextInS)
        assertEquals(1L, CheckTimesPolicy.describe(1_000L, null, 2_000L).nextInS)
        // Istanti di un altro boot (elapsedRealtime più grande di adesso): niente «fa» negativo.
        assertNull(CheckTimesPolicy.describe(0L, Long.MAX_VALUE, null).lastAgoS)
    }

    @Test
    fun `55 rounded - secondi sotto il minuto poi minuti interi`() {
        assertEquals(0, CheckTimesPolicy.rounded(-5L))
        assertEquals(0, CheckTimesPolicy.rounded(0L))
        assertEquals(59, CheckTimesPolicy.rounded(59L))
        assertEquals(60, CheckTimesPolicy.rounded(60L))
        assertEquals(60, CheckTimesPolicy.rounded(119L))
        assertEquals(120, CheckTimesPolicy.rounded(120L))
        assertEquals(3540, CheckTimesPolicy.rounded(3599L))
        assertEquals(Int.MAX_VALUE / 60 * 60, CheckTimesPolicy.rounded(Long.MAX_VALUE))
    }

    @Test
    fun `55 proprieta casuali - valori mai negativi e coerenti con i millisecondi`() {
        val rnd = Random(55)
        repeat(5_000) {
            val now = rnd.nextLong(0L, 10_000_000L)
            val last = if (rnd.nextInt(4) == 0) null else rnd.nextLong(0L, 10_000_000L)
            val next = if (rnd.nextInt(4) == 0) null else rnd.nextLong(0L, 10_000_000L)
            val t = CheckTimesPolicy.describe(now, last, next)
            if (last == null || last > now) assertNull(t.lastAgoS) else assertEquals((now - last) / 1000L, t.lastAgoS)
            if (next == null) assertNull(t.nextInS) else {
                assertTrue(t.nextInS!! >= 0L)
                if (next <= now) assertEquals(0L, t.nextInS) else assertEquals((next - now) / 1000L, t.nextInS)
            }
            val r = CheckTimesPolicy.rounded(rnd.nextLong(0L, 100_000L))
            assertTrue(r >= 0 && (r < 60 || r % 60 == 0))
        }
    }

    // ------------------------------------------------------------------
    // 55 CheckSchedule (anche con thread concorrenti)
    // ------------------------------------------------------------------

    @Test
    fun `55 CheckSchedule - ciclo del servizio e ritardo negativo`() {
        CheckSchedule.clear()
        assertNull(CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.onCheckStarted(100L)
        assertEquals(100L, CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.onScheduled(100L, 30_000L)
        assertEquals(30_100L, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onScheduled(200L, Long.MIN_VALUE)
        assertEquals(200L, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onCancelled()
        assertEquals(100L, CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.clear()
        assertTrue(CheckTimesPolicy.isEmpty(CheckTimesPolicy.describe(500L, CheckSchedule.lastCheckAtMs, CheckSchedule.nextCheckAtMs)))
    }

    @Test
    fun `55 CheckSchedule - un ritardo enorme non finisce nel passato per overflow`() {
        CheckSchedule.clear()
        CheckSchedule.onScheduled(1_000L, Long.MAX_VALUE)
        val next = CheckSchedule.nextCheckAtMs
        assertNotNull(next)
        // Saturato: niente overflow verso un istante negativo («prossimo a momenti»).
        assertTrue("nextCheckAtMs=$next è nel passato", next!! >= 1_000L)
        assertEquals(Long.MAX_VALUE, next)
    }

    @Test
    fun `55 CheckSchedule - ascoltatori unici, rimozione durante la notifica`() {
        CheckSchedule.clear()
        val calls = AtomicInteger()
        val l = track { calls.incrementAndGet() }
        CheckSchedule.addListener(l)
        CheckSchedule.addListener(l) // addIfAbsent: una volta sola
        CheckSchedule.onCheckStarted(1L)
        assertEquals(1, calls.get())
        // Un ascoltatore che si toglie da solo durante la notifica non rompe il giro.
        val selfCalls = AtomicInteger()
        lateinit var self: () -> Unit
        self = track { selfCalls.incrementAndGet(); CheckSchedule.removeListener(self) }
        CheckSchedule.addListener(self)
        CheckSchedule.onScheduled(1L, 5L)
        CheckSchedule.onCancelled()
        assertEquals(1, selfCalls.get())
        assertEquals(3, calls.get())
        CheckSchedule.removeListener(l)
        CheckSchedule.clear()
        assertEquals(3, calls.get())
    }

    @Test
    fun `55 CheckSchedule - scritture concorrenti lasciano uno stato coerente`() {
        CheckSchedule.clear()
        val notified = AtomicInteger()
        CheckSchedule.addListener(track { notified.incrementAndGet() })
        val threads = 8
        val perThread = 2_000
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        repeat(threads) { t ->
            Thread {
                try {
                    start.await()
                    val rnd = Random(t)
                    repeat(perThread) { i ->
                        val now = (t * perThread + i).toLong()
                        when (rnd.nextInt(4)) {
                            0 -> CheckSchedule.onCheckStarted(now)
                            1 -> CheckSchedule.onScheduled(now, rnd.nextLong(0L, 60_000L))
                            2 -> CheckSchedule.onCancelled()
                            else -> {
                                // Lettura dal «thread dell'interfaccia»: mai valori impossibili.
                                val times = CheckTimesPolicy.describe(
                                    Long.MAX_VALUE / 2, CheckSchedule.lastCheckAtMs, CheckSchedule.nextCheckAtMs,
                                )
                                times.lastAgoS?.let { check(it >= 0L) }
                                times.nextInS?.let { check(it >= 0L) }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    errors += e
                } finally {
                    done.countDown()
                }
            }.start()
        }
        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertTrue(errors.toString(), errors.isEmpty())
        // Dopo «Ferma» (clear) nessun orario resta, qualunque cosa sia successa prima.
        CheckSchedule.clear()
        assertNull(CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        assertTrue(notified.get() > 0)
    }

    @Test
    fun `55 CheckSchedule - aggiunte e rimozioni concorrenti di ascoltatori`() {
        CheckSchedule.clear()
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val writer = Thread {
            try {
                var i = 0L
                while (!stop.get()) CheckSchedule.onScheduled(i++, 10L)
            } catch (e: Throwable) {
                errors += e
            }
        }
        writer.start()
        repeat(5_000) {
            val l: () -> Unit = {}
            CheckSchedule.addListener(l)
            CheckSchedule.removeListener(l)
        }
        stop.set(true)
        writer.join(10_000)
        assertTrue(errors.toString(), errors.isEmpty())
    }

    // ------------------------------------------------------------------
    // 60 AttemptNotice (anche con thread concorrenti)
    // ------------------------------------------------------------------

    @Test
    fun `60 AttemptNotice reports - solo con comandi ed esito chiaro`() {
        for (r in AttemptResult.values()) {
            assertFalse("$r senza comandi", AttemptNotice.reports(r, commanded = false))
            assertEquals("$r con comandi", r == AttemptResult.NO_MUSIC || r == AttemptResult.PLAYING, AttemptNotice.reports(r, true))
        }
    }

    @Test
    fun `60 AttemptNotice isNew - bordi`() {
        assertFalse(AttemptNotice.isNew(0L, 0L))
        assertTrue(AttemptNotice.isNew(1L, 0L))
        assertFalse(AttemptNotice.isNew(Long.MIN_VALUE, Long.MAX_VALUE))
        assertTrue(AttemptNotice.isNew(Long.MAX_VALUE, Long.MAX_VALUE - 1))
        // Base letta in onResume: i fallimenti arrivati prima non sono nuovi.
        val base = AttemptNotice.failureSeq
        assertFalse(AttemptNotice.isNew(AttemptNotice.failureSeq, base))
        AttemptNotice.onFailure("Spotify")
        assertTrue(AttemptNotice.isNew(AttemptNotice.failureSeq, base))
    }

    @Test
    fun `60 AttemptNotice - fallimenti e successi concorrenti non si perdono`() {
        val failBase = AttemptNotice.failureSeq
        val okBase = AttemptNotice.successSeq
        val notified = AtomicInteger()
        AttemptNotice.addListener(track { notified.incrementAndGet() })
        val threads = 8
        val perThread = 1_000
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val labels = (0 until threads).map { "App$it" }.toSet()
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        repeat(threads) { t ->
            Thread {
                try {
                    start.await()
                    repeat(perThread) {
                        AttemptNotice.onFailure("App$t")
                        AttemptNotice.onSuccess()
                        check(AttemptNotice.failureAppLabel in labels)
                    }
                } catch (e: Throwable) {
                    errors += e
                } finally {
                    done.countDown()
                }
            }.start()
        }
        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertTrue(errors.toString(), errors.isEmpty())
        assertEquals(failBase + threads * perThread, AttemptNotice.failureSeq)
        assertEquals(okBase + threads * perThread, AttemptNotice.successSeq)
        assertEquals(2 * threads * perThread, notified.get())
    }

    @Test
    fun `60 AttemptNotice - i contatori crescono in modo monotono visti da un lettore`() {
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val reader = Thread {
            try {
                var lastF = AttemptNotice.failureSeq
                var lastS = AttemptNotice.successSeq
                while (!stop.get()) {
                    val f = AttemptNotice.failureSeq
                    val s = AttemptNotice.successSeq
                    check(f >= lastF && s >= lastS)
                    lastF = f
                    lastS = s
                }
            } catch (e: Throwable) {
                errors += e
            }
        }
        reader.start()
        repeat(20_000) { if (it % 2 == 0) AttemptNotice.onFailure("X") else AttemptNotice.onSuccess() }
        stop.set(true)
        reader.join(10_000)
        assertTrue(errors.toString(), errors.isEmpty())
    }

    // ------------------------------------------------------------------
    // 60 SnackbarPolicy
    // ------------------------------------------------------------------

    @Test
    fun `60 SnackbarPolicy - nessun cambio nessuna snackbar, azione e durata per ogni caso`() {
        for (c in SnackbarCase.values()) {
            assertNull("$c", SnackbarPolicy.decide(c, changed = false))
            val plan = SnackbarPolicy.decide(c, changed = true)!!
            assertEquals(c, plan.case)
            assertEquals(
                "$c",
                if (c == SnackbarCase.APP_NOT_RESPONDING) SnackbarActionKind.RETRY else SnackbarActionKind.UNDO,
                plan.action,
            )
            // L'azione resta raggiungibile più a lungo dell'avviso informativo.
            assertTrue(plan.durationMs > SnackbarPolicy.INFO_DURATION_MS)
        }
        assertEquals(4_000, SnackbarPolicy.INFO_DURATION_MS)
        // I tre casi dell'Excel ci sono.
        assertTrue(
            SnackbarCase.values().toSet().containsAll(
                setOf(SnackbarCase.VOLUME_CHANGE, SnackbarCase.SERVICE_STOP, SnackbarCase.APP_NOT_RESPONDING),
            ),
        )
    }

    @Test
    fun `60 restoreDevice - rubrica piena rifiuta, profilo assente si rimette`() {
        val snap = DeviceProfile(DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD"), appKey = spotify)
        assertEquals(listOf(snap), SnackbarPolicy.restoreDevice(emptyList(), snap))
        val full = (0 until DeviceProfiles.MAX_DEVICES).map {
            DeviceProfile(DeviceKey(DeviceKind.WIRED, "W$it", ""), appKey = ytm)
        }
        assertNull(SnackbarPolicy.restoreDevice(full, snap))
    }

    @Test
    fun `AMDEV8 Annulla di Dimentica rimette rampa e Home anche se il servizio ha ricreato il profilo`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        // Scelte solo dei campi AMDEV8 (rampa e Home per questo dispositivo).
        val snapshot = DeviceProfile(key, gradualVolume = true, homeReturn = false)
        // «Dimentica», poi il servizio rivede le cuffie e ricrea il profilo di default.
        val recreated = DeviceProfiles.touch(emptyList(), key).first
        assertTrue(recreated.single().isDefault)
        val restored = SnackbarPolicy.restoreDevice(recreated, snapshot)
        assertNotNull(restored)
        // «Annulla» rimette le scelte di prima: sameChoices confronta anche i campi AMDEV8.
        assertEquals(snapshot, DeviceProfiles.find(restored!!, key))
    }

    @Test
    fun `AMDEV8 Annulla di Dimentica rimette ore di silenzio e azione senza niente da riprendere`() {
        val key = DeviceKey(DeviceKind.WIRED, "USB", "")
        val snapshot = DeviceProfile(
            key, ignoreQuietHours = true, emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:playlist:x",
        )
        val recreated = DeviceProfiles.touch(emptyList(), key).first
        val restored = SnackbarPolicy.restoreDevice(recreated, snapshot)
        assertEquals(snapshot, restored?.let { DeviceProfiles.find(it, key) })
    }

    @Test
    fun `60 canUndoQuietHours solo se il valore e ancora quello salvato`() {
        val a = QuietHours(true, 22 * 60, 7 * 60)
        val b = QuietHours(true, 23 * 60, 7 * 60)
        assertTrue(SnackbarPolicy.canUndoQuietHours(a, a))
        assertFalse(SnackbarPolicy.canUndoQuietHours(b, a))
    }

    // ------------------------------------------------------------------
    // 24 CallLikeLearnPolicy
    // ------------------------------------------------------------------

    @Test
    fun `24 tabella completa - impara solo audio come chiamata, nessuna chiamata, Bluetooth senza scelta`() {
        var trues = 0
        for (callLike in listOf(false, true)) for (inCall in listOf(false, true))
            for (kind in DeviceKind.values().toList() + listOf<DeviceKind?>(null))
                for (open in listOf<Boolean?>(null, true, false)) {
                    val got = CallLikeLearnPolicy.candidate(callLike, inCall, kind, open, commanded = true, nowMs = 0L, callEndedAtMs = 0L)
                    val expected = callLike && !inCall && kind == DeviceKind.BLUETOOTH && open == null
                    assertEquals("$callLike $inCall $kind $open", expected, got)
                    if (got) trues++
                }
        assertEquals(1, trues)
    }

    @Test
    fun `24 dopo l apprendimento l avviso non si ripete e una scelta manuale resta`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        var book = DeviceProfiles.touch(emptyList(), key).first
        val existing = DeviceProfiles.find(book, key)
        assertTrue(CallLikeLearnPolicy.candidate(true, false, key.kind, existing?.openAppFirst, commanded = true, nowMs = 0L, callEndedAtMs = 0L))
        // Come il servizio: put + write, poi rilettura dal file.
        book = DeviceProfileCodec.parse(
            DeviceProfileCodec.write(DeviceProfiles.put(book, existing!!.copy(openAppFirst = true))),
        )
        val learned = DeviceProfiles.find(book, key)!!
        assertEquals(true, learned.openAppFirst)
        assertFalse("seconda volta: niente avviso", CallLikeLearnPolicy.candidate(true, false, key.kind, learned.openAppFirst, commanded = true, nowMs = 0L, callEndedAtMs = 0L))
        // Il profilo imparato non è più «di default»: non viene sfrattato per primo dalla rubrica piena.
        assertFalse(learned.isDefault)
        // Scelta manuale «no» mai sovrascritta.
        assertFalse(CallLikeLearnPolicy.candidate(true, false, key.kind, false, commanded = true, nowMs = 0L, callEndedAtMs = 0L))
        // Profilo assente (rubrica letta vuota): si impara e si crea.
        assertTrue(CallLikeLearnPolicy.candidate(true, false, key.kind, DeviceProfiles.find(emptyList(), key)?.openAppFirst, commanded = true, nowMs = 0L, callEndedAtMs = 0L))
        // Il profilo imparato apre prima l'app anche se la generale dice no.
        val g = GlobalSettings(spotify, 50, false, 10, false, openAppFirst = false)
        assertTrue(DeviceProfiles.resolve(learned, key, g).openAppFirst)
    }

    @Test
    fun `24 riga LRN del registro - testo chiuso senza nome del dispositivo`() {
        val e = LogEvent(0L, LogType.LEARN, spotify, "OPEN_FIRST", 'B'.code.toLong())
        val text = EventLogFormat.text(e)
        assertTrue(text, text.startsWith("Imparato"))
        assertFalse(text.contains("Cuffie"))
        assertEquals(LogType.LEARN, LogType.fromCode("LRN"))
    }

    // ------------------------------------------------------------------
    // 61 NoMusicStatus
    // ------------------------------------------------------------------

    @Test
    fun `61 NoMusicStatus hint - tabella completa, overlay prima dell accesso`() {
        for (launch in listOf(false, true)) for (listener in listOf(false, true)) for (access in listOf(false, true)) {
            val expected = when {
                !launch -> NoMusicHint.OVERLAY
                listener && !access -> NoMusicHint.ACCESS
                else -> NoMusicHint.NONE
            }
            assertEquals("$launch $listener $access", expected, NoMusicStatus.hint(launch, listener, access))
        }
        // Standard (senza listener): mai il suggerimento dell'accesso alle notifiche.
        assertNotEquals(NoMusicHint.ACCESS, NoMusicStatus.hint(true, false, false))
    }

    @Test
    fun `61 NoMusicStatus join - due frasi, parti vuote o di soli spazi omesse, niente parentesi`() {
        assertEquals("A", NoMusicStatus.join("A", ""))
        assertEquals("A", NoMusicStatus.join("A", "   "))
        assertEquals("B", NoMusicStatus.join("", "B"))
        assertEquals("B", NoMusicStatus.join(" ", "B"))
        assertEquals("", NoMusicStatus.join("", ""))
        val s = NoMusicStatus.join("Nessuna musica dopo il play su Spotify", "Riprovo ad aprire Spotify tra 5 min")
        assertEquals("Nessuna musica dopo il play su Spotify. Riprovo ad aprire Spotify tra 5 min", s)
        assertFalse(s.contains("(") || s.contains(")"))
    }

    // ------------------------------------------------------------------
    // AMDEV8 in DeviceProfileCodec
    // ------------------------------------------------------------------

    private val oldFormats = listOf(
        "AMDEV1\nW||1|-|-|-|-|USB-C\nC||1|-|-|-|15|\nB|AB:CD|0|$spotify|80|1|5|Autoradio VW",
        "AMDEV2\nB|AB:CD|1|-|-|-|-|1|Cassa | soggiorno\nS||1|$ytm|20|0|-|1|",
        "AMDEV3\nB|AB:CD|1|-|-|-|-|-|1|Cuffie\nW||1|-|-|-|-|0|0|USB",
        "AMDEV4\nB|AB:CD|1|-|-|-|-|-|0|80|Cuffie\nS||1|-|-|-|-|-|0|-|",
        "AMDEV5\nB|AB:CD|1|-|-|-|-|-|0|-|1|Cuffie",
        "AMDEV6\nB|AB:CD|1|-|-|-|-|-|0|-|0|2|Cuffie\nC||1|-|-|-|10|-|0|-|0|1|",
        "AMDEV7\nB|AB:CD|1|-|-|-|-|-|0|-|0|0|1|Cuffie\nW||1|-|-|-|-|-|0|-|0|0|0|USB",
    )

    @Test
    fun `AMDEV8 identita byte per byte dei formati vecchi senza campi nuovi`() {
        for (raw in oldFormats) {
            val book = DeviceProfileCodec.parse(raw)
            assertTrue(raw, book.isNotEmpty())
            assertTrue(book.none { it.hasAmdev8Choices })
            assertEquals(raw, DeviceProfileCodec.write(book))
        }
    }

    @Test
    fun `AMDEV8 un campo nuovo alza ad AMDEV8, toglierlo torna identico al formato vecchio (downgrade)`() {
        val edits: List<(DeviceProfile) -> DeviceProfile> = listOf(
            { it.copy(gradualVolume = true) },
            { it.copy(gradualVolume = false) },
            { it.copy(homeReturn = true) },
            { it.copy(homeReturn = false) },
            { it.copy(ignoreQuietHours = true) },
            { it.copy(emptyAction = EmptyAction.NOTHING) },
            { it.copy(emptyAction = EmptyAction.PLAY_SOMETHING) },
            { it.copy(emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:playlist:abc") },
        )
        for (raw in oldFormats) for ((i, edit) in edits.withIndex()) {
            val book = DeviceProfileCodec.parse(raw)
            val changed = listOf(edit(book[0])) + book.drop(1)
            val v8 = DeviceProfileCodec.write(changed)
            assertTrue("$raw / $i", v8.startsWith("AMDEV8\n"))
            val back = DeviceProfileCodec.parse(v8)
            assertEquals("$raw / $i", changed, back)
            // Si torna alle scelte generali: il file torna quello di prima, leggibile dalle versioni vecchie.
            val reverted = listOf(
                back[0].copy(
                    gradualVolume = null, homeReturn = null, ignoreQuietHours = false,
                    emptyAction = null, playlistUri = null,
                ),
            ) + back.drop(1)
            assertEquals("$raw / $i", raw, DeviceProfileCodec.write(reverted))
        }
    }

    @Test
    fun `AMDEV8 andata e ritorno con barra verticale nell URI e nel nome`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cassa | soggiorno|2", "AB:CD")
        val uris = listOf(
            "spotify:playlist:37i9|abc",
            "|",
            "a|b|c||",
            "https://music.youtube.com/playlist?list=PL|x&è=ü",
            "content://x/日本/🎵|",
        )
        for (uri in uris) {
            val p = DeviceProfile(
                key, appKey = spotify, volumePercent = 50, enforceVolume = true, graceSec = 10,
                openAppFirst = true, askOnConnect = true, maxVolumePercent = 80, saveManualVolume = true,
                disconnectVolumeMode = DisconnectVolumeMode.LEARN, volumeNudge = true,
                gradualVolume = true, homeReturn = false, ignoreQuietHours = true,
                emptyAction = EmptyAction.PLAYLIST, playlistUri = uri,
            )
            val raw = DeviceProfileCodec.write(listOf(p))
            assertTrue(raw.startsWith("AMDEV8\n"))
            // Una sola riga e 19 campi prima del nome: l'URI non aggiunge separatori.
            val line = raw.lines()[1]
            assertEquals(uri, 18, line.split('|', limit = 19).size - 1)
            assertEquals(uri, listOf(p), DeviceProfileCodec.parse(raw))
        }
    }

    @Test
    fun `AMDEV8 righe corrotte - fuori intervallo scarta la riga, euri non valido toglie solo l azione`() {
        val head = "B|AB:CD|1|-|-|-|-|-|0|-|0|0|0"
        fun parse(tail: String) = DeviceProfileCodec.parse("AMDEV8\n$head|$tail|Cuffie")
        val okUri = DeviceProfileCodec.encodeUri("spotify:playlist:x")!!
        // Valida di base.
        assertEquals(1, parse("-|-|0|-|-").size)
        // ramp/home: solo - 0 1.
        for (bad in listOf("2", "", "x", "11", "true")) {
            assertEquals("ramp $bad", 0, parse("$bad|-|0|-|-").size)
            assertEquals("home $bad", 0, parse("-|$bad|0|-|-").size)
        }
        // quiet: solo 0 1, niente trattino.
        for (bad in listOf("-", "2", "", "01")) assertEquals("quiet $bad", 0, parse("-|-|$bad|-|-").size)
        // empty: - 0 1 2.
        for (bad in listOf("3", "", "12", "a", "-1")) assertEquals("empty $bad", 0, parse("-|-|0|$bad|-").size)
        // euri non valido: riga tenuta, azione tolta.
        for (bad in listOf("", "!!", "a b", "abc=", "+/+/", "x".repeat(DeviceProfileCodec.MAX_EURI_CHARS + 1), "A")) {
            val p = parse("1|0|1|2|$bad").singleOrNull()
            assertNotNull("euri $bad", p)
            assertNull("euri $bad", p!!.emptyAction)
            assertNull("euri $bad", p.playlistUri)
            assertEquals(true, p.gradualVolume)
            assertEquals(false, p.homeReturn)
            assertTrue(p.ignoreQuietHours)
        }
        // Playlist senza URI: azione tolta.
        assertNull(parse("-|-|0|2|-").single().emptyAction)
        // URI con un'azione diversa dalla playlist: azione tenuta, URI ignorato.
        val p1 = parse("-|-|0|1|$okUri").single()
        assertEquals(EmptyAction.PLAY_SOMETHING, p1.emptyAction)
        assertNull(p1.playlistUri)
        // Playlist valida.
        val p2 = parse("-|-|0|2|$okUri").single()
        assertEquals(EmptyAction.PLAYLIST, p2.emptyAction)
        assertEquals("spotify:playlist:x", p2.playlistUri)
        // Righe AMDEV8 troncate (formato vecchio sotto un'intestazione nuova): scartate.
        assertEquals(0, DeviceProfileCodec.parse("AMDEV8\n$head|Cuffie").size)
        assertEquals(0, DeviceProfileCodec.parse("AMDEV8\n$head|-|-|0|-|Cuffie").size)
        // Una riga cattiva non porta via le buone.
        val mixed = DeviceProfileCodec.parse("AMDEV8\n$head|9|-|0|-|-|Cattiva\n$head|1|-|0|-|-|Buona")
        assertEquals(listOf("Buona"), mixed.map { it.key.name })
    }

    @Test
    fun `AMDEV8 limiti dell URI - 512 caratteri si, 513 no`() {
        // 384 byte → esattamente 512 caratteri base64url senza padding.
        val max = "a".repeat(384)
        val enc = DeviceProfileCodec.encodeUri(max)!!
        assertEquals(DeviceProfileCodec.MAX_EURI_CHARS, enc.length)
        assertEquals(max, DeviceProfileCodec.decodeUri(enc))
        assertNull(DeviceProfileCodec.encodeUri("a".repeat(385)))
        assertNull(DeviceProfileCodec.encodeUri(""))
        assertNull(DeviceProfileCodec.encodeUri(null))
        assertNull(DeviceProfileCodec.decodeUri("-"))
        // Base64url, mai i caratteri del base64 classico né il padding.
        val tricky = "??>>~~" // in base64 classico darebbe + e /
        val e2 = DeviceProfileCodec.encodeUri(tricky)!!
        assertFalse(e2.contains('+') || e2.contains('/') || e2.contains('='))
        assertEquals(tricky, DeviceProfileCodec.decodeUri(e2))
    }

    @Test
    fun `AMDEV8 rubrica piena col caso peggiore resta sotto il limite e si rilegge tutta`() {
        val pkg = "com." + "a".repeat(96)
        assertTrue(DeviceProfileCodec.isSavableAppKey(pkg))
        val uri = "u".repeat(384)
        val book = (0 until DeviceProfiles.MAX_DEVICES).map { i ->
            DeviceProfile(
                DeviceKey(DeviceKind.BLUETOOTH, ("N$i|").padEnd(DeviceProfiles.MAX_NAME, '|'), "%02X:%02X".format(i, i)),
                enabled = false, appKey = pkg, volumePercent = 100, enforceVolume = true, graceSec = 30,
                openAppFirst = false, askOnConnect = true, maxVolumePercent = 100, saveManualVolume = true,
                disconnectVolumeMode = DisconnectVolumeMode.RESTORE, volumeNudge = true,
                gradualVolume = false, homeReturn = true, ignoreQuietHours = true,
                emptyAction = EmptyAction.PLAYLIST, playlistUri = uri,
            )
        }
        val raw = DeviceProfileCodec.write(book)
        assertTrue("${raw.length}", raw.length <= DeviceProfileCodec.MAX_RAW_CHARS)
        assertEquals(book, DeviceProfileCodec.parse(raw))
    }

    @Test
    fun `AMDEV8 non normalizzazioni per tipo - quiet ramp home e empty valgono anche per altoparlante e auto`() {
        val book = listOf(
            DeviceProfile(DeviceKey.SPEAKER, gradualVolume = true, ignoreQuietHours = true),
            DeviceProfile(DeviceKey.CAR, homeReturn = true, emptyAction = EmptyAction.PLAY_SOMETHING),
        )
        assertEquals(book, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)))
    }

    private fun randomProfile(rnd: Random, i: Int): DeviceProfile {
        val kind = DeviceKind.values()[rnd.nextInt(4)]
        val key = when (kind) {
            DeviceKind.SPEAKER -> DeviceKey.SPEAKER
            DeviceKind.CAR -> DeviceKey.CAR
            DeviceKind.WIRED -> DeviceKey(kind, "W$i", "")
            DeviceKind.BLUETOOTH -> DeviceKey(kind, "B$i|x", if (rnd.nextBoolean()) "%02X:%02X".format(i, i) else "")
        }
        val speaker = kind == DeviceKind.SPEAKER
        fun <T> maybe(v: T): T? = if (rnd.nextBoolean()) v else null
        val empty = if (rnd.nextInt(3) == 0) null else EmptyAction.values()[rnd.nextInt(3)]
        val vol = maybe(rnd.nextInt(0, 101))
        return DeviceProfile(
            key,
            enabled = rnd.nextBoolean(),
            appKey = maybe(listOf(spotify, ytm, DefaultMusicAppPolicy.KEY)[rnd.nextInt(3)]),
            volumePercent = vol,
            enforceVolume = maybe(rnd.nextBoolean()),
            graceSec = maybe(rnd.nextInt(0, 31)),
            openAppFirst = maybe(rnd.nextBoolean()),
            askOnConnect = !speaker && rnd.nextBoolean(),
            maxVolumePercent = maybe(rnd.nextInt(0, 101)),
            saveManualVolume = !speaker && rnd.nextBoolean(),
            disconnectVolumeMode = if (speaker) DisconnectVolumeMode.LEAVE else DisconnectVolumeMode.values()[rnd.nextInt(3)],
            volumeNudge = kind == DeviceKind.BLUETOOTH && rnd.nextBoolean(),
            gradualVolume = maybe(rnd.nextBoolean()),
            homeReturn = maybe(rnd.nextBoolean()),
            ignoreQuietHours = rnd.nextInt(4) == 0,
            emptyAction = empty,
            playlistUri = if (empty == EmptyAction.PLAYLIST) "spotify:playlist:$i|${rnd.nextInt()}" else null,
        )
    }

    @Test
    fun `AMDEV8 rubriche casuali normalizzate - parse di write restituisce la rubrica`() {
        val rnd = Random(8)
        repeat(500) {
            val n = rnd.nextInt(0, DeviceProfiles.MAX_DEVICES + 1)
            // Chiavi uniche (una sola S e una sola C).
            val book = (0 until n).map { randomProfile(rnd, it) }.distinctBy { it.key }
            val raw = DeviceProfileCodec.write(book)
            assertEquals(raw, book, DeviceProfileCodec.parse(raw))
            assertEquals(book.any { it.hasAmdev8Choices }, raw.startsWith("AMDEV8"))
        }
    }

    @Test
    fun `AMDEV8 playlist con URI troppo lungo resta nel formato vecchio e la scrittura e stabile`() {
        val p = DeviceProfile(
            DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD"),
            appKey = spotify, emptyAction = EmptyAction.PLAYLIST, playlistUri = "x".repeat(1_000),
        )
        val first = DeviceProfileCodec.write(listOf(p))
        val second = DeviceProfileCodec.write(DeviceProfileCodec.parse(first))
        // Nessun campo nuovo sopravvive (URI scartato → empty «-»), quindi il file resta nel
        // formato vecchio, leggibile dopo un downgrade, e la riscrittura è identica.
        assertEquals(second, first)
        assertFalse(first.startsWith(DeviceProfileCodec.HEADER_V8))
    }

    @Test
    fun `AMDEV8 resolve - per dispositivo, altrimenti generali`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        for (gRamp in listOf(false, true)) for (gHome in listOf(false, true))
            for (ramp in listOf<Boolean?>(null, true, false)) for (home in listOf<Boolean?>(null, true, false)) {
                val g = GlobalSettings(spotify, 50, false, 10, false, false, gradualVolume = gRamp, homeReturn = gHome)
                val eff = DeviceProfiles.resolve(DeviceProfile(key, gradualVolume = ramp, homeReturn = home), key, g)
                assertEquals(ramp ?: gRamp, eff.gradualVolume)
                assertEquals(home ?: gHome, eff.homeReturn)
                // Senza profilo: generali.
                val none = DeviceProfiles.resolve(null, key, g)
                assertEquals(gRamp, none.gradualVolume)
                assertEquals(gHome, none.homeReturn)
                assertFalse(none.ignoreQuietHours)
                assertNull(none.emptyAction)
            }
        // Playlist solo con l'azione playlist.
        val g = GlobalSettings(spotify, 50, false, 10, false, false)
        val eff = DeviceProfiles.resolve(
            DeviceProfile(key, emptyAction = EmptyAction.PLAY_SOMETHING, playlistUri = "x"), key, g,
        )
        assertNull(eff.playlistUri)
    }

    @Test
    fun `AMDEV8 profilo con soli campi nuovi non e di default e non viene sfrattato per primo`() {
        val keep = DeviceProfile(DeviceKey(DeviceKind.WIRED, "Vecchio", ""), ignoreQuietHours = true)
        assertFalse(keep.isDefault)
        var book = listOf(keep) + (1 until DeviceProfiles.MAX_DEVICES).map {
            DeviceProfile(DeviceKey(DeviceKind.WIRED, "D$it", ""))
        }
        book = DeviceProfiles.touch(book, DeviceKey(DeviceKind.WIRED, "Nuovo", "")).first
        assertEquals(DeviceProfiles.MAX_DEVICES, book.size)
        assertNotNull(DeviceProfiles.find(book, keep.key))
    }

    @Test
    fun `AMDEV8 DeviceRows edited conserva i campi AMDEV8 non mostrati nella finestra`() {
        val p = DeviceProfile(
            DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD"), gradualVolume = true, homeReturn = false,
            ignoreQuietHours = true, emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:playlist:x",
        )
        val e = DeviceRows.edited(p, spotify, false, 50, false, null, null)
        assertEquals(true, e.gradualVolume)
        assertEquals(false, e.homeReturn)
        assertTrue(e.ignoreQuietHours)
        assertEquals(EmptyAction.PLAYLIST, e.emptyAction)
        assertEquals("spotify:playlist:x", e.playlistUri)
        val cleared = DeviceRows.edited(p, null, false, 50, false, null, null, gradualVolume = null, homeReturn = null)
        assertNull(cleared.gradualVolume)
        assertNull(cleared.homeReturn)
    }

    // ------------------------------------------------------------------
    // 28 VolumeRampPolicy
    // ------------------------------------------------------------------

    @Test
    fun `28 tabella del piano`() {
        assertEquals(500L, VolumeRampPolicy.STEP_DELAY_MS)
        assertEquals(2, VolumeRampPolicy.START_BELOW_STEPS)
        assertEquals(listOf(8, 9, 10), VolumeRampPolicy.plan(0, 10, 15))
        assertEquals(listOf(8, 9, 10), VolumeRampPolicy.plan(7, 10, 15))
        assertEquals(listOf(9, 10), VolumeRampPolicy.plan(8, 10, 15))
        assertFalse(VolumeRampPolicy.isGradual(9, 10, 15))
        assertEquals(listOf(10), VolumeRampPolicy.plan(9, 10, 15))
        assertEquals(listOf(6, 7, 8), VolumeRampPolicy.plan(5, 10, 8))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(10, 5, 15))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(10, 10, 15))
    }

    @Test
    fun `28 bordi - massimo nullo o negativo, valori fuori scala`() {
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 10, 0))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(0, 10, -3))
        assertEquals(listOf(1), VolumeRampPolicy.plan(0, 1, 1))
        assertEquals(listOf(13, 14, 15), VolumeRampPolicy.plan(Int.MIN_VALUE, Int.MAX_VALUE, 15))
        assertEquals(emptyList<Int>(), VolumeRampPolicy.plan(Int.MAX_VALUE, Int.MIN_VALUE, 15))
        assertFalse(VolumeRampPolicy.shouldAbort(5, 6))
        assertFalse(VolumeRampPolicy.shouldAbort(5, 4))
        assertTrue(VolumeRampPolicy.shouldAbort(5, 7))
        assertTrue(VolumeRampPolicy.shouldAbort(5, 3))
    }

    @Test
    fun `28 proprieta su tutte le terne fino a 30`() {
        for (max in 1..30) for (from in -2..max + 2) for (to in -2..max + 2) {
            val plan = VolumeRampPolicy.plan(from, to, max)
            val f = from.coerceIn(0, max)
            val t = to.coerceIn(0, max)
            if (t <= f) {
                assertTrue(plan.isEmpty())
                continue
            }
            // Ultimo passo esattamente il target, mai sopra; primo sopra il volume attuale.
            assertEquals(t, plan.last())
            assertTrue(plan.first() > f)
            // Al massimo 3 passi (2 sotto + target), consecutivi di un indice.
            assertTrue(plan.size <= VolumeRampPolicy.START_BELOW_STEPS + 1)
            assertEquals(plan, (plan.first()..plan.last()).toList())
            assertTrue(plan.all { it in 0..max })
            assertEquals(plan.size > 1, VolumeRampPolicy.isGradual(from, to, max))
        }
    }

    // ------------------------------------------------------------------
    // 40 HomeReturnPolicy per dispositivo
    // ------------------------------------------------------------------

    @Test
    fun `40 armamento col valore per dispositivo, altrimenti generale`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        for (global in listOf(false, true)) for (own in listOf<Boolean?>(null, true, false)) {
            val g = GlobalSettings(spotify, 50, false, 10, false, false, homeReturn = global)
            val optIn = DeviceProfiles.resolve(DeviceProfile(key, homeReturn = own), key, g).homeReturn
            val c = HomeReturnPolicy.arm(1, spotify, HomeReturnPolicy.Source.LAUNCH, 0L, optIn, true, false)
            assertEquals("$global $own", own ?: global, c != null)
        }
    }

    @Test
    fun `40 fuoco con opt-in del dispositivo spento non invia anche se la generale e accesa`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        val g = GlobalSettings(spotify, 50, false, 10, false, false, homeReturn = true)
        val c = HomeReturnPolicy.arm(1, spotify, HomeReturnPolicy.Source.LAUNCH, 0L, true, true, false)!!
        val pending = HomeReturnPolicy.schedule(c, 1, spotify, 1_000L)!!
        fun fire(optIn: Boolean) = HomeReturnPolicy.decide(
            pending, 1, false, optIn, true, false, true, false, false, false, false, false, spotify, true, false,
            PlaybackPhase.PLAYING, false, null, false, 1_000L + HomeReturnPolicy.HOME_DELAY_MS, null,
        )
        assertEquals(HomeReturnPolicy.Decision.SEND, fire(DeviceProfiles.resolve(null, key, g).homeReturn))
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_CHANGED,
            fire(DeviceProfiles.resolve(DeviceProfile(key, homeReturn = false), key, g).homeReturn),
        )
        // Nessun dispositivo noto (attemptKey null): vale la generale.
        assertEquals(g.homeReturn, DeviceProfiles.resolve(null, null, g).homeReturn)
    }

    @Test
    fun `40 bordi della finestra di fuoco`() {
        val c = HomeReturnPolicy.arm(1, spotify, HomeReturnPolicy.Source.SEARCH, 0L, true, true, false)!!
        // PLAYING proprio a 20 s dall'apertura: ancora valido; un ms dopo no.
        assertNotNull(HomeReturnPolicy.schedule(c, 1, spotify, HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS))
        assertNull(HomeReturnPolicy.schedule(c, 1, spotify, HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS + 1))
        assertNull(HomeReturnPolicy.schedule(c, 2, spotify, 10L))
        assertNull(HomeReturnPolicy.schedule(c, 1, ytm, 10L))
        val p = HomeReturnPolicy.schedule(c, 1, spotify, 0L)!!
        fun at(now: Long, last: Long? = null) = HomeReturnPolicy.decide(
            p, 1, false, true, true, false, true, false, false, false, false, false, spotify, true, false,
            PlaybackPhase.PLAYING, false, null, false, now, last,
        )
        val due = HomeReturnPolicy.HOME_DELAY_MS
        assertEquals(HomeReturnPolicy.Decision.SKIP_STALE, at(due - 1))
        assertEquals(HomeReturnPolicy.Decision.SEND, at(due))
        assertEquals(HomeReturnPolicy.Decision.SEND, at(due + HomeReturnPolicy.MAX_FIRE_LATE_MS))
        assertEquals(HomeReturnPolicy.Decision.SKIP_STALE, at(due + HomeReturnPolicy.MAX_FIRE_LATE_MS + 1))
        assertEquals(HomeReturnPolicy.Decision.SKIP_COOLDOWN, at(due, due - HomeReturnPolicy.COOLDOWN_MS + 1))
        assertEquals(HomeReturnPolicy.Decision.SEND, at(due, due - HomeReturnPolicy.COOLDOWN_MS))
    }

    // ------------------------------------------------------------------
    // 63 AppSearchPolicy.sections
    // ------------------------------------------------------------------

    private fun e(key: String?, label: String, caps: List<CommandCapability> = emptyList()) =
        AppPickerEntry(key, label, caps)

    private val pickerEntries = listOf(
        e(null, "Come le impostazioni generali"),
        e(DefaultMusicAppPolicy.KEY, "App musicale predefinita"),
        e("com.example.radio", "Radio Spot", listOf(CommandCapability.RESUME_WITHOUT_OPENING)),
        e(spotify, "Spotify"),
        e("com.example.notes", "Note"),
        e(ytm, "YouTube Music", listOf(CommandCapability.DIRECT_BUTTON)),
        e("com.example.spotlight", "Spotlight"),
    )
    private val catalog = setOf(spotify, ytm)

    @Test
    fun `63 spo lascia Spotify e le sezioni restano nell ordine`() {
        val s = AppSearchPolicy.sections(pickerEntries, "spo", catalog)
        assertEquals(
            listOf(AppPickerSectionKind.CATALOG, AppPickerSectionKind.COMMANDABLE, AppPickerSectionKind.OTHER),
            s.map { it.kind },
        )
        assertEquals(listOf("Spotify"), s[0].items.map { it.label })
        assertEquals(listOf("Radio Spot"), s[1].items.map { it.label })
        assertEquals(listOf("Spotlight"), s[2].items.map { it.label })
        // Catalogo prima delle capacità: YouTube Music (comandabile) resta nel catalogo.
        val all = AppSearchPolicy.sections(pickerEntries, "", catalog)
        assertEquals(AppPickerSectionKind.HEAD, all.first().kind)
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY), all.first().items.map { it.key })
        assertEquals(listOf(spotify, ytm), all.first { it.kind == AppPickerSectionKind.CATALOG }.items.map { it.key })
    }

    @Test
    fun `63 bordi - elenco vuoto, nessun risultato, sezioni vuote nascoste`() {
        assertTrue(AppSearchPolicy.sections(emptyList(), "", catalog).isEmpty())
        assertTrue(AppSearchPolicy.sections(pickerEntries, "zzz", catalog).isEmpty())
        val onlyOther = AppSearchPolicy.sections(pickerEntries, "note", catalog)
        assertEquals(listOf(AppPickerSectionKind.OTHER), onlyOther.map { it.kind })
        // Ricerca di soli spazi = tutto; accenti e maiuscole non contano.
        assertEquals(
            AppSearchPolicy.sections(pickerEntries, "", catalog),
            AppSearchPolicy.sections(pickerEntries, "   ", catalog),
        )
        assertEquals(listOf("Spotify"), AppSearchPolicy.sections(pickerEntries, "SPÒTIFY", catalog).flatMap { it.items }.map { it.label })
        // Catalogo vuoto: le app note finiscono tra comandabili o altre, mai perse.
        val noCat = AppSearchPolicy.sections(pickerEntries, "", emptySet())
        assertTrue(noCat.none { it.kind == AppPickerSectionKind.CATALOG })
        assertEquals(pickerEntries.size, noCat.sumOf { it.items.size })
    }

    @Test
    fun `63 proprieta casuali - ogni voce filtrata in una sola sezione, ordine conservato`() {
        val rnd = Random(63)
        val words = listOf("Spo", "tify", "Radio", "Città", "Music", "Note", "Pod", "cast", "Ü", "x")
        repeat(500) {
            val entries = (0 until rnd.nextInt(0, 40)).map { i ->
                val key = when (rnd.nextInt(10)) {
                    0 -> null
                    1 -> DefaultMusicAppPolicy.KEY
                    else -> "com.app.p$i"
                }
                val label = (0 until rnd.nextInt(1, 3)).joinToString(" ") { words[rnd.nextInt(words.size)] }
                val caps = if (rnd.nextBoolean()) emptyList() else listOf(CommandCapability.values()[rnd.nextInt(3)])
                AppPickerEntry(key, label, caps)
            }
            val cat = entries.mapNotNull { it.key }.filter { rnd.nextInt(3) == 0 }.toSet()
            val query = listOf("", " ", "spo", "MUSIC", "citta", "x pod", "zz")[rnd.nextInt(7)]
            val sections = AppSearchPolicy.sections(entries, query, cat)
            val filtered = AppSearchPolicy.filter(entries, query)
            // Nessuna sezione vuota, tipi unici e nell'ordine HEAD, CATALOG, COMMANDABLE, OTHER.
            assertTrue(sections.all { it.items.isNotEmpty() })
            assertEquals(sections.map { it.kind }, sections.map { it.kind }.distinct().sorted())
            // Ogni voce filtrata compare una sola volta in totale (stesse istanze).
            val flat = sections.flatMap { it.items }
            assertEquals(filtered.size, flat.size)
            for (x in filtered) assertEquals(1, flat.count { it === x })
            // Ordine dentro ogni sezione = ordine dato.
            for (s in sections) assertEquals(filtered.filter { y -> s.items.any { it === y } }, s.items)
            // Prima sezione utile.
            for (s in sections) for (x in s.items) {
                val expected = when {
                    x.key == null || DefaultMusicAppPolicy.isDefaultKey(x.key) -> AppPickerSectionKind.HEAD
                    x.key in cat -> AppPickerSectionKind.CATALOG
                    x.capabilities.isNotEmpty() -> AppPickerSectionKind.COMMANDABLE
                    else -> AppPickerSectionKind.OTHER
                }
                assertEquals(expected, s.kind)
            }
        }
    }

    // ------------------------------------------------------------------
    // 64 ShortcutPolicy
    // ------------------------------------------------------------------

    @Test
    fun `64 tre azioni nell ordine del piano, id stabili e unici`() {
        assertEquals(listOf("controlla_ora", "pausa_1h", "ferma"), ShortcutAction.values().sortedBy { it.rank }.map { it.id })
        assertEquals(listOf(0, 1, 2), ShortcutAction.values().map { it.rank }.sorted())
        assertEquals(ShortcutAction.values().size, ShortcutAction.values().map { it.id }.toSet().size)
        // Le ritirate non coincidono con quelle attive.
        assertTrue(ShortcutPolicy.RETIRED_IDS.none { id -> ShortcutAction.values().any { it.id == id } })
        assertEquals(listOf("avvia", "pausa_15"), ShortcutPolicy.RETIRED_IDS)
    }

    @Test
    fun `64 decide - ogni id per servizio acceso e spento`() {
        val ids = listOf(
            null, "", " ", "controlla_ora", "CONTROLLA_ORA", "pausa_1h", "ferma", " ferma", "ferma\n",
            "avvia", "pausa_15", "pausa_60", "token", "controlla_ora\u0000",
        )
        for (id in ids) for (enabled in listOf(false, true)) {
            val d = ShortcutPolicy.decide(id, enabled)
            when (id) {
                "controlla_ora" -> assertEquals(ShortcutDecision.Execute(ShortcutAction.CONTROLLA_ORA, ShortcutEffect.CHECK_NOW), d)
                "ferma" -> assertEquals(ShortcutDecision.Execute(ShortcutAction.FERMA, ShortcutEffect.STOP_SERVICE), d)
                "pausa_1h" -> assertEquals(
                    if (enabled) ShortcutDecision.Execute(ShortcutAction.PAUSA_1H, ShortcutEffect.SNOOZE_60)
                    else ShortcutDecision.NoOp(ShortcutAction.PAUSA_1H),
                    d,
                )
                else -> assertEquals("'$id'", ShortcutDecision.Reject, d)
            }
        }
    }

    @Test
    fun `64 truncate - limiti del launcher`() {
        val all = ShortcutAction.values().toList()
        for (max in listOf(Int.MIN_VALUE, -1, 0)) assertTrue(ShortcutPolicy.truncate(all, max).isEmpty())
        assertEquals(listOf(ShortcutAction.CONTROLLA_ORA), ShortcutPolicy.truncate(all.reversed(), 1))
        assertEquals(listOf(ShortcutAction.CONTROLLA_ORA, ShortcutAction.PAUSA_1H), ShortcutPolicy.truncate(all.shuffled(Random(1)), 2))
        assertEquals(all.sortedBy { it.rank }, ShortcutPolicy.truncate(all, Int.MAX_VALUE))
        assertTrue(ShortcutPolicy.truncate(emptyList(), 5).isEmpty())
    }
}
