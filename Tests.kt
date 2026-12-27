import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Dependency-free executable regression suite, invoked through --self-test. */
object DocumentTests {
    private var checks = 0
    private val today = LocalDate.parse("2026-12-31")

    private fun assertThat(condition: Boolean, message: String) {
        checks++
        check(condition) { message }
    }

    private fun <T> assertEquals(expected: T, actual: T) {
        checks++
        check(expected == actual) { "Esperado <$expected>, obtido <$actual>" }
    }

    private fun assertFails(block: () -> Unit) {
        checks++
        check(runCatching(block).isFailure) { "Era esperada uma falha de validação" }
    }

    private fun fixture() = listOf(
        Document("CNH; renovar", today.minusDays(1), "Pessoal", "Renovar, urgente", 7),
        Document("Seguro", today, "Veículos", "", 1),
        Document("Passaporte", today.plusDays(10), "Pessoal"),
        Document("Garantia notebook", today.plusDays(90), "Compras")
    )

    private fun testValidation() {
        val doc = Document("CNH", today)
        assertEquals(doc, doc.validated())
        assertFails { doc.copy(title = "").validated() }
        assertFails { doc.copy(title = " ").validated() }
        // Required labels must not disappear in listings and calendar events.
        for (invisible in listOf("\u200b", "\u2060\u00ad", "\u0301\ufe0f", " \u200d ")) {
            assertFails { doc.copy(title = invisible).validated() }
            assertFails { doc.copy(category = invisible).validated() }
        }
        for (visible in listOf("A\u0301", "وثيقة", "👩‍💻", "123", "¡!")) {
            val entry = doc.copy(title = visible, category = visible)
            assertEquals(listOf(entry), parseDocuments(serializeDocuments(listOf(entry))))
        }
        val optionalNotes = doc.copy(notes = "\u200b")
        assertEquals(optionalNotes, optionalNotes.validated())
        assertFails { doc.copy(title = "a".repeat(81)).validated() }
        assertFails { doc.copy(title = "x\nBEGIN:VEVENT").validated() }
        assertFails { doc.copy(title = "x\tvalue").validated() }
        assertFails { doc.copy(category = "").validated() }
        assertFails { doc.copy(category = "a".repeat(41)).validated() }
        assertFails { doc.copy(notes = "a".repeat(201)).validated() }
        assertFails { doc.copy(notes = "bad\rvalue").validated() }
        val emoji = "\uD83D\uDEB2"
        val validUnicode = Document("São João $emoji", today, "Ação $emoji", "Revisão $emoji")
        assertEquals(listOf(validUnicode), parseDocuments(serializeDocuments(listOf(validUnicode))))
        for (bad in listOf("\uD83D", "\uDEB2")) {
            assertFails { serializeDocuments(listOf(doc.copy(title = "X$bad"))) }
            assertFails { serializeDocuments(listOf(doc.copy(category = "X$bad"))) }
            assertFails { serializeDocuments(listOf(doc.copy(notes = "X$bad"))) }
            assertFails { calendar(listOf(doc.copy(title = "X$bad")), today) }
            assertFails { parseDocuments("titulo\tvalidade\nX$bad\t$today\n") }
        }
        for (separator in listOf("\u2028", "\u2029")) {
            assertFails { doc.copy(title = "X${separator}Y").validated() }
            assertFails { doc.copy(category = "X${separator}Y").validated() }
            assertFails { doc.copy(notes = "X${separator}Y").validated() }
        }
        // Bidi formatting controls can reorder the visible dates/status in TSV or calendars.
        for (control in listOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)) {
            val unsafe = "X${control.toChar()}Y"
            assertFails { doc.copy(title = unsafe).validated() }
            assertFails { doc.copy(category = unsafe).validated() }
            assertFails { doc.copy(notes = unsafe).validated() }
        }
        val rtl = Document("وثيقة 👩‍💻", today, "فئة", "Nota em português")
        assertEquals(listOf(rtl), parseDocuments(serializeDocuments(listOf(rtl))))
        assertFails { doc.copy(reminderDays = -1).validated() }
        assertFails { doc.copy(reminderDays = 366).validated() }
        assertFails { doc.copy(date = LocalDate.of(1899, 12, 31)).validated() }
        assertFails { doc.copy(date = LocalDate.of(9999, 1, 1)).validated() }
        assertThat(Document("São João", today).validated().title.contains("ã"), "Unicode deve ser aceito")
    }

    private fun testTsv() {
        val old = "titulo\tvalidade\nCNH\t2026-12-31\n"
        assertEquals(listOf(Document("CNH", today)), parseDocuments(old))
        assertEquals(listOf(Document("CNH", today)), parseDocuments("\uFEFF" + old))
        assertEquals(listOf(Document("CNH", today)), parseDocuments(old.replace("\n", "\r\n")))
        val all = fixture()
        assertEquals(all.sortedBy { it.date }, parseDocuments(serializeDocuments(all)))
        assertThat(serializeDocuments(emptyList()).startsWith("titulo\tvalidade"), "Cabeçalho obrigatório")
        assertFails { parseDocuments("") }
        assertFails { parseDocuments("foo\tbar\n") }
        assertFails { parseDocuments("titulo\tvalidade\n\nCNH\t2026-12-31\n") }
        assertFails { parseDocuments("titulo\tvalidade\nCNH\t2026-12-31\n\n") }
        assertEquals(emptyList<Document>(), parseDocuments("titulo\tvalidade\n"))
        assertFails { parseDocuments("titulo\tvalidade\nCNH\n") }
        val invalidDate = runCatching {
            parseDocuments("titulo\tvalidade\nCNH\t2026-12-31\nRG\t2026-02-30\n")
        }.exceptionOrNull()
        assertEquals("Linha 3: Validade inválida; use AAAA-MM-DD", invalidDate?.message)
        val invalidExtendedDate = runCatching {
            parseDocuments("titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\nCNH\t8/11/2026\tGeral\t\t0\n")
        }.exceptionOrNull()
        assertEquals("Linha 2: Validade inválida; use AAAA-MM-DD", invalidExtendedDate?.message)
        assertFails { parseDocuments("titulo\tvalidade\nCNH\t2026-12-31\textra\n") }
        assertFails { parseDocuments("titulo\tvalidade\nCNH\t2026-12-31\ncnH\t2026-12-31\n") }
        for (invalidReminder in listOf("TEXTO-FICTICIO", "9999999999999999999", "")) {
            val invalid = runCatching {
                parseDocuments(
                    "titulo\tvalidade\tcategoria\tnotas\tlembrete_dias\n" +
                        "Primeira ficha\t2026-12-31\tGeral\t\t0\n" +
                        "Segunda ficha\t2026-12-31\tGeral\t\t$invalidReminder\n"
                )
            }.exceptionOrNull()
            assertEquals("Linha 3: Lembrete inválido (lembrete_dias); use um inteiro de 0 a 365", invalid?.message)
        }
        assertFails { serializeDocuments(listOf(Document("A", today), Document("a", today))) }
        assertFails { parseDocuments("x".repeat(2_000_001)) }
        val largeCollection = (1..10_000).map { Document("D$it", today, notes = "x".repeat(200)) }
        assertFails { serializeDocuments(largeCollection) }
    }

    private fun testMutations() {
        val original = fixture()
        val added = addDocument(original, Document("Certificado", today.plusDays(50)))
        assertEquals(5, added.size)
        assertEquals(4, original.size)
        assertFails { addDocument(original, original.first()) }
        assertFails { addDocument(original, original.first().copy(title = "cnh; RENOVAR")) }
        val removed = removeDocument(added, "CERTIFICADO", today.plusDays(50))
        assertEquals(original, removed)
        assertFails { removeDocument(original, "Inexistente", today) }
        val replaced = updateDocument(original, "seguro", today, Document("Seguro", today.plusDays(30)))
        assertEquals(today.plusDays(30), replaced[1].date)
        assertFails { updateDocument(original, "Inexistente", today, Document("A", today)) }
        assertFails { updateDocument(original, "Seguro", today, original.first()) }
        assertEquals("a|2026-12-31", documentKey(Document(" A ", today)))
    }

    private fun testStatusAndReport() {
        val rows = listDocuments(fixture(), today)
        assertEquals(4, rows.size)
        assertEquals(listOf(-1L, 0L, 10L, 90L), rows.map { it.daysRemaining })
        assertEquals(listOf(ExpiryStatus.VENCIDO, ExpiryStatus.VENCE_HOJE, ExpiryStatus.PROXIMO, ExpiryStatus.EM_DIA), rows.map { it.status })
        assertEquals(3, listDocuments(fixture(), today, onlyAttention = true).size)
        assertEquals(2, listDocuments(fixture(), today, category = "pessoal").size)
        assertEquals(0, listDocuments(fixture(), today, category = "Inexistente").size)
        assertEquals(ExpiryStatus.EM_DIA, classifyDocument(Document("A", today.plusDays(1)), today, 0).status)
        assertEquals(ExpiryStatus.PROXIMO, classifyDocument(Document("A", today.plusDays(1)), today, 1).status)
        assertFails { classifyDocument(Document("A", today), today, -1) }
        assertFails { listDocuments(fixture(), today, 3651) }
        val report = buildReport(fixture(), today)
        assertEquals(4, report.total)
        assertEquals(1, report.expired)
        assertEquals(1, report.dueToday)
        assertEquals(1, report.upcoming)
        assertEquals(1, report.valid)
        assertEquals(2, report.byCategory["Pessoal"])
        assertEquals(0, buildReport(emptyList(), today).total)
        assertEquals(0, buildReport(emptyList(), today).expired)
    }

    private val timestamp = Regex("(?m)^DTSTAMP:([0-9]{8}T[0-9]{6}Z)")
    private fun ignoreStamp(ics: String): String = timestamp.replace(ics, "DTSTAMP:<UTC>")

    private fun testCalendar() {
        val ics = calendar(fixture(), today)
        assertThat(ics.startsWith("BEGIN:VCALENDAR\r\n"), "Cabeçalho ICS")
        assertThat(ics.endsWith("END:VCALENDAR\r\n"), "Rodapé ICS")
        assertEquals(4, "BEGIN:VEVENT".toRegex().findAll(ics).count())
        assertThat(ics.contains("DTEND;VALUE=DATE:20270101"), "Evento de dia inteiro")
        assertThat(ics.contains("SUMMARY:CNH\\; renovar"), "Escapar ponto e vírgula")
        assertThat(ics.contains("DESCRIPTION:Renovar\\, urgente"), "Escapar vírgula")
        assertThat(ics.contains("TRIGGER:-P7D"), "Lembrete em dias")
        assertThat(ics.contains("CATEGORIES:Pessoal"), "Categoria no calendário")
        assertEquals(ignoreStamp(ics), ignoreStamp(calendar(fixture(), today)))
        val stamps = timestamp.findAll(ics).map { it.groupValues[1] }.toSet()
        assertEquals(1, stamps.size)
        val stamp = java.time.LocalDateTime.parse(stamps.single(),
            java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'"))
            .toInstant(java.time.ZoneOffset.UTC)
        assertThat(java.time.Duration.between(stamp, Instant.now()).abs().seconds < 10, "DTSTAMP usa criação UTC")
        assertThat(timestamp.containsMatchIn(calendar(fixture(), LocalDate.of(1, 1, 1))), "Primeiro ano válido")
        assertThat(timestamp.containsMatchIn(calendar(fixture(), LocalDate.of(9999, 12, 31))), "Último ano válido")
        assertFails { calendar(fixture(), LocalDate.of(0, 1, 1)) }
        assertFails { calendar(fixture(), LocalDate.of(10_000, 1, 1)) }
        assertThat(calendar(emptyList(), today).contains("END:VCALENDAR"), "Calendário vazio")
        assertEquals("a\\\\b\\;c\\,d\\ne", escapeIcs("a\\b;c,d\ne"))
        val long = "Título" + "á".repeat(70)
        val folded = foldIcsLine("SUMMARY:" + long)
        assertThat(folded.contains("\r\n "), "Linha longa deve dobrar")
        assertEquals("SUMMARY:" + long, folded.replace("\r\n ", ""))
        assertThat(folded.split("\r\n").all { it.toByteArray(StandardCharsets.UTF_8).size <= 75 }, "Limite UTF-8")
        assertFails { calendar(listOf(Document("X\nY", today)), today) }
        assertFails { calendar(listOf(Document("X", today), Document("x", today)), today) }
    }

    private fun testPersistenceAndCli() {
        val directory = Files.createTempDirectory("documentos-test-")
        val file = File(directory.toFile(), "documentos.tsv")
        try {
            val original = directory.resolve("original.tsv")
            val link = directory.resolve("symbolic-register.tsv")
            Files.writeString(original, "unmodified")
            try {
                Files.createSymbolicLink(link, original.fileName)
                assertFails { saveDocuments(link.toFile(), fixture()) }
                assertEquals("unmodified", Files.readString(original))
            } finally {
                Files.deleteIfExists(link)
                Files.deleteIfExists(original)
            }
            saveDocuments(file, fixture())
            assertEquals(fixture().sortedBy { it.date }, readDocuments(file))
            assertThat(executeCommand(arrayOf("listar", today.toString(), file.path)).contains("VENCIDO"), "Listagem CLI")
            assertThat(executeCommand(arrayOf("relatorio", today.toString(), file.path)).contains("Total: 4"), "Relatório CLI")
            assertThat(executeCommand(arrayOf("calendario", today.toString(), file.path)).contains("BEGIN:VCALENDAR"), "Calendário CLI")
            assertThat(executeCommand(arrayOf(today.toString(), file.path)).contains("BEGIN:VCALENDAR"), "Compatibilidade CLI")
            assertThat(executeCommand(arrayOf("listar", today.toString(), file.path, "--dias", "0")).contains("EM_DIA"), "Janela CLI")
            assertThat(executeCommand(arrayOf("adicionar", file.path, "RG", "2027-01-05", "Pessoal", "Atualizar", "3")).contains("adicionado"), "Adicionar CLI")
            assertEquals(5, readDocuments(file).size)
            assertThat(executeCommand(arrayOf("atualizar", file.path, "RG", "2027-01-05", "RG", "2027-01-06")).contains("atualizado"), "Atualizar CLI")
            assertThat(readDocuments(file).any { it.title == "RG" && it.date == LocalDate.parse("2027-01-06") }, "Persistência da atualização")
            assertThat(executeCommand(arrayOf("remover", file.path, "RG", "2027-01-06")).contains("removido"), "Remover CLI")
            assertEquals(4, readDocuments(file).size)
            assertFails { executeCommand(arrayOf("listar", today.toString(), file.path, "--dias", "-1")) }
            assertFails { executeCommand(arrayOf("comando-desconhecido")) }
            assertFails { executeCommand(arrayOf("remover", file.path, "Não existe", "2026-12-31")) }
            val before = file.readText()
            assertFails { executeCommand(arrayOf("adicionar", file.path, "Seguro", "2026-12-31")) }
            assertEquals(before, file.readText())
            assertFails { readDocuments(File(directory.toFile(), "ausente.tsv")) }
            val invalidUtf8 = File(directory.toFile(), "invalid.tsv")
            invalidUtf8.writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
            assertFails { readDocuments(invalidUtf8) }
            val oversized = File(directory.toFile(), "oversized.tsv")
            oversized.writeBytes(ByteArray(2_000_001))
            assertFails { readDocuments(oversized) }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun testListFilters() {
        val path = Files.createTempFile("documentos-filtro-", ".tsv")
        try {
            saveDocuments(path.toFile(), fixture() + Document("Identidade", today.plusDays(50), "Pessoal"))
            val original = Files.readString(path)
            fun list(vararg flags: String): String =
                executeCommand(arrayOf("listar", today.toString(), path.toString(), *flags))
            fun titles(output: String) = output.trimEnd().lines().drop(1).map { it.substringBefore('\t') }

            assertEquals(listOf("CNH; renovar", "Passaporte", "Identidade"),
                titles(list("--categoria", "pEsSoAl")))
            assertEquals(listOf("CNH; renovar", "Seguro", "Passaporte"), titles(list("--atencao")))
            assertEquals(listOf("CNH; renovar", "Passaporte"),
                titles(list("--atencao", "--dias", "10", "--categoria", "Pessoal")))
            assertEquals(listOf("CNH; renovar"),
                titles(list("--categoria", "Pessoal", "--atencao", "--dias", "9")))
            assertEquals(emptyList<String>(), titles(list("--categoria", "Ausente")))
            assertFails { list("--categoria") }
            assertFails { list("--categoria", " ") }
            assertFails { list("--categoria", "--atencao") }
            assertFails { list("--categoria", "Pessoal", "--categoria", "Compras") }
            assertFails { list("--atencao", "--atencao") }
            assertFails { list("--dias", "0", "--dias", "1") }
            assertEquals(original, Files.readString(path))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testReportGroupsCategoryCapitalization() {
        val path = Files.createTempFile("documentos-categorias-", ".tsv")
        try {
            val documents = listOf(
                Document("Registro B", today.plusDays(1), "PESSOAL"),
                Document("Registro C", today, "Trabalho"),
                Document("Registro A", today.minusDays(1), "Pessoal")
            )
            saveDocuments(path.toFile(), documents)
            val original = Files.readAllBytes(path)
            fun report(vararg flags: String) =
                executeCommand(arrayOf("relatorio", today.toString(), path.toString(), *flags))
                    .trimEnd().lines()
            assertEquals(listOf("Total: 2", "Vencidos: 1", "Vencem hoje: 0",
                "Próximos: 1", "Em dia: 0", "Pessoal: 2"), report("--categoria", "peSSOal"))
            assertEquals(listOf("Pessoal: 2", "Trabalho: 1"), report().drop(5))
            assertEquals(mapOf("Pessoal" to 2, "Trabalho" to 1), buildReport(documents, today).byCategory)
            assertThat(original.contentEquals(Files.readAllBytes(path)), "Relatório não altera o TSV")
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testCalendarFilters() {
        val path = Files.createTempFile("documentos-exportacao-", ".tsv")
        try {
            saveDocuments(path.toFile(), fixture())
            val original = Files.readString(path)
            fun export(vararg flags: String): String =
                executeCommand(arrayOf("calendario", today.toString(), path.toString(), *flags))

            val legacy = executeCommand(arrayOf(today.toString(), path.toString()))
            assertEquals(ignoreStamp(legacy), ignoreStamp(export()))
            assertThat(export().contains("DESCRIPTION:Renovar\\, urgente"), "Notas preservadas por padrão")
            val shared = export("--sem-notas", "--categoria", "pEsSoAl", "--dias", "10", "--atencao")
            assertEquals(2, shared.lineSequence().count { it == "BEGIN:VEVENT" })
            assertThat(shared.contains("SUMMARY:Passaporte"), "Inclui o último dia da janela")
            assertThat(shared.contains("BEGIN:VALARM"), "Mantém o lembrete ao omitir notas")
            assertThat(!shared.contains("urgente"), "Não exporta notas no modo sem notas")
            assertThat(!shared.contains("Garantia notebook"), "Categoria não selecionada deve ficar de fora")
            assertEquals(1, export("--dias", "9", "--atencao", "--categoria", "Pessoal")
                .lineSequence().count { it == "BEGIN:VEVENT" })
            val empty = export("--categoria", "Não existe")
            assertThat(empty.endsWith("END:VCALENDAR\r\n"), "Calendário vazio mantém o contêiner")
            assertThat(!empty.contains("BEGIN:VEVENT"), "Calendário vazio não tem eventos")
            assertFails { export("--sem-notas", "--sem-notas") }
            assertFails { export("--dias", "-1") }
            assertFails { executeCommand(arrayOf("listar", today.toString(), path.toString(), "--sem-notas")) }
            assertEquals(original, Files.readString(path))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testCalendarKeepsDistinctIdsForTitlesAndCategoriesWithPipes() {
        val input = Files.createTempFile("documentos-uid-", ".tsv")
        try {
            val first = Document("Documento", today, "2027-01-01|Pessoal", "Nota fictícia")
            val second = Document("Documento|2026-12-31", today.plusDays(1), "Pessoal")
            val regular = Document("Documento comum", today, "Geral")
            saveDocuments(input.toFile(), listOf(first, second, regular))
            val original = Files.readAllBytes(input)
            fun export(vararg flags: String) =
                executeCommand(arrayOf("calendario", today.toString(), input.toString(), *flags))
            fun ids(ics: String) = ics.lineSequence().filter { it.startsWith("UID:") }.toList()

            val all = ids(export())
            assertEquals(3, all.size)
            assertEquals(3, all.distinct().size)
            val selected = ids(export("--categoria", first.category, "--sem-notas")).single()
            assertThat(selected in all, "Exportação seletiva mantém o mesmo UID")
            assertEquals(selected, ids(export("--categoria", first.category)).single())
            assertThat(selected != ids(export("--categoria", second.category)).single(),
                "Cada documento conserva seu próprio UID quando exportado sozinho")
            val legacyId = UUID.nameUUIDFromBytes("Documento comum|2026-12-31".toByteArray(StandardCharsets.UTF_8))
            assertEquals("UID:$legacyId@documentos-validade.local", ids(export("--categoria", regular.category)).single())
            assertThat(original.contentEquals(Files.readAllBytes(input)), "Exportação não altera o TSV")
        } finally {
            Files.deleteIfExists(input)
        }
    }

    private fun testCalendarFileOutput() {
        val directory = Files.createTempDirectory("documentos-ics-")
        val input = directory.resolve("origem.tsv")
        val output = directory.resolve("destino.ics")
        try {
            saveDocuments(input.toFile(), fixture())
            val original = Files.readAllBytes(input).toList()
            Files.writeString(output, "anterior")
            fun export(vararg flags: String) =
                executeCommand(arrayOf("calendario", today.toString(), input.toString(), *flags))

            assertFails { export("--saida", output.toString()) }
            assertEquals("anterior", Files.readString(output))
            assertFails { export("--sobrescrever") }
            assertEquals("Calendário salvo\n",
                export("--saida", output.toString(), "--sobrescrever", "--sem-notas", "--categoria", "Pessoal"))
            val generated = Files.readString(output)
            assertEquals(ignoreStamp(export("--sem-notas", "--categoria", "Pessoal")), ignoreStamp(generated))
            assertThat(generated.endsWith("END:VCALENDAR\r\n"), "Preserva CRLF")
            assertThat(!generated.contains("urgente"), "Filtro também vale no arquivo")
            assertEquals(original, Files.readAllBytes(input).toList())

            for (invalidDay in listOf("0000-01-01", "+10000-01-01")) {
                assertFails {
                    executeCommand(arrayOf("calendario", invalidDay, input.toString(), "--saida", output.toString()))
                }
                assertFails { executeCommand(arrayOf(invalidDay, input.toString())) }
                assertEquals(generated, Files.readString(output))
                assertEquals(original, Files.readAllBytes(input).toList())
            }

            assertFails { export("--saida") }
            assertFails { export("--saida", " ") }
            assertFails { export("--saida", "--sem-notas") }
            assertFails { export("--saida", output.toString(), "--saida", output.toString()) }
            assertFails { export("--saida", directory.resolve("sub/arquivo.ics").toString()) }
            assertFails { export("--saida", directory.resolve("arquivo.txt").toString()) }
            assertFails {
                executeCommand(arrayOf("listar", today.toString(), input.toString(), "--saida", output.toString()))
            }

            val symbolic = Files.createSymbolicLink(directory.resolve("vinculo.ics"), output.fileName)
            assertFails { export("--saida", symbolic.toString()) }
            val hard = Files.createLink(directory.resolve("entrada-vinculada.ics"), input)
            assertFails { export("--saida", hard.toString(), "--sobrescrever") }
            assertEquals(original, Files.readAllBytes(input).toList())

            Files.writeString(input, "titulo\tvalidade\nRegistro fictício\t2026-02-30\n")
            assertFails { export("--saida", output.toString()) }
            assertEquals(generated, Files.readString(output))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun testActiveReminderFilters() {
        val path = Files.createTempFile("documentos-lembretes-", ".tsv")
        try {
            saveDocuments(path.toFile(), listOf(
                Document("Vencido", LocalDate.parse("2026-12-30"), "Equipe", "", 10),
                Document("Hoje", LocalDate.parse("2026-12-31"), "Equipe", "", 1),
                Document("Sem alarme", LocalDate.parse("2026-12-31"), "Equipe"),
                Document("Limite", LocalDate.parse("2027-01-10"), "Equipe", "Nota", 10),
                Document("Fora", LocalDate.parse("2027-01-11"), "Equipe", "", 10),
                Document("Outra", LocalDate.parse("2027-01-01"), "Pessoal", "", 2)
            ))
            val original = Files.readString(path)
            fun query(command: String, vararg flags: String) =
                executeCommand(arrayOf(command, "2026-12-31", path.toString(), "--lembrete-ativo", *flags))
            val rows = query("listar", "--dias", "1", "--categoria", "eQuIpE").trimEnd().lines()
            assertEquals(listOf("Hoje", "Limite"), rows.drop(1).map { it.substringBefore('\t') })
            assertThat(rows.last().endsWith("\tEM_DIA"), "A janela de status não muda")
            val report = query("relatorio", "--categoria", "Equipe")
            assertEquals("Total: 2", report.lineSequence().first())
            assertThat(report.contains("Equipe: 2"), "Relatório contabiliza só os selecionados")
            val ics = query("calendario", "--categoria", "Equipe", "--sem-notas")
            assertEquals(listOf("SUMMARY:Hoje", "SUMMARY:Limite"),
                ics.lineSequence().filter { it.startsWith("SUMMARY:") }.toList())
            assertThat(!ics.contains("Nota"), "Opção de privacidade permanece")
            assertEquals("Total: 1", query("relatorio", "--categoria", "Equipe", "--dias", "1", "--atencao")
                .lineSequence().first())
            assertFails { query("listar", "--lembrete-ativo") }
            assertEquals(original, Files.readString(path))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testExpiryDateRange() {
        val path = Files.createTempFile("documentos-validade-periodo-", ".tsv")
        try {
            saveDocuments(path.toFile(), fixture())
            val original = Files.readString(path)
            fun query(command: String, vararg flags: String) =
                executeCommand(arrayOf(command, "2026-12-31", path.toString(), *flags))
            val range = arrayOf("--validade-entre", "2026-12-30", "2027-01-10")
            val rows = query("listar", *range, "--categoria", "pessoal").trimEnd().lines().drop(1)
            assertEquals(listOf("CNH; renovar", "Passaporte"), rows.map { it.substringBefore('\t') })
            assertEquals("Total: 3", query("relatorio", *range).lineSequence().first())
            assertEquals("Total: 2", query("relatorio", *range, "--atencao", "--dias", "1")
                .lineSequence().first())
            val allCalendar = query("calendario")
            val selectedCalendar = query("calendario", *range, "--sem-notas")
            fun uids(calendar: String) = calendar.lineSequence().filter { it.startsWith("UID:") }.toList()
            assertEquals(4, uids(allCalendar).size)
            assertEquals(uids(allCalendar).take(3), uids(selectedCalendar))
            assertThat(!selectedCalendar.contains("urgente"), "Mantém privacidade do calendário")
            val exact = arrayOf("--validade-entre", "2026-12-31", "2026-12-31")
            assertEquals("Total: 1", query("relatorio", *exact, "--lembrete-ativo").lineSequence().first())
            assertEquals("Total: 0", query("relatorio", "--validade-entre", "2026-01-01", "2026-01-03")
                .lineSequence().first())
            assertFails { query("listar", "--validade-entre") }
            assertFails { query("listar", "--validade-entre", "2026-01-01") }
            assertFails { query("listar", "--validade-entre", "2026-02-30", "2027-01-10") }
            assertFails { query("relatorio", "--validade-entre", "2027-01-10", "2026-12-31") }
            assertFails { query("calendario", *range, *range) }
            assertEquals(original, Files.readString(path))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testTsvPhysicalRowsForDuplicatesAndBlankLines() {
        val duplicate = "titulo\tvalidade\r\nA\t2027-01-01\r\nB\t2027-01-01\r\na\t2027-01-01\r\n"
        assertEquals("Linha 4: documento duplicado (primeira ocorrência na linha 2)",
            runCatching { parseDocuments(duplicate) }.exceptionOrNull()?.message)
        val blank = "titulo\tvalidade\nA\t2027-01-01\n   \nB\t2027-01-01\n"
        assertEquals("Linha 3: Linha TSV em branco",
            runCatching { parseDocuments(blank) }.exceptionOrNull()?.message)
        assertEquals(2, parseDocuments("titulo\tvalidade\nA\t2027-01-01\na\t2027-01-02\n").size)
    }

    private fun testExactStatusFilters() {
        val path = Files.createTempFile("documentos-status", ".tsv")
        try {
            val original = "titulo\tvalidade\nAntigo\t2026-12-30\nHoje\t2026-12-31\nLimite\t2027-01-07\nFora\t2027-01-08\n"
            Files.writeString(path, original)
            fun query(command: String, vararg options: String) =
                executeCommand(arrayOf(command, "2026-12-31", path.toString(), *options))

            assertEquals(listOf("Limite"), query("listar", "--dias", "7", "--status", "proximo")
                .lineSequence().drop(1).filter { it.isNotEmpty() }.map { it.substringBefore('\t') }.toList())
            val secondPage = query("listar", "--dias", "7", "--atencao", "--limite", "1", "--pagina", "2")
            assertEquals(listOf("titulo\tvalidade\tcategoria\tdias_restantes\tstatus", "Hoje\t2026-12-31\tGeral\t0\tVENCE_HOJE"),
                secondPage.trimEnd().lines())
            assertEquals(1, query("listar", "--limite", "2", "--pagina", "2147483647").trimEnd().lines().size)
            assertEquals("Antigo", query("listar", "--limite", "1").lines()[1].substringBefore('\t'))
            assertFails { query("listar", "--pagina", "2") }
            assertFails { query("listar", "--limite", "0") }
            assertFails { query("listar", "--limite", "1", "--pagina", "0") }
            assertFails { query("relatorio", "--limite", "1") }
            assertFails { query("calendario", "--limite", "1") }
            assertEquals("Total: 1", query("relatorio", "--dias", "7", "--status", "em-dia").lineSequence().first())
            assertEquals(listOf("Total: 1", "Vencidos: 0", "Vencem hoje: 1", "Próximos: 0", "Em dia: 0"),
                query("relatorio", "--status", "vence-hoje", "--sem-categorias").trimEnd().lines())
            assertFails { query("listar", "--sem-categorias") }
            assertFails { query("calendario", "--sem-categorias") }
            assertFails { query("relatorio", "--sem-categorias", "--sem-categorias") }
            assertEquals("Total: 0", query("relatorio", "--dias", "7", "--status", "em-dia", "--atencao").lineSequence().first())
            val selected = query("calendario", "--status", "vence-hoje", "--sem-notas")
            assertEquals(listOf("SUMMARY:Hoje"), selected.lineSequence().filter { it.startsWith("SUMMARY:") }.toList())
            assertFails { query("listar", "--status", "invalido") }
            assertFails { query("listar", "--status", "vencido", "--status", "vence-hoje") }
            assertEquals(original, Files.readString(path))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testValidateCommand() {
        val directory = Files.createTempDirectory("documentos-validar-").toFile()
        try {
            val path = File(directory, "backup.tsv")
            fun validate(vararg extra: String) =
                executeCommand(arrayOf("validar", path.path, *extra))
            val valid = "titulo\tvalidade\nDocumento fictício\t2026-12-31\n"
            path.writeText(valid)
            assertEquals("Documentos válidos: 1\n", validate())
            assertEquals(valid, path.readText())
            assertFails { validate("--sem-notas") }
            val invalid = valid + "Documento fictício\t2026-12-31\n"
            path.writeText(invalid)
            assertFails { validate() }
            assertEquals(invalid, path.readText())
            path.writeText("titulo\tvalidade\n")
            assertEquals("Documentos válidos: 0\n", validate())
            path.delete()
            assertFails { validate() }
            assertThat(!path.exists(), "Validação não pode criar catálogo ausente")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun testRenewCommand() {
        val path = Files.createTempFile("documentos-renovar", ".tsv")
        try {
            val old = LocalDate.parse("2027-01-05")
            val existing = Document("Cartão", old, "Equipe", "Nota fictícia", 15)
            val conflicting = existing.copy(date = old.plusDays(7), notes = "Outro registro")
            val file = path.toFile()
            saveDocuments(file, listOf(existing, conflicting))
            val preserved = file.readBytes().toList()
            fun renew(title: String, date: LocalDate, vararg extra: String) =
                executeCommand(arrayOf("renovar", file.path, title, old.toString(), date.toString(), *extra))
            assertFails { renew("Cartão", old.plusDays(7)) }
            assertFails { renew("Cartão", old) }
            assertFails { renew("Cartão", old.minusDays(1)) }
            assertFails { renew("Ausente", old.plusDays(30)) }
            assertFails { renew("Cartão", old.plusDays(30), "extra") }
            assertEquals("Simulação: 1 documento seria renovado; cadastro não alterado\n",
                renew("cartão", old.plusDays(30), "--simular"))
            assertFails { renew("Cartão", old.plusDays(7), "--simular") }
            assertFails { renew("Cartão", old, "--simular") }
            assertFails { renew("Ausente", old.plusDays(30), "--simular") }
            assertEquals(preserved, file.readBytes().toList())
            assertEquals("Documento renovado\n", renew("cartão", old.plusDays(30)))
            assertEquals(listOf(conflicting, existing.copy(date = old.plusDays(30))), readDocuments(file))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testRemovePreview() {
        val path = Files.createTempFile("documentos-simular-remocao", ".tsv")
        try {
            val original = "titulo\tvalidade\r\nDocumento fictício\t2027-01-15\r\n".toByteArray()
            Files.write(path, original)
            fun remove(title: String, date: String, vararg extra: String) =
                executeCommand(arrayOf("remover", path.toString(), title, date, *extra))
            assertEquals("Simulação: 1 documento seria removido; cadastro não alterado\n",
                remove("documento fictício", "2027-01-15", "--simular"))
            assertFails { remove("Documento fictício", "2027-01-16", "--simular") }
            assertFails { remove("Documento fictício", "2027-01-15", "--outra") }
            assertEquals(original.toList(), Files.readAllBytes(path).toList())
            assertEquals("Documento removido\n", remove("Documento fictício", "2027-01-15"))
            assertEquals(emptyList(), readDocuments(path.toFile()))
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun testExternalCatalogueChange() {
        val directory = Files.createTempDirectory("documentos-conflict-").toFile()
        val target = File(directory, "catalogo.tsv")
        val original = "titulo\tvalidade\nOriginal\t2027-01-01\n"
        val external = "titulo\tvalidade\nAlterado\t2027-01-02\n"
        try {
            target.writeText(original)
            assertFails {
                editDocuments(target) { documents ->
                    target.writeText(external)
                    addDocument(documents, Document("Novo", today))
                }
            }
            assertEquals(external, target.readText())
            target.delete()
            assertFails {
                editDocuments(target, allowCreate = true) { documents ->
                    target.writeText(external)
                    addDocument(documents, Document("Novo", today))
                }
            }
            assertEquals(external, target.readText())
            target.writeText(original)
            assertFails {
                editDocuments(target) { documents ->
                    target.delete()
                    addDocument(documents, Document("Novo", today))
                }
            }
            assertThat(!target.exists(), "Cadastro removido externamente não pode ser recriado")
            assertThat(directory.listFiles()!!.none { it.name.endsWith(".tmp") }, "Sem temporário residual")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun testStableCatalogueRead() {
        val directory = Files.createTempDirectory("documentos-leitura-").toRealPath()
        try {
            val path = directory.resolve("catalogo.tsv")
            val original = "titulo\tvalidade\nRegistro A\t2026-12-31\n"
            val edited = original.replace("Registro A", "Registro B")
            Files.writeString(path, original)
            assertEquals(original, readTsvBytes(path).toString(StandardCharsets.UTF_8))

            // Deterministic same-size external edit after reading, before use.
            val previousTime = Files.getLastModifiedTime(path)
            val changed = runCatching {
                readTsvBytes(path) { source ->
                    val bytes = Files.readAllBytes(source)
                    Files.writeString(source, edited)
                    Files.setLastModifiedTime(source, java.nio.file.attribute.FileTime.fromMillis(
                        previousTime.toMillis() + 2000
                    ))
                    bytes
                }
            }.exceptionOrNull()
            assertEquals("Cadastro alterado durante a leitura; releia e tente novamente", changed?.message)
            assertEquals(edited, Files.readString(path))

            // A replacement of identical bytes/mtime is still a different
            // file where the provider exposes a file identity.
            Files.writeString(path, original)
            val oldIdentity = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes::class.java)
            if (oldIdentity.fileKey() != null) {
                val replacement = directory.resolve("substituto.tsv")
                Files.writeString(replacement, original)
                Files.setLastModifiedTime(replacement, oldIdentity.lastModifiedTime())
                assertFails {
                    readTsvBytes(path) { source ->
                        val bytes = Files.readAllBytes(source)
                        Files.move(replacement, source, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                        bytes
                    }
                }
                assertEquals(original, Files.readString(path))
            }

            // No output or rewrite on truncation, growth or disappearance.
            for (external in listOf("", original + "Registro C\t2027-01-01\n", null)) {
                Files.writeString(path, original)
                assertFails {
                    readTsvBytes(path) { source ->
                        val bytes = Files.readAllBytes(source)
                        if (external == null) Files.delete(source) else Files.writeString(source, external)
                        bytes
                    }
                }
                assertEquals(external, if (Files.exists(path)) Files.readString(path) else null)
            }

            // Reject an oversized input before trying to read it.
            Files.write(path, ByteArray(2_000_001))
            var entered = false
            assertFails {
                readTsvBytes(path) {
                    entered = true
                    Files.readAllBytes(it)
                }
            }
            assertThat(!entered, "Arquivo grande deve ser recusado antes da leitura")
            assertEquals(2_000_001L, Files.size(path))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun testLinkCountBeforeWriterLock() {
        // A concurrent atomic rename can retire the inode sampled by stat
        // before the cooperative writer lock has been acquired.
        assertThat(runCatching { requireSingleLink(0, beforeWriterLock = true) }.isSuccess,
            "Pré-verificação deve aguardar o lock após observar inode retirado")
        assertFails { requireSingleLink(0) }
        assertFails { requireSingleLink(2, beforeWriterLock = true) }
        assertFails { requireSingleLink(2) }
        assertThat(runCatching { requireSingleLink(1, beforeWriterLock = true) }.isSuccess,
            "Arquivo comum permitido na pré-verificação")
        assertThat(runCatching { requireSingleLink(1) }.isSuccess, "Arquivo comum permitido sob lock")
    }

    fun runAll() {
        testLinkCountBeforeWriterLock()
        testStableCatalogueRead()
        testExternalCatalogueChange()
        testRemovePreview()
        testRenewCommand()
        testValidateCommand()
        testValidation()
        testTsv()
        testTsvPhysicalRowsForDuplicatesAndBlankLines()
        testMutations()
        testStatusAndReport()
        testCalendar()
        testPersistenceAndCli()
        testListFilters()
        testReportGroupsCategoryCapitalization()
        testActiveReminderFilters()
        testExpiryDateRange()
        testExactStatusFilters()
        testCalendarFilters()
        testCalendarFileOutput()
        testCalendarKeepsDistinctIdsForTitlesAndCategoriesWithPipes()
        println("$checks verificações aprovadas")
    }
}
