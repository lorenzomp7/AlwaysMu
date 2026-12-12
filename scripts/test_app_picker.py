"""Guardie sul dialogo di scelta app con ricerca (Piano N° 63):
python3 -m unittest discover -s scripts

Verifica senza telefono: ricerca solo nel dialogo condiviso (menù
principale non modificabile e prima configurazione intatti), policy pura
(normalizzazione, filtro AND, unione con deduplica ed esclusione di
AlwaysMu), dialogo (campo con cancella, elenco a scelta singola, vuoto
annunciato, spunta che segue il filtro, annulla una volta sola e mai dopo
la scelta, tastiera chiusa all'apertura) e i due soli punti d'uso
(«Altra app…» e pulsante app del profilo, senza «Altra app…» per
dispositivo). La logica è nei test JVM AppSearchPolicyTest.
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
    def setUp(self):
        self.policy = sorgente("AppSearchPolicy.kt")

    def test_policy_pura_senza_android(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("import androidx", self.policy)
        self.assertNotIn("com.google.android.material", self.policy)
        self.assertIn("data class AppPickerEntry(", self.policy)
        self.assertIn("val key: String?,", self.policy)
        self.assertIn("val label: String,", self.policy)
        # Capacità annotate all'apertura (Piano N° 42), mai cercate.
        self.assertIn("val capabilities: List<CommandCapability> = emptyList()", self.policy)

    def test_normalize(self):
        normalize = corpo(self.policy, "fun normalize(text: String): String")
        self.assertIn("trim()", normalize)
        self.assertIn("lowercase(Locale.ROOT)", normalize)
        self.assertIn("Normalizer.Form.NFD", normalize)
        self.assertIn(r'Regex("\\p{Mn}+")', self.policy)
        self.assertIn(r'Regex("\\s+")', self.policy)

    def test_filter_and_sottostringa(self):
        filtro = corpo(self.policy, "fun filter(entries: List<AppPickerEntry>, query: String)")
        self.assertIn("if (normalizedQuery.isEmpty()) return entries.toList()", filtro)
        self.assertIn("tokens.all { token -> token in label }", filtro)
        self.assertIn("normalize(entry.label)", filtro)

    def test_merge_dedupe_esclusione_ordine(self):
        merge = corpo(self.policy, "fun mergeKnownAndInstalled(")
        self.assertIn("for (entry in known + installed)", merge)
        self.assertIn("pkg == ownPackage || pkg in byPackage", merge)
        self.assertIn("compareBy<AppPickerEntry> { normalize(it.label) }", merge)
        self.assertIn(".thenBy { it.label }", merge)
        self.assertIn(".thenBy { it.key.orEmpty() }", merge)


class DialogoTest(unittest.TestCase):
    def setUp(self):
        self.dialogo = sorgente("AppPickerDialog.kt")

    def test_firma_condivisa(self):
        for pezzo in (
            "fun showAppPicker(",
            "context: Context,",
            "@StringRes titleRes: Int,",
            "entries: List<AppPickerEntry>,",
            "checkedIndex: Int,",
            "onPick: (AppPickerEntry) -> Unit,",
            "onCancel: () -> Unit,",
            "): AlertDialog {",
        ):
            self.assertIn(pezzo, self.dialogo)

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

    def test_riga_scelta_singola_senza_colori_hardcoded(self):
        root = layout("item_app_picker.xml")
        self.assertEqual("CheckedTextView", root.tag)
        self.assertEqual("48dp", root.get(f"{ANDROID}minHeight"))
        self.assertEqual("16sp", root.get(f"{ANDROID}textSize"))
        self.assertEqual("?android:attr/listChoiceIndicatorSingle", root.get(f"{ANDROID}checkMark"))
        testo = (RES / "layout" / "item_app_picker.xml").read_text(encoding="utf-8")
        self.assertNotIn("textColor", testo)
        self.assertNotIn("#", testo.split("-->")[-1])

    def test_stringhe_e_dimens(self):
        stringhe = valori("values", "strings.xml", "string")
        self.assertEqual("Cerca app", stringhe["app_picker_search_hint"])
        self.assertEqual(
            "Nessuna app corrisponde alla ricerca.", stringhe["app_picker_empty"]
        )
        self.assertTrue(stringhe["app_picker_clear_search"])
        self.assertEqual(
            "360dp", valori("values", "dimens.xml", "dimen")["app_picker_list_height"]
        )
        self.assertEqual(
            "200dp",
            valori("values-land", "dimens.xml", "dimen")["app_picker_list_height"],
        )
        testo = (RES / "layout" / "dialog_app_picker.xml").read_text(encoding="utf-8")
        self.assertIn("@dimen/app_picker_list_height", testo)

    def test_filtro_spunta_e_vuoto(self):
        self.assertIn("list.choiceMode = ListView.CHOICE_MODE_SINGLE", self.dialogo)
        self.assertIn("list.emptyView = empty", self.dialogo)
        self.assertIn("addTextChangedListener", self.dialogo)
        self.assertIn("AppSearchPolicy.filter(entries,", self.dialogo)
        self.assertIn("visible.clear()", self.dialogo)
        self.assertIn("visible.addAll(filtered)", self.dialogo)
        self.assertIn("adapter.notifyDataSetChanged()", self.dialogo)
        self.assertIn("list.setItemChecked(checkedVisible, true)", self.dialogo)
        self.assertIn("list.clearChoices()", self.dialogo)
        # Un solo adapter per tutta la vita del dialogo.
        self.assertEqual(1, self.dialogo.count("ArrayAdapter<AppPickerEntry>"))
        self.assertEqual(1, self.dialogo.count("list.adapter = adapter"))

    def test_scelta_annulla_una_volta_sola(self):
        self.assertIn("setOnItemClickListener", self.dialogo)
        self.assertIn("picked = true", self.dialogo)
        self.assertIn("onPick(entry)", self.dialogo)
        self.assertIn("dialog.dismiss()", self.dialogo)
        self.assertIn("setNegativeButton(android.R.string.cancel)", self.dialogo)
        self.assertIn("setOnCancelListener { cancelOnce() }", self.dialogo)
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


class PuntiDUsoTest(unittest.TestCase):
    def test_menu_principale_non_modificabile(self):
        root = layout("activity_main.xml")
        menu = per_id(root, "appMenu")
        self.assertEqual("none", menu.get(f"{ANDROID}inputType"))
        # Nessun campo di ricerca nella schermata principale.
        testo = (RES / "layout" / "activity_main.xml").read_text(encoding="utf-8")
        self.assertNotIn("app_picker", testo)

    def test_main_solo_altra_app(self):
        main = sorgente("MainActivity.kt")
        self.assertEqual(1, main.count("showAppPicker("))
        pick = corpo(main, "private fun pickOtherApp()")
        self.assertIn("app.installedPackage(packageManager)", pick)
        self.assertIn("AppPickerEntry(pkg, app.label, emptySearchOptIn = prefs.playFromSearch(app.key))", pick)
        self.assertIn("Intent.CATEGORY_LAUNCHER", pick)
        self.assertIn(
            "AppSearchPolicy.mergeKnownAndInstalled(known, installed, packageName)", pick
        )
        # Annotazione comandabili all'apertura (Piano N° 42).
        self.assertIn("music.commandableEntries(", pick)
        self.assertIn("key == selected.key", pick)
        self.assertIn("MusicApp.findKnown(key)?.key == selected.key", pick)
        self.assertIn("titleRes = R.string.other_app_title", pick)
        self.assertIn("MusicApp.findKnown(pkg) ?: MusicApp(entry.label, listOf(pkg))", pick)
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(pkg)", pick)
        self.assertIn("restartIfRunning()", pick)
        self.assertIn("refreshAppList()", pick)
        self.assertIn("onFirstRunAppChosen()", pick)
        self.assertIn("onCancel = { refreshAppList() }", pick)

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
        self.assertIn("entries = entries,", edit)
        self.assertIn("checkedIndex = entries.indexOfFirst { it.key == chosenApp }", edit)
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
