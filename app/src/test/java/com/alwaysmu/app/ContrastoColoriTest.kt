package com.alwaysmu.app

import java.io.File
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrasto WCAG del verde brand e del testo sopra (Piano N° 66, almeno 4,5:1) letto dalle
 * risorse. Sfondi = Material 1.12, aggiornare se cambia la libreria.
 */
class ContrastoColoriTest {

    private val chiari = listOf("#FEF7FF", "#F7F2FA", "#F3EDF7", "#ECE6F0")
    private val scuri = listOf("#141218", "#1D1B20", "#211F26", "#2B2930")

    private fun colore(file: String, name: String): String {
        val xml = File(file).readText()
        val m = Regex("<color name=\"$name\">(#[0-9A-Fa-f]{6})</color>").find(xml)
        return requireNotNull(m) { "$file $name" }.groupValues[1]
    }

    private fun luminanza(hex: String): Double {
        fun canale(i: Int): Double {
            val c = hex.substring(1 + 2 * i, 3 + 2 * i).toInt(16) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * canale(0) + 0.7152 * canale(1) + 0.0722 * canale(2)
    }

    private fun contrasto(a: String, b: String): Double {
        val la = luminanza(a)
        val lb = luminanza(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun `controllo della funzione`() {
        assertEquals(21.0, contrasto("#000000", "#FFFFFF"), 0.001)
        assertEquals(1.0, contrasto("#1DB954", "#1DB954"), 0.001)
    }

    private fun controlla(file: String, sfondi: List<String>) {
        val brand = colore(file, "brand")
        val onBrand = colore(file, "on_brand")
        for (s in sfondi) {
            val c = contrasto(brand, s)
            assertTrue("$file brand $brand su $s = $c", c >= 4.5)
        }
        val c = contrasto(onBrand, brand)
        assertTrue("$file on_brand $onBrand su $brand = $c", c >= 4.5)
    }

    @Test
    fun `tema chiaro`() = controlla("src/main/res/values/colors.xml", chiari)

    @Test
    fun `tema scuro`() = controlla("src/main/res/values-night/colors.xml", scuri)
}
