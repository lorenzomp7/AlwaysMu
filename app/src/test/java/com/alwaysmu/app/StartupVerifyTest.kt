package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifica a passi brevi dopo un comando di avvio (Piano N° 5). */
class StartupVerifyTest {

    private val base = 3_000L

    private fun waits(phase: PlaybackPhase, elapsed: Long, baseMs: Long = base): Long {
        val step = StartupVerify.next(phase, elapsed, baseMs)
        assertNull("a $elapsed ms con $phase non deve finire", step.result)
        return step.waitMs
    }

    private fun result(phase: PlaybackPhase, elapsed: Long, baseMs: Long = base): VerifyResult? =
        StartupVerify.next(phase, elapsed, baseMs).result

    // ---------- STOPPED ----------

    @Test
    fun `ferma prima della base aspetta al massimo mezzo secondo`() {
        assertEquals(500L, waits(PlaybackPhase.STOPPED, 500L))
        assertEquals(200L, waits(PlaybackPhase.STOPPED, 2_800L))
        assertEquals(1L, waits(PlaybackPhase.STOPPED, 2_999L))
    }

    @Test
    fun `ferma alla base risultato ferma`() {
        assertEquals(VerifyResult.STOPPED, result(PlaybackPhase.STOPPED, 3_000L))
    }

    @Test
    fun `ferma a 5 s dopo uno STARTING risultato ferma`() {
        assertEquals(VerifyResult.STOPPED, result(PlaybackPhase.STOPPED, 5_000L))
    }

    // ---------- STARTING ----------

    @Test
    fun `sta partendo oltre la base continua fino a 8 s`() {
        assertEquals(500L, waits(PlaybackPhase.STARTING, 3_000L))
        assertEquals(200L, waits(PlaybackPhase.STARTING, 7_800L))
    }

    @Test
    fun `sta partendo a 8 s e oltre ancora in caricamento`() {
        assertEquals(VerifyResult.STILL_STARTING, result(PlaybackPhase.STARTING, 8_000L))
        assertEquals(VerifyResult.STILL_STARTING, result(PlaybackPhase.STARTING, 30_000L))
    }

    @Test
    fun `base 6 s con caricamento si prolunga fino a 8 s`() {
        assertEquals(500L, waits(PlaybackPhase.STARTING, 6_000L, 6_000L))
        assertEquals(VerifyResult.STILL_STARTING, result(PlaybackPhase.STARTING, 8_000L, 6_000L))
        assertEquals(VerifyResult.STOPPED, result(PlaybackPhase.STOPPED, 6_000L, 6_000L))
    }

    // ---------- PLAYING ----------

    @Test
    fun `suona esce subito`() {
        assertEquals(VerifyResult.PLAYING, result(PlaybackPhase.PLAYING, 0L))
        assertEquals(VerifyResult.PLAYING, result(PlaybackPhase.PLAYING, 20_000L))
    }

    // ---------- Sequenze ----------

    /** Simula il ciclo: elapsed parte da 0, primo controllo dopo STEP_MS. Restituisce risultato, istante, controlli. */
    private fun simulate(baseMs: Long, phaseAt: (Int) -> PlaybackPhase): Triple<VerifyResult, Long, Int> {
        var elapsed = StartupVerify.STEP_MS
        var checks = 0
        while (true) {
            val phase = phaseAt(checks)
            checks++
            val step = StartupVerify.next(phase, elapsed, baseMs)
            step.result?.let { return Triple(it, elapsed, checks) }
            assertTrue(checks < 100)
            elapsed += step.waitMs
        }
    }

    @Test
    fun `BUFFERING BUFFERING PLAYING suona a 1500 ms senza aprire l'app`() {
        val seq = listOf(PlaybackPhase.STARTING, PlaybackPhase.STARTING, PlaybackPhase.PLAYING)
        val (res, at, _) = simulate(base) { seq[it] }
        assertEquals(VerifyResult.PLAYING, res)
        assertEquals(1_500L, at)
    }

    @Test
    fun `sempre ferma risultato ferma a 3 s dopo 6 controlli`() {
        val (res, at, checks) = simulate(base) { PlaybackPhase.STOPPED }
        assertEquals(VerifyResult.STOPPED, res)
        assertEquals(3_000L, at)
        assertEquals(6, checks)
    }

    @Test
    fun `sempre in caricamento ancora in caricamento dopo 16 controlli`() {
        val (res, at, checks) = simulate(base) { PlaybackPhase.STARTING }
        assertEquals(VerifyResult.STILL_STARTING, res)
        assertEquals(8_000L, at)
        assertEquals(16, checks)
    }

    @Test
    fun `proprieta attesa sempre tra 1 e 500 ms finche non finisce`() {
        for (phase in listOf(PlaybackPhase.STOPPED, PlaybackPhase.STARTING)) {
            for (baseMs in listOf(3_000L, 4_000L, 6_000L)) {
                for (elapsed in 0L..9_000L) {
                    val step = StartupVerify.next(phase, elapsed, baseMs)
                    if (step.result == null) {
                        assertTrue("$phase $baseMs $elapsed: ${step.waitMs}", step.waitMs in 1L..500L)
                    }
                }
            }
        }
    }

    @Test
    fun `ricontrollo dopo il caricamento al massimo 30 s`() {
        assertEquals(30_000L, StartupVerify.recheckDelayMs(3_600_000L))
        assertEquals(10_000L, StartupVerify.recheckDelayMs(10_000L))
    }

    @Test
    fun `verifica iniziale usa un'attesa prudente per app che riprendono da sole`() {
        assertEquals(6_000L, StartupVerify.initialDelayMs("com.spotify.music"))
        assertEquals(6_000L, StartupVerify.initialDelayMs("com.amazon.mp3"))
        assertEquals(3_000L, StartupVerify.initialDelayMs("deezer.android.app"))
    }

    @Test
    fun `verifica iniziale riconosce pacchetti alternativi dell'app`() {
        assertEquals(6_000L, StartupVerify.initialDelayMs(listOf("org.variant", "com.spotify.music")))
        assertEquals(3_000L, StartupVerify.initialDelayMs(emptyList()))
    }

    @Test
    fun `le app lente restano in verifica piu a lungo prima del passo successivo`() {
        val slowAppDelay = StartupVerify.initialDelayMs("com.spotify.music")
        val defaultAppDelay = StartupVerify.initialDelayMs("deezer.android.app")

        assertNull(StartupVerify.next(PlaybackPhase.STOPPED, 3_000L, slowAppDelay).result)
        assertEquals(VerifyResult.STOPPED, StartupVerify.next(PlaybackPhase.STOPPED, 6_000L, slowAppDelay).result)
        assertEquals(VerifyResult.STOPPED, StartupVerify.next(PlaybackPhase.STOPPED, 3_000L, defaultAppDelay).result)
    }

    @Test
    fun `costanti`() {
        assertEquals(500L, StartupVerify.STEP_MS)
        assertEquals(8_000L, StartupVerify.MAX_MS)
    }
}
