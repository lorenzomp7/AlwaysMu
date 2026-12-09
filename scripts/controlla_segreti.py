#!/usr/bin/env python3
"""Cerca chiavi e credenziali nei file tracciati da Git."""

import os
import re
import subprocess
import sys
from pathlib import Path


SECRET_PATTERNS = (
    (
        "chiave privata PEM/OpenSSH",
        re.compile(rb"-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----"),
    ),
    (
        "token GitHub",
        re.compile(rb"\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b"),
    ),
    ("chiave OpenRouter", re.compile(rb"\bsk-or-v1-[A-Za-z0-9_-]{20,}\b")),
    ("chiave OpenAI", re.compile(rb"\bsk-(?!or-v1-)[A-Za-z0-9_-]{20,}\b")),
    ("chiave xAI", re.compile(rb"\bxai-[A-Za-z0-9_-]{20,}\b")),
    ("chiave Google API", re.compile(rb"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("chiave service account", re.compile(rb'"private_key"\s*:')),
)

SELF_RELATIVE_PATH = "scripts/controlla_segreti.py"
ALLOWED_KEYSTORE = "app/debug.keystore"


class ScanError(RuntimeError):
    """Errore esplicito durante la lettura dei file tracciati."""


def scan_repo(root: Path) -> list[str]:
    """Restituisce segnalazioni senza includere i valori dei segreti trovati."""
    root = root.resolve()
    try:
        result = subprocess.run(
            ["git", "-C", str(root), "ls-files", "-z"],
            check=True,
            capture_output=True,
        )
    except (FileNotFoundError, subprocess.CalledProcessError) as error:
        raise ScanError(
            f"impossibile elencare i file tracciati in {root}: {error}"
        ) from error

    findings = []
    for raw_path in result.stdout.split(b"\0"):
        if not raw_path:
            continue
        relative_path = os.fsdecode(raw_path)
        if relative_path == SELF_RELATIVE_PATH:
            continue

        normalized_path = relative_path.replace("\\", "/")
        suffix = Path(normalized_path).suffix.lower()
        if suffix in {".jks", ".keystore"} and normalized_path != ALLOWED_KEYSTORE:
            findings.append(f"{relative_path!r}: keystore non autorizzato")
            continue

        file_path = root / relative_path
        try:
            if file_path.is_symlink():
                contents = os.readlink(file_path).encode(
                    "utf-8", errors="surrogateescape"
                )
            else:
                contents = file_path.read_bytes()
        except OSError as error:
            raise ScanError(
                f"impossibile leggere {relative_path!r}: {error.strerror}"
            ) from error

        for label, pattern in SECRET_PATTERNS:
            if pattern.search(contents):
                findings.append(f"{relative_path!r}: {label}")

    return findings


def main() -> int:
    repository_root = Path(__file__).resolve().parent.parent
    try:
        findings = scan_repo(repository_root)
    except ScanError as error:
        print(f"Errore controllo segreti: {error}", file=sys.stderr)
        return 2

    if findings:
        for finding in findings:
            print(f"ERRORE: {finding}")
        print(f"Controllo segreti fallito: {len(findings)} segnalazioni.")
        return 1

    print("Controllo segreti superato: nessuna chiave o credenziale rilevata.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
