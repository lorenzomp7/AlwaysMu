"""Guardie sul Piano N° 33: python3 -m unittest discover -s scripts

Pagina scelta da aprire al posto dell'app (metodo U): opt-in per app con
indirizzo https valido, sostituisce L con stessa cadenza, privilegio e
tetto di apertura, esclude Q, non entra nel metodo ricordato e non
anticipa l'apertura. Indirizzo solo sul telefono (file `alwaysmu_urls`
fuori da backup e trasferimento), mai in registro, stato, notifica,
compatibilità o diagnostica. Logica pura nei test JVM
UrlFallbackPolicyTest; qui le guardie sui sorgenti Android.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
AND = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(source: str, firma: str) -> str:
    """Corpo della funzione con quella firma, con conteggio delle graffe."""
    inizio = source.index(firma)
    apertura = source.index("{", inizio)
    profondita = 0
    for i in range(apertura, len(source)):
        if source[i] == "{":
            profondita += 1
        elif source[i] == "}":
            profondita -= 1
            if profondita == 0:
                return source[apertura + 1 : i]
    raise AssertionError(f"corpo non chiuso per {firma!r}")


def layout(name: str) -> ET.Element:
    return ET.parse(RES / "layout" / name).getroot()


def by_id(root: ET.Element, view_id: str) -> ET.Element:
    for el in root.iter():
        if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
            return el
    raise AssertionError(f"id {view_id} non trovato nel layout")


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class PolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy = sorgente("UrlFallbackPolicy.kt")

    def test_policy_pura_senza_android(self):
        self.assertNotIn("import android", self.policy)
        for nome in ("EMPTY", "TOO_LONG", "SCHEME", "HOST", "CREDENTIALS", "PORT", "CHARACTERS"):
            self.assertIn(nome, self.policy)
        for nome in ("URL", "LAUNCH", "BLOCKED", "SKIP_OFFLINE"):
            self.assertIn(nome, self.policy)
        self.assertIn("const val MAX_URL_CHARS = 2_048", self.policy)
        self.assertIn("const val MAX_PAGES = 32", self.policy)
        self.assertIn('const val HEADER = "AMURL1"', self.policy)
        self.assertIn("fun deferLaunchFirst(", self.policy)
        self.assertIn("fun decide(", self.policy)

    def test_nessuna_classificazione_browser(self):
        for vietato in ("brave", "Brave", "isBrowser", "CATEGORY_APP_BROWSER"):
            self.assertNotIn(vietato, self.policy, vietato)
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertNotIn("BRAVE_PACKAGE", servizio)


class PersistenzaTest(unittest.TestCase):
    def test_file_separato_chiave_e_lettura_validata(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('URLS_NAME = "alwaysmu_urls"', prefs)
        self.assertIn('KEY_BROWSER_URLS = "browser_urls"', prefs)
        self.assertIn("getSharedPreferences(URLS_NAME, Context.MODE_PRIVATE)", prefs)
        inizio = prefs.index("fun browserUrls()")
        lettura = prefs[inizio : prefs.index("fun browserUrl(", inizio)]
        self.assertIn("BrowserUrlCodec.parse(urls.getString(KEY_BROWSER_URLS, null))", lettura)
        self.assertIn("ClassCastException", lettura)
        self.assertNotIn("putString", lettura)
        salva = corpo(prefs, "fun setBrowserUrl(")
        self.assertIn("BrowserUrlCodec.put(browserUrls(), appKey, url)", salva)
        self.assertIn(".commit()", salva)
        cancella = corpo(prefs, "fun clearBrowserUrl(")
        self.assertIn("BrowserUrlCodec.remove(current, appKey)", cancella)

    def test_backup_e_trasferimento_escludono_url(self):
        backup = (RES / "xml" / "backup_rules.xml").read_text(encoding="utf-8")
        self.assertEqual(1, backup.count('path="alwaysmu_urls.xml"'))
        extraction = (RES / "xml" / "data_extraction_rules.xml").read_text(encoding="utf-8")
        # Cloud e trasferimento: entrambe le sezioni escludono il file.
        self.assertEqual(2, extraction.count('path="alwaysmu_urls.xml"'))
        root = ET.parse(RES / "xml" / "data_extraction_rules.xml").getroot()
        for sezione in ("cloud-backup", "device-transfer"):
            paths = {
                el.get("path") for el in root.find(sezione).iter("exclude")
            }
            self.assertIn("alwaysmu_urls.xml", paths, sezione)

    def test_clear_diagnostics_non_cancella_pagine_e_first_run(self):
        prefs = sorgente("Prefs.kt")
        clear = prefs[prefs.index("fun clearDiagnostics(") : prefs.index("companion object")]
        self.assertNotIn("KEY_BROWSER_URLS", clear)
        self.assertNotIn("urls.edit", clear)
        inizio = prefs.index("fun hasAnySavedPreference()")
        has_any = prefs[inizio : inizio + 300]
        self.assertIn("urls.all.isNotEmpty()", has_any)


class IntentTest(unittest.TestCase):
    def setUp(self):
        self.controller = sorgente("MusicController.kt")
        self.intent = corpo(self.controller, "private fun browserUrlIntent(")
        self.preflight = corpo(self.controller, "fun browserUrlTargetPresent(")
        self.dispatch = corpo(self.controller, "fun openBrowserUrl(")

    def test_intent_view_browsable_pacchetto_solo_new_task(self):
        self.assertIn("UrlFallbackPolicy.normalizedOrNull(url)", self.intent)
        self.assertIn("Intent(Intent.ACTION_VIEW, Uri.parse(normalized))", self.intent)
        self.assertIn(".setPackage(pkg)", self.intent)
        self.assertIn(".addCategory(Intent.CATEGORY_BROWSABLE)", self.intent)
        self.assertIn(".addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)", self.intent)
        for vietato in (
            "setComponent", "putExtra", "EXTRA_REFERRER", "FLAG_ACTIVITY_RESET_TASK_IF_NEEDED",
            "FLAG_ACTIVITY_CLEAR_TASK", "FLAG_ACTIVITY_SINGLE_TOP", "FLAG_ACTIVITY_CLEAR_TOP",
        ):
            self.assertNotIn(vietato, self.intent, vietato)
            self.assertNotIn(vietato, self.dispatch, vietato)

    def test_preflight_pacchetto_esatto_esportato_senza_permesso(self):
        for corpo_funzione in (self.preflight, self.dispatch):
            self.assertIn("queryIntentActivities(intent, 0)", corpo_funzione)
            self.assertIn("ReceiverCandidate(it.packageName, it.name, it.exported, it.permission)", corpo_funzione)
            self.assertIn("ReceiverPicker.pick(candidates, pkg)", corpo_funzione)
        # Query fallita nel preflight = null (ripiego L), nel dispatch = FAILED.
        self.assertIn("return null", self.preflight)
        self.assertIn("LaunchDispatch.FAILED", self.dispatch)

    def test_dispatch_stesso_bal_di_l_nessun_solo_overlay(self):
        self.assertIn("startActivityWithBalOptIn(intent, REQ_LAUNCH)", self.dispatch)
        self.assertNotIn("canLaunchFromBackground", self.dispatch)
        self.assertNotIn("canLaunchFromBackground", self.preflight)

    def test_manifest_queries_view_https_nessun_permesso_o_componente(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        permessi = {el.get(f"{AND}name") for el in root.iter("uses-permission")}
        self.assertEqual(11, len(permessi))
        trovata = False
        for intent in root.find("queries").iter("intent"):
            azioni = {el.get(f"{AND}name") for el in intent.iter("action")}
            categorie = {el.get(f"{AND}name") for el in intent.iter("category")}
            schemi = {el.get(f"{AND}scheme") for el in intent.iter("data")}
            if azioni == {"android.intent.action.VIEW"}:
                trovata = True
                self.assertEqual({"android.intent.category.BROWSABLE"}, categorie)
                self.assertEqual({"https"}, schemi)
        self.assertTrue(trovata)
        completa = (ROOT / "app" / "src" / "completa" / "AndroidManifest.xml").read_text(
            encoding="utf-8"
        )
        self.assertNotIn("VIEW", completa)
        self.assertNotIn("<uses-permission", completa)
        baseline = (MAIN / "baseline-prof.txt").read_text(encoding="utf-8")
        self.assertNotIn("UrlFallback", baseline)
        self.assertNotIn("browserUrl", baseline)


class ServizioTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        self.open_and_play = corpo(self.servizio, "private fun openAndPlay(")
        self.send_first = corpo(self.servizio, "private fun sendFirstPlay(")

    def test_snapshot_inizio_tentativo_azzerato(self):
        start = corpo(self.servizio, "private fun startPlayback()")
        self.assertIn("attemptBrowserUrl = prefs.browserUrl(attemptAppKey)", start)
        self.assertLess(start.index("attemptAppKey = app.key"), start.index("attemptBrowserUrl ="))
        for firma in ("private fun finishAttempt(", "private fun cancelAttempt("):
            self.assertIn("attemptBrowserUrl = null", corpo(self.servizio, firma), firma)
        # Mai snapshot o indirizzo in registro/log/stato: solo CMD U e stato generico.
        self.assertNotIn("log(LogType.COMMAND, pkg, attemptBrowserUrl", self.servizio)
        self.assertNotIn("Log.i(TAG, attemptBrowserUrl", self.servizio)

    def test_primo_play_rinvia_apertura_anticipata_tocco_eccezione(self):
        self.assertIn("UrlFallbackPolicy.deferLaunchFirst(", self.send_first)
        self.assertIn("hasPage = attemptBrowserUrl != null", self.send_first)
        self.assertIn("if (!deferOpening &&", self.send_first)
        # Tocco Piano N° 39: apertura subito prima del rinvio.
        self.assertLess(
            self.send_first.index("LaunchFallbackPolicy.tapWindowActive("),
            self.send_first.index("deferLaunchFirst"),
        )
        self.assertIn("openAndPlay(app, pkg)", self.send_first)

    def test_open_and_play_fresca_decisione_guardie_rete_target(self):
        self.assertIn("prefs.browserUrl(attemptAppKey) == snapshot", self.open_and_play)
        self.assertIn("UrlFallbackPolicy.decide(", self.open_and_play)
        self.assertIn("urlOpeningGuardsPass(pkg, seq)", self.open_and_play)
        self.assertIn("NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(attemptAppKey))", self.open_and_play)
        self.assertIn("music.networkState() == NetworkState.OFFLINE", self.open_and_play)
        self.assertIn("music.browserUrlTargetPresent(pkg, snapshot)", self.open_and_play)
        self.assertIn("UrlOpenDecision.SKIP_OFFLINE", self.open_and_play)
        self.assertIn("UrlOpenDecision.LAUNCH", self.open_and_play)
        guardie = corpo(self.servizio, "private fun urlOpeningGuardsPass(")
        for atteso in (
            "seq == attemptSeq", "attemptInProgress", "prefs.enabled",
            "PlaybackPhase.STOPPED", "!music.isInCall()", "!isQuietNow()",
            "SnoozePolicy.isActive", "AskPhase.NONE", "OutputDecision.ALLOW",
            "SessionErrorPolicy.blocksStart", "effectivePackage() == pkg",
        ):
            self.assertIn(atteso, guardie, atteso)

    def test_consumo_solo_dopo_guardie_backoff_budget_cmd_dispatch(self):
        consumo = corpo(self.servizio, "private fun openChosenPageAndPlay(")
        ordine = [
            consumo.index("RelaunchBackoff.onLaunch"),
            consumo.index("budget.record(StartCommand.URL)"),
            consumo.index('log(LogType.COMMAND, pkg, "U")'),
            consumo.index("music.openBrowserUrl(pkg, url)"),
        ]
        self.assertEqual(sorted(ordine), ordine)
        self.assertIn("status_opening_chosen_page", consumo)
        self.assertIn("awaitStart(LAUNCH_DELAY_MS)", consumo)
        self.assertIn("HomeReturnPolicy.Source.URL", consumo)
        self.assertIn("log(LogType.LAUNCH, pkg, dispatch.name", consumo)
        # Dispatch fallito: candidato avviso e PLAY non provati, niente L immediata.
        self.assertIn("LaunchFallbackPolicy.arm(", consumo)
        self.assertIn("budget.urls > urlsBefore", consumo)
        self.assertNotIn("launch(pkg)", consumo)

    def test_privilegio_stesso_l_e_candidato_avviso_u(self):
        self.assertIn("music.hasBackgroundLaunchPrivilege()", self.open_and_play)
        self.assertIn("launchFallbackTapUntilMs", self.open_and_play)
        # Candidato NO_PRIVILEGE per U con bersaglio VIEW presente.
        self.assertIn("targetPresent == true", self.open_and_play)
        self.assertIn("suppressRearm = launchFallbackTapAttemptSeq == attemptSeq", self.open_and_play)
        # attemptCanOpenApp falso: nessuna pagina tentata.
        self.assertIn("if (!attemptCanOpenApp)", self.open_and_play)
        self.assertLess(
            self.open_and_play.index("if (!attemptCanOpenApp)"),
            self.open_and_play.index("browserUrlTargetPresent"),
        )

    def test_q_preclusa_e_backoff_fine_tentativo(self):
        budget = sorgente("AttemptBudget.kt")
        self.assertIn("launches + urls < maxLaunches", budget)
        self.assertIn("launches >= 1 && urls == 0", budget)
        finish = corpo(self.servizio, "private fun finishAttempt(")
        self.assertIn("budget.launches + budget.urls", finish)
        # Ricerca vuota passa dal budget: dopo U non parte.
        search = corpo(self.servizio, "private fun sendSearch(")
        self.assertIn("StartCommand.SEARCH", search)


class BudgetGiudiceTest(unittest.TestCase):
    def test_url_non_classificata_ordine_invariato(self):
        ranker = sorgente("MethodRanker.kt")
        self.assertIn("StartCommand.URL ->", ranker)
        self.assertIn("launched = true", ranker)
        for codice in ("'S'", "'N'", "'R'", "'B'", "'K'", "'L'"):
            self.assertIn(codice, ranker)
        self.assertNotIn("URL_PAGE", ranker)
        self.assertNotIn("StartMethod.URL", ranker)
        budget = sorgente("AttemptBudget.kt")
        self.assertIn("enum class StartCommand { PLAY, PLAY_PAUSE, LAUNCH, RESUME, SEARCH, URL }", budget)
        self.assertIn("val urls: Int = 0", budget)


class UiTest(unittest.TestCase):
    def setUp(self):
        self.main = layout("activity_main.xml")
        self.kt = sorgente("MainActivity.kt")
        self.testi = stringhe()

    def test_campo_dopo_checkbox_prima_compatibilita(self):
        ids = [
            el.get(f"{AND}id").removeprefix("@+id/")
            for el in self.main.iter()
            if el.get(f"{AND}id")
        ]
        self.assertLess(ids.index("notificationPlay"), ids.index("browserUrlLayout"))
        self.assertLess(ids.index("browserUrlLayout"), ids.index("browserUrlSave"))
        self.assertLess(ids.index("browserUrlDelete"), ids.index("compatTryButton"))
        layout_el = by_id(self.main, "browserUrlLayout")
        self.assertEqual(
            "@style/Widget.Material3.TextInputLayout.OutlinedBox",
            layout_el.get("style"),
        )
        self.assertEqual("@string/browser_url_hint", layout_el.get(f"{AND}hint"))
        self.assertEqual("true", layout_el.get(f"{APP}errorEnabled"))
        campo = by_id(self.main, "browserUrlInput")
        self.assertEqual("textUri", campo.get(f"{AND}inputType"))
        self.assertEqual("true", campo.get(f"{AND}singleLine"))
        self.assertEqual("actionDone", campo.get(f"{AND}imeOptions"))
        self.assertEqual("no", campo.get(f"{AND}importantForAutofill"))
        for view_id in ("browserUrlSave", "browserUrlDelete"):
            pulsante = by_id(self.main, view_id)
            self.assertGreaterEqual(float(pulsante.get(f"{AND}minHeight")[:-2]), 48)
        self.assertEqual("false", by_id(self.main, "browserUrlDelete").get(f"{AND}enabled"))
        self.assertEqual(
            "polite", by_id(self.main, "browserUrlStatus").get(f"{AND}accessibilityLiveRegion")
        )

    def test_testi_nota_conferma_errori(self):
        self.assertEqual("Pagina da aprire (facoltativa)", self.testi["browser_url_hint"])
        self.assertIn("Solo indirizzi https", self.testi["browser_url_note"])
        self.assertIn("radio web", self.testi["browser_url_note"])
        self.assertIn("senza pagina apre", self.testi["browser_url_note"].lower())
        self.assertEqual(
            "Aprire questa pagina automaticamente?",
            self.testi["browser_url_confirm_title"],
        )
        messaggio = self.testi["browser_url_confirm_message"]
        for atteso in (
            "sostituire o ricaricare la scheda", "perdere posizione",
            "musica potrebbe comunque non partire", "solo su questo telefono",
            "non finisce nel registro",
        ):
            self.assertIn(atteso, messaggio, atteso)
        self.assertEqual("Annulla", self.testi["browser_url_confirm_cancel"])
        self.assertEqual("Salva e attiva", self.testi["browser_url_confirm_save"])
        self.assertIn("Cancella pagina", self.testi["browser_url_error_empty"])
        self.assertIn("http", self.testi["browser_url_error_scheme"])
        self.assertEqual(
            "Nessuna musica: apro la pagina scelta in %1$s…",
            self.testi["status_opening_chosen_page"],
        )
        # Nessuna interpolazione di indirizzo/host nei testi di stato/registro.
        self.assertNotIn("%2$s", self.testi["status_opening_chosen_page"])

    def test_salvataggio_esplicito_conferma_cancellazione(self):
        salva = corpo(self.kt, "private fun saveBrowserUrl()")
        self.assertIn("UrlFallbackPolicy.validate(", salva)
        self.assertIn("normalized == browserUrlSaved", salva)
        self.assertIn("browser_url_confirm_title", salva)
        self.assertIn("browser_url_confirm_save", salva)
        self.assertIn("appOptionKey(prefs.selectedApp) == key", salva)
        self.assertIn("prefs.setBrowserUrl(key, normalized)", salva)
        self.assertNotIn("clearBrowserUrl", salva)
        cancella = corpo(self.kt, "private fun deleteBrowserUrl()")
        self.assertIn("prefs.clearBrowserUrl(key)", cancella)
        self.assertIn('browserUrlInput.setText("")', cancella)
        self.assertNotIn("Snackbar", cancella)
        self.assertNotIn("AlertDialog", cancella)

    def test_caricamento_chiave_predefinita_bozza_rotazione(self):
        refresh = corpo(self.kt, "private fun refreshBrowserUrl(")
        self.assertIn("prefs.browserUrl(it)", refresh)
        self.assertIn("browserUrlDelete.isEnabled = enabled && saved != null", refresh)
        self.assertIn("browser_url_status_unresolved", refresh)
        self.assertIn("pendingBrowserUrlDraftKey == key", refresh)
        self.assertIn("browserUrlDialog?.dismiss()", refresh)
        self.assertIn("getString(R.string.browser_url_cd, label)", refresh)
        self.assertIn("announceForAccessibility", self.kt)
        # Bozza solo nel bundle, mai nelle preferenze.
        self.assertIn("KEY_BROWSER_URL_DRAFT_KEY", self.kt)
        self.assertNotIn("browser_url_draft", sorgente("Prefs.kt"))
        opzioni = corpo(self.kt, "private fun refreshAppOptions()")
        self.assertIn("refreshBrowserUrl(key, urlLabel)", opzioni)


class CompatibilitaHomeRegistroTest(unittest.TestCase):
    def test_riga_u_query_solo_con_pagina_codici_chiusi(self):
        policy = sorgente("CompatibilityPolicy.kt")
        self.assertIn("URL_PAGE('U')", policy)
        self.assertIn("PAGINA_NON_IMPOSTATA", policy)
        self.assertIn("PAGINA_IMPOSTATA_GESTORE_DICHIARATO", policy)
        self.assertIn("PAGINA_IMPOSTATA_NESSUN_GESTORE", policy)
        controller = sorgente("MusicController.kt")
        probe = corpo(controller, "fun compatibilityProbe(")
        self.assertIn("urlPaginaScelta", probe)
        self.assertIn("browserUrlTargetPresent(pkg, it)", probe)
        activity = sorgente("CompatibilityActivity.kt")
        self.assertIn("prefs.browserUrl(optInKey)", activity)
        self.assertIn("CompatibilityMethod.URL_PAGE", activity)
        testi = stringhe()
        self.assertIn("pagina da aprire per Brave", testi["compat_brave_note"])
        self.assertIn("pagina non impostata", testi["compat_detail_url_page_not_set"])

    def test_home_sent_u_registro_cmd_u_try_invariato(self):
        home = sorgente("HomeReturnPolicy.kt")
        self.assertIn("URL -> \"SENT_U\"", home)
        log = sorgente("EventLog.kt")
        self.assertIn('"U" -> "apertura della pagina scelta"', log)
        self.assertIn('"SENT_U"', log)
        self.assertIn("SNRBKL", log)
        # Nessuna interpolazione URL/host in registro o stato del servizio.
        servizio = sorgente("MusicWatchdogService.kt")
        for vietato in ("$snapshot", "${snapshot}", "$url", "${url}"):
            self.assertNotIn(vietato, servizio, vietato)

    def test_picker_nessuna_annotazione_url(self):
        for nome in ("AppPickerDialog.kt", "CommandableAppsPolicy.kt", "AppSearchPolicy.kt"):
            testo = sorgente(nome)
            self.assertNotIn("browserUrl", testo, nome)
            self.assertNotIn("UrlFallback", testo, nome)


if __name__ == "__main__":
    unittest.main()
