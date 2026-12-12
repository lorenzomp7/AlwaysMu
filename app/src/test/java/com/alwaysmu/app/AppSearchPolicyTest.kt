package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSearchPolicyTest {

    private fun entry(key: String?, label: String) = AppPickerEntry(key, label)

    // ---------- normalize ----------

    @Test
    fun `normalize toglie spazi ai bordi e riduce quelli interni`() {
        assertEquals("youtube music", AppSearchPolicy.normalize("  YouTube   Music  "))
        assertEquals("a b c", AppSearchPolicy.normalize("\ta\n b\r\nc "))
        assertEquals("", AppSearchPolicy.normalize("   "))
        assertEquals("", AppSearchPolicy.normalize(""))
    }

    @Test
    fun `normalize minuscolo indipendente dalla lingua`() {
        assertEquals("spotify", AppSearchPolicy.normalize("SPOTIFY"))
        // I maiuscola con punto: con Locale.ROOT diventa i senza punto combinante.
        assertEquals("istanbul", AppSearchPolicy.normalize("İSTANBUL"))
        assertEquals("i", AppSearchPolicy.normalize("I"))
    }

    @Test
    fun `normalize rimuove gli accenti`() {
        assertEquals("citta", AppSearchPolicy.normalize("Città"))
        assertEquals("cafe", AppSearchPolicy.normalize("Café"))
        assertEquals("uber", AppSearchPolicy.normalize("Über"))
        assertEquals("nono", AppSearchPolicy.normalize("Ñoño"))
        assertEquals("facade", AppSearchPolicy.normalize("Façade"))
        // Segno combinante già separato nella stringa.
        assertEquals("e", AppSearchPolicy.normalize("e\u0301"))
    }

    @Test
    fun `normalize lascia le lettere senza decomposizione`() {
        assertEquals("straße", AppSearchPolicy.normalize("Straße"))
        assertEquals("ørsted", AppSearchPolicy.normalize("Ørsted"))
    }

    // ---------- filter ----------

    private val apps = listOf(
        entry("com.spotify.music", "Spotify"),
        entry("com.google.android.apps.youtube.music", "YouTube Music"),
        entry("com.apple.android.music", "Apple Music"),
        entry(null, "Come le impostazioni generali (Spotify)"),
        entry("it.esempio.citta", "Città Radio"),
    )

    @Test
    fun `ricerca vuota o di soli spazi tutte le voci in ordine`() {
        assertEquals(apps, AppSearchPolicy.filter(apps, ""))
        assertEquals(apps, AppSearchPolicy.filter(apps, "   "))
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(emptyList(), ""))
    }

    @Test
    fun `ricerca vuota preserva un ordine non alfabetico`() {
        val disordinate = listOf(entry("b", "Beta"), entry("a", "Alfa"), entry("c", "Gamma"))
        assertEquals(disordinate, AppSearchPolicy.filter(disordinate, ""))
    }

    @Test
    fun `una parola e sottostringa senza caso ne accenti`() {
        assertEquals(
            listOf(apps[0], apps[3]),
            AppSearchPolicy.filter(apps, "SPOT"),
        )
        assertEquals(listOf(apps[4]), AppSearchPolicy.filter(apps, "citta"))
        assertEquals(listOf(apps[4]), AppSearchPolicy.filter(apps, "città"))
        assertEquals(listOf(apps[1], apps[2]), AppSearchPolicy.filter(apps, "music"))
    }

    @Test
    fun `piu parole in AND in qualsiasi ordine`() {
        assertEquals(listOf(apps[1]), AppSearchPolicy.filter(apps, "youtube music"))
        assertEquals(listOf(apps[1]), AppSearchPolicy.filter(apps, "music youtube"))
        assertEquals(listOf(apps[1]), AppSearchPolicy.filter(apps, "  you   mus "))
        assertEquals(listOf(apps[2]), AppSearchPolicy.filter(apps, "apple music"))
    }

    @Test
    fun `una parola assente esclude la voce`() {
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(apps, "youtube spotify"))
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(apps, "netflix"))
        // La chiave non si cerca: conta solo l'etichetta.
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(apps, "com.spotify"))
    }

    @Test
    fun `filtro preserva ordine e voci con chiave nulla`() {
        assertEquals(listOf(apps[3]), AppSearchPolicy.filter(apps, "generali"))
        assertEquals(
            listOf(apps[1], apps[2]),
            AppSearchPolicy.filter(apps, "music"),
        )
    }

    // ---------- mergeKnownAndInstalled ----------

    @Test
    fun `unione deduplica per pacchetto con etichetta canonica`() {
        val known = listOf(entry("com.spotify.music", "Spotify"))
        val installed = listOf(
            entry("com.spotify.music", "Spotify: musica e podcast"),
            entry("com.altra.app", "Altra"),
        )
        assertEquals(
            listOf(entry("com.altra.app", "Altra"), entry("com.spotify.music", "Spotify")),
            AppSearchPolicy.mergeKnownAndInstalled(known, installed, "com.alwaysmu.app"),
        )
    }

    @Test
    fun `unione esclude AlwaysMu da entrambe le liste`() {
        val known = listOf(entry("com.alwaysmu.app", "AlwaysMu"))
        val installed = listOf(
            entry("com.alwaysmu.app", "AlwaysMu"),
            entry("com.altra.app", "Altra"),
        )
        assertEquals(
            listOf(entry("com.altra.app", "Altra")),
            AppSearchPolicy.mergeKnownAndInstalled(known, installed, "com.alwaysmu.app"),
        )
    }

    @Test
    fun `unione ordina per etichetta normalizzata`() {
        val installed = listOf(
            entry("c", "città"),
            entry("a", "Apple"),
            entry("e", "Éclair"),
            entry("b", "banana"),
        )
        assertEquals(
            listOf("a", "b", "c", "e"),
            AppSearchPolicy.mergeKnownAndInstalled(emptyList(), installed, "own").map { it.key },
        )
    }

    @Test
    fun `a pari etichetta normalizzata vince etichetta originale poi chiave`() {
        val installed = listOf(
            entry("z.pkg", "Éclair"),
            entry("b.pkg", "Eclair"),
            entry("a.pkg", "Eclair"),
        )
        assertEquals(
            listOf("a.pkg", "b.pkg", "z.pkg"),
            AppSearchPolicy.mergeKnownAndInstalled(emptyList(), installed, "own").map { it.key },
        )
    }

    @Test
    fun `duplicati nella stessa lista tengono la prima occorrenza`() {
        val installed = listOf(
            entry("com.dup", "Prima"),
            entry("com.dup", "Seconda"),
        )
        assertEquals(
            listOf(entry("com.dup", "Prima")),
            AppSearchPolicy.mergeKnownAndInstalled(emptyList(), installed, "own"),
        )
        val known = listOf(entry("com.dup", "Canonica"), entry("com.dup", "Altra canonica"))
        assertEquals(
            listOf(entry("com.dup", "Canonica")),
            AppSearchPolicy.mergeKnownAndInstalled(known, installed, "own"),
        )
    }

    @Test
    fun `voci senza chiave scartate ed etichetta vuota usa il pacchetto`() {
        val installed = listOf(
            entry(null, "Senza chiave"),
            entry("  ", "Chiave vuota"),
            entry("com.senza.nome", "  "),
        )
        assertEquals(
            listOf(entry("com.senza.nome", "com.senza.nome")),
            AppSearchPolicy.mergeKnownAndInstalled(emptyList(), installed, "own"),
        )
    }

    @Test
    fun `unione di liste vuote e vuota`() {
        assertEquals(
            emptyList<AppPickerEntry>(),
            AppSearchPolicy.mergeKnownAndInstalled(emptyList(), emptyList(), "own"),
        )
    }

    @Test
    fun `nota installata con pacchetto variante resta una sola voce`() {
        // La nota arriva col pacchetto reale installato: il launcher lo ripete.
        val known = listOf(entry("com.esempio.variante", "Esempio"))
        val installed = listOf(entry("com.esempio.variante", "Esempio (variante)"))
        val merged = AppSearchPolicy.mergeKnownAndInstalled(known, installed, "own")
        assertEquals(listOf(entry("com.esempio.variante", "Esempio")), merged)
        assertEquals(merged, AppSearchPolicy.filter(merged, "esempio"))
    }
}
