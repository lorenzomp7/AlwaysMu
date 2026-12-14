"""Guardie sul pannello di scelta app con ricerca (Piano N° 63):
python3 -m unittest discover -s scripts

Verifica senza telefono di ciò che i test JVM non vedono: manifest e
risorse (layout del pannello, righe-sagoma, intestazioni, stringhe e
dimensioni), il pannello dal basso (aperto del tutto, caricamento in
background con risultato solo a pannello aperto, vecchia firma che chiama
la nuova) e i punti d'uso (campo «App da avviare», prima configurazione e pulsante app del
profilo). Le regole (normalizzazione, filtro, unione, sezioni) sono nei
test JVM AppSearchPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
ANDROID = "{http://schemas.android.com/apk/res/android}"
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


def layout(name: str):
    return ET.parse(RES / "layout" / name).getroot()


def per_id(root, view_id: str):
    for el in root.iter():
        if el.get(f"{ANDROID}id") == f"@+id/{view_id}":
            return el
    raise AssertionError(f"id {view_id} non trovato")


def valori(cartella: str, file: str, tag: str) -> dict:
    root = ET.parse(RES / cartella / file).getroot()
    return {el.get("name"): (el.text or "") for el in root.iter(tag)}


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("AppSearchPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertNotIn("import androidx", policy)
        self.assertNotIn("com.google.android.material", policy)
        self.assertIn("fun sections(", policy)


class PannelloTest(unittest.TestCase):
    def setUp(self):
        self.dialogo = sorgente("AppPickerDialog.kt")

    def test_due_firme_e_la_vecchia_chiama_la_nuova(self):
        self.assertEqual(2, self.dialogo.count("fun showAppPicker("))
        for pezzo in (
            "entries: List<AppPickerEntry>,",
            "checkedIndex: Int,",
            "loadEntries: () -> List<AppPickerEntry>,",
            "isChecked: (AppPickerEntry) -> Boolean,",
            "onPick: (AppPickerEntry) -> Unit,",
            "onCancel: () -> Unit,",
        ):
            self.assertIn(pezzo, self.dialogo)
        # Le due firme di showAppPicker più showMainAppPicker (voci 57 e 63).
        self.assertEqual(3, self.dialogo.count("): Dialog {"))
        self.assertIn("import android.app.Dialog", self.dialogo)
        self.assertIn("loadEntries = { entries },", self.dialogo)
        self.assertNotIn("androidx.appcompat.app.AlertDialog", self.dialogo)

    def test_pannello_dal_basso_aperto_del_tutto(self):
        self.assertIn("BottomSheetDialog(context)", self.dialogo)
        self.assertIn("dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED", self.dialogo)
        self.assertIn("dialog.behavior.skipCollapsed = true", self.dialogo)

    def test_caricamento_in_background_solo_a_pannello_aperto(self):
        self.assertIn("Executors.newSingleThreadExecutor()", self.dialogo)
        carica = self.dialogo[self.dialogo.index("appPickerExecutor.execute {"):]
        self.assertLess(carica.index("loadEntries()"), carica.index("main.post {"))
        # Chiusura da un flag atomico impostato al distacco della vista (non dal
        # listener di chiusura, che DevicesActivity sostituisce), Activity
        # distrutta compresa; mai isShowing dal thread del pannello.
        self.assertIn("val closed = AtomicBoolean(false)", self.dialogo)
        self.assertIn("onViewDetachedFromWindow", self.dialogo)
        self.assertIn("(context as? Activity)?.isDestroyed == true", self.dialogo)
        self.assertIn("if (gone()) return@post", carica)
        self.assertIn("if (closed.get()) return@execute", carica)
        self.assertNotIn("isShowing", self.dialogo)
        self.assertNotIn("setOnDismissListener", self.dialogo)
        # «Carico le app…» dopo show() e annuncio dell'elenco pronto.
        self.assertLess(
            self.dialogo.index("dialog.show()"),
            self.dialogo.index("loading.setText(R.string.app_picker_loading)"),
        )
        self.assertIn("R.string.app_picker_loaded, result.size", carica)
        # Le sagome spariscono solo all'arrivo dell'elenco.
        self.assertIn("skeleton.visibility = View.GONE", carica)
        self.assertIn("loading.visibility = View.GONE", carica)
        self.assertIn("list.emptyView = empty", carica)
        self.assertIn("loadAppIcon(pm, entry)", carica)
        self.assertIn("getApplicationIcon(pkg)", self.dialogo)

    def test_sezioni_con_intestazioni(self):
        self.assertIn("AppSearchPolicy.sections(entries, query, catalogKeys)", self.dialogo)
        self.assertIn("R.string.app_picker_section_catalog", self.dialogo)
        self.assertIn("R.string.app_picker_section_commandable", self.dialogo)
        self.assertIn("R.string.app_picker_section_other", self.dialogo)
        self.assertIn("ViewCompat.setAccessibilityHeading(header, true)", self.dialogo)
        # Intestazioni non selezionabili ma lette come intestazioni, non «disattivate».
        self.assertIn("header.accessibilityDelegate = SectionHeaderAccessibility", self.dialogo)
        self.assertIn("info.isEnabled = true", self.dialogo)
        self.assertIn("info.isHeading = true", self.dialogo)
        self.assertIn("isEnabled(position: Int): Boolean = rows.getOrNull(position) is AppPickerRow.Item", self.dialogo)

    def test_scelta_annulla_una_volta_sola(self):
        self.assertIn("list.choiceMode = ListView.CHOICE_MODE_SINGLE", self.dialogo)
        self.assertIn("picked = true", self.dialogo)
        self.assertIn("onPick(entry)", self.dialogo)
        self.assertIn("dialog.dismiss()", self.dialogo)
        self.assertIn("cancelButton.setOnClickListener { dialog.cancel() }", self.dialogo)
        self.assertIn("dialog.setOnCancelListener { cancelOnce() }", self.dialogo)
        annulla = corpo(self.dialogo, "fun cancelOnce()")
        self.assertIn("if (picked || cancelled) return", annulla)
        self.assertIn("cancelled = true", annulla)
        self.assertIn("onCancel()", annulla)

    def test_tastiera_chiusa_e_cerca_la_chiude(self):
        self.assertIn("SOFT_INPUT_STATE_HIDDEN", self.dialogo)
        self.assertIn("SOFT_INPUT_ADJUST_RESIZE", self.dialogo)
        self.assertNotIn("SOFT_INPUT_STATE_VISIBLE", self.dialogo)
        self.assertIn("EditorInfo.IME_ACTION_SEARCH", self.dialogo)
        self.assertIn("hideSoftInputFromWindow", self.dialogo)


class LayoutTest(unittest.TestCase):
    def test_layout_campo_elenco_vuoto(self):
        root = layout("dialog_app_picker.xml")
        campo_layout = per_id(root, "appPickerSearchLayout")
        self.assertEqual(
            "com.google.android.material.textfield.TextInputLayout", campo_layout.tag
        )
        self.assertEqual(
            "@style/Widget.Material3.TextInputLayout.OutlinedBox",
            campo_layout.get("style"),
        )
        self.assertEqual("@string/app_picker_search_hint", campo_layout.get(f"{ANDROID}hint"))
        self.assertEqual("clear_text", campo_layout.get(f"{APP}endIconMode"))
        self.assertEqual(
            "@string/app_picker_clear_search",
            campo_layout.get(f"{APP}endIconContentDescription"),
        )
        campo = per_id(root, "appPickerSearch")
        self.assertEqual("actionSearch", campo.get(f"{ANDROID}imeOptions"))
        elenco = per_id(root, "appPickerList")
        self.assertEqual("ListView", elenco.tag)
        vuoto = per_id(root, "appPickerEmpty")
        self.assertEqual("@string/app_picker_empty", vuoto.get(f"{ANDROID}text"))
        self.assertEqual("polite", vuoto.get(f"{ANDROID}accessibilityLiveRegion"))
        self.assertEqual("48dp", per_id(root, "appPickerCancel").get(f"{ANDROID}minHeight"))

    def test_sei_sagome_statiche_nascoste_e_caricamento_annunciato(self):
        root = layout("dialog_app_picker.xml")
        sagome = per_id(root, "appPickerSkeleton")
        self.assertEqual("noHideDescendants", sagome.get(f"{ANDROID}importantForAccessibility"))
        incluse = [el.get("layout") for el in sagome if el.tag == "include"]
        self.assertEqual(["@layout/item_app_picker_skeleton"] * 6, incluse)
        carico = per_id(root, "appPickerLoading")
        self.assertIsNone(carico.get(f"{ANDROID}text"))
        self.assertEqual("polite", carico.get(f"{ANDROID}accessibilityLiveRegion"))
        riga = layout("item_app_picker_skeleton.xml")
        self.assertEqual("no", riga.get(f"{ANDROID}importantForAccessibility"))
        blocchi = [el for el in riga.iter() if el.tag == "View"]
        self.assertEqual(2, len(blocchi))
        self.assertEqual("40dp", blocchi[0].get(f"{ANDROID}layout_width"))
        for el in blocchi:
            self.assertEqual("?attr/colorSurfaceVariant", el.get(f"{ANDROID}background"))
        testo = (RES / "layout" / "item_app_picker_skeleton.xml").read_text(encoding="utf-8")
        for animazione in ("animat", "shimmer", "Animat"):
            self.assertNotIn(animazione, testo)

    def test_riga_scelta_singola_senza_colori_hardcoded(self):
        for nome in ("item_app_picker.xml", "item_app_picker_header.xml"):
            root = layout(nome)
            self.assertEqual("48dp", root.get(f"{ANDROID}minHeight"), nome)
            testo = (RES / "layout" / nome).read_text(encoding="utf-8")
            self.assertNotIn("textColor", testo, nome)
            self.assertNotIn("#", testo.split("-->")[-1], nome)
        root = layout("item_app_picker.xml")
        self.assertEqual("CheckedTextView", root.tag)
        self.assertEqual("16sp", root.get(f"{ANDROID}textSize"))
        self.assertEqual("?android:attr/listChoiceIndicatorSingle", root.get(f"{ANDROID}checkMark"))

    def test_stringhe_e_dimens(self):
        stringhe = valori("values", "strings.xml", "string")
        self.assertEqual("Cerca app", stringhe["app_picker_search_hint"])
        self.assertEqual(
            "Nessuna app trovata: prova un altro nome.", stringhe["app_picker_empty"]
        )
        self.assertTrue(stringhe["app_picker_clear_search"])
        self.assertEqual("App del catalogo", stringhe["app_picker_section_catalog"])
        self.assertEqual("Comandabili senza aprirla", stringhe["app_picker_section_commandable"])
        self.assertEqual("Altre app", stringhe["app_picker_section_other"])
        self.assertEqual("Carico le app…", stringhe["app_picker_loading"])
        self.assertEqual("Elenco pronto: %1$d app", stringhe["app_picker_loaded"])
        self.assertEqual(
            "360dp", valori("values", "dimens.xml", "dimen")["app_picker_list_height"]
        )
        self.assertEqual(
            "200dp",
            valori("values-land", "dimens.xml", "dimen")["app_picker_list_height"],
        )
        testo = (RES / "layout" / "dialog_app_picker.xml").read_text(encoding="utf-8")
        self.assertIn("@dimen/app_picker_list_height", testo)


class PuntiDUsoTest(unittest.TestCase):
    def test_menu_principale_non_modificabile(self):
        root = layout("activity_main.xml")
        menu = per_id(root, "appMenu")
        self.assertEqual("none", menu.get(f"{ANDROID}inputType"))
        # Nessun campo di ricerca nella schermata principale.
        testo = (RES / "layout" / "activity_main.xml").read_text(encoding="utf-8")
        self.assertNotIn("app_picker", testo)

    def test_main_solo_altra_app(self):
        # Voci 57 e 63: il corpo che era in MainActivity.pickOtherApp sta in showMainAppPicker.
        dialogo = sorgente("AppPickerDialog.kt")
        self.assertEqual(1, dialogo.count("fun showMainAppPicker("))
        pick = dialogo[dialogo.index("fun showMainAppPicker("):]
        self.assertIn("app.installedPackage(packageManager)", pick)
        self.assertIn("AppPickerEntry(pkg, app.label, emptySearchOptIn = searchChosen)", pick)
        self.assertIn("Intent.CATEGORY_LAUNCHER", pick)
        self.assertIn(
            "AppSearchPolicy.mergeKnownAndInstalled(known, installed, context.packageName)", pick
        )
        # Annotazione comandabili all'apertura (Piano N° 42).
        self.assertIn("music.commandableEntries(", pick)
        self.assertIn("AppSearchPolicy.isSelectedMain(entry.key, selectedKey)", pick)
        # Piano N° 63: overload con caricamento in background; tutte le query e le
        # letture delle preferenze dentro loadEntries, nessun elenco pronto.
        self.assertNotIn("checkedIndex", pick)
        self.assertNotIn("entries = entries", pick)
        load = pick[pick.index("loadEntries = {"):pick.index("isChecked = {")]
        for query in (
            "prefs.selectedApp",
            "queryIntentActivities(",
            "loadLabel(packageManager)",
            "music.defaultMusicAppResolution()",
            "music.commandableEntries(",
            "EmptyResumePolicy.searchChosen(",
        ):
            self.assertIn(query, load)
        prima = pick[:pick.index("return showAppPicker(")]
        for query in ("queryIntentActivities", "commandableEntries", "EmptyResumePolicy.searchChosen"):
            self.assertNotIn(query, prima)
        self.assertIn("titleRes = R.string.other_app_title", pick)
        self.assertIn("AppSearchPolicy.musicAppFor(entry)", pick)
        # Chiamata dalla pagina principale e dalla prima configurazione, pannello
        # registrato e chiuso in onDestroy.
        main = sorgente("MainActivity.kt")
        self.assertEqual(0, main.count("showAppPicker("))
        self.assertEqual(1, main.count("showMainAppPicker("))
        pick_main = corpo(main, "private fun pickApp()")
        self.assertIn("openDialogs += dialog", pick_main)
        self.assertIn("restartIfRunning()", pick_main)
        self.assertIn("refreshAppList()", pick_main)
        self.assertIn("onCancel = { refreshAppList() }", pick_main)
        destroy = corpo(main, "override fun onDestroy()")
        self.assertIn("openDialogs.toList().forEach { it.dismiss() }", destroy)
        first_run = sorgente("FirstRunActivity.kt")
        self.assertEqual(1, first_run.count("showMainAppPicker("))
        self.assertIn("openDialogs += dialog", corpo(first_run, "private fun pickApp()"))

    def test_dispositivi_solo_scelte_profilo(self):
        devices = sorgente("DevicesActivity.kt")
        self.assertEqual(1, devices.count("showAppPicker("))
        edit = corpo(devices, "private fun editProfile(row: DeviceRow)")
        self.assertIn(
            "val choices = DeviceRows.appChoices(installed, prefs.selectedApp.key, start.appKey)",
            edit,
        )
        self.assertIn("choices.map { choice ->", edit)
        self.assertIn("defaultMusicAppEntry(", edit)
        self.assertIn("music.commandableEntries(", edit)
        # Elenco caricato in background (Piano N° 63): query nella lambda.
        carica = edit[edit.index("loadEntries = {"):edit.index("isChecked = {")]
        for query in ("MusicApp.KNOWN.filter { it.isInstalled(packageManager) }",
                      "music.defaultMusicAppResolution()", "music.commandableEntries("):
            self.assertIn(query, carica)
        self.assertIn("isChecked = { it.key == checkedKey }", edit)
        self.assertIn("titleRes = R.string.section_app", edit)
        self.assertIn("chosenApp = entry.key", edit)
        self.assertIn("showApp()", edit)
        # Nessuna «Altra app…» per dispositivo e dialogo registrato.
        self.assertNotIn("other_app", edit)
        self.assertNotIn("mergeKnownAndInstalled", devices)
        self.assertIn("openDialogs += dialog", edit)
        self.assertIn("dialog.setOnDismissListener { openDialogs.remove(it) }", edit)

    def test_file_intatti_senza_picker(self):
        for nome in ("MusicApp.kt", "Prefs.kt", "DeviceRows.kt", "FirstRunPolicy.kt"):
            self.assertNotIn("AppPicker", sorgente(nome), nome)
            self.assertNotIn("AppSearchPolicy", sorgente(nome), nome)


if __name__ == "__main__":
    unittest.main()
