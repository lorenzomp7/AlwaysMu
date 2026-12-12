package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `tetto per indice - sopra il tetto si abbassa, al tetto o sotto non si tocca`() {
        // Come il servizio: confronto per indice, non per percentuale.
        val max = 15
        val capIndex = VolumeMath.indexFor(33, max)
        assertEquals(5, capIndex)
        assertTrue(6 > capIndex)
        assertFalse(capIndex > capIndex)
        assertFalse(4 > capIndex)
        // Applicare il tetto porta esattamente all'indice del tetto, mai sopra.
        assertEquals(capIndex, VolumeMath.indexFor(VolumeMath.cappedPercent(90, 33), max))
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
}
