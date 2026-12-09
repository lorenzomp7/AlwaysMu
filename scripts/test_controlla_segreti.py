"""Test del controllo dei segreti tracciati da Git."""

import subprocess
import tempfile
import unittest
from pathlib import Path

import controlla_segreti as scanner


class ControllaSegretiTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        subprocess.run(["git", "init", "--quiet", str(self.root)], check=True)

    def tearDown(self):
        self.temp.cleanup()

    def add_tracked(self, path: str, content: bytes):
        file_path = self.root / path
        file_path.parent.mkdir(parents=True, exist_ok=True)
        file_path.write_bytes(content)
        subprocess.run(
            ["git", "-C", str(self.root), "add", "--", path],
            check=True,
        )

    def test_detects_requested_provider_and_private_key_patterns(self):
        content = "\n".join(
            [
                "-----BEGIN " + "OPENSSH PRIVATE KEY" + "-----",
                "-----BEGIN " + "RSA PRIVATE KEY" + "-----",
                "ghp_" + "A" * 36,
                "github_pat_" + "B" * 30,
                "sk-proj-" + "C" * 32,
                "sk-or-v1-" + "d" * 40,
                "xai-" + "E" * 32,
                "AIza" + "F" * 35,
                '{"type":"service_account","' + "private_" + 'key":"placeholder"}',
            ]
        ).encode()
        self.add_tracked("config/credentials.txt", content)

        findings = scanner.scan_repo(self.root)

        self.assertTrue(any("credentials.txt" in item for item in findings))
        self.assertTrue(any("chiave privata" in item for item in findings))
        self.assertTrue(any("GitHub" in item for item in findings))
        self.assertTrue(any("OpenAI" in item for item in findings))
        self.assertTrue(any("OpenRouter" in item for item in findings))
        self.assertTrue(any("xAI" in item for item in findings))
        self.assertTrue(any("Google" in item for item in findings))
        self.assertTrue(any("service account" in item for item in findings))
        self.assertNotIn("A" * 20, "\n".join(findings))

    def test_allows_only_the_project_debug_keystore(self):
        self.add_tracked("app/debug.keystore", b"binary signing key")
        self.assertEqual(scanner.scan_repo(self.root), [])

    def test_rejects_other_java_keystores(self):
        self.add_tracked("secrets/release.jks", b"binary signing key")
        self.add_tracked("backup/app.keystore", b"binary signing key")

        findings = scanner.scan_repo(self.root)

        self.assertEqual(len(findings), 2)
        self.assertTrue(all("keystore non autorizzato" in item for item in findings))

    def test_does_not_scan_its_own_pattern_definitions(self):
        self.add_tracked(
            "scripts/controlla_segreti.py",
            ("ghp_" + "A" * 36).encode(),
        )

        self.assertEqual(scanner.scan_repo(self.root), [])

    def test_clean_tracked_text_and_binary_files_pass(self):
        self.add_tracked("README.md", b"AlwaysMu configuration")
        self.add_tracked("assets/icon.bin", b"\x00\x01\x02\x03")

        self.assertEqual(scanner.scan_repo(self.root), [])

    def test_scanner_test_and_workflow_files_are_clean_when_tracked(self):
        repository = Path(__file__).resolve().parent.parent
        for relative_path in (
            "scripts/controlla_segreti.py",
            "scripts/test_controlla_segreti.py",
            ".github/workflows/segreti.yml",
        ):
            self.add_tracked(relative_path, (repository / relative_path).read_bytes())

        self.assertEqual(scanner.scan_repo(self.root), [])

    def test_reports_a_tracked_file_that_cannot_be_read(self):
        self.add_tracked("config.txt", b"configuration")
        (self.root / "config.txt").unlink()

        with self.assertRaises(scanner.ScanError):
            scanner.scan_repo(self.root)


if __name__ == "__main__":
    unittest.main()
