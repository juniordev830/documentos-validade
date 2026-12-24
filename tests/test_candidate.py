"""Verify a local release candidate without any checkout or Kotlin on runtime classpath."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts" / "build_candidate.py"

def build(out):
    return subprocess.run([sys.executable, str(SCRIPT), str(out)],
                          capture_output=True, text=True, timeout=240)

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

class Candidate(unittest.TestCase):
    def test_rebuild_and_run_from_clean_directory(self):
        with tempfile.TemporaryDirectory(prefix="doc-candidate-") as tmp:
            folder = Path(tmp)
            first, second = folder / "first", folder / "second"
            for target in (first, second):
                result = build(target)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(set(p.name for p in target.iterdir()),
                                 {"app.jar", "BUILD.json", "SHA256SUMS",
                                  "USO.md", "documentos-exemplo.tsv"})
                for line in (target / "SHA256SUMS").read_text().splitlines():
                    checksum, name = line.split("  ", 1)
                    self.assertEqual(digest(target / name), checksum)
                info = json.loads((target / "BUILD.json").read_text())
                self.assertIn("2.1.0", info["kotlin"])
                self.assertEqual(info["sources"]["Main.kt"], digest(ROOT / "Main.kt"))
                before = digest(target / "documentos-exemplo.tsv")
                env = os.environ.copy()
                env.pop("CLASSPATH", None)
                result = subprocess.run(["java", "-jar", "app.jar", "validar",
                                         "documentos-exemplo.tsv"], cwd=target,
                                        env=env, capture_output=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
            for name in ("app.jar", "BUILD.json", "SHA256SUMS", "USO.md",
                         "documentos-exemplo.tsv"):
                self.assertEqual(digest(first / name), digest(second / name), name)

    def test_refuses_existing_destination(self):
        with tempfile.TemporaryDirectory() as tmp:
            destination = Path(tmp)
            sentinel = destination / "original.tsv"
            sentinel.write_bytes(b"keep")
            result = build(destination)
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(sentinel.read_bytes(), b"keep")
            self.assertEqual(list(destination.iterdir()), [sentinel])

if __name__ == "__main__":
    unittest.main()
