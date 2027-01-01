"""Verify a local release candidate without any checkout or Kotlin on runtime classpath."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile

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
                                  "USO.md", "documentos-exemplo.tsv", "KOTLIN-LICENSE.txt",
                                  "KOTLIN-COPYRIGHT.txt", "KOTLIN-NOTICE.txt",
                                  "KOTLIN-BOOST-LICENSE.txt", "THIRD_PARTY.md"})
                for line in (target / "SHA256SUMS").read_text().splitlines():
                    checksum, name = line.split("  ", 1)
                    self.assertEqual(digest(target / name), checksum)
                info = json.loads((target / "BUILD.json").read_text())
                self.assertIn("2.1.0", info["kotlin"])
                self.assertEqual(info["runtime"]["kotlin-stdlib.jar"]["sha256"],
                                 "d6f91b7b0f306cca299fec74fb7c34e4874d6f5ec5b925a0b4de21901e119c3f")
                self.assertIn("-no-reflect", info["compiler_args"])
                with ZipFile(target / "app.jar") as jar:
                    self.assertIn("kotlin/Unit.class", jar.namelist())
                    self.assertFalse(any(name.startswith("kotlin/reflect/jvm/internal/")
                                         for name in jar.namelist()))
                self.assertEqual(digest(target / "KOTLIN-LICENSE.txt"),
                                 "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30")
                self.assertEqual(digest(target / "KOTLIN-BOOST-LICENSE.txt"),
                                 "8d8291caf1cee26d23acf3eb67c9f9a2d58f1c681b16a4fbe8cbfb9e3c0b5a9b")
                self.assertEqual(info["sources"]["Main.kt"], digest(ROOT / "Main.kt"))
                before = digest(target / "documentos-exemplo.tsv")
                env = os.environ.copy()
                env.pop("CLASSPATH", None)
                result = subprocess.run(["java", "-jar", "app.jar", "validar",
                                         "documentos-exemplo.tsv"], cwd=target,
                                        env=env, capture_output=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                cli = ["java", "-jar", "app.jar"]
                def run(*args):
                    result = subprocess.run([*cli, *args], cwd=target, env=env,
                                            capture_output=True, timeout=30)
                    self.assertEqual(result.returncode, 0, result.stderr)
                    return result.stdout.decode("utf-8")
                report = run("relatorio", "2026-11-08", "documentos-exemplo.tsv",
                             "--sem-categorias")
                self.assertIn("Total: 2", report)
                run("calendario", "2026-11-08", "documentos-exemplo.tsv",
                    "--sem-notas", "--saida", "test.ics")
                exported = (target / "test.ics").read_bytes()
                self.assertTrue(exported.startswith(b"BEGIN:VCALENDAR\r\n"))
                self.assertEqual(exported.count(b"BEGIN:VEVENT\r\n"), 2)
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                dates_only = run("calendario", "2026-11-08", "documentos-exemplo.tsv",
                                 "--somente-datas")
                self.assertIn("SUMMARY:Vencimento\r\n", dates_only)
                self.assertNotIn("VALARM", dates_only)
                self.assertNotIn("CATEGORIES:", dates_only)
                self.assertNotIn("DESCRIPTION:", dates_only)
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                anonymous_list = run("listar", "2026-11-08", "documentos-exemplo.tsv",
                                     "--sem-identificacao")
                self.assertEqual(anonymous_list.splitlines()[0], "validade\tdias_restantes\tstatus")
                self.assertEqual(len(anonymous_list.splitlines()), 3)
                for row in anonymous_list.splitlines()[1:]:
                    self.assertRegex(row, r"^\d{4}-\d{2}-\d{2}\t-?\d+\t(VENCIDO|VENCE_HOJE|PROXIMO|EM_DIA)$")
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                report_daily = run("relatorio", "2026-11-08", "documentos-exemplo.tsv",
                                   "--formato", "diario-tsv")
                lines = report_daily.splitlines()
                self.assertEqual(lines[0], "validade\tdias_restantes\tstatus\tquantidade")
                self.assertEqual(sum(int(line.split("\t")[3]) for line in lines[1:]), 2)
                for line in lines[1:]:
                    self.assertRegex(line, r"^\d{4}-\d{2}-\d{2}\t-?\d+\t(VENCIDO|VENCE_HOJE|PROXIMO|EM_DIA)\t[1-9][0-9]*$")
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                monthly = run("relatorio", "2026-11-08", "documentos-exemplo.tsv",
                              "--formato", "mensal-tsv").splitlines()
                self.assertEqual(monthly[0], "mes\ttotal\tvencidos\tvencem_hoje\tproximos\tem_dia")
                self.assertEqual(sum(int(row.split("\t")[1]) for row in monthly[1:]), 2)
                for row in monthly[1:]:
                    month, total, *counts = row.split("\t")
                    self.assertRegex(month, r"^\d{4}-\d{2}$")
                    self.assertEqual(int(total), sum(map(int, counts)))
                self.assertEqual(digest(target / "documentos-exemplo.tsv"), before)
                # The standalone artifact must refuse an invisible required
                # label before replacing a previously valid calendar.
                invalid = target / "invisible.tsv"
                payload = "titulo\tvalidade\n\u200b\t2027-01-01\n".encode()
                invalid.write_bytes(payload)
                failed = subprocess.run([*cli, "calendario", "2026-11-08",
                                         invalid.name, "--saida", "test.ics", "--sobrescrever"],
                                        cwd=target, env=env, capture_output=True, timeout=30)
                self.assertEqual((failed.returncode, failed.stdout), (2, b""))
                self.assertEqual(invalid.read_bytes(), payload)
                self.assertEqual((target / "test.ics").read_bytes(), exported)
                invalid.unlink()
                (target / "test.ics").unlink()
            for name in sorted(p.name for p in first.iterdir()):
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
