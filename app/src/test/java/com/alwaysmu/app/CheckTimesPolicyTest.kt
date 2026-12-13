package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckTimesPolicyTest {

    private val now = 1_000_000L

    @Test
    fun `tutto assente, niente da mostrare`() {
        val t = CheckTimesPolicy.describe(now, null, null)
        assertEquals(CheckTimes(null, null), t)
        assertTrue(CheckTimesPolicy.isEmpty(t))
    }

    @Test
    fun `ultimo 5 s fa, prossimo tra 28 s`() {
        val t = CheckTimesPolicy.describe(now, now - 5_000L, now + 28_000L)
        assertEquals(5L, t.lastAgoS)
        assertEquals(28L, t.nextInS)
        assertFalse(CheckTimesPolicy.isEmpty(t))
    }

    @Test
    fun `arrotondamento per difetto`() {
        val t = CheckTimesPolicy.describe(now, now - 5_999L, now + 28_999L)
        assertEquals(5L, t.lastAgoS)
        assertEquals(28L, t.nextInS)
    }

    @Test
    fun `prossimo scaduto vale zero`() {
        assertEquals(0L, CheckTimesPolicy.describe(now, null, now - 3_000L).nextInS)
        assertEquals(0L, CheckTimesPolicy.describe(now, null, now).nextInS)
    }

    @Test
    fun `ultimo nel futuro non si mostra`() {
        val t = CheckTimesPolicy.describe(now, now + 1L, null)
        assertNull(t.lastAgoS)
        assertTrue(CheckTimesPolicy.isEmpty(t))
    }

    @Test
    fun `senza prossimo resta solo l'ultimo`() {
        val t = CheckTimesPolicy.describe(now, now - 120_000L, null)
        assertEquals(120L, t.lastAgoS)
        assertNull(t.nextInS)
        assertFalse(CheckTimesPolicy.isEmpty(t))
    }

    @Test
    fun `valore a video secondi sotto il minuto poi minuti interi`() {
        assertEquals(0, CheckTimesPolicy.rounded(0L))
        assertEquals(59, CheckTimesPolicy.rounded(59L))
        assertEquals(60, CheckTimesPolicy.rounded(60L))
        assertEquals(120, CheckTimesPolicy.rounded(127L))
        assertEquals(3600, CheckTimesPolicy.rounded(3_659L))
        assertEquals(0, CheckTimesPolicy.rounded(-4L))
    }
}
