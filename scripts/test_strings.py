"""Guardie di scrittura UI (Piano N° 61): python3 -m unittest discover -s scripts

Regole verificabili di docs/testi.md: etichette di 2-5 parole
(regola 1, eccezioni motivate), niente spiegazioni tra parentesi (regola 2, allowlist motivata
dei formati tecnici), niente simboli da leggere ● ○ ⚠ ✓ ⋮ (regola 5), niente
«ogni 30 secondi» (voce 34, assorbita dalla 61). Più le
tipografiche: niente «...» né virgolette dritte nei valori, placeholder
posizionali validi, niente spazi iniziali, finali, doppi o anomali (tab,
NBSP), intervalli con lineetta (–) anche tra placeholder, unità spaziate. Tono, genere, terminologia e punto finale
restano decisioni di Lorenzo: qui non si guardano.

L'allowlist dei setStatus hardcoded è decrescente: un nuovo setStatus("...")
fa fallire il test, e quando uno esistente passa in strings.xml va tolto
dall'allowlist (una voce rimasta senza riscontro fa fallire il test). Il
confronto è sulle occorrenze, non sull'insieme: due testi uguali contano due
volte. I commenti Kotlin (// e /* */) sono esclusi dalla scansione, anche
tra il nome e la parentesi; restano fuori le raw string (\"\"\"...\"\"\") e le
concatenazioni, che la guardia non vede.
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
STRINGS = ROOT / "app" / "src" / "main" / "res" / "values" / "strings.xml"
LAYOUTS = ROOT / "app" / "src" / "main" / "res" / "layout"
SHORTCUTS = ROOT / "app" / "src" / "main" / "res" / "xml" / "shortcuts.xml"
SOURCES = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"
SERVICE_KT = (
    ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"
    / "MusicWatchdogService.kt"
)

# Testi di stato scritti nel Kotlin di MusicWatchdogService (docs/testi.md):
# tutti spostati in strings.xml, allowlist vuota. Non aggiungere voci. Lista,
# non insieme: le occorrenze duplicate contano.
SET_STATUS_HARDCODED = []

# Regola 2 (docs/testi.md): niente spiegazioni tra parentesi. Restano solo
# formati tecnici composti in codice, dove le parentesi non spiegano nulla:
# nome del dispositivo con tipo d'uscita e ultimi caratteri dell'indirizzo
# (Piano N° 10 e 25), letti come etichetta unica nella schermata Dispositivi.
PARENTESI_AMMESSE = {
    "device_label_addr",
    "device_label_kind",
    "device_label_kind_addr",
}
# Regola 1: etichetta di un pulsante, casella, interruttore o scelta.
PAROLE_MIN_ETICHETTA = 2
PAROLE_MAX_ETICHETTA = 5
# Eccezioni alla regola 1: etichette di una parola scritte alla lettera nell'Excel di un'altra
# voce (nome → (voce, testo atteso)). Il testo è fissato qui: cambiarlo in strings.xml fa
# fallire il test. Le altre etichette imposte hanno già 2 o più parole o non sono lette
# come etichetta dalla guardia (chip creati in codice, canali, titoli) e le fissano:
# StringheImposteTest (ask_play, ask_skip, ask_open, device_ask_auto, device_ask_ask,
# interval_custom, device_empty_nothing, devices_title, status_wait_output,
# channel_launch_fallback_name), test_first_run.py (first_run_later, first_run_start),
# test_snackbars.py (snackbar_app_not_responding), test_manifest.py (suffisso di
# status_session_error, «errore dell'app»).
ETICHETTE_IMPOSTE_EXCEL = {
    "snackbar_undo": (60, "Annulla"),
    "snackbar_retry": (60, "Riprova"),
    "perm_grant": (56, "Concedi"),
    "section_service_advanced": (59, "Avanzate"),
    "log_copy": (7, "Copia"),
    "log_share": (7, "Condividi"),
    "shortcut_ferma": (64, "Ferma"),
    "section_devices": (10, "Dispositivi"),
}
# Etichette imposte alla lettera dall'Excel che superano il massimo di parole (nome → (voce, testo)).
ETICHETTE_LUNGHE_IMPOSTE = {"launch_bridge": (38, "Accendi lo schermo per aprire l'app")}
# Simboli o abbreviazioni usati come testo di un widget: il layout deve dare un
# contentDescription completo (regola 5).
GLIFI_DESCRITTI = {
    "interval_minus", "interval_plus",
    "quiet_day_short_mon", "quiet_day_short_tue", "quiet_day_short_wed",
    "quiet_day_short_thu", "quiet_day_short_fri", "quiet_day_short_sat",
    "quiet_day_short_sun",
}
WIDGET_ETICHETTA = {
    "Button", "MaterialButton", "CheckBox", "MaterialCheckBox", "SwitchMaterial",
    "MaterialSwitch", "RadioButton", "MaterialRadioButton", "Chip",
}
CHIAMATE_PULSANTE = re.compile(
    r"\b(?:setPositiveButton|setNegativeButton|setNeutralButton|setAction|addAction)\b"
)


PLACEHOLDER = re.compile(r"%(?:%|(\d+)\$([sd]))")
# Estremo di intervallo: numero, orario HH:mm o placeholder posizionale.
LEFT_TOKEN = re.compile(r"(?:%\d+\$[sd]|\d+(?::\d{2})?)$")
RIGHT_TOKEN = re.compile(r"(?:%\d+\$[sd]|\d+(?::\d{2})?)")
# Whitespace anomalo in una stringa UI: tab, NBSP e altri spazi Unicode.
ODD_WHITESPACE = re.compile("[\t\u00a0\u2000-\u200a\u202f\u205f\u3000]")
# Simboli che TalkBack legge male o salta (Piano N° 61): lo stato va a parole
# («Attivo · …») o con un'icona con contentDescription, mai nel testo.
SIMBOLI_VIETATI = "●○⚠✓⋮"


def unescape(value: str) -> str:
    """Escape Android \\' \\" \\n \\t \\\\ risolti in una scansione sola.

    L'ordine conta: «\\\\n» nel file è backslash + n letterali, non un
    newline; sostituire \\n prima di \\\\ lo leggerebbe male.
    """
    escapes = {"n": "\n", "t": "\t", "'": "'", '"': '"', "\\": "\\"}
    out = []
    i = 0
    while i < len(value):
        if value[i] == "\\" and i + 1 < len(value) and value[i + 1] in escapes:
            out.append(escapes[value[i + 1]])
            i += 2
        else:
            out.append(value[i])
            i += 1
    return "".join(out)


def valori_da_xml(testo: str) -> dict[str, str]:
    """Nome → valore come lo legge Android. Nome duplicato: ValueError
    esplicito, non un assert (con -O gli assert spariscono)."""
    root = ET.fromstring(testo)
    out = {}
    for el in root.findall("string"):
        name = el.get("name")
        if name in out:
            raise ValueError(f"nome duplicato: {name}")
        out[name] = unescape("".join(el.itertext()))
    return out


def strings() -> dict[str, str]:
    return valori_da_xml(STRINGS.read_text(encoding="utf-8"))


def problemi_spazi(value: str) -> list[str]:
    problemi = []
    if value != value.strip():
        problemi.append("spazio iniziale o finale")
    if "  " in value:
        problemi.append("doppio spazio")
    if ODD_WHITESPACE.search(value):
        problemi.append("whitespace anomalo (tab o NBSP)")
    if re.search(r" [.,;:?!)»]", value):
        problemi.append("spazio prima della punteggiatura")
    # «Ciao …» no; «, …%3$s» (device_label_kind_addr) sì: lì i … indicano
    # l'indirizzo troncato dopo la virgola, non una reticenza staccata.
    if re.search(r"[0-9A-Za-zÀ-ÖØ-öø-ÿ] …", value):
        problemi.append("spazio prima di …")
    if re.search(r"[(«] ", value):
        problemi.append("spazio dopo ( o «")
    return problemi


def simboli_vietati(value: str) -> list[str]:
    """Simboli di stato nel testo (● ○ ⚠ ✓), anche con varianti emoji."""
    return [c for c in value if c in SIMBOLI_VIETATI]


def problemi_intervalli(value: str) -> list[str]:
    """Ogni trattino tra due estremi (cifre, orari, placeholder) è un
    intervallo: lineetta –, spaziata tra numeri/placeholder («10 – 3600»,
    «%1$d – %2$d»), attaccata tra orari («23:00–07:00»). Scansione di ogni
    trattino, non findall: in «10 – 20–30» il secondo trattino non deve
    sfuggire perché il primo match ha consumato il 20."""
    problemi = []
    for i, char in enumerate(value):
        if char not in "-—–":
            continue
        left = value[:i].rstrip(" ")
        right = value[i + 1:].lstrip(" ")
        left_match = LEFT_TOKEN.search(left)
        right_match = RIGHT_TOKEN.match(right)
        if not left_match or not right_match:
            continue
        before = i - len(left)
        after = len(value[i + 1:]) - len(right)
        if char != "–":
            problemi.append(f"intervallo con {char!r} invece di –: {value!r}")
        if ":" in left_match.group() or ":" in right_match.group():
            if (before, after) != (0, 0):
                problemi.append(f"intervallo tra orari con spazi: {value!r}")
        elif (before, after) != (1, 1):
            problemi.append(f"intervallo senza uno spazio per parte: {value!r}")
    return problemi


def problemi_unita(value: str) -> list[str]:
    """«15 min», «%1$d s»: unità separata da numero o placeholder; la
    percentuale invece è attaccata («%1$d%%», mai «%1$d %%»)."""
    problemi = []
    if re.search(r"\d(?:ms|min|s|h)\b", value):
        problemi.append(f"unità attaccata al numero: {value!r}")
    if re.search(r"%\d+\$[sd](?:ms|min|s|h)\b", value):
        problemi.append(f"unità attaccata al placeholder: {value!r}")
    if " %%" in value:
        problemi.append(f"percentuale staccata: {value!r}")
    return problemi


def parentesi(value: str) -> bool:
    return "(" in value or ")" in value


def parole(value: str) -> int:
    return len(value.split())


def etichette_pulsanti() -> set[str]:
    """Nomi delle stringhe usate come etichetta di un pulsante: testo dei
    widget nei layout (e titoli di sezione, stile SectionTitle), stringhe passate ai pulsanti di dialoghi, snackbar e
    notifiche nel Kotlin (stessa riga della chiamata) ed etichette delle
    scorciatoie. Le etichette composte in codice («App: %1$s») restano fuori."""
    android = "{http://schemas.android.com/apk/res/android}"
    nomi = set()
    for layout in LAYOUTS.glob("*.xml"):
        for el in ET.parse(layout).iter():
            titolo = el.get("style") == "@style/SectionTitle"
            if el.tag.split(".")[-1] not in WIDGET_ETICHETTA and not titolo:
                continue
            testo = el.get(android + "text") or ""
            if testo.startswith("@string/"):
                nomi.add(testo[len("@string/"):])
    for sorgente in SOURCES.glob("*.kt"):
        for riga in senza_commenti(sorgente.read_text(encoding="utf-8")).splitlines():
            if CHIAMATE_PULSANTE.search(riga):
                nomi.update(re.findall(r"R\.string\.(\w+)", riga))
            # Azioni delle snackbar (UiNotices): «SnackbarActionKind.X -> R.string.y».
            nomi.update(re.findall(r"SnackbarActionKind\.\w+\s*->\s*R\.string\.(\w+)", riga))
    # Scorciatoie del launcher: etichette brevi e lunghe.
    for el in ET.parse(SHORTCUTS).iter():
        for attr in ("shortcutShortLabel", "shortcutLongLabel"):
            testo = el.get(android + attr) or ""
            if testo.startswith("@string/"):
                nomi.add(testo[len("@string/"):])
    return nomi


def glifi_senza_descrizione() -> list[str]:
    """Nomi di GLIFI_DESCRITTI usati come testo di un widget senza contentDescription."""
    android = "{http://schemas.android.com/apk/res/android}"
    usati = set()
    senza = []
    for layout in LAYOUTS.glob("*.xml"):
        for el in ET.parse(layout).iter():
            testo = el.get(android + "text") or ""
            nome = testo[len("@string/"):] if testo.startswith("@string/") else ""
            if nome in GLIFI_DESCRITTI:
                usati.add(nome)
                if not el.get(android + "contentDescription"):
                    senza.append(f"{layout.name}: {nome}")
    senza += [f"non usato in nessun layout: {n}" for n in sorted(GLIFI_DESCRITTI - usati)]
    return senza


def senza_commenti(source: str) -> str:
    """Sorgente Kotlin senza commenti // e /* */, stringhe rispettate
    (un // dentro \"...\" resta). I commenti diventano uno spazio, così
    anche setStatus /* nota */ (\"...\") si riconosce."""
    out = []
    i = 0
    while i < len(source):
        if source.startswith("//", i):
            end = source.find("\n", i)
            i = len(source) if end == -1 else end
            out.append(" ")
        elif source.startswith("/*", i):
            end = source.find("*/", i + 2)
            i = len(source) if end == -1 else end + 2
            out.append(" ")
        elif source[i] == '"':
            j = i + 1
            while j < len(source) and source[j] != '"':
                j += 2 if source[j] == "\\" else 1
            out.append(source[i:j + 1])
            i = j + 1
        else:
            out.append(source[i])
            i += 1
    return "".join(out)


def set_status_hardcoded(source: str) -> list[str]:
    """Letterali di setStatus(\"...\") in ordine, duplicati compresi.
    Spazi tra nome e parentesi tollerati, commenti esclusi."""
    pulito = senza_commenti(source)
    return [
        literal.replace('\\"', '"')
        for literal in re.findall(
            r'\bsetStatus\s*\(\s*"((?:[^"\\]|\\.)*)"', pulito
        )
    ]


class ValoriTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.values = strings()

    def test_valori_non_vuoti(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertTrue(value.strip(), "valore vuoto")

    def test_niente_tre_punti_ne_virgolette_dritte(self):
        # Reticenza: … (U+2026). Citazioni: «…», mai "…" (l'apostrofo dritto
        # di l'app resta: è la convenzione maggioritaria, non una citazione).
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertNotIn("...", value)
                self.assertNotIn('"', value)

    def test_niente_simboli_da_leggere(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertEqual(simboli_vietati(value), [])

    def test_niente_spiegazioni_tra_parentesi(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                if name in PARENTESI_AMMESSE:
                    continue
                self.assertFalse(parentesi(value), value)

    def test_allowlist_parentesi_senza_voci_morte(self):
        for name in PARENTESI_AMMESSE:
            with self.subTest(name=name):
                self.assertIn(name, self.values)
                self.assertTrue(parentesi(self.values[name]))

    def test_etichette_da_due_a_cinque_parole(self):
        nomi = etichette_pulsanti()
        self.assertIn("section_diag", nomi)  # sonda: i titoli di sezione sono letti
        self.assertIn("check_now", nomi)  # sonda: il layout è letto
        self.assertIn("snackbar_undo", nomi)  # sonda: il Kotlin è letto
        self.assertIn("shortcut_controlla_ora_long", nomi)  # sonda: le scorciatoie
        for name in sorted(nomi):
            with self.subTest(name=name):
                if name in ETICHETTE_LUNGHE_IMPOSTE:
                    continue
                self.assertLessEqual(parole(self.values[name]), PAROLE_MAX_ETICHETTA,
                                     self.values[name])

    def test_etichette_almeno_due_parole(self):
        # Regola 1: minimo 2 parole, salvo i testi imposti dall'Excel di altre voci
        # e i simboli con contentDescription (stessa lista dei test sopra).
        for name in sorted(etichette_pulsanti()):
            with self.subTest(name=name):
                if name in ETICHETTE_IMPOSTE_EXCEL or name in GLIFI_DESCRITTI:
                    continue
                self.assertGreaterEqual(parole(self.values[name]), PAROLE_MIN_ETICHETTA,
                                        self.values[name])

    def test_eccezioni_senza_voci_morte(self):
        nomi = etichette_pulsanti()
        for name, (voce, testo) in ETICHETTE_IMPOSTE_EXCEL.items():
            with self.subTest(name=name):
                self.assertIn(name, self.values)
                self.assertEqual(self.values[name], testo, f"testo imposto dalla voce {voce}")
                self.assertIn(name, nomi, "voce inerte: la guardia non la legge come etichetta")
                self.assertLess(parole(testo), PAROLE_MIN_ETICHETTA, "ha già 2 parole: togliere")

    def test_etichette_lunghe_imposte(self):
        nomi = etichette_pulsanti()
        for name, (voce, testo) in ETICHETTE_LUNGHE_IMPOSTE.items():
            with self.subTest(name=name):
                self.assertEqual(self.values[name], testo, f"testo imposto dalla voce {voce}")
                self.assertIn(name, nomi, "voce inerte: la guardia non la legge come etichetta")
                self.assertGreater(parole(testo), PAROLE_MAX_ETICHETTA, "rientra nel massimo: togliere")

    def test_simboli_con_contentdescription(self):
        self.assertEqual(glifi_senza_descrizione(), [])

    def test_niente_ogni_30_secondi(self):
        # Voce 34, assorbita dalla 61: il controllo non è «ogni 30 secondi».
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertNotIn("ogni 30 secondi", value.lower())
        with self.subTest(file="README.md"):
            self.assertNotIn("ogni 30 secondi", (ROOT / "README.md").read_text(encoding="utf-8").lower())

    def test_niente_spazi_iniziali_finali_o_doppi(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertEqual(problemi_spazi(value), [])

    def test_placeholder_posizionali_validi(self):
        # Solo %% e %N$s / %N$d, indici contigui da 1, stesso indice sempre
        # con lo stesso tipo: un % nudo o %s senza indice rompe a runtime.
        for name, value in self.values.items():
            with self.subTest(name=name):
                kinds = {}
                rest = PLACEHOLDER.sub(
                    lambda m: kinds.setdefault(m.group(1), m.group(2)) or "", value
                )
                self.assertNotIn("%", rest, "placeholder non valido")
                used = {int(i): k for i, k in kinds.items() if i is not None}
                self.assertEqual(sorted(used), list(range(1, len(used) + 1)))
                for match in PLACEHOLDER.finditer(value):
                    if match.group(1) is not None:
                        self.assertEqual(used[int(match.group(1))], match.group(2))


class NumeriTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.values = strings()

    def test_intervalli_con_lineetta(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertEqual(problemi_intervalli(value), [])

    def test_unita_spaziate_e_percentuale_attaccata(self):
        for name, value in self.values.items():
            with self.subTest(name=name):
                self.assertEqual(problemi_unita(value), [])


class HardcodedTest(unittest.TestCase):
    def test_set_status_hardcoded_solo_allowlist_decrescente(self):
        source = SERVICE_KT.read_text(encoding="utf-8")
        self.assertEqual(
            sorted(set_status_hardcoded(source)),
            sorted(SET_STATUS_HARDCODED),
            "nuovo setStatus hardcoded (mettilo in strings.xml) o voce "
            "dell'allowlist da togliere perché risolta",
        )


    def test_nessun_set_status_hardcoded_nelle_classi_spostate(self):
        # Le classi tolte dal servizio (Piano N° 69, passi 6.3-6.5) non devono riportare
        # testi di stato scritti nel codice: i testi arrivano dall'host o da strings.xml.
        for nome in ("QuietAndSnoozeAlarms.kt", "AskOnConnectFlow.kt", "ServiceNotifier.kt"):
            percorso = SOURCES / nome
            if not percorso.exists():
                continue
            with self.subTest(file=nome):
                self.assertEqual(set_status_hardcoded(percorso.read_text(encoding="utf-8")), [])


class SondeTest(unittest.TestCase):
    """Casi che le guardie devono respingere (prima passavano) e casi
    limite che devono restare validi."""

    def test_intervalli_concatenati_e_placeholder(self):
        for cattivo in (
            "10 – 20–30",       # secondo trattino consumato dal primo match
            "10-20",
            "10 — 20",
            "10–20",
            "23:00 – 07:00",    # orari: niente spazi
            "%1$d-%2$d",
            "%1$d –%2$d",
            "%1$d– %2$d",
            "%1$d - %2$d",
            "10 – %1$d–30",
        ):
            with self.subTest(value=cattivo):
                self.assertNotEqual(problemi_intervalli(cattivo), [])
        for buono in (
            "10 – 3600",
            "23:00–07:00",
            "%1$d – %2$d",
            "0 – %1$d",
            "lun–ven",          # non numerico: fuori dalla guardia
            "Piano N° 61",
        ):
            with self.subTest(value=buono):
                self.assertEqual(problemi_intervalli(buono), [])

    def test_unita_dopo_placeholder(self):
        for cattivo in ("%1$smin", "%1$dmin", "%1$ds", "15min", "%1$d %%"):
            with self.subTest(value=cattivo):
                self.assertNotEqual(problemi_unita(cattivo), [])
        for buono in ("%1$s min", "%1$d s", "15 min", "%1$d%%", "%1$s secondi"):
            with self.subTest(value=buono):
                self.assertEqual(problemi_unita(buono), [])

    def test_spazi_anomali(self):
        for cattivo in (
            "Ciao …",
            "Ciao\tmondo",
            "Ciao\u00a0mondo",
            "Ciao\u00a0\u00a0mondo",
            "Ciao  mondo",
            "Ciao .",
            " Ciao",
        ):
            with self.subTest(value=cattivo):
                self.assertNotEqual(problemi_spazi(cattivo), [])
        for buono in (
            "Ciao…",
            "%1$s (%2$s, …%3$s)",   # forma reale di device_label_kind_addr
            "%1$s (…%2$s)",
            "Nessuna musica: apro %1$s…",
        ):
            with self.subTest(value=buono):
                self.assertEqual(problemi_spazi(buono), [])

    def test_set_status_spazi_commenti_duplicati(self):
        source = (
            'setStatus ("nuovo")\n'
            'setStatus /* nota */ ("con commento")\n'
            'setStatus // nota\n("a capo")\n'
            '// setStatus("commentato")\n'
            'val x = 1 // setStatus("in coda")\n'
            '/* setStatus("blocco") */\n'
            'setStatus("doppio")\nsetStatus("doppio")\n'
            'setStatus(getString(R.string.status_in_call))\n'
            'val url = "https://esempio" ; setStatus("dopo stringa")\n'
        )
        self.assertEqual(
            set_status_hardcoded(source),
            ["nuovo", "con commento", "a capo", "doppio", "doppio",
             "dopo stringa"],
        )

    def test_simboli_vietati(self):
        for cattivo in ("● Attivo", "○ Fermo\n%1$s", "⚠ audio", "Fatto ✓", "\u26a0\ufe0f"):
            with self.subTest(value=cattivo):
                self.assertNotEqual(simboli_vietati(cattivo), [])
        for buono in ("Attivo · %1$s", "Fermo · %1$s", "Piano N° 61", "…"):
            with self.subTest(value=buono):
                self.assertEqual(simboli_vietati(buono), [])

    def test_parentesi_e_parole(self):
        self.assertTrue(parentesi("Volume (spento: solo all'avvio)"))
        self.assertFalse(parentesi("Volume sempre"))
        self.assertEqual(parole("Apri l'app prima di play"), 5)
        self.assertEqual(simboli_vietati("tocca ⋮ in alto"), ["⋮"])

    def test_unescape_e_nomi_duplicati(self):
        # \\n nel file: backslash + n letterali, non newline.
        valori = valori_da_xml(
            r'<resources><string name="a">x\\ny</string>'
            r'<string name="b">x\ny</string>'
            "<string name=\"c\">l\\'app</string></resources>"
        )
        self.assertEqual(valori, {"a": r"x\ny", "b": "x\ny", "c": "l'app"})
        with self.assertRaises(ValueError):
            valori_da_xml(
                '<resources><string name="a">x</string>'
                '<string name="a">y</string></resources>'
            )


if __name__ == "__main__":
    unittest.main()
