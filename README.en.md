# Documents and Expiry

[Leia em português](README.md) · [Architecture (Portuguese)](ARQUITETURA.md)

A local Kotlin/JVM command-line tool to manage expiry dates in a TSV file, check upcoming expirations and export iCalendar (.ics) events. It does not contact your calendar, send notifications itself, or transmit records over the network. The command names, column headers and diagnostic output are in Portuguese.

## Quick start

Use JDK 17+ and Kotlin 2.1.0 or compatible. From the repository root:

```sh
kotlinc Main.kt Tests.kt -no-reflect -include-runtime -d app.jar
java -jar app.jar --self-test
java -jar app.jar validar examples/documentos.tsv
java -jar app.jar listar 2026-11-08 examples/documentos.tsv
java -jar app.jar relatorio 2026-11-08 examples/documentos.tsv --sem-categorias
java -jar app.jar calendario 2026-11-08 examples/documentos.tsv --sem-notas > validade.ics
```

`validar` checks the entire TSV and prints only the number of valid documents. `listar` prints a filtered TSV; `relatorio` prints counts; `calendario` generates events for manual import. The reference date establishes classifications; the iCalendar DTSTAMP is the actual UTC generation time. All CLI dates use exactly YYYY-MM-DD (years 0001–9999); stored expiry dates remain limited to 1900–9998.

## Local release candidate

With Python 3, Kotlin 2.1.0 and JDK 17 or 21 installed, create an output parent
and run `mkdir -p build && python3 scripts/build_candidate.py build/candidate`.
The script builds and self-tests a standalone JAR, records source/toolchain
metadata and SHA-256 checksums, and includes a synthetic example,
bilingual usage guide and verified runtime notices. Use the official Kotlin
2.1.0 distribution including its license directory. The recipe omits the
unused reflection runtime; see the [third-party inventory](docs/THIRD_PARTY.md).
It never downloads, publishes or overwrites an
existing directory. Verify with `(cd build/candidate && sha256sum -c SHA256SUMS)`.
Run `python3 tests/test_candidate.py -v` to confirm byte-for-byte rebuilding
on the same toolchain and execution outside the checkout. This is a local
validation candidate only; project licensing requires the owner’s decision
and a final rights/security review remains necessary.

## Editing safely

| Command | Purpose |
| --- | --- |
| `adicionar` | Add a document and create the file when needed. |
| `atualizar` | Replace a document identified by its current title and expiry date. |
| `renovar` | Move the expiry to a later date, retaining the other fields. |
| `renovar --simular` | Check the proposed renewal, conflicts and resulting TSV size without writing or locking. |
| `remover --simular` | Check the proposed removal and resulting TSV size without writing or locking. A legacy two-column file may grow when converted to five columns. |
| `remover` | Remove the selected document. |

For example, `java -jar app.jar renovar docs.tsv "Fictional document" 2027-01-15 2028-01-15 --simular` checks the current data snapshot and edit-path restrictions without changing it. Both previews reject reserved lock filenames and hard-link aliases where the Unix link count is available. It does not reserve the renewal or verify write permissions; the actual edit repeats validation under the writer lock.

Required titles and categories must contain at least one Unicode letter, number, punctuation mark or symbol. Isolated combining marks, spaces and format characters alone are rejected; optional notes retain their content. Valid RTL text and joined emoji remain accepted. Use the [complete command reference](README.md#comandos) for argument order, filters and shell examples. Start with a copied synthetic TSV. A legacy file uses `titulo` and `validade`; the extended format adds `categoria`, `notas` and `lembrete_dias`. See the [file format and limits](README.md#formato-de-arquivo).

Text fields reject control characters and Unicode line/paragraph separators (U+2028, U+2029), keeping each TSV record on one line for Unicode-aware readers. Explicit bidirectional text controls (U+061C, U+200E/U+200F, U+202A–U+202E and U+2066–U+2069) are also rejected to avoid visually reordering dates, statuses and labels. Ordinary right-to-left letters and emoji joiners remain supported. Existing files containing these characters are rejected with a line diagnostic and never automatically rewritten.

Before locking a catalogue for editing, an observed zero Unix link count may refer to an inode retired by a concurrent atomic replacement; the authoritative check under the lock still requires exactly one link, and actual hard-link aliases are refused immediately. The CLI checks file size, identity and timestamps before and after its bounded read (including ctime on Unix). Detectable source changes abort the operation before using the data; retry with a stable file. This is not a transactional snapshot: use a trusted directory and avoid concurrent external edits or synchronization.

Use `listar 2026-12-31 examples/documentos.tsv --status proximo --sem-identificacao` for a read-only TSV listing with expiry date, days remaining and status only. Filters and pagination still apply; titles, categories and notes are omitted. There is still one row per document, so dates and counts may be sensitive. Use the aggregate report to disclose counts only.

A TSV or calendar can expose titles, categories and, unless omitted, notes. `--sem-notas` is not anonymization. Use `calendario 2026-12-31 examples/documentos.tsv --status proximo --somente-datas` for a date-only calendar: filters are applied first, then one generic all-day event per distinct expiry date is emitted. Its stable UID derives from that date, not document fields. Titles, categories, notes, per-date document counts and alarms are omitted. Dates may still be sensitive. Do not publish real copies or sync generated calendars to another service without checking what they contain. The project does not provide encryption or multi-user storage.

## Project status

The current implementation is the CLI; Compose and Room are proposals, not dependencies. See the [source map](README.md#arquitetura-e-fluxo-do-cadastro) and [validation guide](docs/GUIA_DE_VALIDACAO.md). No license is specified in this repository.


## Safety and contribution

Run `java -jar app.jar --help` for command syntax and
`python3 tests/test_cli.py app.jar -v` after the Kotlin self-tests. The CLI
returns 0 on success or 2 on invalid input, usage or operation failure.

CLI edits lock a persistent sidecar file in the same folder and validate the
complete new catalogue before atomically replacing the previous file. Use a
trusted local directory and do not remove the lock during active operations.
Intermediate path components must be existing directories, including before `..`; normalization cannot silently redirect an invalid path to another catalogue or export. Edits reject reserved sidecar names, nonempty locks and multiple hard links on providers exposing Unix link counts. New POSIX locks are created with mode 0600. On other filesystems, use a single catalogue path and private permissions. An editor outside this CLI does not share the lock. Before publication, edits compare the original bytes (or initially missing file) again and reject a detected external change. Comparison and replacement are not indivisible: do not edit concurrently outside the CLI. Query commands and dry
runs leave the TSV unchanged. A named calendar output must be new unless you
explicitly add `--sobrescrever`. Like catalogue edits, calendar replacement rejects destinations with multiple hard links when Unix link counts are available. Choose a new name or deliberately remove the alias first. The filesystem must support hard links for
new calendar outputs and atomic replacement for edits. Calendar exports can
still contain titles and categories with `--sem-notas`; use aggregate
`relatorio --sem-categorias` when private values are not needed.

Calendar import and notification behavior depends on the client; Google,
Apple and Outlook were not tested. Use synthetic fixtures when contributing
or reporting a problem. See [contribution guidance](CONTRIBUTING.md) and
[security notes](SECURITY.md).

See the [performance methodology and results](docs/DESEMPENHO.md) for five
synthetic data sizes. These measurements are not deployment guarantees.

Use `java -jar app.jar validar path.tsv --diagnosticos` to report the first
issue on each invalid row without echoing field values. Row errors return
exit code 2 with the diagnostic TSV on stdout; fatal file-level errors go
to stderr. The original `validar` command is unchanged.

### Reports in JSON, CSV or Markdown

Add `--formato json`, `--formato csv` or `--formato markdown` to `relatorio`. These formats return the reference date, window and aggregate counts without titles, categories or notes. Existing filters still work; use `listar` for individual records. Omitting `--formato` preserves the original text output.

Use `relatorio 2026-12-31 examples/documentos.tsv --dias 30 --atencao --formato diario-tsv`
to plan renewals by date without revealing titles, categories or notes. It
returns a TSV with expiry date, remaining days, status and count, one row per
distinct selected date in ascending order (omitting days with no selected
records). All supported report filters are applied first; an empty selection
returns only the header, and the entire input is validated without modification.
Pagination is only supported by `listar`. Dates and counts remain potentially
sensitive; this is not an anonymization guarantee.

Use `--formato mensal-tsv` on the same report command for a monthly workload
forecast. Each selected calendar month (YYYY-MM) has total, expired, due today,
upcoming and valid counts; the four status counts sum to total. Filters are
applied first, empty months are omitted, and an empty selection returns only
the header. No individual dates, titles, categories or notes are included.
The complete input is validated and left unchanged. Monthly counts may still
be sensitive.

For automated triage, `validar FILE.tsv --diagnosticos-json` returns line, status and reason without copying input values. `DATA_NAO_IDENTIFICADA` means an empty expiry date; `DADOS_INCONSISTENTES` covers other row errors. Exit 2 with JSON means the rows need review; fatal file errors still go to stderr. The source TSV is never changed.

The CLI detects stdout write failures and returns exit code 2. If a receipt fails after a mutation or file export, it may already have committed; inspect the catalog or destination before retrying.
