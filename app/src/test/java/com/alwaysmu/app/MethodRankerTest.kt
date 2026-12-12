package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metodo di play ricordato per app (Piano N° 9): ordine, esplorazione, giudizio e contatori. */
class MethodRankerTest {

    private val S = StartMethod.SESSION
    private val N = StartMethod.NOTIFICATION
    private val B = StartMethod.APP_BUTTON
    private val K = StartMethod.SYSTEM_KEY
    private val L = StartMethod.LAUNCH
    private val R = StartMethod.BROWSER

    private fun play(m: PlayMethod) = AttemptStep(StartCommand.PLAY, m)
    private val launch = AttemptStep(StartCommand.LAUNCH, null)
    private fun playPause(m: PlayMethod) = AttemptStep(StartCommand.PLAY_PAUSE, m)
    private val resume = AttemptStep(StartCommand.RESUME, null)
    private val search = AttemptStep(StartCommand.SEARCH, null)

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
        assertEquals(listOf(S, N, R, B, K, L), MethodRanker.order(null))
        assertEquals(MethodRanker.DEFAULT_ORDER, MethodRanker.order(null))
        assertFalse(MethodRanker.isExploration(null))
        // Standard: niente N, ordine SRBKL come prima.
        assertEquals(listOf(S, R, B, K, L), MethodRanker.order(null, includeNotification = false))
    }

    @Test
    fun `tre successi con apertura e tre fallimenti di sessione apertura per prima`() {
        var s: AppMethodStats? = null
        repeat(3) { s = learn(s, outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), launch)) }
        val st = s!!
        assertEquals(L, st.preferred)
        assertEquals(3, st.counts[S]?.streakKo)
        assertEquals(3, st.counts[L]?.ok)
        assertEquals(listOf(L, N, R, B, K, S), MethodRanker.order(st))
        assertEquals(listOf(L, R, B, K, S), MethodRanker.order(st, includeNotification = false))
    }

    @Test
    fun `ogni 10 tentativi l'ordine standard`() {
        val st = AppMethodStats(preferred = L, attempts = 9, counts = mapOf(L to MethodCount(ok = 5)))
        assertTrue(MethodRanker.isExploration(st))
        assertEquals(listOf(S, N, R, B, K, L), MethodRanker.order(st))
    }

    @Test
    fun `dopo l'esplorazione torna il preferito`() {
        val st10 = AppMethodStats(preferred = L, attempts = 10)
        assertFalse(MethodRanker.isExploration(st10))
        assertEquals(L, MethodRanker.order(st10).first())
        val st19 = AppMethodStats(preferred = L, attempts = 19)
        assertTrue(MethodRanker.isExploration(st19))
        assertEquals(listOf(S, N, R, B, K, L), MethodRanker.order(st19))
    }

    @Test
    fun `senza preferito nessuna esplorazione e falliti in fondo`() {
        val st = AppMethodStats(preferred = null, attempts = 9, counts = mapOf(S to MethodCount(ko = 3, streakKo = 3)))
        assertFalse(MethodRanker.isExploration(st))
        assertEquals(listOf(N, R, B, K, L, S), MethodRanker.order(st))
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
        assertEquals(listOf(S, N, R, B, L, K), MethodRanker.order(s))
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
        assertEquals("SNRBKL", MethodRanker.codes(MethodRanker.DEFAULT_ORDER))
        assertEquals("SRBKL", MethodRanker.codes(MethodRanker.order(null, includeNotification = false)))
        assertEquals(N, StartMethod.fromCode('N'))
        assertEquals(N, StartMethod.of(PlayMethod.NOTIFICATION))
        assertEquals(R, StartMethod.fromCode('R'))
        assertNull(R.playMethod)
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

    // ---------- Play dalla notifica (N, Piano N° 12) ----------

    @Test
    fun `preferito N per primo nella completa ignorato nella standard`() {
        val s = AppMethodStats(preferred = N, attempts = 9, counts = mapOf(N to MethodCount(ok = 3, ko = 1)))
        assertEquals(listOf(N, S, R, B, K, L), MethodRanker.order(s.copy(attempts = 3)))
        // Esplorazione ogni 10 nella completa: ordine standard con N.
        assertTrue(MethodRanker.isExploration(s))
        assertEquals(listOf(S, N, R, B, K, L), MethodRanker.order(s))
        // Standard: preferito N ignorato, nessuna esplorazione, ordine SRBKL.
        assertFalse(MethodRanker.isExploration(s, includeNotification = false))
        assertEquals(listOf(S, R, B, K, L), MethodRanker.order(s, includeNotification = false))
        assertEquals(MethodSummary(N, 3, 4), MethodRanker.summary(s))
        assertNull(MethodRanker.summary(s, includeNotification = false))
    }

    @Test
    fun `N fallita 3 volte va dopo l'apertura nella completa`() {
        var s: AppMethodStats? = null
        repeat(3) { s = learn(s, outcome(AttemptResult.NO_MUSIC, play(PlayMethod.NOTIFICATION))) }
        assertEquals(3, s!!.counts[N]?.streakKo)
        assertNull(s.preferred)
        assertEquals(listOf(S, R, B, K, L, N), MethodRanker.order(s))
    }

    @Test
    fun `giudizio N prima dell'apertura suo metodo dopo apertura conteggiata come apertura`() {
        val before = outcome(AttemptResult.PLAYING, play(PlayMethod.SESSION), play(PlayMethod.NOTIFICATION))
        assertEquals(listOf(S to false, N to true), MethodRanker.judge(before, null))
        val after = outcome(AttemptResult.PLAYING, launch, play(PlayMethod.NOTIFICATION))
        assertEquals(listOf(L to true), MethodRanker.judge(after, null))
        val noMusic = outcome(AttemptResult.NO_MUSIC, play(PlayMethod.NOTIFICATION), launch)
        assertEquals(listOf(N to false, L to false), MethodRanker.judge(noMusic, null))
    }

    // ---------- Ripresa senza aprire l'app (R, Piano N° 8) ----------

    @Test
    fun `ripresa riuscita merito a R`() {
        assertEquals(listOf(R to true), MethodRanker.judge(outcome(AttemptResult.PLAYING, resume), null))
    }

    @Test
    fun `ripresa fallita poi PLAY apertura e PLAY merito all'apertura`() {
        val o = outcome(AttemptResult.PLAYING, resume, play(PlayMethod.APP_BUTTON), launch, play(PlayMethod.APP_BUTTON))
        assertEquals(listOf(R to false, B to false, L to true), MethodRanker.judge(o, null))
    }

    @Test
    fun `PLAY fallito poi ripresa riuscita`() {
        val o = outcome(AttemptResult.PLAYING, play(PlayMethod.APP_BUTTON), resume)
        assertEquals(listOf(B to false, R to true), MethodRanker.judge(o, null))
    }

    @Test
    fun `ripresa senza musica fallita`() {
        assertEquals(listOf(R to false), MethodRanker.judge(outcome(AttemptResult.NO_MUSIC, resume), null))
    }

    @Test
    fun `ripresa poi PLAY_PAUSE nessun successo`() {
        val o = outcome(AttemptResult.PLAYING, resume, playPause(PlayMethod.SYSTEM_KEY))
        assertEquals(listOf(R to false), MethodRanker.judge(o, null))
    }

    @Test
    fun `ripresa dopo l'apertura ignorata`() {
        val o = outcome(AttemptResult.PLAYING, launch, resume)
        assertEquals(listOf(L to true), MethodRanker.judge(o, null))
    }

    @Test
    fun `ripresa prima dell'apertura secondo il piano`() {
        val avail = setOf(R, K, L)
        assertTrue(MethodRanker.resumeBeforeLaunch(MethodRanker.DEFAULT_ORDER, avail))
        // R non disponibile (nessun servizio o sessione dell'app presente).
        assertFalse(MethodRanker.resumeBeforeLaunch(MethodRanker.DEFAULT_ORDER, setOf(K, L)))
        // Apertura ricordata prima di R.
        assertFalse(MethodRanker.resumeBeforeLaunch(listOf(L, S, R, B, K), avail))
        // Apertura non nel piano (non succede): la ripresa vale.
        assertTrue(MethodRanker.resumeBeforeLaunch(listOf(S, R, B, K), avail))
    }

    @Test
    fun `tre rifiuti di fila R dopo l'apertura e l'esplorazione la riporta prima`() {
        var s: AppMethodStats? = null
        repeat(3) { s = learn(s, outcome(AttemptResult.NO_MUSIC, resume, play(PlayMethod.SYSTEM_KEY))) }
        val st = s!!
        assertEquals(3, st.counts[R]?.streakKo)
        val plan = MethodRanker.order(st)
        assertEquals(listOf(S, N, B, L, R, K), plan)
        assertFalse(MethodRanker.resumeBeforeLaunch(plan, setOf(R, K, L)))
        // Esplorazione (ogni 10 tentativi, con un preferito): ordine standard, R prima dell'apertura.
        val explore = st.copy(preferred = L, attempts = 9)
        assertTrue(MethodRanker.resumeBeforeLaunch(MethodRanker.order(explore), setOf(R, K, L)))
    }

    @Test
    fun `con R disponibile e piano standard niente apertura per prima`() {
        val s = AppMethodStats(counts = mapOf(L to MethodCount(ok = 5, streakOk = 5)))
        assertFalse(MethodRanker.launchFirst(MethodRanker.DEFAULT_ORDER, setOf(R, K, L), noSession = true, openAppFirst = false, stats = s))
        assertEquals(R, MethodRanker.first(MethodRanker.DEFAULT_ORDER, setOf(R, K, L)))
    }

    // ---------- Verdetto a posteriori di R (correzioni 1 e 2) ----------

    @Test
    fun `afterDrop sostituisce il successo di R con un fallimento e toglie R da preferito`() {
        val before = MethodCount(ok = 4, ko = 1, streakKo = 1, streakOk = 0)
        val s0 = AppMethodStats(preferred = B, attempts = 5, counts = mapOf(R to before, B to MethodCount(ok = 2)))
        val s1 = learn(s0, outcome(AttemptResult.PLAYING, resume))
        assertEquals(R, s1.preferred)
        val s2 = MethodRanker.afterDrop(s1, before)
        assertNull(s2.preferred)
        assertEquals(MethodCount(ok = 4, ko = 2, streakKo = 2, streakOk = 0), s2.counts[R])
        // Gli altri contatori e il numero di tentativi restano quelli del tentativo.
        assertEquals(s1.attempts, s2.attempts)
        assertEquals(s1.counts[B], s2.counts[B])
        // Senza contatore precedente: un fallimento da zero.
        assertEquals(MethodCount(ko = 1, streakKo = 1), MethodRanker.afterDrop(AppMethodStats(), null).counts[R])
        assertEquals(MethodCount(ko = 1, streakKo = 1), MethodRanker.afterDrop(null, null).counts[R])
        // Preferito diverso da R: resta.
        assertEquals(L, MethodRanker.afterDrop(AppMethodStats(preferred = L), null).preferred)
        // Dimezzamento a 50 come negli aggiornamenti normali.
        assertEquals(MethodCount(ok = 15, ko = 25, streakKo = 1), MethodRanker.afterDrop(null, MethodCount(ok = 30, ko = 49)).counts[R])
    }

    @Test
    fun `afterDrop rimette il preferito di prima del tentativo se non era R`() {
        val s0 = AppMethodStats(preferred = B, attempts = 5, counts = mapOf(B to MethodCount(ok = 2, streakOk = 2)))
        val s1 = learn(s0, outcome(AttemptResult.PLAYING, resume))
        assertEquals(R, s1.preferred)
        assertEquals(B, MethodRanker.afterDrop(s1, null, preferredBefore = B).preferred)
        // Era già R prima del tentativo: nessun preferito.
        assertNull(MethodRanker.afterDrop(s1, null, preferredBefore = R).preferred)
        assertNull(MethodRanker.afterDrop(s1, null, preferredBefore = null).preferred)
        // Il preferito di prima è stato dimenticato nello stesso tentativo (3 fallimenti di fila): non torna.
        val s2 = learn(
            AppMethodStats(preferred = B, counts = mapOf(B to MethodCount(ko = 2, streakKo = 2))),
            outcome(AttemptResult.PLAYING, play(PlayMethod.APP_BUTTON), resume),
        )
        assertEquals(3, s2.counts[B]?.streakKo)
        assertNull(MethodRanker.afterDrop(s2, null, preferredBefore = B).preferred)
        // Se nel frattempo il preferito non è più R (non succede), resta quello attuale.
        assertEquals(K, MethodRanker.afterDrop(AppMethodStats(preferred = K), null, preferredBefore = B).preferred)
    }

    @Test
    fun `R premiata solo se il verdetto le da il successo`() {
        assertTrue(MethodRanker.rewardsResume(outcome(AttemptResult.PLAYING, resume), null))
        assertTrue(MethodRanker.rewardsResume(outcome(AttemptResult.PLAYING, play(PlayMethod.APP_BUTTON), resume), null))
        assertFalse(MethodRanker.rewardsResume(outcome(AttemptResult.PLAYING, resume, play(PlayMethod.APP_BUTTON)), null))
        assertFalse(MethodRanker.rewardsResume(outcome(AttemptResult.PLAYING, resume), false))
        assertFalse(MethodRanker.rewardsResume(outcome(AttemptResult.NO_MUSIC, resume), null))
        assertFalse(MethodRanker.rewardsResume(outcome(AttemptResult.PLAYING, launch, resume), null))
    }

    // ---------- Ricerca vuota play-from-search (Piano N° 13): mai classificata ----------

    @Test
    fun `musica partita dopo la ricerca vuota nessun successo`() {
        val o = outcome(
            AttemptResult.PLAYING, play(PlayMethod.SESSION), launch, play(PlayMethod.APP_BUTTON), search,
        )
        assertEquals(listOf(S to false, L to false), MethodRanker.judge(o, null))
        // Nemmeno con la stessa app confermata la ricerca premia un metodo.
        assertEquals(listOf(S to false, L to false), MethodRanker.judge(o, true))
    }

    @Test
    fun `ricerca vuota da sola nessun verdetto`() {
        assertTrue(MethodRanker.judge(outcome(AttemptResult.PLAYING, search), null).isEmpty())
        assertTrue(MethodRanker.judge(outcome(AttemptResult.NO_MUSIC, search), null).isEmpty())
        assertEquals(listOf(L to false), MethodRanker.judge(outcome(AttemptResult.PLAYING, launch, search), null))
    }

    @Test
    fun `nessuna musica dopo la ricerca vuota classificati falliti come senza`() {
        val o = outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SESSION), launch, search)
        assertEquals(listOf(S to false, L to false), MethodRanker.judge(o, null))
    }

    @Test
    fun `la ricerca vuota non insegna nessun metodo`() {
        val s = learn(null, outcome(AttemptResult.PLAYING, search))
        assertNull(s.preferred)
        assertTrue(s.counts.isEmpty())
        val s2 = learn(null, outcome(AttemptResult.PLAYING, play(PlayMethod.SYSTEM_KEY), launch, search))
        assertNull(s2.preferred)
        assertEquals(1, s2.counts[K]?.ko)
        assertEquals(1, s2.counts[L]?.ko)
        assertEquals(0, s2.counts[L]?.ok)
    }
}
