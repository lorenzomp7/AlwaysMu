#!/usr/bin/env python3
"""Mediana dell'avvio a freddo prima e dopo il profilo (Piano N° 65), dai JSON di Macrobenchmark.

Uso: mediana_avvio.py --prima DIR --dopo DIR [--riepilogo FILE]

Legge i file *benchmarkData.json (uno per esecuzione del benchmark) e confronta la mediana di
timeToInitialDisplayMs di `startupConProfilo` (e, come riferimento del rumore, di
`startupSenzaProfilo`). Il riepilogo in markdown si aggiunge a FILE (in GitHub Actions
$GITHUB_STEP_SUMMARY). La misura viene dall'emulatore, non dal Pixel. Se il tempo non scende
stampa un avviso ed esce comunque con 0 (un emulatore è rumoroso); esce con 2 se mancano dati.

Solo libreria standard di Python.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

METRICA = "timeToInitialDisplayMs"
TEST_PRINCIPALE = "startupConProfilo"
TEST_RIFERIMENTO = "startupSenzaProfilo"


def mediana(valori: list[float]) -> float:
    """Dispari: l'elemento centrale; pari: media dei due centrali."""
    ordinati = sorted(valori)
    n = len(ordinati)
    if n == 0:
        raise ValueError("nessun valore")
    if n % 2:
        return float(ordinati[n // 2])
    return (ordinati[n // 2 - 1] + ordinati[n // 2]) / 2


def mediane(dati: dict, metrica: str = METRICA) -> dict[str, float]:
    """Mediana della metrica per ogni benchmark (chiave = nome); salta chi non la ha."""
    risultato: dict[str, float] = {}
    for bench in dati.get("benchmarks", []):
        valori = (bench.get("metrics") or {}).get(metrica)
        if not valori:
            continue
        if "median" in valori:
            risultato[bench["name"]] = float(valori["median"])
        elif valori.get("runs"):
            risultato[bench["name"]] = mediana(valori["runs"])
    return risultato


def leggi_cartella(cartella: Path) -> dict[str, float]:
    """Unisce le mediane di tutti i *benchmarkData.json della cartella (anche nelle sottocartelle)."""
    unite: dict[str, float] = {}
    for file in sorted(Path(cartella).rglob("*benchmarkData.json")):
        unite.update(mediane(json.loads(file.read_text(encoding="utf-8"))))
    return unite


def _ms(valore: float) -> str:
    return f"{valore:.1f}".replace(".", ",")


def _riga(nome: str, prima: float, dopo: float) -> str:
    diff = dopo - prima
    perc = diff / prima * 100 if prima else 0.0
    segno = lambda v: ("+" if v > 0 else "") + _ms(v)  # noqa: E731
    return f"| {nome} | {_ms(prima)} | {_ms(dopo)} | {segno(diff)} ({segno(perc)}%) |"


def riepilogo(prima: dict[str, float], dopo: dict[str, float]) -> tuple[str, bool]:
    """Testo markdown e `migliorato`: la mediana con il profilo è scesa dopo la generazione."""
    righe = [
        f"### Avvio a freddo, mediana di {METRICA}",
        "",
        "Misura dell'emulatore di GitHub Actions (API 34, x86_64), non del Pixel.",
        "",
        "| Test | Prima (ms) | Dopo (ms) | Differenza |",
        "|---|---|---|---|",
    ]
    for nome in (TEST_PRINCIPALE, TEST_RIFERIMENTO):
        if nome in prima and nome in dopo:
            righe.append(_riga(nome, prima[nome], dopo[nome]))
    migliorato = dopo[TEST_PRINCIPALE] < prima[TEST_PRINCIPALE]
    righe.append("")
    righe.append(
        "Tempo mediano più basso con il profilo generato" if migliorato
        else "Tempo mediano non più basso: ripeti la misura o provala sul Pixel"
    )
    return "\n".join(righe) + "\n", migliorato


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--prima", required=True, type=Path, help="cartella dei JSON prima della generazione")
    parser.add_argument("--dopo", required=True, type=Path, help="cartella dei JSON dopo la generazione")
    parser.add_argument("--riepilogo", help="file a cui aggiungere il riepilogo (es. $GITHUB_STEP_SUMMARY)")
    args = parser.parse_args(argv)

    prima = leggi_cartella(args.prima) if args.prima.is_dir() else {}
    dopo = leggi_cartella(args.dopo) if args.dopo.is_dir() else {}
    if TEST_PRINCIPALE not in prima or TEST_PRINCIPALE not in dopo:
        print(f"::error::Mancano le misure di {TEST_PRINCIPALE} (prima: {sorted(prima)}, dopo: {sorted(dopo)})")
        return 2
    testo, migliorato = riepilogo(prima, dopo)
    print(testo)
    if args.riepilogo:
        with open(args.riepilogo, "a", encoding="utf-8") as f:
            f.write(testo)
    if not migliorato:
        print("::warning::Tempo mediano di avvio non più basso con il profilo generato (emulatore rumoroso).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
