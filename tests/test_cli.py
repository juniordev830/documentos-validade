"""End-to-end Kotlin CLI checks. Run against a compiled jar: python3 tests/test_cli.py app.jar."""
import concurrent.futures
import csv
import io
import json
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

JAR = Path(sys.argv.pop(1)).resolve()
DATE = "2026-12-31"
HEADER = b"titulo\tvalidade\n"
EXTENDED = ("titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\n"
            "Licença Aurora\t2026-12-30\tEquipe\tNOTA_INTERNA_A\t30\n"
            "Certificado Sol\t2026-12-31\tEquipe\tNOTA_INTERNA_B\t0\n"
            "Contrato Mar\t2027-01-07\tequipe\tNOTA_INTERNA_C\t7\n"
            "Alvará Lago\t2027-01-30\tUnidade\tNOTA_INTERNA_D\t15\n"
            "Seguro Nuvem\t2027-01-31\tEquipe\tNOTA_INTERNA_E\t30\n").encode()


def run(*args, env=None):
    return subprocess.run(["java", "-jar", str(JAR), *map(str, args)],
                          capture_output=True, timeout=30, env=env)


class Cli(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        self.src = self.dir / "docs.tsv"
        self.src.write_bytes(EXTENDED)

    def check(self, *args, status=0):
        result = run(*args)
        self.assertEqual(result.returncode, status, result.stderr)
        if status:
            self.assertEqual(result.stdout, b"")
        return result.stdout.decode("utf-8")

    def test_help_and_five_document_contract(self):
        before = hashlib.sha256(self.src.read_bytes()).digest()
        self.assertIn("--sobrescrever", self.check("--help"))
        report = self.check("relatorio", DATE, self.src, "--sem-categorias")
        self.assertEqual(report, "Total: 5\nVencidos: 1\nVencem hoje: 1\nPróximos: 2\nEm dia: 1\n")
        self.assertIn("Equipe: 4", self.check("relatorio", DATE, self.src))
        self.assertEqual(len(self.check("listar", DATE, self.src, "--atencao").splitlines()), 5)
        self.assertEqual(len(self.check("listar", DATE, self.src, "--status", "proximo").splitlines()), 3)
        self.assertEqual([r.split("\t")[0] for r in self.check("listar", DATE, self.src, "--lembrete-ativo").splitlines()[1:]],
                         ["Contrato Mar"])
        text = self.check("calendario", DATE, self.src, "--status", "proximo", "--sem-notas")
        self.assertEqual(re.findall(r"^SUMMARY:(.*)\r$", text, re.M), ["Contrato Mar", "Alvará Lago"])
        self.assertEqual(re.findall(r"^TRIGGER:(.*)\r$", text, re.M), ["-P7D", "-P15D"])
        self.assertNotIn("NOTA_INTERNA", text)
        self.assertEqual(hashlib.sha256(self.src.read_bytes()).digest(), before)

    def test_monthly_report_preserves_counts_after_filters(self):
        payload = EXTENDED + b"Outro privado\t2027-01-07\tSigilo\tNOTA_EXTRA\t2\n"
        self.src.write_bytes(payload)
        def report(*flags):
            return self.check("relatorio", DATE, self.src, "--formato", "mensal-tsv", *flags)
        header = "mes\ttotal\tvencidos\tvencem_hoje\tproximos\tem_dia\n"
        self.assertEqual(report(), header + "2026-12\t2\t1\t1\t0\t0\n2027-01\t4\t0\t0\t3\t1\n")
        self.assertEqual(report("--categoria", "eQuIpE", "--status", "proximo"),
                         header + "2027-01\t1\t0\t0\t1\t0\n")
        self.assertEqual(report("--dias", "0"), header + "2026-12\t2\t1\t1\t0\t0\n2027-01\t4\t0\t0\t0\t4\n")
        self.assertEqual(report("--validade-entre", "2027-01-07", "2027-01-30"),
                         header + "2027-01\t3\t0\t0\t3\t0\n")
        self.assertEqual(report("--categoria", "Ausente"), header)
        self.assertEqual(report("--lembrete-ativo"), header + "2027-01\t1\t0\t0\t1\t0\n")
        self.assertEqual(self.src.read_bytes(), payload)
        self.check("listar", DATE, self.src, "--formato", "mensal-tsv", status=2)
        self.check("relatorio", DATE, self.src, "--formato", "mensal-tsv", "--limite", "1", status=2)
        self.src.write_bytes(payload + b"INVALID\t2027-02-30\tOutra\t\t0\n")
        self.check("relatorio", DATE, self.src, "--formato", "mensal-tsv",
                   "--categoria", "Equipe", status=2)

    def test_daily_report_groups_dates_after_filters_and_preserves_source(self):
        payload = EXTENDED + b"Outro privado\t2027-01-07\tSigilo\tNOTA_EXTRA\t2\n"
        self.src.write_bytes(payload)
        def report(*flags):
            return self.check("relatorio", DATE, self.src, "--formato", "diario-tsv", *flags)
        header = "validade\tdias_restantes\tstatus\tquantidade\n"
        self.assertEqual(report(), header +
                         "2026-12-30\t-1\tVENCIDO\t1\n2026-12-31\t0\tVENCE_HOJE\t1\n"
                         "2027-01-07\t7\tPROXIMO\t2\n2027-01-30\t30\tPROXIMO\t1\n"
                         "2027-01-31\t31\tEM_DIA\t1\n")
        self.assertEqual(report("--status", "proximo", "--categoria", "eQuIpE"),
                         header + "2027-01-07\t7\tPROXIMO\t1\n")
        self.assertEqual(report("--lembrete-ativo"), header + "2027-01-07\t7\tPROXIMO\t1\n")
        self.assertEqual(report("--validade-entre", "2027-01-07", "2027-01-30"),
                         header + "2027-01-07\t7\tPROXIMO\t2\n2027-01-30\t30\tPROXIMO\t1\n")
        self.assertEqual(report("--dias", "0", "--atencao"),
                         header + "2026-12-30\t-1\tVENCIDO\t1\n2026-12-31\t0\tVENCE_HOJE\t1\n")
        self.assertEqual(report("--categoria", "Ausente"), header)
        self.assertEqual(report("--sem-categorias"), report())
        self.check("listar", DATE, self.src, "--formato", "diario-tsv", status=2)
        self.check("relatorio", DATE, self.src, "--formato", "diario-tsv", "--limite", "2", status=2)
        self.assertEqual(self.src.read_bytes(), payload)
        invalid = payload + b"privado\t2027-02-30\tSigilo\tNOTA_INVALIDA\t0\n"
        self.src.write_bytes(invalid)
        self.check("relatorio", DATE, self.src, "--formato", "diario-tsv",
                   "--categoria", "Ausente", status=2)
        self.assertEqual(self.src.read_bytes(), invalid)

    def test_calendar_dates_only_does_not_expose_identity_or_counts(self):
        # Two matching records on one day collapse to one anonymous event.
        self.src.write_bytes(EXTENDED + b"Outro privado\t2027-01-07\tSigilo\tNOTA_EXTRA\t2\n")
        before = self.src.read_bytes()
        flags = ("--status", "proximo", "--somente-datas")
        text = self.check("calendario", DATE, self.src, *flags)
        self.assertEqual(re.findall(r"^DTSTART;VALUE=DATE:(.*)\r$", text, re.M),
                         ["20270107", "20270130"])
        self.assertEqual(re.findall(r"^SUMMARY:(.*)\r$", text, re.M),
                         ["Vencimento", "Vencimento"])
        for forbidden in ("Contrato Mar", "Outro privado", "Sigilo", "Unidade", "NOTA_", "CATEGORIES:", "DESCRIPTION:", "VALARM"):
            self.assertNotIn(forbidden, text)
        original_uids = re.findall(r"^UID:(.*)\r$", self.check("calendario", DATE, self.src, "--status", "proximo"), re.M)
        anonymous_uids = re.findall(r"^UID:(.*)\r$", text, re.M)
        self.assertTrue(set(original_uids).isdisjoint(anonymous_uids))
        self.assertEqual(len(set(anonymous_uids)), 2)
        target = self.dir / "datas.ics"
        self.check("calendario", DATE, self.src, *flags, "--saida", target, "--sem-notas")
        # DTSTAMP may differ, but the event IDs remain stable.
        self.assertEqual(re.findall(r"^UID:(.*)\r$", target.read_bytes().decode("utf-8"), re.M), anonymous_uids)
        self.assertEqual(self.src.read_bytes(), before)
        empty = self.check("calendario", DATE, self.src, "--categoria", "Ausente", "--somente-datas")
        self.assertNotIn("BEGIN:VEVENT", empty)
        self.check("listar", DATE, self.src, "--somente-datas", status=2)
        self.check("relatorio", DATE, self.src, "--somente-datas", status=2)

    def test_listing_without_identifiers_preserves_filters_and_pages(self):
        self.src.write_bytes(EXTENDED + b"Outro privado\t2027-01-07\tSigilo\tNOTA_EXTRA\t2\n")
        original = self.src.read_bytes()
        flags = ("--status", "proximo", "--sem-identificacao")
        expected = "validade\tdias_restantes\tstatus\n2027-01-07\t7\tPROXIMO\n2027-01-07\t7\tPROXIMO\n2027-01-30\t30\tPROXIMO\n"
        self.assertEqual(self.check("listar", DATE, self.src, *flags), expected)
        self.assertEqual(self.check("listar", DATE, self.src, *flags, "--limite", "2", "--pagina", "2"),
                         "validade\tdias_restantes\tstatus\n2027-01-30\t30\tPROXIMO\n")
        self.assertEqual(self.check("listar", DATE, self.src, *flags, "--categoria", "Ausente"),
                         "validade\tdias_restantes\tstatus\n")
        self.assertEqual(self.check("listar", DATE, self.src, *flags, "--categoria", "EQUIPE"),
                         "validade\tdias_restantes\tstatus\n2027-01-07\t7\tPROXIMO\n")
        self.check("relatorio", DATE, self.src, "--sem-identificacao", status=2)
        self.check("calendario", DATE, self.src, "--sem-identificacao", status=2)
        self.assertEqual(self.src.read_bytes(), original)

    def test_civil_date_contract_is_shared_between_commands(self):
        original = self.src.read_bytes()
        output = self.dir / "previous.ics"
        output.write_bytes(b"previous")
        for day in ("0000-01-01", "+10000-01-01", "-0001-01-01",
                    "+02026-12-31", "2027-02-29", "2026-1-01"):
            for command in ("listar", "relatorio", "calendario"):
                with self.subTest(command=command, day=day):
                    flags = ("--saida", output, "--sobrescrever") if command == "calendario" else ()
                    self.check(command, day, self.src, *flags, status=2)
                    self.assertEqual(output.read_bytes(), b"previous")
            self.check(day, self.src, status=2)
        for day in ("0000-01-01", "+10000-01-01", "+02026-12-31"):
            self.check("relatorio", DATE, self.src, "--validade-entre", day,
                       "9999-12-31", status=2)
        for day, expected in (("0001-01-01", 5), ("9999-12-31", 0)):
            report = json.loads(self.check("relatorio", day, self.src, "--formato", "json"))
            self.assertEqual(report["data_referencia"], day)
            self.assertEqual(report["em_dia"], expected)
            self.assertIn("BEGIN:VCALENDAR", self.check("calendario", day, self.src))
        self.assertEqual(self.src.read_bytes(), original)
        self.src.write_bytes(HEADER + b"Ficticio\t+02027-01-01\n")
        self.check("validar", self.src, status=2)
        result = run("validar", self.src, "--diagnosticos-json")
        self.assertEqual(result.returncode, 2)
        self.assertEqual(json.loads(result.stdout)[0]["linha"], 2)
        self.assertNotIn(b"Ficticio", result.stdout)

    def test_utf8_stdout_and_stderr_under_ascii_locale(self):
        env = {**os.environ, "LC_ALL": "C",
               "JAVA_TOOL_OPTIONS": "-Dfile.encoding=US-ASCII -Dstdout.encoding=US-ASCII -Dstderr.encoding=US-ASCII"}
        self.src.write_text("titulo\tvalidade\nLicença 🚲\t2027-01-01\n", encoding="utf-8")
        original = self.src.read_bytes()
        ics = run("calendario", DATE, self.src, "--sem-notas", env=env)
        self.assertEqual(ics.returncode, 0, ics.stderr)
        self.assertIn("SUMMARY:Licença 🚲\r\n".encode(), ics.stdout)
        listed = run("listar", DATE, self.src, env=env)
        self.assertEqual(listed.returncode, 0, listed.stderr)
        self.assertIn("Licença 🚲\t2027-01-01".encode(), listed.stdout)
        invalid = run("listar", "2027-02-30", self.src, env=env)
        self.assertEqual(invalid.returncode, 2)
        self.assertEqual(invalid.stdout, b"")
        self.assertIn("inválid".encode(), invalid.stderr)
        self.assertEqual(self.src.read_bytes(), original)
        self.src.write_text("titulo\tvalidade\nLicença 🚲\t2027-02-30\n", encoding="utf-8")
        before = self.src.read_bytes()
        diagnostics = run("validar", self.src, "--diagnosticos", env=env)
        self.assertEqual(diagnostics.returncode, 2)
        rows = diagnostics.stdout.decode("utf-8").splitlines()
        self.assertEqual(rows[0], "linha\tproblema")
        self.assertEqual(len(rows), 2)
        self.assertTrue(rows[1].startswith("2\t"))
        self.assertIn("inválid", rows[1])
        self.assertNotIn("Licença", rows[1])
        self.assertEqual(self.src.read_bytes(), before)


    def test_unicode_line_separators_do_not_create_phantom_output_records(self):
        header = "titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\n"
        for sep in ("\u2028", "\u2029"):
            for field in (0, 2, 3):
                with self.subTest(separator=repr(sep), field=field):
                    row = ["Ficha", DATE, "Equipe", "Nota", "0"]
                    row[field] = "PRIVATE" + sep + "VALUE"
                    original = (header + "\t".join(row) + "\n").encode()
                    self.src.write_bytes(original)
                    result = run("listar", DATE, self.src)
                    self.assertEqual(result.returncode, 2, result.stdout)
                    self.assertEqual(result.stdout, b"")
                    self.assertNotIn(b"PRIVATE", result.stderr)
                    diagnostic = run("validar", self.src, "--diagnosticos-json")
                    self.assertEqual(diagnostic.returncode, 2)
                    self.assertEqual(json.loads(diagnostic.stdout)[0]["linha"], 2)
                    self.assertNotIn(b"PRIVATE", diagnostic.stdout)
                    output = self.dir / "before.ics"
                    output.write_bytes(b"previous")
                    self.check("calendario", DATE, self.src, "--saida", output,
                               "--sobrescrever", status=2)
                    self.assertEqual(output.read_bytes(), b"previous")
                    self.assertEqual(self.src.read_bytes(), original)
                    self.src.write_bytes(EXTENDED)
                    result = run("adicionar", self.src, *row)
                    self.assertEqual(result.returncode, 2)
                    self.assertNotIn(b"PRIVATE", result.stderr)
                    self.assertEqual(self.src.read_bytes(), EXTENDED)

    def test_bidi_controls_rejected_without_echo_or_mutation(self):
        header = EXTENDED.splitlines(keepends=True)[0]
        for control, field in (("\u202e", 0), ("\u2067", 2), ("\u200f", 3)):
            with self.subTest(control=repr(control), field=field):
                row = ["Ficha", DATE, "Equipe", "Nota", "0"]
                row[field] = "PRIVATE" + control + "VALUE"
                original = header + ("\t".join(row) + "\n").encode()
                self.src.write_bytes(original)
                result = run("listar", DATE, self.src)
                self.assertEqual(result.returncode, 2)
                self.assertEqual(result.stdout, b"")
                self.assertNotIn(b"PRIVATE", result.stderr)
                diagnostic = run("validar", self.src, "--diagnosticos-json")
                self.assertEqual(diagnostic.returncode, 2)
                self.assertEqual(json.loads(diagnostic.stdout)[0]["linha"], 2)
                self.assertNotIn(b"PRIVATE", diagnostic.stdout)
                output = self.dir / "previous.ics"
                output.write_bytes(b"previous")
                self.check("calendario", DATE, self.src, "--saida", output,
                           "--sobrescrever", status=2)
                self.assertEqual(output.read_bytes(), b"previous")
                self.assertEqual(self.src.read_bytes(), original)
                self.src.write_bytes(EXTENDED)
                self.check("adicionar", self.src, *row, status=2)
                self.check("listar", DATE, self.src, "--categoria", "PRIVATE"+control, status=2)
                self.assertEqual(self.src.read_bytes(), EXTENDED)
        self.src.write_bytes(HEADER + "وثيقة 👩‍💻\t2027-01-01\n".encode())
        self.assertIn("وثيقة 👩‍💻", self.check("listar", DATE, self.src))

    def test_invisible_required_labels_fail_before_queries_and_mutations(self):
        header = EXTENDED.splitlines(keepends=True)[0]
        output = self.dir / "previous.ics"
        output.write_bytes(b"previous")
        for invisible in ("\u200b", "\u2060\u00ad", "\u0301\ufe0f", " \u200d "):
            for field in (0, 2):
                row = ["Ficha fictícia", DATE, "Equipe", "", "0"]
                row[field] = invisible
                original = header + ("\t".join(row) + "\n").encode()
                self.src.write_bytes(original)
                self.check("validar", self.src, status=2)
                diagnostic = run("validar", self.src, "--diagnosticos-json")
                self.assertEqual((diagnostic.returncode, diagnostic.stderr), (2, b""))
                self.assertEqual(json.loads(diagnostic.stdout)[0]["linha"], 2)
                self.check("relatorio", DATE, self.src, "--formato", "json", status=2)
                self.check("calendario", DATE, self.src, "--saida", output,
                           "--sobrescrever", status=2)
                self.assertEqual(self.src.read_bytes(), original)
                self.assertEqual(output.read_bytes(), b"previous")
                self.src.write_bytes(EXTENDED)
                self.check("adicionar", self.src, *row, status=2)
                self.check("listar", DATE, self.src, "--categoria", invisible, status=2)
                self.assertEqual(self.src.read_bytes(), EXTENDED)
        self.src.write_bytes(header + "👩‍💻\t2027-01-01\tA\u0301\t\t0\n".encode())
        self.assertIn("👩‍💻", self.check("listar", DATE, self.src))

    def test_aggregate_report_formats_and_date_coverage(self):
        before = self.src.read_bytes()
        def get(format_name, *filters):
            return self.check("relatorio", DATE, self.src, *filters, "--formato", format_name)
        expected = dict(data_referencia=DATE, janela_dias=30, total=5,
                        vencidos=1, vencem_hoje=1, proximos=2, em_dia=1)
        self.assertEqual(json.loads(get("json")), expected)
        csv_result = get("csv")
        self.assertTrue(csv_result.endswith("\r\n"))
        rows = list(csv.DictReader(io.StringIO(csv_result)))
        self.assertEqual(rows, [{key: str(value) for key, value in expected.items()}])
        text = get("markdown")
        self.assertIn(f"Data de referência: {DATE} | Janela: 30 dias", text)
        self.assertIn("| proximos | 2 |", text)
        for format_name in ("json", "csv", "markdown"):
            output = get(format_name)
            for private in ("Aurora", "Equipe", "NOTA_INTERNA"):
                self.assertNotIn(private, output)
        selected = json.loads(get("json", "--status", "proximo", "--dias", "7"))
        self.assertEqual((selected["janela_dias"], selected["total"], selected["proximos"]), (7, 1, 1))
        for flags in (("--formato", "xml"), ("--formato",), ("--formato", "json", "--formato", "csv")):
            self.check("relatorio", DATE, self.src, *flags, status=2)
        self.check("listar", DATE, self.src, "--formato", "json", status=2)
        self.assertEqual(self.src.read_bytes(), before)

    def test_diagnostics_json_identifies_unknown_date_without_leaking(self):
        rows = ("titulo\tvalidade\nDOCUMENTO_PRIVADO\t\n"
                "OUTRO_PRIVADO\t01/02/2027\nValido\t2028-02-29\n"
                "Valido\t2028-02-29\n").encode()
        self.src.write_bytes(rows)
        result = run("validar", self.src, "--diagnosticos-json")
        self.assertEqual((result.returncode, result.stderr), (2, b""))
        data = json.loads(result.stdout)
        self.assertEqual([(d["linha"], d["situacao"]) for d in data],
                         [(2, "DATA_NAO_IDENTIFICADA"), (3, "DADOS_INCONSISTENTES"),
                          (5, "DADOS_INCONSISTENTES")])
        self.assertNotIn(b"PRIVADO", result.stdout)
        self.assertNotIn(b"01/02/2027", result.stdout)
        self.assertEqual(self.src.read_bytes(), rows)
        tsv = run("validar", self.src, "--diagnosticos")
        self.assertEqual(tsv.returncode, 2)
        self.assertTrue(tsv.stdout.startswith(b"linha\tproblema\n"))
        self.src.write_bytes(HEADER)
        self.assertEqual(self.check("validar", self.src, "--diagnosticos-json"), "[]\n")
        self.src.write_bytes(b"sem-cabecalho\n")
        self.check("validar", self.src, "--diagnosticos-json", status=2)

    def test_renewal_preview_checks_conflicts_and_preserves_bytes(self):
        original = EXTENDED + b"Contrato Mar\t2028-01-07\tEquipe\tNOTA_FICTICIA\t7\n"
        self.src.write_bytes(original)
        def preview(title, new_date, *extra, status=0):
            return self.check("renovar", self.src, title, "2027-01-07", new_date,
                              "--simular", *extra, status=status)

        self.assertEqual(preview("contrato mar", "2029-01-07"),
                         "Simulação: 1 documento seria renovado; cadastro não alterado\n")
        for title, new_date in (("Contrato Mar", "2028-01-07"),
                                ("Contrato Mar", "2027-01-07"),
                                ("Contrato Mar", "2027-01-06"),
                                ("Contrato Mar", "9999-01-01"),
                                ("Ausente", "2029-01-07")):
            with self.subTest(title=title, new_date=new_date):
                preview(title, new_date, status=2)
        preview("Contrato Mar", "2029-01-07", "--simular", status=2)
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(list(self.dir.iterdir()), [self.src])
        self.check("renovar", self.src, "contrato mar", "2027-01-07", "2029-01-07")
        self.assertIn(b"Contrato Mar\t2029-01-07\tequipe\tNOTA_INTERNA_C\t7",
                      self.src.read_bytes())


    def test_renewal_preview_rejects_result_that_would_exceed_byte_limit(self):
        suffix = "界" * 60
        original = (HEADER + b"".join(
            f"{i:04} {suffix}\t2027-01-07\n".encode() for i in range(10000)))
        self.assertLess(len(original), 2_000_000)
        self.src.write_bytes(original)
        self.check("validar", self.src)
        args = ("renovar", self.src, f"0000 {suffix}", "2027-01-07", "2029-01-07")
        result = run(*args, "--simular")
        self.assertEqual(result.returncode, 2)
        self.assertIn(b"2 MB", result.stderr)
        self.assertEqual(result.stdout, b"")
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(list(self.dir.iterdir()), [self.src])
        actual = run(*args)
        self.assertEqual(actual.returncode, 2)
        self.assertIn(b"2 MB", actual.stderr)
        self.assertEqual(self.src.read_bytes(), original)

    def test_removal_preview_validates_canonical_size_without_writes(self):
        # A valid legacy TSV can expand when converted into the five-column
        # format on any edit. Removing one row may not be enough.
        suffix = "界" * 60
        original = HEADER + b"".join(
            f"{i:04} {suffix}\t2027-01-07\n".encode() for i in range(10000))
        self.assertLess(len(original), 2_000_000)
        self.src.write_bytes(original)
        self.check("validar", self.src)
        args = ("remover", self.src, f"0000 {suffix}", "2027-01-07")
        preview = run(*args, "--simular")
        self.assertEqual(preview.returncode, 2)
        self.assertIn(b"2 MB", preview.stderr)
        self.assertEqual(preview.stdout, b"")
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(list(self.dir.iterdir()), [self.src])
        actual = run(*args)
        self.assertEqual(actual.returncode, 2)
        self.assertIn(b"2 MB", actual.stderr)
        self.assertEqual(self.src.read_bytes(), original)

    def test_removal_preview_still_allows_valid_legacy_conversion(self):
        original = HEADER + b"Primeiro\t2027-01-07\nSegundo\t2027-01-08\n"
        self.src.write_bytes(original)
        args = ("remover", self.src, "Primeiro", "2027-01-07")
        self.assertEqual(self.check(*args, "--simular"),
                         "Simulação: 1 documento seria removido; cadastro não alterado\n")
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(list(self.dir.iterdir()), [self.src])
        self.check(*args)
        self.assertEqual(self.src.read_bytes(),
                         b"titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\n"
                         b"Segundo\t2027-01-08\tGeral\t\t0\n")

    @unittest.skipUnless(sys.platform.startswith("linux"), "Unix hard-link contract")
    def test_mutation_previews_reject_invalid_edit_targets(self):
        original = self.src.read_bytes()
        alias = self.dir / "alias.tsv"
        os.link(self.src, alias)
        reserved = self.dir / ".example.documentos.lock"
        reserved.write_bytes(original)
        for target in (self.src, alias, reserved):
            for command, trailing in (("remover", ()), ("renovar", ("2028-01-07",))):
                with self.subTest(target=target.name, command=command):
                    args = (command, target, "Contrato Mar", "2027-01-07", *trailing)
                    preview = run(*args, "--simular")
                    actual = run(*args)
                    self.assertEqual(actual.returncode, 2, actual.stderr)
                    self.assertEqual(preview.returncode, 2, preview.stdout)
                    self.assertEqual(preview.stdout, b"")
                    self.assertEqual(preview.stderr, actual.stderr)
                    self.assertEqual(target.read_bytes(), original)
                    self.assertTrue(os.path.samefile(self.src, alias))
                    self.assertEqual(set(self.dir.iterdir()), {self.src, alias, reserved})
        alias.unlink()
        for command, trailing in (("remover", ()), ("renovar", ("2028-01-07",))):
            self.assertIn("Simulação:", self.check(command, self.src, "Contrato Mar",
                                                 "2027-01-07", *trailing, "--simular"))
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(set(self.dir.iterdir()), {self.src, reserved})

    def test_writer_lock_preserves_successful_changes(self):
        base = HEADER + b"".join(f"Base {i:04}\t2027-01-01\n".encode() for i in range(1000))
        self.src.write_bytes(base)
        with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
            results = list(pool.map(lambda i: run("adicionar", self.src, f"Novo {i}", "2027-01-02"), range(12)))
        self.assertTrue(all(p.returncode == 0 for p in results), [p.stderr for p in results])
        self.assertEqual(self.check("validar", self.src), "Documentos válidos: 1012\n")
        for i in range(12):
            self.assertIn(f"Novo {i}\t2027-01-02\t".encode(), self.src.read_bytes())
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    def test_mixed_writers_reject_stale_identity_and_keep_independent_changes(self):
        old = "2027-01-01"
        new = "2028-01-01"
        groups = ("Contestado", "Renovavel", "Editavel", "Removivel", "Intacto")
        fixture = EXTENDED.splitlines(keepends=True)[0] + b"".join(
            f"{title}\t{old}\tEquipe\tNOTA_FICTICIA\t7\n".encode() for title in groups
        )
        self.src.write_bytes(fixture)
        contested = [
            ("renovar", self.src, "Contestado", old, new),
            ("atualizar", self.src, "Contestado", old, "Atualizado", new, "Nova equipe", "", "14"),
            ("remover", self.src, "Contestado", old),
        ]
        independent = [
            ("renovar", self.src, "Renovavel", old, new),
            ("atualizar", self.src, "Editavel", old, "Editado", new, "Outra equipe", "", "15"),
            ("remover", self.src, "Removivel", old),
        ]
        operations = contested + independent
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(operations)) as pool:
            results = list(pool.map(lambda args: run(*args), operations))

        self.assertEqual([p.returncode for p in results[3:]], [0, 0, 0])
        self.assertEqual(sorted(p.returncode for p in results[:3]), [0, 2, 2])
        for rejected in (p for p in results[:3] if p.returncode == 2):
            self.assertEqual(rejected.stdout, b"")
            self.assertIn("Documento não encontrado", rejected.stderr.decode("utf-8"))
            self.assertNotIn(b"NOTA_FICTICIA", rejected.stderr)

        expected = {
            ("Renovavel", new, "Equipe", "NOTA_FICTICIA", "7"),
            ("Editado", new, "Outra equipe", "", "15"),
            ("Intacto", old, "Equipe", "NOTA_FICTICIA", "7"),
        }
        if results[0].returncode == 0:
            expected.add(("Contestado", new, "Equipe", "NOTA_FICTICIA", "7"))
        elif results[1].returncode == 0:
            expected.add(("Atualizado", new, "Nova equipe", "", "14"))
        rows = self.src.read_text(encoding="utf-8").splitlines()[1:]
        self.assertCountEqual([tuple(row.split("\t")) for row in rows], expected)
        self.assertEqual(self.check("validar", self.src), f"Documentos válidos: {len(expected)}\n")
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    def test_non_directory_components_are_not_erased_by_normalization(self):
        before = self.src.read_bytes()
        component = self.dir / "ordinary-file"
        component.write_bytes(b"fixture")
        missing = self.dir / "missing-directory"
        previous = self.dir / "previous.ics"
        previous.write_bytes(b"previous export")
        for parent in (component, missing):
            bad_input = f"{parent}/../{self.src.name}"
            bad_output = f"{parent}/../{previous.name}"
            with self.subTest(parent=parent.name):
                self.check("validar", bad_input, status=2)
                self.check("adicionar", bad_input, "Ficticio", "2027-04-01", status=2)
                self.check("calendario", DATE, self.src, "--saida", bad_output,
                           "--sobrescrever", status=2)
                self.assertEqual(self.src.read_bytes(), before)
                self.assertEqual(previous.read_bytes(), b"previous export")
                self.assertEqual(list(self.dir.glob(".*.documentos.lock")), [])
        # Navigation through a genuine directory is still valid.
        child = self.dir / "subdirectory"
        child.mkdir()
        self.assertIn("Documentos válidos: 5",
                      self.check("validar", f"{child}/../{self.src.name}"))

    def test_links_and_safe_calendar(self):
        before = self.src.read_bytes()
        link = self.dir / "atalho.tsv"
        link.symlink_to(self.src)
        self.check("validar", link, status=2)
        self.check("adicionar", link, "Novo", "2027-01-01", status=2)
        directory_link = self.dir / "atalho"
        directory_link.symlink_to(self.dir, target_is_directory=True)
        self.check("validar", directory_link / self.src.name, status=2)
        old = self.dir / "anterior.ics"
        old.write_bytes(b"anterior\n")
        self.check("calendario", DATE, self.src, "--saida", old, status=2)
        self.assertEqual(old.read_bytes(), b"anterior\n")
        new = self.dir / "novo.ics"
        self.check("calendario", DATE, self.src, "--saida", new, "--sem-notas")
        self.assertTrue(new.read_bytes().endswith(b"END:VCALENDAR\r\n"))
        self.check("calendario", DATE, self.src, "--saida", old, "--sobrescrever", "--sem-notas")
        self.assertTrue(old.read_bytes().endswith(b"END:VCALENDAR\r\n"))
        same = self.dir / "origem.ics"
        os.link(self.src, same)
        self.check("calendario", DATE, self.src, "--saida", same, "--sobrescrever", status=2)
        self.assertEqual(self.src.read_bytes(), before)
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    @unittest.skipUnless(sys.platform.startswith("linux"), "Unix inode and permission contract")
    def test_edit_rejects_aliased_catalog_and_lock_files(self):
        before = self.src.read_bytes()
        alias = self.dir / "alias.tsv"
        os.link(self.src, alias)
        self.check("validar", alias)
        self.check("adicionar", self.src, "Novo", "2027-01-01", status=2)
        self.assertEqual(self.src.read_bytes(), before)
        self.assertTrue(os.path.samefile(self.src, alias))
        alias.unlink()

        lock = self.dir / ".docs.tsv.documentos.lock"
        self.assertFalse(lock.exists())
        other = self.dir / "unrelated"
        other.write_bytes(b"")
        os.link(other, lock)
        self.check("adicionar", self.src, "Novo", "2027-01-01", status=2)
        self.assertEqual(self.src.read_bytes(), before)
        self.assertTrue(os.path.samefile(other, lock))
        self.assertEqual(other.read_bytes(), b"")
        lock.unlink()
        lock.write_bytes(b"unrelated")
        self.check("adicionar", self.src, "Novo", "2027-01-01", status=2)
        self.assertEqual(lock.read_bytes(), b"unrelated")
        self.assertEqual(self.src.read_bytes(), before)
        lock.unlink()

        # A catalogue at a reserved sidecar name would replace the inode
        # that concurrent editors depend on.
        self.check("adicionar", lock, "Novo", "2027-01-01", status=2)
        self.assertFalse(lock.exists())

        result = subprocess.run(["java", "-jar", str(JAR), "adicionar",
                                 str(self.src), "Novo", "2027-01-01"],
                                capture_output=True, timeout=30, umask=0)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(lock.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.src.stat().st_mode & 0o777, 0o600)
        self.assertEqual(lock.read_bytes(), b"")
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    @unittest.skipUnless(sys.platform.startswith("linux"), "Unix hard-link contract")
    def test_calendar_rejects_aliased_previous_export(self):
        original = self.src.read_bytes()
        previous = self.dir / "previous.ics"
        previous.write_bytes(b"PREVIOUS_EXPORT")
        alias = self.dir / "alternate.ics"
        os.link(previous, alias)
        result = run("calendario", DATE, self.src, "--saida", previous,
                     "--sobrescrever", "--sem-notas")
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertEqual(result.stdout, b"")
        self.assertEqual(previous.read_bytes(), b"PREVIOUS_EXPORT")
        self.assertTrue(os.path.samefile(previous, alias))
        self.assertEqual(alias.read_bytes(), b"PREVIOUS_EXPORT")
        alias.unlink()
        result = subprocess.run(["java", "-jar", str(JAR), "calendario", DATE,
                                 str(self.src), "--saida", str(previous),
                                 "--sobrescrever", "--sem-notas"], capture_output=True,
                                timeout=30, umask=0)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(previous.read_bytes().endswith(b"END:VCALENDAR\r\n"))
        self.assertNotIn(b"NOTA_INTERNA", previous.read_bytes())
        self.assertEqual(previous.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    @unittest.skipUnless(sys.platform.startswith("linux") and Path("/dev/full").exists(),
                         "Linux output failure device required")
    def test_failed_stdout_is_not_reported_as_success(self):
        original = self.src.read_bytes()
        def send(*args):
            with open("/dev/full", "wb") as destination:
                return subprocess.run(["java", "-jar", str(JAR), *map(str, args)],
                                      stdout=destination, stderr=subprocess.PIPE, timeout=30)
        for args in (("listar", DATE, self.src), ("relatorio", DATE, self.src),
                     ("calendario", DATE, self.src, "--sem-notas")):
            result = send(*args)
            self.assertEqual(result.returncode, 2, result.stderr)
            self.assertIn("Falha ao escrever".encode(), result.stderr)
            self.assertEqual(self.src.read_bytes(), original)
        result = send("adicionar", self.src, "Fictício", "2027-03-01")
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertIn("confira".encode(), result.stderr.lower())
        self.assertIn("antes de repetir".encode(), result.stderr.lower())
        self.assertIn("Fictício".encode(), self.src.read_bytes())
        self.assertEqual(self.check("validar", self.src), "Documentos válidos: 6\n")

    def test_input_preflight_refuses_nonregular_and_oversized_before_export(self):
        original = self.src.read_bytes()
        previous = self.dir / "previous.ics"
        previous.write_bytes(b"previous")
        oversized = self.dir / "oversized.tsv"
        oversized.write_bytes(b"x" * 2_000_001)
        directory = self.dir / "directory.tsv"
        directory.mkdir()
        invalid_inputs = [oversized, directory]
        if hasattr(os, "mkfifo"):
            fifo = self.dir / "waiting.tsv"
            os.mkfifo(fifo)
            invalid_inputs.append(fifo)
        for invalid in invalid_inputs:
            with self.subTest(path=invalid.name):
                self.check("validar", invalid, "--diagnosticos-json", status=2)
                self.check("calendario", DATE, invalid, "--saida", previous,
                           "--sobrescrever", status=2)
                self.assertEqual(previous.read_bytes(), b"previous")
        self.assertEqual(self.src.read_bytes(), original)
        self.assertEqual(oversized.stat().st_size, 2_000_001)
        self.assertEqual(list(self.dir.glob(".documentos-*.tmp")), [])

    def test_size_boundaries(self):
        for rows in (9999, 10000, 10001):
            self.src.write_bytes(HEADER + b"".join(f"Chave {i}\t2027-01-01\n".encode() for i in range(rows)))
            self.check("validar", self.src, status=0 if rows <= 10000 else 2)
        header = EXTENDED.split(b"\n", 1)[0] + b"\n"
        prefix = b"".join(f"Chave {i:05}\t2027-01-01\tGeral\t".encode() +
                          b"x" * 200 + b"\t0\n" for i in range(8500))
        # Reduce excess evenly with a bounded number of shorter, still valid rows.
        rows = prefix.splitlines(keepends=True)
        base = header + b"".join(rows)
        self.assertLess(len(base), 2_000_000)
        for size in (1_999_999, 2_000_000, 2_000_001):
            tail = b""
            while len(base) + len(tail) < size:
                remain = size - len(base) - len(tail)
                label = f"Extra {len(tail):08}\t2027-01-02\tGeral\t".encode()
                overhead = len(label) + 3
                if remain < overhead:
                    # Adjust the previous row rather than introducing a truncated row.
                    self.fail(f"Bad fixture remainder: {remain}")
                n = min(200, remain - overhead)
                if 0 < remain - overhead - n < overhead:
                    n -= overhead - (remain - overhead - n)
                tail += label + b"x" * n + b"\t0\n"
            body = base + tail
            self.assertEqual(len(body), size)
            self.src.write_bytes(body)
            self.check("validar", self.src, status=0 if size <= 2_000_000 else 2)

    def test_diagnostics_lists_rows_without_echoing_values(self):
        body = ("titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\r\n"
                "IDENTIFICAVEL_A\t2027-01-02\tEquipe\tNOTA_1\t1\r\n"
                "IDENTIFICAVEL_B\t2027-02-30\tEquipe\tNOTA_2\t1\r\n"
                "\r\n"
                "IDENTIFICAVEL_C\t2027-01-02\tEquipe\tNOTA_3\t-1\r\n"
                "identificavel_a\t2027-01-02\tEquipe\tNOTA_4\t0\r\n"
                "IDENTIFICAVEL_D\t2027-01-02\tEquipe\r\n").encode()
        self.src.write_bytes(body)
        result = run("validar", self.src, "--diagnosticos")
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertEqual(result.stderr, b"")
        issues = result.stdout.decode().splitlines()
        self.assertEqual([row.split("\t")[0] for row in issues], ["linha", "3", "4", "5", "6", "7"])
        self.assertIn("primeira ocorrência na linha 2", issues[4])
        self.assertNotIn(b"IDENTIFICAVEL", result.stdout.upper())
        self.assertNotIn(b"NOTA_", result.stdout)
        self.assertNotIn(b"Equipe", result.stdout)
        self.assertEqual(self.src.read_bytes(), body)
        self.check("validar", self.src, status=2)
        self.src.write_bytes(EXTENDED)
        self.assertEqual(self.check("validar", self.src, "--diagnosticos"), "linha\tproblema\n")

    def test_diagnostics_stops_at_fatal_file_errors(self):
        for fatal in (b"cabecalho_ruim\n", HEADER + b"\xff", b""):
            self.src.write_bytes(fatal)
            self.check("validar", self.src, "--diagnosticos", status=2)
            self.assertEqual(self.src.read_bytes(), fatal)
        self.assertEqual(list(self.dir.glob("*.lock")), [])

    def test_invalid_input_never_reports_values(self):
        self.src.write_bytes(HEADER + b"SEGREDO\t2026-02-30\n")
        result = run("validar", self.src)
        self.assertEqual(result.returncode, 2)
        self.assertIn(b"Linha 2", result.stderr)
        self.assertNotIn(b"SEGREDO", result.stderr)
        self.assertNotIn(b"2026-02-30", result.stderr)
        output = self.dir / "preservar.ics"
        output.write_bytes(b"versao anterior")
        self.check("calendario", DATE, self.src, "--saida", output, "--sobrescrever", status=2)
        self.assertEqual(output.read_bytes(), b"versao anterior")
        self.src.write_bytes(HEADER + b"\xff\t2027-01-01\n")
        result = run("validar", self.src)
        self.assertEqual(result.returncode, 2)
        self.assertIn(b"UTF-8", result.stderr)


if __name__ == "__main__":
    unittest.main()
