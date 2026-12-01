package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metodo di play ricordato per app (Piano N° 9): ordine, esplorazione, giudizio e contatori. */
class MethodRankerTest {

    private val S = StartMethod.SESSION
    private val B = StartMethod.APP_BUTTON
    private val K = StartMethod.SYSTEM_KEY
    private val L = StartMethod.LAUNCH

    private fun play(m: PlayMethod) = AttemptStep(StartCommand.PLAY, m)
    private val launch = AttemptStep(StartCommand.LAUNCH, null)
    private fun playPause(m: PlayMethod) = AttemptStep(StartCommand.PLAY_PAUSE, m)

    private fun outcome(result: AttemptResult, vararg steps: AttemptStep) = AttemptOutcome(
        result, plays = 0, playPauses = 0, launches = 0, methods = emptyList(),
        startedAtMs = 0L, endedAtMs = 1_000L, steps = steps.toList(), pkg = "com.spotify.music",
    )

    /** Un tentativo giudicato e registrato nelle statistiche. */
    private fun learn(s: AppMethodStats?, o: AttemptOutcome, appMatches: Boolean? = null): AppMethodStats =
        MethodRanker.update(s, MethodRanker.judge(o, appMatches))

    // ---------- Ordine ----------

    @Test
    fun `senza statistiche ordine standard`() {
        assertEquals(listOf(S, B, K, L), MethodRanker.order(null))
        assertEquals(MethodRanker.DEFAULT_ORDER, MethodRanker.order(null))
        assertFalse(MethodRanker.isExploration(null))
    }

    @Test
    fun `tre successi con apertura e tre fallimenti di sessione apertura per prima`() {
        var s: AppMethodStats? = null
        repeat(3) { s = learn(s, outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), launch)) }
        val st = s!!
        assertEquals(L, st.preferred)
        assertEquals(3, st.counts[S]?.streakKo)
        assertEquals(3, st.counts[L]?.ok)
        assertEquals(listOf(L, B, K, S), MethodRanker.order(st))
    }

    @Test
    fun `ogni 10 tentativi l'ordine standard`() {
        val st = AppMethodStats(preferred = L, attempts = 9, counts = mapOf(L to MethodCount(ok = 5)))
        assertTrue(MethodRanker.isExploration(st))
        assertEquals(listOf(S, B, K, L), MethodRanker.order(st))
    }

    @Test
    fun `dopo l'esplorazione torna il preferito`() {
        val st10 = AppMethodStats(preferred = L, attempts = 10)
        assertFalse(MethodRanker.isExploration(st10))
        assertEquals(L, MethodRanker.order(st10).first())
        val st19 = AppMethodStats(preferred = L, attempts = 19)
        assertTrue(MethodRanker.isExploration(st19))
        assertEquals(listOf(S, B, K, L), MethodRanker.order(st19))
    }

    @Test
    fun `senza preferito nessuna esplorazione e falliti in fondo`() {
        val st = AppMethodStats(preferred = null, attempts = 9, counts = mapOf(S to MethodCount(ko = 3, streakKo = 3)))
        assertFalse(MethodRanker.isExploration(st))
        assertEquals(listOf(B, K, L, S), MethodRanker.order(st))
    }

    @Test
    fun `preferito dimenticato dopo 3 fallimenti di fila`() {
        var s = AppMethodStats(preferred = K, attempts = 0, counts = mapOf(K to MethodCount(ok = 1)))
        s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY)))
        assertEquals(K, s.preferred)
        s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY)))
        assertEquals(K, s.preferred)
        s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY)))
        assertNull(s.preferred)
        assertEquals(listOf(S, B, L, K), MethodRanker.order(s))
    }

    @Test
    fun `un successo azzera la serie di fallimenti`() {
        var s: AppMethodStats? = null
        s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY)))
        s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY)))
        s = learn(s, outcome(AttemptResult.PLAYING, play(PlayMethod.SYSTEM_KEY)))
        assertEquals(0, s.counts[K]?.streakKo)
        assertEquals(K, s.preferred)
        assertEquals(MethodCount(ok = 1, ko = 2, streakKo = 0, streakOk = 1), s.counts[K])
    }

    @Test
    fun `contatori dimezzati a 50`() {
        val s = AppMethodStats(counts = mapOf(S to MethodCount(ok = 30, ko = 19)))
        val after = MethodRanker.update(s, listOf(S to false))
        assertEquals(15, after.counts[S]?.ok)
        assertEquals(10, after.counts[S]?.ko)
    }

    @Test
    fun `verdetti vuoti statistiche invariate`() {
        val s = AppMethodStats(preferred = B, attempts = 7, counts = mapOf(B to MethodCount(ok = 2, ko = 1, streakKo = 1)))
        assertEquals(s, MethodRanker.update(s, emptyList()))
        assertEquals(AppMethodStats(), MethodRanker.update(null, emptyList()))
    }

    @Test
    fun `tentativi ricominciano da 0 dopo 999`() {
        val s = AppMethodStats(attempts = 999)
        assertEquals(0, MethodRanker.update(s, listOf(K to true)).attempts)
    }

    @Test
    fun `serie di successi cresce e un fallimento la azzera`() {
        var s = MethodRanker.update(null, listOf(L to true))
        assertEquals(1, s.counts[L]?.streakOk)
        s = MethodRanker.update(s, listOf(L to true))
        assertEquals(2, s.counts[L]?.streakOk)
        s = MethodRanker.update(s, listOf(L to false))
        assertEquals(0, s.counts[L]?.streakOk)
        assertEquals(1, s.counts[L]?.streakKo)
        val capped = MethodRanker.update(AppMethodStats(counts = mapOf(L to MethodCount(streakOk = 999))), listOf(L to true))
        assertEquals(999, capped.counts[L]?.streakOk)
    }

    // ---------- Apertura per prima (versione standard: non invadente) ----------

    private val all = setOf(S, B, K, L)

    @Test
    fun `apertura ricordata con un solo successo resta secondo passo`() {
        val s = learn(null, outcome(AttemptResult.PLAYING, play(PlayMethod.SYSTEM_KEY), launch))
        assertEquals(L, s.preferred)
        val plan = MethodRanker.order(s)
        assertEquals(L, plan.first())
        assertFalse(MethodRanker.launchFirst(plan, all, noSession = true, openAppFirst = false, stats = s))
    }

    @Test
    fun `apertura riuscita 2 volte di fila per prima`() {
        var s: AppMethodStats? = null
        repeat(2) { s = learn(s, outcome(AttemptResult.PLAYING, play(PlayMethod.SYSTEM_KEY), launch)) }
        val plan = MethodRanker.order(s)
        assertTrue(MethodRanker.launchFirst(plan, all, noSession = true, openAppFirst = false, stats = s))
        // Con la sessione dell'app già presente non si apre nulla.
        assertFalse(MethodRanker.launchFirst(plan, all, noSession = false, openAppFirst = false, stats = s))
        // Apertura non possibile ora (permesso o attesa di 5 min): niente apertura per prima.
        assertFalse(MethodRanker.launchFirst(plan, setOf(S, B, K), noSession = true, openAppFirst = false, stats = s))
        // Successo, fallimento, successo: la serie riparte da 1.
        s = learn(s, outcome(AttemptResult.NO_MUSIC, launch))
        s = learn(s, outcome(AttemptResult.PLAYING, launch))
        assertFalse(MethodRanker.launchFirst(MethodRanker.order(s), all, noSession = true, openAppFirst = false, stats = s))
    }

    @Test
    fun `apertura per prima se non è il primo del piano no`() {
        val s = AppMethodStats(preferred = S, counts = mapOf(L to MethodCount(ok = 5, streakOk = 5)))
        assertFalse(MethodRanker.launchFirst(MethodRanker.order(s), all, noSession = true, openAppFirst = false, stats = s))
    }

    @Test
    fun `con l'opzione apri l'app prima sempre apertura senza sessione`() {
        assertTrue(MethodRanker.launchFirst(MethodRanker.DEFAULT_ORDER, all, noSession = true, openAppFirst = true, stats = null))
        assertTrue(MethodRanker.launchFirst(MethodRanker.DEFAULT_ORDER, setOf(K), noSession = true, openAppFirst = true, stats = null))
        assertFalse(MethodRanker.launchFirst(MethodRanker.DEFAULT_ORDER, all, noSession = false, openAppFirst = true, stats = null))
        assertFalse(MethodRanker.launchFirst(MethodRanker.DEFAULT_ORDER, all, noSession = true, openAppFirst = false, stats = null))
    }

    // ---------- Giudizio del tentativo ----------

    @Test
    fun `annullato o ancora in caricamento non si giudica`() {
        assertTrue(MethodRanker.judge(outcome(AttemptResult.CANCELLED, play(PlayMethod.SESSION)), null).isEmpty())
        assertTrue(MethodRanker.judge(outcome(AttemptResult.STILL_STARTING, play(PlayMethod.SESSION)), null).isEmpty())
    }

    @Test
    fun `musica già partita senza comandi non si giudica`() {
        assertTrue(MethodRanker.judge(outcome(AttemptResult.PLAYING), null).isEmpty())
    }

    @Test
    fun `nessuna musica tutti i classificati falliti e i PLAY dopo l'apertura contano come apertura`() {
        val o = outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SESSION), launch, play(PlayMethod.APP_BUTTON))
        assertEquals(listOf(S to false, L to false), MethodRanker.judge(o, null))
    }

    @Test
    fun `musica partita merito all'ultimo metodo`() {
        val o = outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), play(PlayMethod.APP_BUTTON))
        assertEquals(listOf(S to false, B to true), MethodRanker.judge(o, null))
    }

    @Test
    fun `musica partita dopo apertura e stesso metodo merito all'apertura`() {
        val o = outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), launch, play(PlayMethod.SESSION))
        assertEquals(listOf(S to false, L to true), MethodRanker.judge(o, null))
    }

    @Test
    fun `musica partita dopo il PLAY_PAUSE di riserva nessun successo`() {
        val o = outcome(
            AttemptResult.PLAYING, play(PlayMethod.SESSION), launch, play(PlayMethod.APP_BUTTON),
            playPause(PlayMethod.SYSTEM_KEY),
        )
        assertEquals(listOf(S to false, L to false), MethodRanker.judge(o, null))
    }

    @Test
    fun `suona un'altra app nessun successo e precedenti falliti`() {
        val o = outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), play(PlayMethod.APP_BUTTON))
        assertEquals(listOf(S to false), MethodRanker.judge(o, false))
        // Stessa app confermata: il merito resta all'ultimo.
        assertEquals(listOf(S to false, B to true), MethodRanker.judge(o, true))
    }

    // ---------- Disponibilità e ordine dei PLAY ----------

    @Test
    fun `primo disponibile nell'ordine`() {
        assertEquals(B, MethodRanker.first(listOf(S, B, K, L), setOf(B, K)))
        assertEquals(K, MethodRanker.first(listOf(L, S, B, K), setOf(K)))
        assertEquals(K, MethodRanker.first(listOf(L, S, B, K), emptySet()))
        assertEquals(K, MethodRanker.first(listOf(S, B, K, L), emptySet()))
    }

    @Test
    fun `ordine dei PLAY senza apertura`() {
        assertEquals(
            listOf(PlayMethod.SYSTEM_KEY, PlayMethod.SESSION, PlayMethod.APP_BUTTON),
            MethodRanker.playOrder(listOf(L, K, S, B)),
        )
        assertEquals(PlayMethods.DEFAULT_ORDER, MethodRanker.playOrder(MethodRanker.DEFAULT_ORDER))
    }

    @Test
    fun `codici dell'ordine e dei metodi`() {
        assertEquals("SBKL", MethodRanker.codes(MethodRanker.DEFAULT_ORDER))
        assertEquals("LSBK", MethodRanker.codes(listOf(L, S, B, K)))
        assertEquals(L, StartMethod.fromCode('L'))
        assertNull(StartMethod.fromCode('Z'))
        assertEquals(B, StartMethod.of(PlayMethod.APP_BUTTON))
    }

    // ---------- Riepilogo ----------

    @Test
    fun `riepilogo del metodo ricordato`() {
        val s = AppMethodStats(preferred = L, attempts = 6, counts = mapOf(L to MethodCount(ok = 5, ko = 1)))
        assertEquals(MethodSummary(L, 5, 6), MethodRanker.summary(s))
        assertNull(MethodRanker.summary(AppMethodStats(counts = mapOf(L to MethodCount(ok = 5, ko = 1)))))
        assertNull(MethodRanker.summary(null))
    }
}
