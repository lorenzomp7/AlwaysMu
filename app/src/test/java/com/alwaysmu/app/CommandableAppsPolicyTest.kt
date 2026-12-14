package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandableAppsPolicyTest {

    private val own = "com.alwaysmu.app"

    private fun evidence(
        browser: Set<String> = emptySet(),
        mediaButton: Set<String> = emptySet(),
        playFromSearch: Set<String> = emptySet(),
        launcher: Set<String> = emptySet(),
    ) = CommandableEvidence(browser, mediaButton, playFromSearch, launcher)

    private fun entry(key: String?, label: String) = AppPickerEntry(key, label)

    // ---------- capabilities: combinazioni ----------

    @Test
    fun `tutte le combinazioni in ordine ripresa tasto ricerca`() {
        val pkg = "com.esempio.app"
        fun caps(browser: Boolean, button: Boolean, search: Boolean) =
            CommandableAppsPolicy.capabilities(
                pkg,
                evidence(
                    browser = if (browser) setOf(pkg) else emptySet(),
                    mediaButton = if (button) setOf(pkg) else emptySet(),
                    playFromSearch = if (search) setOf(pkg) else emptySet(),
                    launcher = setOf(pkg),
                ),
                own,
            )
        assertEquals(emptyList<CommandCapability>(), caps(false, false, false))
        assertEquals(listOf(CommandCapability.EMPTY_SEARCH), caps(false, false, true))
        assertEquals(listOf(CommandCapability.DIRECT_BUTTON), caps(false, true, false))
        assertEquals(
            listOf(CommandCapability.DIRECT_BUTTON, CommandCapability.EMPTY_SEARCH),
            caps(false, true, true),
        )
        assertEquals(listOf(CommandCapability.RESUME_WITHOUT_OPENING), caps(true, false, false))
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING, CommandCapability.EMPTY_SEARCH),
            caps(true, false, true),
        )
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING, CommandCapability.DIRECT_BUTTON),
            caps(true, true, false),
        )
        assertEquals(
            listOf(
                CommandCapability.RESUME_WITHOUT_OPENING,
                CommandCapability.DIRECT_BUTTON,
                CommandCapability.EMPTY_SEARCH,
            ),
            caps(true, true, true),
        )
    }

    @Test
    fun `senza launcher nessuna capacita anche con evidenze`() {
        // Nota non installata (o senza icona): l'evidenza residua non basta.
        val ev = evidence(
            browser = setOf("com.nota.app"),
            mediaButton = setOf("com.nota.app"),
            playFromSearch = setOf("com.nota.app"),
            launcher = setOf("com.altra.app"),
        )
        assertEquals(
            emptyList<CommandCapability>(),
            CommandableAppsPolicy.capabilities("com.nota.app", ev, own),
        )
    }

    @Test
    fun `pacchetto assente vuoto o AlwaysMu nessuna capacita`() {
        val ev = evidence(
            browser = setOf(own, "  "),
            mediaButton = setOf(own),
            playFromSearch = setOf(own),
            launcher = setOf(own, "  "),
        )
        assertEquals(emptyList<CommandCapability>(), CommandableAppsPolicy.capabilities(null, ev, own))
        assertEquals(emptyList<CommandCapability>(), CommandableAppsPolicy.capabilities("", ev, own))
        assertEquals(emptyList<CommandCapability>(), CommandableAppsPolicy.capabilities("  ", ev, own))
        assertEquals(emptyList<CommandCapability>(), CommandableAppsPolicy.capabilities(own, ev, own))
    }

    // ---------- score ----------

    @Test
    fun `punteggio ogni capacita vale piu delle successive`() {
        assertEquals(0, CommandableAppsPolicy.score(emptyList()))
        assertEquals(1, CommandableAppsPolicy.score(listOf(CommandCapability.EMPTY_SEARCH)))
        assertEquals(2, CommandableAppsPolicy.score(listOf(CommandCapability.DIRECT_BUTTON)))
        assertEquals(
            3,
            CommandableAppsPolicy.score(
                listOf(CommandCapability.DIRECT_BUTTON, CommandCapability.EMPTY_SEARCH),
            ),
        )
        assertEquals(4, CommandableAppsPolicy.score(listOf(CommandCapability.RESUME_WITHOUT_OPENING)))
        assertEquals(
            7,
            CommandableAppsPolicy.score(CommandCapability.entries),
        )
        // Duplicati contati una volta sola.
        assertEquals(
            4,
            CommandableAppsPolicy.score(
                listOf(
                    CommandCapability.RESUME_WITHOUT_OPENING,
                    CommandCapability.RESUME_WITHOUT_OPENING,
                ),
            ),
        )
    }

    // ---------- evidenceFromCandidates: criteri BrowserPicker/ReceiverPicker ----------

    @Test
    fun `evidenze solo esportati senza permesso con i criteri dei picker`() {
        val ev = CommandableAppsPolicy.evidenceFromCandidates(
            browserCandidates = listOf(
                BrowserCandidate("com.ok", "S", true, null, BrowserPicker.ACTION_CLASSIC),
                BrowserCandidate("com.media3", "S", true, "", BrowserPicker.ACTION_MEDIA3_LIBRARY),
                BrowserCandidate("com.nascosta", "S", false, null, BrowserPicker.ACTION_CLASSIC),
                BrowserCandidate("com.permesso", "S", true, "com.x.PERM", BrowserPicker.ACTION_CLASSIC),
                BrowserCandidate("com.azione", "S", true, null, "com.x.AZIONE"),
                BrowserCandidate(own, "S", true, null, BrowserPicker.ACTION_CLASSIC),
            ),
            mediaButtonCandidates = listOf(
                ReceiverCandidate("com.ok", "R", true, null),
                ReceiverCandidate("com.nascosta", "R", false, null),
                ReceiverCandidate("com.permesso", "R", true, "com.x.PERM"),
                // Un secondo ricevitore valido dello stesso pacchetto basta.
                ReceiverCandidate("com.mista", "R1", false, null),
                ReceiverCandidate("com.mista", "R2", true, null),
            ),
            playFromSearchCandidates = listOf(
                ReceiverCandidate("com.ok", "A", true, null),
                ReceiverCandidate("com.nascosta", "A", false, null),
                ReceiverCandidate("com.permesso", "A", true, "com.x.PERM"),
            ),
            launcherPackages = listOf("com.ok", "com.ok", own, "  ", "com.altra"),
            ownPackage = own,
        )
        assertEquals(setOf("com.ok", "com.media3"), ev.browser)
        assertEquals(setOf("com.ok", "com.mista"), ev.mediaButton)
        assertEquals(setOf("com.ok"), ev.playFromSearch)
        assertEquals(setOf("com.ok", "com.altra"), ev.launcher)
    }

    // ---------- annotate: ordine, dedupe, esclusioni ----------

    @Test
    fun `comandabili prima per punteggio poi etichetta`() {
        val ev = evidence(
            browser = setOf("com.zeta"),
            mediaButton = setOf("com.beta", "com.alfa"),
            playFromSearch = setOf("com.beta", "com.gamma"),
            launcher = setOf("com.zeta", "com.beta", "com.alfa", "com.gamma", "com.delta"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                entry("com.delta", "Delta"),
                entry("com.gamma", "Gamma"),
                entry("com.alfa", "Alfa"),
                entry("com.beta", "Beta"),
                entry("com.zeta", "Zeta"),
            ),
            ev,
            own,
        )
        // Ripresa (4) > tasto+ricerca (3) > ricerca (1); il solo tasto (alfa) vale
        // come niente (0) e a pari punteggio decide l'etichetta: alfa, delta.
        assertEquals(
            listOf("com.zeta", "com.beta", "com.gamma", "com.alfa", "com.delta"),
            annotated.map { it.key },
        )
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING),
            annotated.first().capabilities,
        )
        assertEquals(emptyList<CommandCapability>(), annotated.last().capabilities)
    }

    @Test
    fun `comandabile senza aprirla solo con le interfacce dell'Excel`() {
        assertFalse(CommandableAppsPolicy.commandableWithoutOpening(emptyList()))
        assertFalse(CommandableAppsPolicy.commandableWithoutOpening(listOf(CommandCapability.DIRECT_BUTTON)))
        assertTrue(CommandableAppsPolicy.commandableWithoutOpening(listOf(CommandCapability.RESUME_WITHOUT_OPENING)))
        assertTrue(CommandableAppsPolicy.commandableWithoutOpening(listOf(CommandCapability.EMPTY_SEARCH)))
        assertTrue(
            CommandableAppsPolicy.commandableWithoutOpening(
                listOf(CommandCapability.DIRECT_BUTTON, CommandCapability.EMPTY_SEARCH),
            ),
        )
    }

    @Test
    fun `solo tasto diretto non sale in cima tra le altre app`() {
        val ev = evidence(
            mediaButton = setOf("com.zeta"),
            launcher = setOf("com.zeta", "com.beta"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(entry("com.zeta", "Zeta"), entry("com.beta", "Beta")),
            ev,
            own,
        )
        assertEquals(listOf("com.beta", "com.zeta"), annotated.map { it.key })
    }

    @Test
    fun `a pari punteggio spareggio della ricerca normalizzata originale chiave`() {
        val ev = evidence(
            mediaButton = setOf("z.pkg", "b.pkg", "a.pkg", "c.pkg"),
            launcher = setOf("z.pkg", "b.pkg", "a.pkg", "c.pkg"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                entry("z.pkg", "Éclair"),
                entry("b.pkg", "Eclair"),
                entry("a.pkg", "Eclair"),
                entry("c.pkg", "città"),
            ),
            ev,
            own,
        )
        assertEquals(listOf("c.pkg", "a.pkg", "b.pkg", "z.pkg"), annotated.map { it.key })
    }

    @Test
    fun `annotate deduplica esclude AlwaysMu e chiavi vuote tiene la prima`() {
        val ev = evidence(
            browser = setOf("com.dup", own),
            launcher = setOf("com.dup", own, "com.altra"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                entry("com.dup", "Prima"),
                entry("com.dup", "Seconda"),
                entry(own, "AlwaysMu"),
                entry("  ", "Chiave vuota"),
                entry("com.altra", "Altra"),
            ),
            ev,
            own,
        )
        assertEquals(listOf("com.dup", "com.altra"), annotated.map { it.key })
        assertEquals("Prima", annotated.first().label)
    }

    @Test
    fun `voce senza chiave resta in testa una sola volta`() {
        val ev = evidence(
            browser = setOf("com.zeta"),
            launcher = setOf("com.zeta", "com.alfa"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                entry("com.alfa", "Alfa"),
                entry(null, "Come le impostazioni generali (Alfa)"),
                entry("com.zeta", "Zeta"),
                entry(null, "Doppione"),
            ),
            ev,
            own,
        )
        assertEquals(listOf(null, "com.zeta", "com.alfa"), annotated.map { it.key })
        assertEquals(emptyList<CommandCapability>(), annotated.first().capabilities)
    }

    @Test
    fun `ricerca invariata etichetta sola sottotitolo non cercabile`() {
        val ev = evidence(
            browser = setOf("com.zeta"),
            launcher = setOf("com.zeta", "com.alfa"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(entry("com.alfa", "Alfa"), entry("com.zeta", "Zeta")),
            ev,
            own,
        )
        // Ordine comandabili prima preservato dalla ricerca vuota e dal filtro.
        assertEquals(annotated, AppSearchPolicy.filter(annotated, ""))
        assertEquals(listOf("com.zeta"), AppSearchPolicy.filter(annotated, "zeta").map { it.key })
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(annotated, "ripresa"))
        assertEquals(emptyList<AppPickerEntry>(), AppSearchPolicy.filter(annotated, "comandarla"))
    }

    // ---------- singleKnownCommandable ----------

    @Test
    fun `suggerimento solo con esattamente una nota comandabile installata`() {
        val known = listOf(
            entry("com.nota.uno", "Nota Uno"),
            entry("com.nota.due", "Nota Due"),
        )
        val una = evidence(
            mediaButton = setOf("com.nota.due"),
            launcher = setOf("com.nota.uno", "com.nota.due"),
        )
        val suggestion = CommandableAppsPolicy.singleKnownCommandable(known, una, own)
        assertEquals("com.nota.due", suggestion?.key)
        assertEquals(listOf(CommandCapability.DIRECT_BUTTON), suggestion?.capabilities)

        // Zero comandabili: nessun suggerimento.
        assertNull(
            CommandableAppsPolicy.singleKnownCommandable(
                known,
                evidence(launcher = setOf("com.nota.uno", "com.nota.due")),
                own,
            ),
        )
        // Due comandabili: nessuna preferenza inventata.
        assertNull(
            CommandableAppsPolicy.singleKnownCommandable(
                known,
                evidence(
                    browser = setOf("com.nota.uno"),
                    mediaButton = setOf("com.nota.due"),
                    launcher = setOf("com.nota.uno", "com.nota.due"),
                ),
                own,
            ),
        )
        // Nessuna nota installata.
        assertNull(CommandableAppsPolicy.singleKnownCommandable(emptyList(), una, own))
    }

    @Test
    fun `nota non installata non conta e duplicati contano una volta`() {
        // La nota con evidenze ma senza launcher (non installata) non è
        // suggerita, e non fa nemmeno da seconda comandabile.
        val ev = evidence(
            browser = setOf("com.nota.assente", "com.nota.presente"),
            launcher = setOf("com.nota.presente"),
        )
        val known = listOf(
            entry("com.nota.assente", "Nota Assente"),
            entry("com.nota.presente", "Nota Presente"),
            entry("com.nota.presente", "Nota Presente"),
        )
        assertEquals(
            "com.nota.presente",
            CommandableAppsPolicy.singleKnownCommandable(known, ev, own)?.key,
        )
        assertNull(
            CommandableAppsPolicy.singleKnownCommandable(
                listOf(entry("com.nota.assente", "Nota Assente")),
                ev,
                own,
            ),
        )
    }

    @Test
    fun `predefinita in testa dopo la generale con capacita del pacchetto risolto`() {
        val ev = evidence(
            browser = setOf("com.zeta", "com.spotify.music"),
            playFromSearch = setOf("com.spotify.music"),
            launcher = setOf("com.zeta", "com.spotify.music", "com.alfa"),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                entry("com.alfa", "Alfa"),
                AppPickerEntry(
                    DefaultMusicAppPolicy.KEY,
                    "App musicale predefinita (Spotify)",
                    resolvedPackage = "com.spotify.music",
                ),
                entry(null, "Come le impostazioni generali (Alfa)"),
                entry("com.zeta", "Zeta"),
            ),
            ev,
            own,
        )
        assertEquals(
            listOf(null, DefaultMusicAppPolicy.KEY, "com.zeta", "com.alfa"),
            annotated.map { it.key },
        )
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING, CommandCapability.EMPTY_SEARCH),
            annotated[1].capabilities,
        )
        // Senza pacchetto risolto nessuna capacità inventata, resta in testa.
        val unresolved = CommandableAppsPolicy.annotate(
            listOf(
                entry("com.zeta", "Zeta"),
                AppPickerEntry(DefaultMusicAppPolicy.KEY, "App musicale predefinita (nessuna impostata)"),
            ),
            ev,
            own,
        )
        assertEquals(listOf(DefaultMusicAppPolicy.KEY, "com.zeta"), unresolved.map { it.key })
        assertEquals(emptyList<CommandCapability>(), unresolved.first().capabilities)
    }

    @Test
    fun `predefinita risolta senza launcher - ripresa e tasto diretto, mai ricerca vuota`() {
        val ev = evidence(
            browser = setOf("com.senza.icona"),
            mediaButton = setOf("com.senza.icona"),
            playFromSearch = setOf("com.senza.icona"),
            launcher = setOf("com.altra.app"),
        )
        // Senza l'eccezione della predefinita risolta: nessuna capacità.
        assertEquals(
            emptyList<CommandCapability>(),
            CommandableAppsPolicy.capabilities("com.senza.icona", ev, own),
        )
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING, CommandCapability.DIRECT_BUTTON),
            CommandableAppsPolicy.capabilities(
                "com.senza.icona", ev, own, allowWithoutLauncher = true,
            ),
        )
        val annotated = CommandableAppsPolicy.annotate(
            listOf(
                AppPickerEntry(
                    DefaultMusicAppPolicy.KEY,
                    "App musicale predefinita (Senza Icona, senza icona nel launcher)",
                    resolvedPackage = "com.senza.icona",
                    resolvedWithoutLauncher = true,
                ),
            ),
            ev,
            own,
        )
        assertEquals(
            listOf(CommandCapability.RESUME_WITHOUT_OPENING, CommandCapability.DIRECT_BUTTON),
            annotated.single().capabilities,
        )
        // L'eccezione non riabilita AlwaysMu stessa né pacchetti vuoti.
        assertEquals(
            emptyList<CommandCapability>(),
            CommandableAppsPolicy.capabilities(own, ev, own, allowWithoutLauncher = true),
        )
        assertEquals(
            emptyList<CommandCapability>(),
            CommandableAppsPolicy.capabilities(null, ev, own, allowWithoutLauncher = true),
        )
    }

    @Test
    fun `ricerca vuota segnala opt-in spento solo se capacita presente e opt-in off`() {
        val caps = listOf(CommandCapability.DIRECT_BUTTON, CommandCapability.EMPTY_SEARCH)
        assertTrue(CommandableAppsPolicy.emptySearchNeedsOptInNote(caps, emptySearchOptIn = false))
        assertFalse(CommandableAppsPolicy.emptySearchNeedsOptInNote(caps, emptySearchOptIn = true))
        assertFalse(
            CommandableAppsPolicy.emptySearchNeedsOptInNote(
                listOf(CommandCapability.DIRECT_BUTTON), emptySearchOptIn = false,
            ),
        )
        assertFalse(CommandableAppsPolicy.emptySearchNeedsOptInNote(emptyList(), emptySearchOptIn = false))
    }
}
