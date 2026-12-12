"""Guardie sul Baseline Profile manuale (Piano N° 65): python3 -m unittest discover -s scripts

Il profilo in app/src/main/baseline-prof.txt è curato a mano, non misurato:
queste guardie tengono la sintassi HRF (Human Readable Format) corretta e
l'elenco piccolo e onesto, senza telefono e senza Gradle:

- ogni riga è una regola classe `Lcom/alwaysmu/app/Foo;` oppure una regola
  metodo `HSPLcom/alwaysmu/app/Foo;->metodo(descrittori)ritorno` con flag
  solo H/S/P in quest'ordine, senza ripetizioni;
- descrittori di tipo JVM validi (primitivi, `L...;`, array; `V` solo come
  ritorno), niente wildcard `*`, niente commenti o righe vuote nel mezzo;
- solo classi del pacchetto com/alwaysmu/app, niente classi specifiche di
  un flavor (MediaListenerService, BuildConfig): il file è in src/main e
  vale per entrambi i flavor;
- niente duplicati, tra 30 e 60 righe (tetto: un elenco curato, non un dump);
- ogni classe nominata esiste come file .kt in src/main (R e le sue classi
  interne sono generate; AppPickerDialogKt è la facciata di AppPickerDialog.kt)
  e ogni metodo nominato esiste nel sorgente (fun, oppure getter/setter di
  una proprietà; <init>/<clinit> esclusi dal controllo sul nome);
- per showAppPicker i descrittori lambda seguono l'arità dichiarata nel
  sorgente: onPick (AppPickerEntry) -> Unit è Function1, onCancel
  () -> Unit è Function0 (un Function1 finale non corrisponderebbe a
  nessun metodo reale e la regola sarebbe inerte).
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
PROFILO = MAIN / "baseline-prof.txt"

PREFISSO = "com/alwaysmu/app/"
# Classi generate da AGP/aapt2: nessun file .kt corrispondente.
GENERATE = {"R", "R$id", "R$layout", "R$string"}
# Mai nel profilo comune: specifiche di un flavor o generate per flavor.
VIETATE = {"MediaListenerService", "BuildConfig"}

CLASSE_RE = re.compile(r"^L(com/alwaysmu/app/[A-Za-z_$][A-Za-z0-9_$]*);$")
METODO_RE = re.compile(
    r"^([HSP]+)L(com/alwaysmu/app/[A-Za-z_$][A-Za-z0-9_$]*);"
    r"->(<init>|<clinit>|[A-Za-z_$][A-Za-z0-9_$]*)\(([^()]*)\)(.+)$"
)
PRIMITIVI = set("ZBC SIJFD".replace(" ", ""))


def righe() -> list[str]:
    return PROFILO.read_text(encoding="utf-8").splitlines()


def descrittore_ok(testo: str, *, ritorno: bool) -> bool:
    """True se testo è una sequenza di descrittori JVM validi (uno solo se ritorno)."""
    i = 0
    quanti = 0
    while i < len(testo):
        while i < len(testo) and testo[i] == "[":
            i += 1
        if i >= len(testo):
            return False
        c = testo[i]
        if c == "V":
            if not ritorno or quanti or i != len(testo) - 1:
                return False
            i += 1
        elif c in PRIMITIVI:
            i += 1
        elif c == "L":
            fine = testo.find(";", i)
            if fine < 0:
                return False
            nome = testo[i + 1 : fine]
            if not re.fullmatch(r"[A-Za-z_$][A-Za-z0-9_$]*(/[A-Za-z_$][A-Za-z0-9_$]*)*", nome):
                return False
            i = fine + 1
        else:
            return False
        quanti += 1
    return quanti == 1 if ritorno else True


def descrittori_parametri(testo: str) -> list[str]:
    """Spezza i descrittori dei parametri JVM nei singoli token.

    Restituisce [] se la sequenza è malformata: è test_descrittori_validi
    a segnalare l'errore di sintassi, qui basta che il confronto fallisca.
    """
    out = []
    i = 0
    while i < len(testo):
        inizio = i
        while i < len(testo) and testo[i] == "[":
            i += 1
        if i >= len(testo):
            return []
        if testo[i] == "L":
            fine = testo.find(";", i)
            if fine < 0:
                return []
            i = fine + 1
        else:
            i += 1
        out.append(testo[inizio:i])
    return out


def arita_lambda(testo: str, parametro: str) -> int | None:
    """Arità di `parametro: (A, B) -> Unit` nel sorgente Kotlin, o None.

    Conta solo le virgole di primo livello (fuori da eventuali <...> nei
    tipi), così un tipo generico non gonfia l'arità.
    """
    m = re.search(rf"\b{re.escape(parametro)}\s*:\s*\((.*?)\)\s*->\s*Unit\b", testo, re.S)
    if not m:
        return None
    interni = m.group(1).strip()
    if not interni:
        return 0
    profondita = 0
    virgole = 0
    for c in interni:
        if c == "<":
            profondita += 1
        elif c == ">":
            profondita -= 1
        elif c == "," and profondita == 0:
            virgole += 1
    return virgole + 1


def regole() -> list[tuple[str, str, str | None]]:
    """(riga, classe semplice, metodo o None per le regole classe)."""
    out = []
    for riga in righe():
        m = CLASSE_RE.match(riga)
        if m:
            out.append((riga, m.group(1)[len(PREFISSO) :], None))
            continue
        m = METODO_RE.match(riga)
        if m:
            out.append((riga, m.group(2)[len(PREFISSO) :], m.group(3)))
            continue
        out.append((riga, "", None))
    return out


def sorgente(classe: str) -> str:
    """Testo del .kt che dichiara la classe (facciata Kt inclusa)."""
    base = classe.split("$")[0]
    if base.endswith("Kt"):
        base = base[:-2]
    return (KT / f"{base}.kt").read_text(encoding="utf-8")


class SintassiTest(unittest.TestCase):
    def test_ogni_riga_e_una_regola_hrf(self):
        for riga in righe():
            with self.subTest(riga=riga):
                self.assertTrue(
                    CLASSE_RE.match(riga) or METODO_RE.match(riga),
                    f"riga non valida HRF: {riga!r}",
                )

    def test_niente_wildcard_commenti_o_righe_vuote(self):
        for riga in righe():
            with self.subTest(riga=riga):
                self.assertNotIn("*", riga)
                self.assertFalse(riga.startswith("#"), riga)
                self.assertEqual(riga, riga.strip())
                self.assertTrue(riga)

    def test_flag_solo_hsp_in_ordine_senza_ripetizioni(self):
        for riga in righe():
            m = METODO_RE.match(riga)
            if not m:
                continue
            with self.subTest(riga=riga):
                flag = m.group(1)
                self.assertEqual(flag, "".join(c for c in "HSP" if c in flag))

    def test_descrittori_validi(self):
        for riga in righe():
            m = METODO_RE.match(riga)
            if not m:
                continue
            with self.subTest(riga=riga):
                self.assertTrue(descrittore_ok(m.group(4), ritorno=False), riga)
                self.assertTrue(descrittore_ok(m.group(5), ritorno=True), riga)

    def test_niente_duplicati_e_tetto_righe(self):
        tutte = righe()
        self.assertEqual(len(tutte), len(set(tutte)), "righe duplicate nel profilo")
        self.assertGreaterEqual(len(tutte), 30)
        self.assertLessEqual(len(tutte), 60)


class ContenutoTest(unittest.TestCase):
    def test_solo_pacchetto_app_e_niente_classi_di_flavor(self):
        for riga, classe, _ in regole():
            with self.subTest(riga=riga):
                self.assertTrue(classe, riga)
                self.assertNotIn(classe.split("$")[0], VIETATE)
                self.assertNotIn("MediaListenerService", riga)

    def test_classi_esistono_nei_sorgenti(self):
        for _, classe, _ in regole():
            if classe in GENERATE:
                continue
            with self.subTest(classe=classe):
                base = classe.split("$")[0]
                if base.endswith("Kt"):
                    base = base[:-2]
                self.assertTrue((KT / f"{base}.kt").exists(), classe)

    def test_metodi_esistono_nei_sorgenti(self):
        for riga, classe, metodo in regole():
            if metodo is None or metodo in ("<init>", "<clinit>") or classe in GENERATE:
                continue
            with self.subTest(riga=riga):
                testo = sorgente(classe)
                if re.search(rf"\bfun\s+{re.escape(metodo)}\s*\(", testo):
                    continue
                # Getter/setter Kotlin: getFoo/setFoo/isFoo da val/var foo.
                m = re.fullmatch(r"(?:get|set|is)([A-Z].*)", metodo)
                self.assertIsNotNone(m, f"metodo non trovato: {riga}")
                proprieta = m.group(1)[0].lower() + m.group(1)[1:]
                self.assertRegex(testo, rf"\b(?:val|var)\s+{re.escape(proprieta)}\b")

    def test_show_app_picker_descrittori_lambda_coerenti_col_sorgente(self):
        # onPick: (AppPickerEntry) -> Unit = Function1;
        # onCancel: () -> Unit = Function0. Derivare l'arità dal sorgente
        # impedisce che un cambio di firma lasci nel profilo una regola
        # che non corrisponde a nessun metodo reale.
        testo = sorgente("AppPickerDialogKt")
        attesi = [
            f"Lkotlin/jvm/functions/Function{arita_lambda(testo, nome)};"
            for nome in ("onPick", "onCancel")
        ]
        self.assertEqual(
            attesi,
            [
                "Lkotlin/jvm/functions/Function1;",
                "Lkotlin/jvm/functions/Function0;",
            ],
            "firma di showAppPicker cambiata: aggiornare profilo e questo controllo",
        )
        regole_show = [
            m
            for riga in righe()
            if (m := METODO_RE.match(riga))
            and m.group(2) == "com/alwaysmu/app/AppPickerDialogKt"
            and m.group(3) == "showAppPicker"
        ]
        self.assertEqual(len(regole_show), 1, "attesa una sola regola showAppPicker")
        parametri = descrittori_parametri(regole_show[0].group(4))
        self.assertEqual(parametri[-2:], attesi, regole_show[0].group(0))


class CollegamentoTest(unittest.TestCase):
    def test_profileinstaller_esplicito_versione_transitiva(self):
        gradle = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertEqual(
            gradle.count('implementation("androidx.profileinstaller:profileinstaller:1.3.1")'),
            1,
        )

    def test_ci_assembla_release_e_verifica_profilo_negli_apk(self):
        workflow = (ROOT / ".github" / "workflows" / "test.yml").read_text(encoding="utf-8")
        self.assertIn("assembleStandardRelease assembleCompletaRelease --no-daemon", workflow)
        self.assertIn("assets/dexopt/baseline.prof", workflow)
        self.assertIn("assets/dexopt/baseline.profm", workflow)


if __name__ == "__main__":
    unittest.main()
