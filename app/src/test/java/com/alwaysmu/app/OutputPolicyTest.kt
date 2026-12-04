package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uscita audio: dove la musica può partire, attesa dopo lo scollegamento, pausa alla perdita. */
class OutputPolicyTest {

    private val hold = OutputPolicy.NOISY_HOLD_MS
    private val now = 1_000_000L
    private val tenSecondsAgo = now - 10_000L

    // ---------- classify ----------

    @Test
    fun `A2DP e Bluetooth`() {
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.classify(8, 26))
    }

    @Test
    fun `SCO non conta come Bluetooth per la musica`() {
        assertEquals(OutputKind.OTHER, OutputPolicy.classify(7, 35))
    }

    @Test
    fun `BLE headset e Bluetooth solo da API 31`() {
        assertEquals(OutputKind.OTHER, OutputPolicy.classify(26, 30))
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.classify(26, 31))
    }

    @Test
    fun `BLE speaker e Bluetooth da API 31`() {
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.classify(27, 31))
    }

    @Test
    fun `BLE broadcast e Bluetooth solo da API 33`() {
        assertEquals(OutputKind.OTHER, OutputPolicy.classify(30, 32))
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.classify(30, 33))
    }

    @Test
    fun `apparecchio acustico e Bluetooth`() {
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.classify(23, 28))
    }

    @Test
    fun `jack USB e linea sono cablati`() {
        for (type in listOf(3, 4, 5, 11, 12, 19, 22)) {
            assertEquals("tipo $type", OutputKind.WIRED, OutputPolicy.classify(type, 26))
        }
    }

    @Test
    fun `auricolare e altoparlanti del telefono sono altoparlante`() {
        for (type in listOf(1, 2, 24)) {
            assertEquals("tipo $type", OutputKind.SPEAKER, OutputPolicy.classify(type, 35))
        }
    }

    @Test
    fun `HDMI bus e tipi sconosciuti sono altro`() {
        for (type in listOf(9, 18, 21, 25, 0, -1, 999)) {
            assertEquals("tipo $type", OutputKind.OTHER, OutputPolicy.classify(type, 35))
        }
    }

    // ---------- currentKind ----------

    @Test
    fun `nessuna uscita vale altoparlante`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(emptyList(), 35))
    }

    @Test
    fun `solo uscite del telefono vale altoparlante`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 1), 35))
    }

    @Test
    fun `Bluetooth presente vince anche con SCO`() {
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.currentKind(listOf(2, 8, 7), 35))
    }

    @Test
    fun `cuffie a filo danno cablato`() {
        assertEquals(OutputKind.WIRED, OutputPolicy.currentKind(listOf(2, 4), 35))
    }

    @Test
    fun `Bluetooth vince sul cablato`() {
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.currentKind(listOf(2, 4, 8), 35))
    }

    @Test
    fun `solo SCO vale altoparlante`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 7), 35))
    }

    @Test
    fun `BLE headset conta solo da API 31`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 26), 30))
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.currentKind(listOf(2, 26), 31))
    }

    @Test
    fun `HDMI non e un uscita esterna ammessa`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 9), 35))
    }

    // ---------- decide / mayStart ----------

    @Test
    fun `altoparlante con solo esterne aspetta l uscita`() {
        val d = OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, 0L, now)
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, d)
        assertFalse(OutputPolicy.mayStart(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, 0L, now))
    }

    @Test
    fun `altoparlante ammesso dall impostazione`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, 0L, now))
        assertTrue(OutputPolicy.mayStart(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, 0L, now))
    }

    @Test
    fun `Bluetooth ammesso`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.BLUETOOTH, OutputSetting.EXTERNAL_ONLY, 0L, now))
        assertTrue(OutputPolicy.mayStart(OutputKind.BLUETOOTH, OutputSetting.EXTERNAL_ONLY, 0L, now))
    }

    @Test
    fun `cuffie a filo ammesse`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.WIRED, OutputSetting.EXTERNAL_ONLY, 0L, now))
    }

    @Test
    fun `scollegamento di 10 s fa con altoparlante ammesso tiene ferma la musica`() {
        assertEquals(
            OutputDecision.HOLD_AFTER_NOISY,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, tenSecondsAgo, now)
        )
        assertFalse(OutputPolicy.mayStart(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, tenSecondsAgo, now))
    }

    @Test
    fun `scollegamento di 10 s fa con solo esterne aspetta l uscita`() {
        assertEquals(
            OutputDecision.WAIT_FOR_OUTPUT,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, tenSecondsAgo, now)
        )
    }

    @Test
    fun `scollegamento di 10 s fa con Bluetooth presente non tiene ferma la musica`() {
        // Il noisy arriva prima del cambio d'instradamento: se un'uscita esterna resta, nessuna attesa.
        assertEquals(
            OutputDecision.ALLOW,
            OutputPolicy.decide(OutputKind.BLUETOOTH, OutputSetting.EXTERNAL_ONLY, tenSecondsAgo, now)
        )
    }

    @Test
    fun `noisy di meno di 2 s fa con uscita esterna ancora vista tiene ferma la musica`() {
        // Tra il noisy e il cambio d'instradamento l'uscita può risultare ancora esterna.
        for (kind in listOf(OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.CAR)) {
            for (set in OutputSetting.values()) {
                assertEquals("$kind $set", OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(kind, set, now, now))
                assertEquals("$kind $set", OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(kind, set, now - 1_999L, now))
                assertEquals("$kind $set", OutputDecision.ALLOW, OutputPolicy.decide(kind, set, now - 2_000L, now))
            }
        }
        assertEquals(2_000L, OutputPolicy.NOISY_SETTLE_MS)
        // Noisy nel futuro (orologio indietro): ignorato.
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.BLUETOOTH, OutputSetting.EXTERNAL_ONLY, now + 1L, now))
    }

    @Test
    fun `scollegamento recente con cuffie a filo presenti non tiene ferma la musica`() {
        assertEquals(
            OutputDecision.ALLOW,
            OutputPolicy.decide(OutputKind.WIRED, OutputSetting.EXTERNAL_ONLY, tenSecondsAgo, now)
        )
        assertEquals(
            OutputDecision.ALLOW,
            OutputPolicy.decide(OutputKind.WIRED, OutputSetting.ALSO_SPEAKER, tenSecondsAgo, now)
        )
    }

    @Test
    fun `scollegamento recente in modalita auto non tiene ferma la musica`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.CAR, OutputSetting.ALSO_SPEAKER, tenSecondsAgo, now))
    }

    @Test
    fun `scollegamento recente con altoparlante tiene ferma o aspetta l uscita`() {
        assertEquals(
            OutputDecision.HOLD_AFTER_NOISY,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, tenSecondsAgo, now)
        )
        assertEquals(
            OutputDecision.WAIT_FOR_OUTPUT,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, tenSecondsAgo, now)
        )
    }

    @Test
    fun `attesa dopo lo scollegamento finisce esattamente dopo NOISY_HOLD_MS`() {
        assertEquals(
            OutputDecision.ALLOW,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, now - hold, now)
        )
        assertTrue(OutputPolicy.mayStart(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, now - hold, now))
        assertEquals(
            OutputDecision.HOLD_AFTER_NOISY,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, now - hold + 1, now)
        )
        assertFalse(OutputPolicy.mayStart(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, now - hold + 1, now))
    }

    @Test
    fun `scollegamento nel futuro viene ignorato`() {
        assertEquals(
            OutputDecision.ALLOW,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, now + 5_000L, now)
        )
    }

    @Test
    fun `attesa di 5 minuti`() {
        assertEquals(5 * 60_000L, OutputPolicy.NOISY_HOLD_MS)
    }

    // ---------- holdRemainingMs ----------

    @Test
    fun `controllo durante l'attesa alla sua fine se arriva prima dell'intervallo`() {
        assertEquals(1_500L, OutputPolicy.checkDelayDuringHold(30_000L, 1_500L))
        assertEquals(30_000L, OutputPolicy.checkDelayDuringHold(30_000L, 4 * 60_000L))
        assertEquals(30_000L, OutputPolicy.checkDelayDuringHold(30_000L, 30_000L))
        // Nessuna attesa: l'intervallo.
        assertEquals(30_000L, OutputPolicy.checkDelayDuringHold(30_000L, 0L))
        assertEquals(30_000L, OutputPolicy.checkDelayDuringHold(30_000L, -5L))
    }

    @Test
    fun `attesa residua per tipo d'uscita - 2 s con uscita esterna, 5 min con altoparlante`() {
        for (kind in listOf(OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.CAR)) {
            assertEquals("$kind", 2_000L, OutputPolicy.holdRemainingMs(kind, now, now))
            assertEquals("$kind", 1L, OutputPolicy.holdRemainingMs(kind, now - 1_999L, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, now - 2_000L, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, tenSecondsAgo, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, 0L, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, now + 1L, now))
        }
        for (kind in listOf(OutputKind.SPEAKER, OutputKind.OTHER)) {
            assertEquals("$kind", hold, OutputPolicy.holdRemainingMs(kind, now, now))
            assertEquals("$kind", hold - 10_000L, OutputPolicy.holdRemainingMs(kind, tenSecondsAgo, now))
            assertEquals("$kind", 1L, OutputPolicy.holdRemainingMs(kind, now - hold + 1, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, now - hold, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, 0L, now))
            assertEquals("$kind", 0L, OutputPolicy.holdRemainingMs(kind, now + 1L, now))
        }
    }

    @Test
    fun `nessuno scollegamento nessuna attesa`() {
        assertEquals(0L, OutputPolicy.holdRemainingMs(0L, now))
    }

    @Test
    fun `attesa residua dopo 10 s`() {
        assertEquals(hold - 10_000L, OutputPolicy.holdRemainingMs(tenSecondsAgo, now))
    }

    @Test
    fun `attesa scaduta`() {
        assertEquals(0L, OutputPolicy.holdRemainingMs(now - hold - 1, now))
    }

    // ---------- isLoss / lostAllowedOutput ----------

    @Test
    fun `da esterna ad altoparlante e una perdita`() {
        assertTrue(OutputPolicy.isLoss(OutputKind.BLUETOOTH, OutputKind.SPEAKER))
        assertTrue(OutputPolicy.isLoss(OutputKind.WIRED, OutputKind.SPEAKER))
    }

    @Test
    fun `altri passaggi non sono perdite`() {
        assertFalse(OutputPolicy.isLoss(OutputKind.SPEAKER, OutputKind.SPEAKER))
        assertFalse(OutputPolicy.isLoss(OutputKind.BLUETOOTH, OutputKind.WIRED))
        assertFalse(OutputPolicy.isLoss(OutputKind.SPEAKER, OutputKind.BLUETOOTH))
    }

    @Test
    fun `perdita dell uscita ammessa dipende dall impostazione`() {
        assertTrue(OutputPolicy.lostAllowedOutput(OutputKind.BLUETOOTH, OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY))
        assertFalse(OutputPolicy.lostAllowedOutput(OutputKind.BLUETOOTH, OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER))
    }

    // ---------- shouldPauseAfterLoss ----------

    @Test
    fun `musica sull altoparlante dopo la perdita va in pausa`() {
        assertTrue(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, true, false))
    }

    @Test
    fun `nessuna pausa durante una chiamata`() {
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, true, true))
    }

    @Test
    fun `nessuna pausa se la musica e gia ferma`() {
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY, false, false))
    }

    @Test
    fun `nessuna pausa se l uscita esterna e tornata`() {
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.BLUETOOTH, OutputSetting.EXTERNAL_ONLY, true, false))
    }

    @Test
    fun `nessuna pausa se l altoparlante e ammesso`() {
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, true, false))
    }

    // ---------- newExternal ----------

    private fun dev(id: Int, type: Int, name: String = "Dispositivo $id") = OutputDevice(id, type, name, "")

    @Test
    fun `A2DP nuovo e una connessione`() {
        val a2dp = dev(5, 8)
        assertEquals(listOf(a2dp), OutputPolicy.newExternal(listOf(a2dp), emptySet(), 35))
    }

    @Test
    fun `A2DP gia noto non e una connessione`() {
        assertEquals(emptyList<OutputDevice>(), OutputPolicy.newExternal(listOf(dev(5, 8)), setOf(5), 35))
    }

    @Test
    fun `SCO e altoparlante non sono connessioni`() {
        assertEquals(emptyList<OutputDevice>(), OutputPolicy.newExternal(listOf(dev(6, 7)), emptySet(), 35))
        assertEquals(emptyList<OutputDevice>(), OutputPolicy.newExternal(listOf(dev(1, 2)), emptySet(), 35))
    }

    @Test
    fun `BLE headset e una connessione solo da API 31`() {
        val ble = dev(7, 26)
        assertEquals(emptyList<OutputDevice>(), OutputPolicy.newExternal(listOf(ble), emptySet(), 30))
        assertEquals(listOf(ble), OutputPolicy.newExternal(listOf(ble), emptySet(), 31))
    }

    @Test
    fun `cablato e A2DP insieme sono entrambi connessioni`() {
        val wired = dev(8, 4)
        val a2dp = dev(9, 8)
        assertEquals(listOf(wired, a2dp), OutputPolicy.newExternal(listOf(wired, a2dp), emptySet(), 35))
    }

    // ---------- OutputDevice.key ----------

    @Test
    fun `chiave dall indirizzo se presente`() {
        assertEquals("AA:BB", OutputDevice(1, 8, "Auto", "AA:BB").key)
    }

    @Test
    fun `chiave da tipo e nome senza indirizzo`() {
        assertEquals("8:Auto", OutputDevice(1, 8, "Auto", "").key)
    }

    // ---------- parseSetting ----------

    @Test
    fun `impostazione predefinita solo esterne`() {
        assertEquals(OutputSetting.EXTERNAL_ONLY, OutputPolicy.parseSetting(null))
        assertEquals(OutputSetting.EXTERNAL_ONLY, OutputPolicy.parseSetting("external"))
        assertEquals(OutputSetting.EXTERNAL_ONLY, OutputPolicy.parseSetting("garbage"))
    }

    @Test
    fun `impostazione anche altoparlante`() {
        assertEquals(OutputSetting.ALSO_SPEAKER, OutputPolicy.parseSetting("any"))
    }

    @Test
    fun `ogni impostazione si rilegge dalla sua chiave`() {
        for (s in OutputSetting.values()) {
            assertEquals(s, OutputPolicy.parseSetting(s.key))
        }
    }

    // ---------- modalità auto (Android Auto) ----------

    @Test
    fun `solo SCO in modalita auto e ammesso`() {
        val kind = OutputPolicy.currentKind(listOf(2, 7), 35, carMode = true)
        assertEquals(OutputKind.CAR, kind)
        assertTrue(OutputPolicy.isExternal(kind))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(kind, OutputSetting.EXTERNAL_ONLY, 0L, now))
    }

    @Test
    fun `perdita A2DP in modalita auto non mette in pausa`() {
        val before = OutputPolicy.currentKind(listOf(2, 8), 35, carMode = true)
        val after = OutputPolicy.currentKind(listOf(2), 35, carMode = true)
        assertEquals(OutputKind.BLUETOOTH, before)
        assertFalse(OutputPolicy.lostAllowedOutput(before, after, OutputSetting.EXTERNAL_ONLY))
        assertFalse(OutputPolicy.shouldPauseAfterLoss(after, OutputSetting.EXTERNAL_ONLY, true, false))
    }

    @Test
    fun `senza modalita auto solo SCO resta altoparlante`() {
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 7), 35, carMode = false))
    }

    @Test
    fun `cuffie a filo in modalita auto restano cablate`() {
        assertEquals(OutputKind.WIRED, OutputPolicy.currentKind(listOf(2, 4), 35, carMode = true))
    }

    @Test
    fun `uscita dalla modalita auto verso l altoparlante e una perdita`() {
        assertTrue(OutputPolicy.lostAllowedOutput(OutputKind.CAR, OutputKind.SPEAKER, OutputSetting.EXTERNAL_ONLY))
    }

    // ---------- sorveglianza dopo la perdita ----------

    @Test
    fun `nessuna perdita nessuna sorveglianza`() {
        assertFalse(OutputPolicy.lossPauseDue(0L, now, false))
    }

    @Test
    fun `sorveglianza attiva subito dopo la perdita`() {
        assertTrue(OutputPolicy.lossPauseDue(now - 1_000L, now, false))
    }

    @Test
    fun `sorveglianza attiva fino a LOSS_WATCH_MS compreso`() {
        assertTrue(OutputPolicy.lossPauseDue(now - OutputPolicy.LOSS_WATCH_MS, now, false))
        assertFalse(OutputPolicy.lossPauseDue(now - OutputPolicy.LOSS_WATCH_MS - 1, now, false))
    }

    @Test
    fun `al massimo una pausa per perdita`() {
        assertFalse(OutputPolicy.lossPauseDue(now - 1_000L, now, true))
    }

    @Test
    fun `perdita nel futuro ignorata`() {
        assertFalse(OutputPolicy.lossPauseDue(now + 1_000L, now, false))
    }

    @Test
    fun `controlli dopo la perdita a 1 5 12 e 19 s dentro la sorveglianza`() {
        assertEquals(listOf(1_000L, 5_000L, 12_000L, 19_000L), OutputPolicy.LOSS_CHECKS_MS)
        assertTrue(OutputPolicy.LOSS_CHECKS_MS.all { it <= OutputPolicy.LOSS_WATCH_MS })
    }

    @Test
    fun `ultimo controllo dovuto anche se il Handler arriva in ritardo`() {
        assertTrue(OutputPolicy.lossPauseDue(now - (OutputPolicy.LOSS_CHECKS_MS.last() + 50), now, false))
    }

    // ---------- modalità auto e scollegamento ----------

    @Test
    fun `in modalita auto nessuna attesa dopo lo scollegamento`() {
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.CAR, OutputSetting.EXTERNAL_ONLY, tenSecondsAgo, now))
    }

    @Test
    fun `passaggio tra esterne diverse azzera l attesa`() {
        assertTrue(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.WIRED))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.CAR))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.BLUETOOTH))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.SPEAKER))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.SPEAKER, OutputKind.BLUETOOTH))
    }

    @Test
    fun `uscita dalla modalita auto verso l altoparlante fa attendere come uno scollegamento`() {
        assertTrue(OutputPolicy.carExitHolds(OutputKind.CAR, OutputKind.SPEAKER))
        assertFalse(OutputPolicy.carExitHolds(OutputKind.CAR, OutputKind.BLUETOOTH))
        assertFalse(OutputPolicy.carExitHolds(OutputKind.BLUETOOTH, OutputKind.SPEAKER))
        assertFalse(OutputPolicy.carExitHolds(OutputKind.SPEAKER, OutputKind.SPEAKER))
    }

    @Test
    fun `rimozione di un esterna senza cambio di uscita va ricontrollata`() {
        val a2dp = listOf(OutputDevice(5, 8, "Cuffie", ""))
        assertTrue(OutputPolicy.needsRoutingRetry(a2dp, OutputKind.BLUETOOTH, OutputKind.BLUETOOTH, 35))
        assertFalse(OutputPolicy.needsRoutingRetry(a2dp, OutputKind.BLUETOOTH, OutputKind.SPEAKER, 35))
        val sco = listOf(OutputDevice(6, 7, "Cuffie", ""))
        assertFalse(OutputPolicy.needsRoutingRetry(sco, OutputKind.BLUETOOTH, OutputKind.BLUETOOTH, 35))
    }

    // ---------- perdita legata a un evento reale ----------

    @Test
    fun `senza evento nessuna perdita da sorvegliare`() {
        assertFalse(OutputPolicy.lossFromEvent(0L, now))
        assertFalse(OutputPolicy.lossFromEvent(0L, 5_000L))
    }

    @Test
    fun `evento recente fino a LOSS_EVENT_MS compreso`() {
        assertEquals(10_000L, OutputPolicy.LOSS_EVENT_MS)
        assertTrue(OutputPolicy.lossFromEvent(now, now))
        assertTrue(OutputPolicy.lossFromEvent(now - OutputPolicy.LOSS_EVENT_MS, now))
        assertFalse(OutputPolicy.lossFromEvent(now - OutputPolicy.LOSS_EVENT_MS - 1, now))
    }

    @Test
    fun `evento nel futuro ignorato`() {
        assertFalse(OutputPolicy.lossFromEvent(now + 1L, now))
    }

    // ---------- perdita vista prima dell'evento ----------

    @Test
    fun `nessuna perdita in sospeso niente da confermare`() {
        assertFalse(OutputPolicy.confirmsLoss(0L, now))
        assertFalse(OutputPolicy.confirmsLoss(0L, 5_000L))
    }

    @Test
    fun `evento entro LOSS_EVENT_MS dalla perdita la conferma`() {
        assertTrue(OutputPolicy.confirmsLoss(now, now))
        assertTrue(OutputPolicy.confirmsLoss(now - OutputPolicy.LOSS_EVENT_MS, now))
        assertFalse(OutputPolicy.confirmsLoss(now - OutputPolicy.LOSS_EVENT_MS - 1, now))
    }

    @Test
    fun `evento precedente alla perdita non la conferma`() {
        assertFalse(OutputPolicy.confirmsLoss(now, now - 1L))
    }

    @Test
    fun `controlli ancorati alla perdita`() {
        assertEquals(OutputPolicy.LOSS_CHECKS_MS, OutputPolicy.lossCheckDelays(now, now))
        assertEquals(listOf(0L, 4_000L, 11_000L, 18_000L), OutputPolicy.lossCheckDelays(now - 1_000L, now))
        // Conferma arrivata dopo il primo controllo: uno anche a 1 s da adesso.
        assertEquals(listOf(0L, 1_000L, 7_000L, 14_000L), OutputPolicy.lossCheckDelays(now - 5_000L, now))
        assertEquals(listOf(1_000L, 2_000L, 9_000L), OutputPolicy.lossCheckDelays(now - 10_000L, now))
    }

    // ---------- scollegamento salvato e riavvio del telefono ----------

    @Test
    fun `scollegamento salvato valido nello stesso boot`() {
        assertTrue(OutputPolicy.keepsSavedNoisy(tenSecondsAgo, now, 7, 7))
    }

    @Test
    fun `scollegamento salvato scartato con boot diverso`() {
        assertFalse(OutputPolicy.keepsSavedNoisy(tenSecondsAgo, now, 7, 8))
    }

    @Test
    fun `scollegamento salvato scartato se nel futuro`() {
        assertFalse(OutputPolicy.keepsSavedNoisy(now + 1L, now, 7, 7))
    }

    @Test
    fun `scollegamento salvato proprio adesso resta valido`() {
        assertTrue(OutputPolicy.keepsSavedNoisy(now, now, 7, 7))
    }

    @Test
    fun `boot sconosciuto si decide solo con l orologio`() {
        assertTrue(OutputPolicy.keepsSavedNoisy(tenSecondsAgo, now, -1, 8))
        assertTrue(OutputPolicy.keepsSavedNoisy(tenSecondsAgo, now, 7, -1))
        assertFalse(OutputPolicy.keepsSavedNoisy(now + 1L, now, -1, -1))
    }

    @Test
    fun `nessuno scollegamento salvato niente da tenere`() {
        assertFalse(OutputPolicy.keepsSavedNoisy(0L, now, 7, 7))
    }

    // ---------- casi aggiunti dal QA (mutazioni sopravvissute) ----------

    @Test
    fun `BLE speaker non e Bluetooth prima di API 31`() {
        assertEquals(OutputKind.OTHER, OutputPolicy.classify(27, 30))
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(2, 27), 30))
    }

    @Test
    fun `uscita OTHER e come l altoparlante`() {
        assertFalse(OutputPolicy.isAllowedOutput(OutputKind.OTHER, OutputSetting.EXTERNAL_ONLY))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(OutputKind.OTHER, OutputSetting.EXTERNAL_ONLY, 0L, now))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.OTHER, OutputSetting.ALSO_SPEAKER, 0L, now))
        assertFalse(OutputPolicy.isLoss(OutputKind.BLUETOOTH, OutputKind.OTHER))
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.OTHER, OutputSetting.EXTERNAL_ONLY, true, false))
    }

    @Test
    fun `nessuna attesa residua se lo scollegamento e nel futuro`() {
        assertEquals(0L, OutputPolicy.holdRemainingMs(now + 5_000L, now))
    }

    // ---------- sorveglianza: casi aggiunti dal QA (mutazioni sopravvissute) ----------

    @Test
    fun `sorveglianza di 20 s come da specifica`() {
        assertEquals(20_000L, OutputPolicy.LOSS_WATCH_MS)
    }

    @Test
    fun `controllo nello stesso istante della perdita e dovuto`() {
        // runCheck: refreshOutput avvia la sorveglianza e checkLossPause gira nello stesso millisecondo.
        assertTrue(OutputPolicy.lossPauseDue(now, now, false))
    }

    @Test
    fun `nessuna perdita nessuna sorveglianza anche appena dopo il boot`() {
        // elapsedRealtime piccolo: lossAt = 0 non deve sembrare una perdita di pochi secondi fa.
        assertFalse(OutputPolicy.lossPauseDue(0L, 5_000L, false))
        assertFalse(OutputPolicy.lossPauseDue(0L, 0L, false))
    }
}
