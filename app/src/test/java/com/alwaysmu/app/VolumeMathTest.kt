package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeMathTest {

    @Test
    fun `percentuale convertita nell'indice piu vicino`() {
        assertEquals(8, VolumeMath.indexFor(50, 15))   // 7.5 -> 8
        assertEquals(0, VolumeMath.indexFor(0, 15))
        assertEquals(15, VolumeMath.indexFor(100, 15))
        assertEquals(5, VolumeMath.indexFor(33, 15))   // 4.95 -> 5
    }

    @Test
    fun `percentuale fuori scala limitata a 0-100`() {
        assertEquals(15, VolumeMath.indexFor(150, 15))
        assertEquals(0, VolumeMath.indexFor(-20, 15))
    }

    @Test
    fun `cappedPercent - min scelto tetto, null nessun tetto, mai alza`() {
        assertEquals(50, VolumeMath.cappedPercent(80, 50))
        assertEquals(40, VolumeMath.cappedPercent(40, 50))
        assertEquals(50, VolumeMath.cappedPercent(50, 50))
        assertEquals(80, VolumeMath.cappedPercent(80, null))
        assertEquals(0, VolumeMath.cappedPercent(80, 0))
        assertEquals(100, VolumeMath.cappedPercent(100, 100))
        // Fuori scala: scelta e tetto limitati a 0-100 prima del minimo.
        assertEquals(100, VolumeMath.cappedPercent(150, null))
        assertEquals(50, VolumeMath.cappedPercent(150, 50))
        assertEquals(0, VolumeMath.cappedPercent(-20, 50))
        assertEquals(0, VolumeMath.cappedPercent(80, -5))
        assertEquals(80, VolumeMath.cappedPercent(80, 150))
    }

    @Test
    fun `tetto - limite 60 percento alzato al massimo torna al limite, con piu massimi del flusso`() {
        // (massimo, atteso, percentuale riletta dall'indice atteso)
        val casi = listOf(
            Triple(15, 9, 60), Triple(25, 15, 60), Triple(30, 18, 60),
            Triple(10, 6, 60), Triple(7, 4, 57), Triple(16, 10, 63),
        )
        for ((max, atteso, percento) in casi) {
            assertEquals("max $max", atteso, VolumeMath.capIndexIfOver(max, 60, max))
            assertEquals("max $max", percento, VolumeMath.percentFor(atteso, max))
        }
    }

    @Test
    fun `tetto - mai alzare, a o sotto il limite non si tocca`() {
        assertNull(VolumeMath.capIndexIfOver(9, 60, 15))
        assertNull(VolumeMath.capIndexIfOver(5, 60, 15))
        assertNull(VolumeMath.capIndexIfOver(0, 60, 15))
        assertEquals(9, VolumeMath.capIndexIfOver(10, 60, 15))
        // Confronto per indice, non per percentuale: 10/16 = 63 % sta sopra il 60 %, ma l'indice 10 e il limite.
        assertNull(VolumeMath.capIndexIfOver(10, 60, 16))
        assertEquals(10, VolumeMath.capIndexIfOver(11, 60, 16))
    }

    @Test
    fun `tetto - casi limite`() {
        assertNull(VolumeMath.capIndexIfOver(15, null, 15))
        assertNull(VolumeMath.capIndexIfOver(5, 60, 0))
        assertEquals(0, VolumeMath.capIndexIfOver(1, 0, 15))
        assertNull(VolumeMath.capIndexIfOver(0, 0, 15))
        assertNull(VolumeMath.capIndexIfOver(15, 100, 15))
        assertNull(VolumeMath.capIndexIfOver(15, 150, 15))
        assertEquals(0, VolumeMath.capIndexIfOver(3, -5, 15))
        assertNull(VolumeMath.capIndexIfOver(5, 33, 15))
        assertEquals(5, VolumeMath.capIndexIfOver(6, 33, 15))
    }

    @Test
    fun `tetto - proprieta, o niente o il limite sotto il corrente`() {
        for (max in 1..30) for (cap in 0..100) for (cur in 0..max) {
            val r = VolumeMath.capIndexIfOver(cur, cap, max)
            if (r != null) {
                assertEquals(VolumeMath.indexFor(cap, max), r)
                assertTrue(r < cur)
            } else {
                assertTrue(cur <= VolumeMath.indexFor(cap, max))
            }
        }
    }

    @Test
    fun `nudgeSteps - casi dell'Excel, zero, massimo e intermedio`() {
        assertEquals(listOf(1, 0), VolumeMath.nudgeSteps(0, 0, 15))
        assertEquals(listOf(14, 15), VolumeMath.nudgeSteps(15, 15, 15))
        assertEquals(listOf(7, 8), VolumeMath.nudgeSteps(8, 8, 15))
        assertEquals(listOf(1, 0), VolumeMath.nudgeSteps(0, 0, 1))
        assertEquals(listOf(0, 1), VolumeMath.nudgeSteps(1, 1, 1))
    }

    @Test
    fun `nudgeSteps - valore diverso dal target o dati non validi, nessun ritocco`() {
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(7, 8, 15))
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(9, 8, 15))
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(0, 1, 15))
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(0, 0, 0))
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(16, 16, 15))
        assertEquals(emptyList<Int>(), VolumeMath.nudgeSteps(-1, -1, 15))
    }

    @Test
    fun `nudgeSteps - proprieta, due passi, ultimo il target, primo a distanza 1`() {
        for (max in 1..30) for (target in 0..max) {
            val s = VolumeMath.nudgeSteps(target, target, max)
            assertEquals(2, s.size)
            assertEquals(target, s.last())
            assertTrue(s.first() in 0..max)
            assertEquals(1, kotlin.math.abs(s.first() - target))
            if (target > 0) assertTrue(s.first() < target)
        }
    }

    @Test
    fun `volume massimo non valido non causa divisioni per zero`() {
        assertEquals(0, VolumeMath.indexFor(50, 0))
        assertEquals(0, VolumeMath.percentFor(3, 0))
    }

    @Test
    fun `indice convertito in percentuale`() {
        assertEquals(53, VolumeMath.percentFor(8, 15))
        assertEquals(100, VolumeMath.percentFor(15, 15))
        assertEquals(0, VolumeMath.percentFor(0, 15))
    }

    @Test
    fun `andata e ritorno stabile per ogni percentuale`() {
        // Riapplicare la percentuale letta non deve spostare il volume (niente "deriva").
        for (max in listOf(7, 15, 25, 30)) {
            for (index in 0..max) {
                assertEquals(index, VolumeMath.indexFor(VolumeMath.percentFor(index, max), max))
            }
        }
    }

    @Test
    fun `indice nell'intervallo del flusso con minimo e massimo`() {
        assertEquals(1, VolumeMath.indexInRange(0, 1, 7))
        assertEquals(7, VolumeMath.indexInRange(100, 1, 7))
        assertEquals(4, VolumeMath.indexInRange(50, 1, 7))   // 3.5 -> 4
        assertEquals(0, VolumeMath.indexInRange(0, 0, 7))
        assertEquals(7, VolumeMath.indexInRange(250, 1, 7))
        assertEquals(1, VolumeMath.indexInRange(-5, 1, 7))
    }

    @Test
    fun `indice nell'intervallo con massimo non valido e zero`() {
        assertNull(VolumeMath.indexInRange(50, 1, 0))
        assertNull(VolumeMath.indexInRange(50, 0, 0))
        assertNull(VolumeMath.indexInRange(50, 5, 3))
    }

    @Test
    fun `volume chiamata - indice solo se il flusso e regolabile`() {
        assertEquals(4, VolumeMath.voiceCallIndex(false, 50, 1, 7))
        assertNull(VolumeMath.voiceCallIndex(true, 50, 1, 7))
        assertNull(VolumeMath.voiceCallIndex(false, 50, 1, 0))
        assertNull(VolumeMath.voiceCallIndex(false, 50, 8, 7))
    }
}
