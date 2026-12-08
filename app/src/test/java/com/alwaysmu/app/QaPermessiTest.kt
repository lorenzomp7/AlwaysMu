package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA indipendente del gruppo D: PermissionRows (Piano N° 56) su tutte le combinazioni, chiave perm_asked con
 * input ostili, sequenze realistiche che imitano MainActivity (refreshPermissions / onGrant / Avvia) e
 * scenari «tutte le uscite scollegate» del N° 4 combinando le funzioni pure come fa MusicWatchdogService.
 * I test «regressione ...» fissano i difetti segnalati dal QA e corretti; quelli «accettato ...» un comportamento
 * voluto.
 */
class QaPermessiTest {

    private val sdks = listOf(26, 32, 33, 35)
    private val allKinds = PermKind.values().toList()

    private fun subsets(): List<Set<PermKind>> = (0 until 16).map { m -> allKinds.filterIndexed { i, _ -> m and (1 shl i) != 0 }.toSet() }

    private fun states(sdk: Int, listener: Boolean, granted: Set<PermKind>, asked: Set<PermKind>) = PermStates(
        sdkInt = sdk, hasMediaListener = listener,
        notificationsEnabled = PermKind.NOTIFICATIONS in granted, overlayGranted = PermKind.OVERLAY in granted,
        batteryUnrestricted = PermKind.BATTERY in granted, notifAccessGranted = PermKind.NOTIF_ACCESS in granted,
        asked = asked,
    )

    /** Come MainActivity.refreshPermissions sceglie l'intestazione. */
    private fun progressLabel(s: PermissionSummary): String = when {
        s.allDone -> "perm_progress_all"
        s.requiredDone -> "perm_progress_required"
        else -> "perm_progress"
    }

    // ---------------------------------------------------------------- invarianti su tutte le combinazioni

    @Test
    fun `tutte le combinazioni - invarianti di righe stato contatore e suggerimento`() {
        var cases = 0
        for (sdk in sdks) for (listener in listOf(false, true)) for (g in subsets()) for (a in subsets()) {
            val st = states(sdk, listener, g, a)
            val s = PermissionRows.build(st)
            val tag = "sdk=$sdk listener=$listener granted=$g asked=$a"
            val expectedKinds = if (listener) allKinds else listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY)
            assertEquals("$tag ordine", expectedKinds, s.rows.map { it.kind })
            assertEquals(tag, expectedKinds.size, s.total)
            if (!listener) assertTrue("$tag niente NOTIF_ACCESS nella standard", s.rows.none { it.kind == PermKind.NOTIF_ACCESS })
            assertTrue("$tag done <= total", s.done in 0..s.total)
            assertEquals("$tag done = concessi visibili", expectedKinds.count { it in g }, s.done)
            assertEquals("$tag allDone", s.done == s.total, s.allDone)
            assertEquals("$tag requiredDone", s.rows.none { it.state == PermState.TODO }, s.requiredDone)
            assertEquals("$tag requiredDone = obbligatori concessi", expectedKinds.filter { it != PermKind.NOTIF_ACCESS }.all { it in g }, s.requiredDone)
            if (s.allDone) assertTrue(tag, s.requiredDone)
            for (r in s.rows) {
                val ok = r.kind in g
                assertEquals("$tag ${r.kind} showGrant", !ok, r.showGrant)
                if (ok) assertEquals("$tag ${r.kind}", PermState.DONE, r.state)
                if (r.state == PermState.OPTIONAL) assertEquals(tag, PermKind.NOTIF_ACCESS, r.kind)
                if (!ok && r.kind != PermKind.NOTIF_ACCESS) assertEquals("$tag ${r.kind}", PermState.TODO, r.state)
                val hint = sdk >= 33 && (r.kind == PermKind.OVERLAY || r.kind == PermKind.NOTIF_ACCESS) && r.kind in a && !ok
                assertEquals("$tag ${r.kind} hint", hint, r.restrictedHint)
            }
            // Nella standard «manca solo il facoltativo» non può mai comparire.
            if (!listener) assertTrue(tag, progressLabel(s) != "perm_progress_required")
            // prune non cambia mai quello che si vede.
            assertEquals("$tag prune invisibile", s, PermissionRows.build(st.copy(asked = PermissionRows.prune(a, st))))
            cases++
        }
        assertEquals(4 * 2 * 16 * 16, cases)
    }

    @Test
    fun `contatore - le tre intestazioni nella completa`() {
        val none = PermissionRows.build(states(34, true, emptySet(), emptySet()))
        assertEquals("perm_progress", progressLabel(none))
        val required = PermissionRows.build(states(34, true, setOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY), emptySet()))
        assertEquals(3, required.done); assertEquals(4, required.total)
        assertEquals("perm_progress_required", progressLabel(required))
        val all = PermissionRows.build(states(34, true, allKinds.toSet(), emptySet()))
        assertEquals("perm_progress_all", progressLabel(all))
        // Solo il facoltativo concesso: 1 di 4, manca il necessario.
        val onlyOptional = PermissionRows.build(states(34, true, setOf(PermKind.NOTIF_ACCESS), emptySet()))
        assertEquals(1, onlyOptional.done)
        assertEquals("perm_progress", progressLabel(onlyOptional))
    }

    @Test
    fun `standard - un NOTIF_ACCESS rimasto nella chiave non crea righe e non sparisce mai`() {
        // Es. preferenze rimaste dalla completa con lo stesso pacchetto: innocuo ma non ripulito.
        val st = states(35, false, emptySet(), setOf(PermKind.NOTIF_ACCESS))
        val s = PermissionRows.build(st)
        assertEquals(3, s.total)
        assertTrue(s.rows.none { it.restrictedHint })
        assertEquals(setOf(PermKind.NOTIF_ACCESS), PermissionRows.prune(st.asked, st))
    }

    // ---------------------------------------------------------------- notificationGrant

    @Test
    fun `notificationGrant - tutte le combinazioni da sdk 26 a 36`() {
        for (sdk in 26..36) for (granted in listOf(false, true)) for (asked in listOf(false, true)) for (rationale in listOf(false, true)) {
            val expected = if (sdk >= 33 && !granted && (!asked || rationale)) NotifGrant.RUNTIME_REQUEST else NotifGrant.OPEN_SETTINGS
            assertEquals("sdk=$sdk granted=$granted asked=$asked rationale=$rationale", expected,
                PermissionRows.notificationGrant(sdk, granted, asked, rationale))
        }
    }

    // ---------------------------------------------------------------- parseAsked / writeAsked

    @Test
    fun `parseAsked - spazi doppioni tab e a capo`() {
        assertEquals(setOf(PermKind.OVERLAY), PermissionRows.parseAsked(" OVERLAY , OVERLAY ,OVERLAY"))
        assertEquals(setOf(PermKind.OVERLAY, PermKind.BATTERY), PermissionRows.parseAsked("OVERLAY,\tBATTERY\n"))
        assertEquals(setOf(PermKind.OVERLAY), PermissionRows.parseAsked(" OVERLAY "))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked(",,,,"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("   "))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("\n\t"))
    }

    @Test
    fun `parseAsked - minuscole e separatori diversi dalla virgola vengono scartati`() {
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("overlay,Battery,notifications"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("OVERLAY;BATTERY"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("OVERLAY|BATTERY"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("OVERLAY BATTERY"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("[OVERLAY, BATTERY]"))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked("\"OVERLAY\""))
        assertEquals(setOf(PermKind.BATTERY), PermissionRows.parseAsked("OVERLAY;X,BATTERY"))
    }

    @Test
    fun `parseAsked - nomi di enum futuri e stringhe lunghissime`() {
        assertEquals(setOf(PermKind.OVERLAY), PermissionRows.parseAsked("BLUETOOTH_CONNECT,EXACT_ALARM,OVERLAY,FULL_SCREEN"))
        val huge = "XYZ,".repeat(200_000) + "BATTERY"
        val t = System.nanoTime()
        assertEquals(setOf(PermKind.BATTERY), PermissionRows.parseAsked(huge))
        assertTrue("parse lento", System.nanoTime() - t < 5_000_000_000L)
        val longName = "O".repeat(1_000_000)
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked(longName))
        // Un nome futuro va perso alla prima scrittura (downgrade): comportamento accettato.
        assertEquals("OVERLAY", PermissionRows.writeAsked(PermissionRows.parseAsked("FUTURE_KIND,OVERLAY")))
    }

    @Test
    fun `writeAsked e parseAsked - andata e ritorno su tutti i 16 sottoinsiemi`() {
        val seen = mutableSetOf<String>()
        for (s in subsets()) {
            val w = PermissionRows.writeAsked(s)
            assertFalse(w, w.contains(' '))
            assertTrue("doppione $w", seen.add(w))
            assertEquals(w, s, PermissionRows.parseAsked(w))
            assertEquals(w, w, PermissionRows.writeAsked(PermissionRows.parseAsked(w)))
            // Ordine dell'enum indipendente dall'ordine di inserimento.
            assertEquals(w, PermissionRows.writeAsked(s.reversed().toCollection(LinkedHashSet())))
        }
        assertEquals("NOTIFICATIONS,OVERLAY,BATTERY,NOTIF_ACCESS", PermissionRows.writeAsked(allKinds.toSet()))
    }

    @Test
    fun `prune - sottoinsieme dei chiesti senza concessi e idempotente`() {
        for (listener in listOf(false, true)) for (g in subsets()) for (a in subsets()) {
            val st = states(34, listener, g, a)
            val p = PermissionRows.prune(a, st)
            assertTrue(a.containsAll(p))
            assertTrue(p.none { it in g })
            assertEquals(a - g, p)
            assertEquals(p, PermissionRows.prune(p, st))
        }
    }

    // ---------------------------------------------------------------- sequenze realistiche (imitano MainActivity)

    /** Telefono finto: permessi concessi, chiave perm_asked e i due percorsi di MainActivity. */
    private class Phone(val sdk: Int, val listener: Boolean) {
        val granted = mutableSetOf<PermKind>()
        var raw = ""
        var writes = 0

        fun read() = PermStates(
            sdkInt = sdk, hasMediaListener = listener,
            notificationsEnabled = PermKind.NOTIFICATIONS in granted, overlayGranted = PermKind.OVERLAY in granted,
            batteryUnrestricted = PermKind.BATTERY in granted, notifAccessGranted = PermKind.NOTIF_ACCESS in granted,
            asked = PermissionRows.parseAsked(raw),
        )

        /** refreshPermissions: prune salvato solo se cambia, poi build. */
        fun refresh(): PermissionSummary {
            val r = read()
            val asked = PermissionRows.prune(r.asked, r)
            if (asked != r.asked) { raw = PermissionRows.writeAsked(asked); writes++ }
            return PermissionRows.build(r.copy(asked = asked))
        }

        /** onGrant: segna la riga come chiesta prima di aprire la richiesta o le impostazioni. */
        fun tapGrant(kind: PermKind): Set<PermKind> {
            val before = PermissionRows.parseAsked(raw)
            raw = PermissionRows.writeAsked(before + kind); writes++
            return before
        }
    }

    private fun PermissionSummary.row(k: PermKind) = rows.first { it.kind == k }

    @Test
    fun `sequenza overlay - installazione, rifiuto, suggerimento, concessione, revoca`() {
        val p = Phone(34, listener = true)
        var s = p.refresh()
        assertEquals(0, s.done); assertEquals(4, s.total)
        assertFalse(s.row(PermKind.OVERLAY).restrictedHint)
        assertEquals("", p.raw)
        assertEquals(0, p.writes)

        p.tapGrant(PermKind.OVERLAY)                 // Concedi → impostazioni
        s = p.refresh()                              // ritorno senza concedere
        assertTrue(s.row(PermKind.OVERLAY).restrictedHint)
        assertEquals(PermState.TODO, s.row(PermKind.OVERLAY).state)

        s = p.refresh()                              // un altro onResume: nessuna scrittura in più
        assertEquals(1, p.writes)
        assertTrue(s.row(PermKind.OVERLAY).restrictedHint)

        p.granted += PermKind.OVERLAY                // «Consenti impostazioni con limitazioni» e concessione
        s = p.refresh()
        assertEquals(PermState.DONE, s.row(PermKind.OVERLAY).state)
        assertFalse(s.row(PermKind.OVERLAY).restrictedHint)
        assertFalse(s.row(PermKind.OVERLAY).showGrant)
        assertEquals("", p.raw)                      // ripulita alla concessione

        p.granted -= PermKind.OVERLAY                // revoca da Impostazioni
        s = p.refresh()
        assertEquals(PermState.TODO, s.row(PermKind.OVERLAY).state)
        assertFalse("niente suggerimento finché non si richiede", s.row(PermKind.OVERLAY).restrictedHint)
        s = p.refresh()
        assertFalse(s.row(PermKind.OVERLAY).restrictedHint)

        p.tapGrant(PermKind.OVERLAY)
        s = p.refresh()
        assertTrue(s.row(PermKind.OVERLAY).restrictedHint)
    }

    @Test
    fun `sequenza accesso alle notifiche - facoltativo con suggerimento e contatore`() {
        val p = Phone(35, listener = true)
        p.granted += setOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY)
        var s = p.refresh()
        assertEquals("perm_progress_required", progressLabel(s))
        p.tapGrant(PermKind.NOTIF_ACCESS)
        s = p.refresh()
        assertEquals(PermState.OPTIONAL, s.row(PermKind.NOTIF_ACCESS).state)
        assertTrue(s.row(PermKind.NOTIF_ACCESS).restrictedHint)
        p.granted += PermKind.NOTIF_ACCESS
        s = p.refresh()
        assertEquals("perm_progress_all", progressLabel(s))
        assertTrue(s.rows.none { it.restrictedHint })
        assertEquals("", p.raw)
    }

    @Test
    fun `sequenza sotto Android 13 - mai suggerimento anche dopo un rifiuto`() {
        for (sdk in listOf(26, 30, 32)) {
            val p = Phone(sdk, listener = true)
            p.tapGrant(PermKind.OVERLAY); p.tapGrant(PermKind.NOTIF_ACCESS)
            val s = p.refresh()
            assertTrue("sdk $sdk", s.rows.none { it.restrictedHint })
        }
    }

    @Test
    fun `sequenza notifiche Android 14 - richiesta, rifiuto, richiesta, rifiuto definitivo, impostazioni`() {
        val p = Phone(34, listener = false)
        var rationale = false
        // 1° Concedi: mai chiesto → richiesta del sistema.
        var askedBefore = PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS)
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(34, false, askedBefore, rationale))
        rationale = true                              // rifiutato una volta
        p.refresh()
        // 2° Concedi: chiesto ma Android mostra ancora la richiesta.
        askedBefore = PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS)
        assertTrue(askedBefore)
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(34, false, askedBefore, rationale))
        rationale = false                             // rifiuto definitivo
        askedBefore = PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS)
        assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(34, false, askedBefore, rationale))
        // Le notifiche non hanno mai il suggerimento sulle impostazioni con limitazioni.
        assertFalse(p.refresh().row(PermKind.NOTIFICATIONS).restrictedHint)
        p.granted += PermKind.NOTIFICATIONS
        p.refresh()
        assertEquals("", p.raw)
    }

    @Test
    fun `regressione - aggiornamento dalla 1_0_12 con notifiche rifiutate per sempre - il primo Concedi apre le impostazioni`() {
        // La 1.0.12 chiedeva le notifiche all'apertura; perm_asked non esiste: dopo l'aggiornamento askedBefore = false.
        val p = Phone(34, listener = false)
        assertEquals("", p.raw)
        val rationale = false                          // rifiutate due volte: Android non mostra più la richiesta
        val first = PermissionRows.notificationGrant(34, false, PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS), rationale)
        // Si lancia la richiesta, che Android chiude subito senza mostrare nulla (risultato dopo pochi ms)…
        assertEquals(NotifGrant.RUNTIME_REQUEST, first)
        // …e la callback riconosce il rifiuto silenzioso: impostazioni delle notifiche già al primo tocco.
        assertEquals(
            NotifGrant.OPEN_SETTINGS,
            PermissionRows.afterNotificationResult(granted = false, rationale = false, elapsedMs = 30L, fromGrant = true),
        )
        // Una scelta vera nella finestra (dopo almeno SILENT_DENIAL_MS) non apre nulla.
        assertEquals(
            null,
            PermissionRows.afterNotificationResult(false, false, PermissionRows.SILENT_DENIAL_MS, fromGrant = true),
        )
        p.refresh()
        val second = PermissionRows.notificationGrant(34, false, PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS), rationale)
        assertEquals(NotifGrant.OPEN_SETTINGS, second) // e i tocchi successivi vanno direttamente alle impostazioni
    }

    @Test
    fun `aggiornamento dalla 1_0_12 - rifiutate una volta o concesse o sotto Android 13`() {
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(34, false, false, true))
        assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(34, true, false, false))
        assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(31, true, false, false))
        val p = Phone(34, listener = true)
        p.granted += setOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY, PermKind.NOTIF_ACCESS)
        val s = p.refresh()
        assertTrue(s.allDone)
        assertEquals(0, p.writes)
    }

    @Test
    fun `accettato - Avvia con richiesta chiusa senza scelta - Concedi porta alle impostazioni`() {
        // askNotificationPermission (da «Avvia») segna NOTIFICATIONS; se l'utente chiude la finestra senza scegliere
        // (Android 11+: non conta come rifiuto, rationale resta false) il Concedi successivo non ripropone la richiesta.
        val p = Phone(34, listener = false)
        p.raw = PermissionRows.writeAsked(PermissionRows.parseAsked(p.raw) + PermKind.NOTIFICATIONS)
        val how = PermissionRows.notificationGrant(34, false, PermKind.NOTIFICATIONS in p.tapGrant(PermKind.NOTIFICATIONS), false)
        assertEquals(NotifGrant.OPEN_SETTINGS, how)
        // La richiesta partita da «Avvia» non apre mai le impostazioni da sola: solo aggiornamento delle righe.
        assertEquals(null, PermissionRows.afterNotificationResult(false, false, 10L, fromGrant = false))
    }

    @Test
    fun `chiave persa o corrotta - si torna allo stato iniziale senza crash`() {
        for (raw in listOf("garbage", "OVERLAY;NOTIF_ACCESS", "\u0000\u0001", "NOTIF_ACCESS".repeat(10_000))) {
            val p = Phone(35, listener = true)
            p.raw = raw
            val s = p.refresh()
            assertTrue(raw.take(20), s.rows.none { it.restrictedHint })
            assertEquals(raw.take(20), raw, p.raw) // nulla da togliere: la chiave sporca resta finché non si tocca Concedi
            p.tapGrant(PermKind.OVERLAY)
            assertEquals("OVERLAY", p.raw)
        }
    }

    // ---------------------------------------------------------------- N° 4: tutte le uscite scollegate

    private val sdk = 34
    private val t0 = 50_000_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val SCO = OutputPolicy.TYPE_BLUETOOTH_SCO
    private val USB = OutputPolicy.TYPE_USB_HEADSET
    private val WIRED = OutputPolicy.TYPE_WIRED_HEADPHONES
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val ext = OutputSetting.EXTERNAL_ONLY
    private val any = OutputSetting.ALSO_SPEAKER

    private fun continues(kind: OutputKind, setting: OutputSetting, noisy: Long, now: Long) =
        OutputPolicy.decide(kind, setting, noisy, now) == OutputDecision.ALLOW

    @Test
    fun `tre uscite - Bluetooth poi cuffie USB poi a filo scollegate una alla volta`() {
        val steps = listOf(listOf(A2DP, USB, WIRED, SPK), listOf(USB, WIRED, SPK), listOf(WIRED, SPK), listOf(SPK))
        val kinds = steps.map { OutputPolicy.currentKind(it, sdk) }
        assertEquals(listOf(OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.WIRED, OutputKind.SPEAKER), kinds)
        assertTrue(OutputPolicy.clearsNoisyHold(kinds[0], kinds[1]))
        assertFalse(OutputPolicy.isLoss(kinds[0], kinds[1]))
        // Cuffie USB tolte con quelle a filo ancora presenti: stesso tipo, ricontrolli dell'instradamento.
        val usbDev = OutputDevice(2, USB, "x", "")
        assertTrue(OutputPolicy.needsRoutingRetry(listOf(usbDev), kinds[1], kinds[2], sdk))
        assertTrue(continues(kinds[2], ext, 0L, t0))
        assertTrue(OutputPolicy.isLoss(kinds[2], kinds[3]))
        assertTrue(OutputPolicy.lostAllowedOutput(kinds[2], kinds[3], ext))
        assertFalse(continues(kinds[3], ext, 0L, t0))
    }

    @Test
    fun `noisy prima del cambio d'instradamento con un'altra uscita esterna - tentativo annullato poi 2 s dopo di nuovo ammesso`() {
        // noisyReceiver: lastNoisyAt = now, outputKind ancora BLUETOOTH → HOLD (settle) → cancelAttempt.
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.BLUETOOTH, ext, t0, t0 + 100))
        // Poi onOutputsRemoved → WIRED, clearsNoisyHold azzera lastNoisyAt.
        assertTrue(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.WIRED))
        assertTrue(continues(OutputKind.WIRED, ext, 0L, t0 + 300))
        // Anche senza azzeramento, dopo NOISY_SETTLE_MS con un'uscita esterna si riparte.
        assertTrue(continues(OutputKind.WIRED, ext, t0, t0 + OutputPolicy.NOISY_SETTLE_MS))
    }

    @Test
    fun `ricollegamento lampo dopo la perdita - finestra riaperta senza togliere la pausa`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", t0))
        val removedAt = t0 + 60_000
        d.onRemoved("A", removedAt)
        // Durante il buco: perdita reale con evento → sorveglianza, pausa possibile a 1 s.
        val gap = OutputPolicy.currentKind(listOf(SPK), sdk)
        assertTrue(OutputPolicy.lostAllowedOutput(OutputKind.BLUETOOTH, gap, ext))
        assertTrue(OutputPolicy.lossFromEvent(removedAt, removedAt))
        assertEquals(listOf(1_000L, 5_000L, 12_000L, 19_000L), OutputPolicy.lossCheckDelays(removedAt, removedAt))
        assertTrue(OutputPolicy.lossPauseDue(removedAt, removedAt + 1_000, alreadyPaused = false))
        assertTrue(OutputPolicy.shouldPauseAfterLoss(gap, ext, musicPlaying = true, inCall = false))
        assertFalse(OutputPolicy.shouldPauseAfterLoss(gap, ext, musicPlaying = true, inCall = true))
        // Ritorno dopo 2 s: lampo.
        val back = removedAt + 2_000
        val blip = d.isBlip("A", back)
        val added = ConnectGrace.classifyAdded(false, d.accept("A", back), blip)
        assertEquals(AddedOutput.RECONNECT_BLIP, added)
        assertTrue(ConnectGrace.opensGrace(added))
        assertFalse(ConnectGrace.endsSnooze(added))
        assertFalse(ConnectGrace.resetsRelaunchBackoff(added))
        // Ritorno dopo 6 s: connessione vera.
        val d2 = ConnectDedupe(); d2.accept("A", t0); d2.onRemoved("A", removedAt)
        assertEquals(AddedOutput.CONNECT, ConnectGrace.classifyAdded(false, d2.accept("A", removedAt + 6_000), d2.isBlip("A", removedAt + 6_000)))
    }

    @Test
    fun `doppione entro 3 s senza rimozione - nessuna finestra nuova`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", t0))
        val added = ConnectGrace.classifyAdded(false, d.accept("A", t0 + 2_000), d.isBlip("A", t0 + 2_000))
        assertEquals(AddedOutput.DUPLICATE, added)
        assertFalse(ConnectGrace.opensGrace(added))
        assertTrue(d.accept("A", t0 + 3_000))
    }

    @Test
    fun `due dispositivi - il secondo si scollega durante la finestra e il primo resta`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", t0)); assertTrue(d.accept("B", t0 + 1_000))
        val before = OutputPolicy.currentKind(listOf(A2DP, A2DP, SPK), sdk)
        val after = OutputPolicy.currentKind(listOf(A2DP, SPK), sdk)
        assertEquals(before, after)
        assertFalse(OutputPolicy.isLoss(before, after))
        assertTrue(OutputPolicy.needsRoutingRetry(listOf(OutputDevice(9, A2DP, "B", "XX:XX:XX:XX:00:01")), before, after, sdk))
        // La finestra aperta da B continua: un solo controllo alla sua fine.
        assertFalse(ConnectGrace.shouldAct(t0 + 1_000, t0 + 5_000, 10_000L, false))
        assertTrue(ConnectGrace.shouldAct(t0 + 1_000, t0 + 11_000, 10_000L, false))
    }

    @Test
    fun `modalità auto - A2DP che sparisce non è una perdita, uscita dalla modalità sì`() {
        val inCar = OutputPolicy.currentKind(listOf(SCO, SPK), sdk, carMode = true)
        assertEquals(OutputKind.CAR, inCar)
        assertFalse(OutputPolicy.isLoss(OutputKind.BLUETOOTH, inCar))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, inCar))
        val out = OutputPolicy.currentKind(listOf(SCO, SPK), sdk, carMode = false)
        assertEquals(OutputKind.SPEAKER, out)
        assertTrue(OutputPolicy.carExitHolds(inCar, out))
        assertTrue(OutputPolicy.lostAllowedOutput(inCar, out, ext))
        assertFalse(OutputPolicy.lostAllowedOutput(inCar, out, any))
        // Ricomparsa dell'A2DP dell'auto dopo l'ingresso: non apre una finestra nuova.
        val enteredAt = t0 + 10_000
        val d = ConnectDedupe(); d.accept("CAR", t0); d.onRemoved("CAR", enteredAt - 2_000)
        val reappear = d.removedSince("CAR", ConnectGrace.carReappearSince(enteredAt))
        val added = ConnectGrace.classifyAdded(reappear, d.accept("CAR", enteredAt + 3_000), d.isBlip("CAR", enteredAt + 3_000))
        assertEquals(AddedOutput.IN_CAR_MODE, added)
        assertFalse(ConnectGrace.opensGrace(added))
    }

    @Test
    fun `tutte scollegate con anche altoparlante e noisy - 5 minuti di attesa poi un ricollegamento azzera`() {
        assertFalse(continues(OutputKind.SPEAKER, any, t0, t0 + 1_000))
        assertEquals(OutputPolicy.NOISY_HOLD_MS - 1_000, OutputPolicy.holdRemainingMs(OutputKind.SPEAKER, t0, t0 + 1_000))
        assertTrue(continues(OutputKind.SPEAKER, any, t0, t0 + OutputPolicy.NOISY_HOLD_MS))
        // onOutputConnected: lastNoisyAt = 0.
        assertTrue(continues(OutputKind.BLUETOOTH, any, 0L, t0 + 2_000))
    }

    @Test
    fun `regressione - instradamento ancora vecchio al primo ricontrollo - i ricontrolli successivi sorvegliano la perdita`() {
        // onOutputsRemoved a t0: tipo invariato (BLUETOOTH) → ricontrolli a 500 ms, 1,5 s e 3 s dalla rimozione.
        val removedAt = t0
        val bt = OutputKind.BLUETOOTH
        assertTrue(OutputPolicy.needsRoutingRetry(listOf(OutputDevice(1, A2DP, "A", "a")), bt, bt, sdk))
        assertEquals(500L, OutputPolicy.nextRoutingRetryDelay(removedAt, removedAt, bt, bt))
        // A 500 ms (Handler qualche ms dopo) ancora BLUETOOTH: si ricontrolla a 1,5 s.
        val first = removedAt + 502
        val delay = OutputPolicy.nextRoutingRetryDelay(removedAt, first, bt, bt)
        assertEquals(998L, delay)
        // A 1,5 s l'instradamento è cambiato: refreshOutput vede la perdita entro LOSS_EVENT_MS → sorveglianza.
        val second = first + delay!!
        val after = OutputPolicy.currentKind(listOf(SPK), sdk)
        assertTrue(OutputPolicy.lostAllowedOutput(bt, after, ext))
        assertTrue(OutputPolicy.lossFromEvent(removedAt, second))
        assertFalse(continues(after, ext, 0L, second))                           // tentativo annullato
        // Tipo cambiato: nessun altro ricontrollo.
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(removedAt, second, bt, after))
        // Se resta BLUETOOTH anche a 3 s, ci si ferma (il controllo periodico resta come prima).
        assertEquals(null, OutputPolicy.nextRoutingRetryDelay(removedAt, removedAt + 3_001, bt, bt))
    }

    @Test
    fun `controllo della fermata e tutti i flag - confermato solo con tentativo e uscita ammessa`() {
        for (same in listOf(false, true)) for (active in listOf(false, true)) for (call in listOf(false, true))
            for (allowed in listOf(false, true)) for (snoozed in listOf(false, true)) for (enabled in listOf(false, true)) {
                val r = BrowserResume.dropConfirmed(
                    PlaybackPhase.STOPPED, sameAttempt = same, attemptActive = active, inCall = call,
                    outputAllowed = allowed, snoozed = snoozed, enabled = enabled,
                )
                if (!allowed || call || snoozed || !enabled) assertFalse("same=$same active=$active", r)
            }
    }
}
