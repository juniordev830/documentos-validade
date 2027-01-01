import java.io.File
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.OpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption.*
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

private const val MAX_DOCUMENTS = 10_000
private const val MAX_FILE_BYTES = 2_000_000L
private const val HEADER = "titulo\tvalidade\tcategoria\tnotas\tlembrete_dias"
private val CATEGORY_ORDER = String.CASE_INSENSITIVE_ORDER
private val ICS_TIMESTAMP = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", java.util.Locale.ROOT)
    .withZone(ZoneOffset.UTC)

/** A due date and its optional grouping, notes and advance reminder. */
data class Document(
    val title: String,
    val date: LocalDate,
    val category: String = "Geral",
    val notes: String = "",
    val reminderDays: Int = 0
) {
    fun validated(): Document {
        validateText(title, "Título", 80, allowEmpty = false)
        validateText(category, "Categoria", 40, allowEmpty = false)
        validateText(notes, "Notas", 200, allowEmpty = true)
        require(date.year in 1900..9998) { "Ano de validade fora do intervalo permitido" }
        require(reminderDays in 0..365) { "Lembrete deve estar entre 0 e 365 dias" }
        return this
    }
}

private fun validateText(value: String, field: String, maximum: Int, allowEmpty: Boolean) {
    require(allowEmpty || value.isNotBlank()) { "$field não pode estar vazio" }
    require(value.length <= maximum) { "$field excede $maximum caracteres" }
    require(StandardCharsets.UTF_8.newEncoder().canEncode(value)) { "$field contém Unicode incompleto" }
    // Required labels need graphic content, not merely isolated marks or
    // format characters. Notes remain optional and lossless.
    require(allowEmpty || value.codePoints().anyMatch { point ->
        Character.isLetter(point) || when (Character.getType(point).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
            Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
            Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true
            else -> false
        }
    }) { "$field deve conter texto visível" }
    require(value.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
        "$field contém caracteres de controle ou separadores de linha"
    }
    // Explicit bidi controls can visually reorder independent TSV columns or
    // calendar labels. Preserve ordinary RTL letters and emoji joiners.
    require(value.none { it == '\u061C' || it == '\u200E' || it == '\u200F' ||
        it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }) {
        "$field contém controles de direção de texto"
    }
}

/** Case-insensitive title/date key prevents accidental duplicate reminders. */
fun documentKey(document: Document): String =
    "${document.title.trim().lowercase(java.util.Locale.ROOT)}|${document.date}"

fun validateCollection(documents: List<Document>): List<Document> {
    require(documents.size <= MAX_DOCUMENTS) { "Limite de $MAX_DOCUMENTS documentos excedido" }
    documents.forEach(Document::validated)
    require(documents.map(::documentKey).distinct().size == documents.size) {
        "Existem documentos duplicados com mesmo título e validade"
    }
    return documents
}

private fun tsvLines(tsv: String): List<String> {
    require(tsv.toByteArray(StandardCharsets.UTF_8).size.toLong() <= MAX_FILE_BYTES) {
        "Arquivo TSV excede 2 MB"
    }
    val raw = tsv.removePrefix("\uFEFF").lineSequence().map { it.removeSuffix("\r") }.toList()
    // A single optional final newline is not a blank record.
    return if (raw.lastOrNull() == "") raw.dropLast(1) else raw
}

private fun tsvColumns(lines: List<String>): Int {
    require(lines.isNotEmpty()) { "Arquivo TSV vazio" }
    val header = lines.first().split('\t')
    require(header == listOf("titulo", "validade") ||
        header == listOf("titulo", "validade", "categoria", "notas", "lembrete_dias")) {
        "Cabeçalho TSV inválido"
    }
    require(lines.size - 1 <= MAX_DOCUMENTS) { "Limite de documentos excedido" }
    return header.size
}

private fun parseRow(line: String, columns: Int): Document {
    val cells = line.split('\t')
    require(cells.size == columns) { "quantidade de colunas inválida" }
    val date = try {
        parseDay(cells[1])
    } catch (failure: IllegalArgumentException) {
        throw IllegalArgumentException("Validade inválida; use AAAA-MM-DD", failure)
    }
    return Document(
        title = cells[0],
        date = date,
        category = if (cells.size == 5) cells[2] else "Geral",
        notes = if (cells.size == 5) cells[3] else "",
        reminderDays = if (cells.size == 5) {
            cells[4].toIntOrNull()
                ?: throw IllegalArgumentException("Lembrete inválido (lembrete_dias); use um inteiro de 0 a 365")
        } else 0
    ).validated()
}

/** Accepts the original two-column TSV and an extended five-column format. */
fun parseDocuments(tsv: String): List<Document> {
    val lines = tsvLines(tsv)
    val blankIndex = lines.indexOfFirst { it.isBlank() }
    require(blankIndex == -1) { "Linha ${blankIndex + 1}: Linha TSV em branco" }
    val columns = tsvColumns(lines)
    val documents = lines.drop(1).mapIndexed { index, line ->
        try {
            parseRow(line, columns)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Linha ${index + 2}: ${error.message}", error)
        }
    }
    // Keep the source row for each validated entry's title/date key.
    val firstLineByKey = mutableMapOf<String, Int>()
    documents.forEachIndexed { index, document ->
        val line = index + 2
        val previous = firstLineByKey.putIfAbsent(documentKey(document), line)
        require(previous == null) { "Linha $line: documento duplicado (primeira ocorrência na linha $previous)" }
    }
    return documents
}

private data class Diagnostic(val line: Int, val reason: String, val status: String)

private fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            in '\u0000'..'\u001f' -> append("\\u" + ch.code.toString(16).padStart(4, '0'))
            else -> append(ch)
        }
    }
    append('"')
}

private fun diagnosticReport(file: File, json: Boolean = false): String {
    val lines = tsvLines(readTsv(file))
    val columns = tsvColumns(lines)
    val firstLineByKey = mutableMapOf<String, Int>()
    val issues = mutableListOf<Diagnostic>()
    for (index in 1 until lines.size) {
        val row = lines[index]
        val line = index + 1
        val cells = if (json) row.split('\t') else emptyList()
        val missingDate = json && cells.size == columns && cells[1].isBlank() && cells[0].isNotBlank()
        val reason = if (missingDate) "Validade ausente" else try {
            require(row.isNotBlank()) { "Linha TSV em branco" }
            val document = parseRow(row, columns)
            val previous = firstLineByKey.putIfAbsent(documentKey(document), line)
            if (previous == null) null else "documento duplicado (primeira ocorrência na linha $previous)"
        } catch (error: IllegalArgumentException) {
            // All row diagnostics originate in the parser, not in row values.
            error.message ?: "Registro inválido"
        }
        if (reason != null) issues += Diagnostic(
            line, reason, if (missingDate) "DATA_NAO_IDENTIFICADA" else "DADOS_INCONSISTENTES"
        )
    }
    val report = if (json) issues.joinToString(",", prefix = "[", postfix = "]\n") { issue ->
        "{\"linha\":${issue.line},\"situacao\":${jsonString(issue.status)},\"problema\":${jsonString(issue.reason)}}"
    } else buildString {
        appendLine("linha\tproblema")
        for ((line, reason) in issues) appendLine("$line\t$reason")
    }
    if (issues.isNotEmpty()) throw InvalidRows(report)
    return report
}

private class InvalidRows(val report: String) : IllegalArgumentException("Há linhas inválidas no cadastro")

fun serializeDocuments(documents: List<Document>): String {
    validateCollection(documents)
    val rows = documents.sortedWith(compareBy<Document> { it.date }.thenBy { it.title })
        .map { listOf(it.title, it.date.toString(), it.category, it.notes, it.reminderDays.toString()).joinToString("\t") }
    val output = (listOf(HEADER) + rows).joinToString("\n", postfix = "\n")
    require(output.toByteArray(StandardCharsets.UTF_8).size.toLong() <= MAX_FILE_BYTES) {
        "Arquivo TSV excede 2 MB"
    }
    return output
}

/** Reject symbolic components, not just a link at the final filename.
 * Caller must still control the directory: classification of ancestors is not atomic with opening.
 */
private fun checkedPath(file: File): Path {
    val absolute = file.toPath().toAbsolutePath()
    var current = absolute.root
    for ((index, component) in absolute.withIndex()) {
        current = current.resolve(component)
        require(!Files.isSymbolicLink(current)) { "Caminho simbólico não permitido" }
        // Normalize only after verifying that the original path can actually
        // be traversed; a missing or regular-file prefix cannot be erased by "..".
        require(index == absolute.nameCount - 1 || Files.isDirectory(current, NOFOLLOW_LINKS)) {
            "Componente intermediário deve ser um diretório existente"
        }
    }
    return absolute.normalize()
}

fun readDocuments(file: File): List<Document> = parseDocuments(readTsv(file))

private fun readTsv(file: File): String = decodeTsv(readTsvBytes(checkedPath(file)))

private fun readBoundedTsvBytes(path: Path): ByteArray =
    Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use {
        Channels.newInputStream(it).readNBytes(MAX_FILE_BYTES.toInt() + 1)
    }

/** Sample identity, size and timestamps if supported by the file provider.
 * Unix ctime also notices many same-size edits that restore mtime.
 */
private fun tsvFingerprint(path: Path): Map<String, Any?> {
    val fields = "isRegularFile,size,lastModifiedTime,fileKey"
    val attributes = if ("unix" in path.fileSystem.supportedFileAttributeViews())
        "unix:$fields,ctime" else "basic:$fields"
    return Files.readAttributes(path, attributes, NOFOLLOW_LINKS)
}

internal fun readTsvBytes(path: Path, readContents: (Path) -> ByteArray = ::readBoundedTsvBytes): ByteArray {
    val before = tsvFingerprint(path)
    require(before["isRegularFile"] == true) { "O cadastro deve ser um arquivo comum existente" }
    val expectedSize = before.getValue("size") as Long
    require(expectedSize <= MAX_FILE_BYTES) { "Arquivo TSV excede 2 MB" }
    val bytes = readContents(path)
    require(bytes.size.toLong() <= MAX_FILE_BYTES) { "Arquivo TSV excede 2 MB" }
    checkedPath(path.toFile())
    // Decline a snapshot whose source changed observably. This comparison
    // cannot provide a transactional snapshot on an untrusted filesystem.
    require(bytes.size.toLong() == expectedSize && tsvFingerprint(path) == before) {
        "Cadastro alterado durante a leitura; releia e tente novamente"
    }
    return bytes
}

private fun decodeTsv(bytes: ByteArray): String {
    val decoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        throw IllegalArgumentException("O cadastro contém dados UTF-8 inválidos")
    }
}

/** Replace an existing TSV only after successful validation and temporary write. */
fun saveDocuments(file: File, documents: List<Document>) {
    val target = checkedPath(file)
    validateEditTarget(target)
    replaceLocalFile(target, serializeDocuments(documents))
}

/** A mutation uses one canonical name; another hard link would keep stale data
 * after atomic replacement and bypass the pathname-based writer lock.
 * Unix link counts are checked where the provider exposes them.
 */
internal fun requireSingleLink(links: Long, beforeWriterLock: Boolean = false) {
    // A stat racing with another cooperative writer's atomic rename can
    // observe the retired inode with nlink=0. Defer ONLY that observation
    // until the writer lock; real aliases still fail before lock creation.
    require(links == 1L || (beforeWriterLock && links == 0L)) {
        "Arquivo com múltiplos vínculos físicos não permitido"
    }
}

private fun rejectMultipleLinks(path: Path, beforeWriterLock: Boolean = false) {
    if (Files.exists(path, NOFOLLOW_LINKS) && "unix" in path.fileSystem.supportedFileAttributeViews()) {
        val links = Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS) as Number
        requireSingleLink(links.toLong(), beforeWriterLock)
    }
}

private fun validateEditTarget(target: Path, beforeWriterLock: Boolean = false) {
    val name = target.fileName.toString()
    require(!name.startsWith(".") || !name.endsWith(".documentos.lock")) {
        "Nome reservado para arquivo de bloqueio"
    }
    rejectMultipleLinks(target, beforeWriterLock)
}

/** Validate the edit target and resulting serialized snapshot without opening a writer lock. */
private fun previewEdit(file: File, transform: (List<Document>) -> List<Document>) {
    val target = checkedPath(file)
    validateEditTarget(target)
    serializeDocuments(transform(parseDocuments(decodeTsv(readTsvBytes(target)))))
}

private fun openWriterLock(lock: Path): FileChannel {
    require(!Files.exists(lock, NOFOLLOW_LINKS) || Files.isRegularFile(lock, NOFOLLOW_LINKS)) {
        "O arquivo de bloqueio não é um arquivo comum"
    }
    rejectMultipleLinks(lock)
    val options = setOf<OpenOption>(CREATE, WRITE, NOFOLLOW_LINKS)
    return if (Files.getFileStore(lock.parent).supportsFileAttributeView("posix")) {
        val privateMode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        FileChannel.open(lock, options, privateMode)
    } else {
        FileChannel.open(lock, options)
    }
}

/** Keep a stable sidecar inode: deleting it would permit asynchronous writers to lock different inodes. */
internal fun editDocuments(file: File, allowCreate: Boolean = false, transform: (List<Document>) -> List<Document>) {
    val target = checkedPath(file)
    val directory = target.parent
    require(directory != null && Files.isDirectory(directory)) { "Diretório de destino inexistente" }
    validateEditTarget(target, beforeWriterLock = true)
    val lock = directory.resolve(".${target.fileName}.documentos.lock")
    openWriterLock(lock).use { channel ->
        channel.lock().use {
            rejectMultipleLinks(lock)
            require(channel.size() == 0L) { "Arquivo de bloqueio deve permanecer vazio" }
            validateEditTarget(target)
            val snapshot = if (allowCreate && Files.notExists(target, NOFOLLOW_LINKS)) null
                else readTsvBytes(target)
            val current = snapshot?.let { parseDocuments(decodeTsv(it)) } ?: emptyList()
            val updated = serializeDocuments(transform(current))
            replaceLocalFile(target, updated, beforePublish = {
                // Detect non-cooperating edits made since our read. A trusted
                // directory and the cooperative lock remain required: the
                // final comparison and rename are not a filesystem CAS.
                checkedPath(target.toFile())
                validateEditTarget(target)
                val unchanged = if (snapshot == null) Files.notExists(target, NOFOLLOW_LINKS)
                    else Files.isRegularFile(target, NOFOLLOW_LINKS) &&
                        readTsvBytes(target).contentEquals(snapshot)
                require(unchanged) { "Cadastro alterado durante a edição; releia e tente novamente" }
            })
        }
    }
}

private fun replaceLocalFile(
    target: Path, text: String, overwrite: Boolean = true, beforePublish: () -> Unit = {}
) {
    val directory = target.parent
    require(directory != null && Files.isDirectory(directory)) { "Diretório de destino inexistente" }
    require(!Files.exists(target, NOFOLLOW_LINKS) || Files.isRegularFile(target, NOFOLLOW_LINKS)) {
        "Destino deve ser um arquivo comum"
    }
    // Replacing one name of an aliased file leaves the other with stale data.
    // Apply the same single-name contract to catalogue and calendar output.
    rejectMultipleLinks(target)
    val temporary = Files.createTempFile(directory, ".documentos-", ".tmp")
    try {
        FileChannel.open(temporary, WRITE, NOFOLLOW_LINKS).use { channel ->
            val bytes = StandardCharsets.UTF_8.encode(text)
            while (bytes.hasRemaining()) channel.write(bytes)
            channel.force(true)
        }
        beforePublish()
        if (!overwrite) {
            // The link publishes a complete file and atomically refuses an existing destination.
            try {
                Files.createLink(target, temporary)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                throw IllegalArgumentException("O destino já existe; use --sobrescrever se deseja substituí-lo")
            }
        } else {
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                throw IllegalArgumentException("O sistema de arquivos não permite substituição atômica")
            }
        }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private fun saveCalendarFile(source: File, destination: File, content: String, overwrite: Boolean) {
    require(destination.extension.equals("ics", ignoreCase = true)) { "Use um destino .ics" }
    val target = checkedPath(destination)
    if (Files.exists(target, NOFOLLOW_LINKS)) {
        require(Files.isRegularFile(target, NOFOLLOW_LINKS)) { "Destino deve ser um arquivo comum" }
        require(!Files.isSameFile(source.toPath(), target)) { "Origem e destino devem ser diferentes" }
        require(overwrite) { "O destino já existe; use --sobrescrever se deseja substituí-lo" }
    }
    replaceLocalFile(target, content, overwrite)
}

fun addDocument(documents: List<Document>, document: Document): List<Document> =
    validateCollection(documents + document.validated())

fun removeDocument(documents: List<Document>, title: String, date: LocalDate): List<Document> {
    val key = documentKey(Document(title, date))
    require(documents.any { documentKey(it) == key }) { "Documento não encontrado" }
    return documents.filterNot { documentKey(it) == key }
}

fun updateDocument(
    documents: List<Document>, title: String, originalDate: LocalDate, replacement: Document
): List<Document> {
    val key = documentKey(Document(title, originalDate))
    require(documents.any { documentKey(it) == key }) { "Documento não encontrado" }
    return validateCollection(documents.map { if (documentKey(it) == key) replacement else it })
}

enum class ExpiryStatus { VENCIDO, VENCE_HOJE, PROXIMO, EM_DIA }

data class DocumentOverview(val document: Document, val daysRemaining: Long, val status: ExpiryStatus)

fun classifyDocument(document: Document, today: LocalDate, upcomingDays: Int = 30): DocumentOverview {
    require(upcomingDays in 0..3650) { "Janela de dias deve estar entre 0 e 3650" }
    val remaining = ChronoUnit.DAYS.between(today, document.date)
    val status = when {
        remaining < 0 -> ExpiryStatus.VENCIDO
        remaining == 0L -> ExpiryStatus.VENCE_HOJE
        remaining <= upcomingDays -> ExpiryStatus.PROXIMO
        else -> ExpiryStatus.EM_DIA
    }
    return DocumentOverview(document, remaining, status)
}

fun listDocuments(
    documents: List<Document>, today: LocalDate, upcomingDays: Int = 30,
    category: String? = null, onlyAttention: Boolean = false, onlyActiveReminders: Boolean = false
): List<DocumentOverview> =
    listDocuments(documents, today, upcomingDays, category, onlyAttention, onlyActiveReminders, null)

private fun listDocuments(
    documents: List<Document>, today: LocalDate, upcomingDays: Int,
    category: String?, onlyAttention: Boolean, onlyActiveReminders: Boolean,
    expiryRange: ClosedRange<LocalDate>?, status: ExpiryStatus? = null
): List<DocumentOverview> {
    validateCollection(documents)
    require(upcomingDays in 0..3650) { "Janela de dias inválida" }
    return documents.asSequence()
        .filter { expiryRange == null || it.date in expiryRange }
        .filter { category == null || CATEGORY_ORDER.compare(it.category, category) == 0 }
        .map { classifyDocument(it, today, upcomingDays) }
        .filter { status == null || it.status == status }
        .filter { !onlyAttention || it.status != ExpiryStatus.EM_DIA }
        .filter {
            !onlyActiveReminders || (it.document.reminderDays > 0 &&
                it.daysRemaining in 0L..it.document.reminderDays.toLong())
        }
        .sortedWith(compareBy<DocumentOverview> { it.document.date }.thenBy { it.document.title })
        .toList()
}

data class ExpiryReport(
    val total: Int,
    val expired: Int,
    val dueToday: Int,
    val upcoming: Int,
    val valid: Int,
    val byCategory: Map<String, Int>
)

fun buildReport(documents: List<Document>, today: LocalDate, upcomingDays: Int = 30): ExpiryReport =
    buildReport(listDocuments(documents, today, upcomingDays))

private fun buildReport(overviews: List<DocumentOverview>): ExpiryReport {
    val counts = overviews.groupingBy { it.status }.eachCount()
    val categoryCounts = sortedMapOf<String, Int>(CATEGORY_ORDER)
    for ((document) in overviews) {
        val name = document.category
        categoryCounts[name] = categoryCounts.getOrDefault(name, 0) + 1
    }
    return ExpiryReport(
        total = overviews.size,
        expired = counts[ExpiryStatus.VENCIDO] ?: 0,
        dueToday = counts[ExpiryStatus.VENCE_HOJE] ?: 0,
        upcoming = counts[ExpiryStatus.PROXIMO] ?: 0,
        valid = counts[ExpiryStatus.EM_DIA] ?: 0,
        byCategory = categoryCounts.toSortedMap()
    )
}

/** Escapes RFC 5545 TEXT values, including commas and line breaks. */
fun escapeIcs(text: String): String = text.replace("\\", "\\\\")
    .replace(";", "\\;").replace(",", "\\,")
    .replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")

/** Folds iCalendar content lines at 75 UTF-8 octets without splitting a character. */
fun foldIcsLine(line: String): String {
    val result = StringBuilder()
    var octets = 0
    var offset = 0
    while (offset < line.length) {
        val codePoint = line.codePointAt(offset)
        val bytes = when (codePoint) {
            in 0..0x7f -> 1
            in 0x80..0x7ff -> 2
            in 0xd800..0xdfff -> 1 // UTF-8 substitutes malformed UTF-16 with '?'.
            in 0x800..0xffff -> 3
            else -> 4
        }
        if (octets + bytes > 75) {
            result.append("\r\n ")
            octets = 1
        }
        result.appendCodePoint(codePoint)
        octets += bytes
        offset += Character.charCount(codePoint)
    }
    return result.toString()
}

fun calendar(documents: List<Document>, today: LocalDate): String =
    renderCalendar(documents, today, includeNotes = true)

private fun calendarUidKey(document: Document): String {
    if ('|' !in document.title && '|' !in document.category) {
        // Keep legacy calendar IDs for unambiguous input.
        return "${document.title}|${document.date}" +
            if (document.category == "Geral") "" else "|${document.category}"
    }
    // Length delimiters distinguish pipes in values from structural separators.
    // A NUL prefix cannot occur in any validated legacy key.
    return listOf(document.title, document.date.toString(), document.category)
        .joinToString(separator = "", prefix = "\u0000") { "${it.length}:$it" }
}

private fun renderCalendar(documents: List<Document>, today: LocalDate, includeNotes: Boolean, datesOnly: Boolean = false): String {
    require(today.year in 1..9999) {
        "Ano da data de referência do calendário deve estar entre 0001 e 9999"
    }
    validateCollection(documents)
    val fmt = DateTimeFormatter.BASIC_ISO_DATE
    val stamp = ICS_TIMESTAMP.format(Instant.now())
    val lines = mutableListOf(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Documentos Validade//PT-BR", "CALSCALE:GREGORIAN"
    )
    // Collapse matching expiries before rendering: no identifying fields,
    // counts or individual reminder settings enter a dates-only event.
    val selected = if (datesOnly) documents.map { it.date }.distinct()
        .map { Document("Vencimento", it) } else documents
    for (document in selected.sortedWith(compareBy<Document> { it.date }.thenBy { it.title })) {
        val key = if (datesOnly) "\u0000datas:" + document.date else calendarUidKey(document)
        val uid = UUID.nameUUIDFromBytes(key.toByteArray(StandardCharsets.UTF_8))
        lines += "BEGIN:VEVENT"
        lines += "UID:$uid@documentos-validade.local"
        lines += "DTSTAMP:$stamp"
        lines += "DTSTART;VALUE=DATE:${document.date.format(fmt)}"
        lines += "DTEND;VALUE=DATE:${document.date.plusDays(1).format(fmt)}"
        lines += "SUMMARY:${escapeIcs(document.title)}"
        if (document.category != "Geral") lines += "CATEGORIES:${escapeIcs(document.category)}"
        if (includeNotes && document.notes.isNotEmpty()) lines += "DESCRIPTION:${escapeIcs(document.notes)}"
        if (document.reminderDays > 0) {
            lines += "BEGIN:VALARM"
            lines += "ACTION:DISPLAY"
            lines += "DESCRIPTION:${escapeIcs(document.title)}"
            lines += "TRIGGER:-P${document.reminderDays}D"
            lines += "END:VALARM"
        }
        lines += "END:VEVENT"
    }
    lines += "END:VCALENDAR"
    return lines.joinToString("\r\n") { foldIcsLine(it) } + "\r\n"
}

private val CIVIL_DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

private fun parseDay(value: String): LocalDate {
    require(CIVIL_DATE.matches(value)) { "Data inválida; use AAAA-MM-DD" }
    val day = try {
        LocalDate.parse(value)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Data inválida; use AAAA-MM-DD")
    }
    require(day.year in 1..9999) { "Data inválida; use AAAA-MM-DD com ano de 0001 a 9999" }
    return day
}

private enum class ReportFormat { TEXT, JSON, CSV, MARKDOWN, DAILY_TSV, MONTHLY_TSV }

private fun encodeDailyReport(rows: List<DocumentOverview>): String = buildString {
    appendLine("validade\tdias_restantes\tstatus\tquantidade")
    // Classification depends only on expiry date and the common reference/window.
    val days = rows.groupingBy { Triple(it.document.date, it.daysRemaining, it.status) }.eachCount()
    for ((key, count) in days.entries.sortedBy { it.key.first }) {
        val (date, remaining, status) = key
        appendLine("$date\t$remaining\t$status\t$count")
    }
}

private fun encodeMonthlyReport(rows: List<DocumentOverview>): String = buildString {
    appendLine("mes\ttotal\tvencidos\tvencem_hoje\tproximos\tem_dia")
    val months = rows.groupBy { YearMonth.from(it.document.date) }.toSortedMap()
    for ((month, records) in months) {
        val counts = records.groupingBy { it.status }.eachCount()
        appendLine(listOf(month, records.size, counts[ExpiryStatus.VENCIDO] ?: 0,
            counts[ExpiryStatus.VENCE_HOJE] ?: 0, counts[ExpiryStatus.PROXIMO] ?: 0,
            counts[ExpiryStatus.EM_DIA] ?: 0).joinToString("\t"))
    }
}

private fun encodeAggregateReport(report: ExpiryReport, today: LocalDate, days: Int, format: ReportFormat): String {
    val metrics = listOf("total" to report.total, "vencidos" to report.expired,
        "vencem_hoje" to report.dueToday, "proximos" to report.upcoming, "em_dia" to report.valid)
    return when (format) {
        ReportFormat.JSON -> metrics.joinToString(",", prefix = "{\"data_referencia\":\"$today\",\"janela_dias\":$days,", postfix = "}\n") {
            (name, count) -> "\"$name\":$count"
        }
        ReportFormat.CSV -> buildString {
            append("data_referencia,janela_dias,")
            append(metrics.joinToString(",") { it.first })
            append("\r\n$today,$days,")
            append(metrics.joinToString(",") { it.second.toString() })
            append("\r\n")
        }
        ReportFormat.MARKDOWN -> buildString {
            appendLine("# Relatório de vencimentos")
            appendLine()
            appendLine("Data de referência: $today | Janela: $days dias")
            appendLine()
            appendLine("| Indicador | Quantidade |")
            appendLine("| --- | ---: |")
            metrics.forEach { (name, count) -> appendLine("| $name | $count |") }
        }
        ReportFormat.TEXT, ReportFormat.DAILY_TSV, ReportFormat.MONTHLY_TSV -> error("Formato usa renderizador próprio")
    }
}

private data class QueryOptions(
    val days: Int = 30, val category: String? = null, val onlyAttention: Boolean = false,
    val onlyActiveReminders: Boolean = false, val omitNotes: Boolean = false, val outputFile: File? = null,
    val expiryRange: ClosedRange<LocalDate>? = null, val status: ExpiryStatus? = null,
    val omitCategories: Boolean = false, val limit: Int? = null, val page: Int = 1,
    val overwrite: Boolean = false, val reportFormat: ReportFormat = ReportFormat.TEXT,
    val datesOnly: Boolean = false, val omitIdentifiers: Boolean = false
)

private fun queryOptions(args: Array<String>, start: Int, export: Boolean = false, report: Boolean = false, list: Boolean = false): QueryOptions {
    var options = QueryOptions()
    var index = start
    val seen = mutableSetOf<String>()
    while (index < args.size) {
        val flag = args[index++]
        require(seen.add(flag)) { "Opção repetida; consulte --help" }
        when (flag) {
            "--dias" -> {
                val days = args.getOrNull(index++)?.toIntOrNull()
                require(days != null && days in 0..3650) { "Use --dias com um inteiro de 0 a 3650" }
                options = options.copy(days = days)
            }
            "--categoria" -> {
                val name = args.getOrNull(index++)
                require(name != null && !name.startsWith("--")) { "Informe o nome da categoria" }
                validateText(name, "Categoria", 40, allowEmpty = false)
                options = options.copy(category = name)
            }
            "--status" -> {
                val status = when (args.getOrNull(index++)) {
                    "vencido" -> ExpiryStatus.VENCIDO
                    "vence-hoje" -> ExpiryStatus.VENCE_HOJE
                    "proximo" -> ExpiryStatus.PROXIMO
                    "em-dia" -> ExpiryStatus.EM_DIA
                    else -> throw IllegalArgumentException("Use --status vencido|vence-hoje|proximo|em-dia")
                }
                options = options.copy(status = status)
            }
            "--atencao" -> options = options.copy(onlyAttention = true)
            "--lembrete-ativo" -> options = options.copy(onlyActiveReminders = true)
            "--validade-entre" -> {
                val startDate = parseRangeDay(args.getOrNull(index++))
                val endDate = parseRangeDay(args.getOrNull(index++))
                require(startDate <= endDate) { "A data inicial não pode ser posterior à final" }
                options = options.copy(expiryRange = startDate..endDate)
            }
            "--limite", "--pagina" -> {
                require(list) { "A opção $flag é exclusiva de listar" }
                val number = args.getOrNull(index++)?.toIntOrNull()
                require(number != null && number > 0) { "Use $flag com um inteiro positivo" }
                options = if (flag == "--limite") options.copy(limit = number) else options.copy(page = number)
            }
            "--formato" -> {
                require(report) { "A opção --formato é exclusiva de relatorio" }
                val format = when (args.getOrNull(index++)) {
                    "json" -> ReportFormat.JSON
                    "csv" -> ReportFormat.CSV
                    "markdown" -> ReportFormat.MARKDOWN
                    "diario-tsv" -> ReportFormat.DAILY_TSV
                    "mensal-tsv" -> ReportFormat.MONTHLY_TSV
                    else -> throw IllegalArgumentException("Use --formato json|csv|markdown|diario-tsv|mensal-tsv")
                }
                options = options.copy(reportFormat = format)
            }
            "--sem-categorias" -> {
                require(report) { "A opção --sem-categorias é exclusiva de relatorio" }
                options = options.copy(omitCategories = true)
            }
            "--sem-notas" -> {
                require(export) { "A opção --sem-notas é exclusiva de calendario" }
                options = options.copy(omitNotes = true)
            }
            "--sem-identificacao" -> {
                require(list) { "A opção --sem-identificacao é exclusiva de listar" }
                options = options.copy(omitIdentifiers = true)
            }
            "--somente-datas" -> {
                require(export) { "A opção --somente-datas é exclusiva de calendario" }
                options = options.copy(datesOnly = true)
            }
            "--saida" -> {
                require(export) { "A opção --saida é exclusiva de calendario" }
                val name = args.getOrNull(index++)
                require(!name.isNullOrBlank() && !name.startsWith("--")) { "Informe o arquivo .ics de destino" }
                options = options.copy(outputFile = File(name))
            }
            "--sobrescrever" -> {
                require(export) { "A opção --sobrescrever é exclusiva de calendario" }
                options = options.copy(overwrite = true)
            }
            else -> throw IllegalArgumentException("Opção desconhecida; consulte --help")
        }
    }
    require(!options.overwrite || options.outputFile != null) { "Informe --saida ao solicitar --sobrescrever" }
    require("--pagina" !in seen || options.limit != null) { "Informe --limite ao solicitar uma página" }
    return options
}

private fun parseRangeDay(value: String?): LocalDate {
    val day = value?.let { runCatching { parseDay(it) }.getOrNull() }
    require(day != null && day.toString() == value && value.length == 10) {
        "Use --validade-entre INÍCIO FIM com datas AAAA-MM-DD"
    }
    return day
}

private fun documentFromArgs(args: Array<String>, start: Int): Document {
    require(args.size in (start + 2)..(start + 5)) { "Informe título, data e opcionais" }
    return Document(
        args[start], parseDay(args[start + 1]),
        args.getOrNull(start + 2) ?: "Geral",
        args.getOrNull(start + 3) ?: "",
        args.getOrNull(start + 4)?.let { it.toIntOrNull()
            ?: throw IllegalArgumentException("Lembrete inválido; use um inteiro de 0 a 365") } ?: 0
    ).validated()
}

private val CLI_HELP = """
    Documentos e Validade | CLI Kotlin
    Uso: java -jar app.jar COMANDO ...

    Consultar:
      validar ARQUIVO.tsv [--diagnosticos|--diagnosticos-json]
      listar DATA ARQUIVO.tsv [FILTROS] [--limite N --pagina N] [--sem-identificacao]
      relatorio DATA ARQUIVO.tsv [FILTROS] [--sem-categorias] [--formato json|csv|markdown|diario-tsv|mensal-tsv]
      calendario DATA ARQUIVO.tsv [FILTROS] [--sem-notas] [--somente-datas] [--saida DESTINO.ics] [--sobrescrever]
      DATA ARQUIVO.tsv   formato legado: calendário completo em stdout

    Alterar:
      adicionar ARQUIVO.tsv TITULO DATA [CATEGORIA] [NOTAS] [LEMBRETE]
      atualizar ARQUIVO.tsv TITULO DATA_ANTIGA NOVO_TITULO NOVA_DATA [CATEGORIA] [NOTAS] [LEMBRETE]
      renovar ARQUIVO.tsv TITULO DATA_ANTIGA NOVA_DATA [--simular]
      remover ARQUIVO.tsv TITULO DATA [--simular]

    FILTROS: --dias N (padrão: 30), --categoria NOME, --atencao,
      --lembrete-ativo, --validade-entre INÍCIO FIM,
      --status vencido|vence-hoje|proximo|em-dia.
    Datas AAAA-MM-DD (anos 0001 a 9999; validade cadastrada: 1900 a 9998).
    Próximos são os dias 1 a N, excluindo hoje.
    --atencao inclui vencidos, hoje e próximos. --sem-notas não oculta títulos e categorias.
    --sem-identificacao lista validade, dias restantes e status; datas e quantidades continuam visíveis.
    --formato diario-tsv agrega contagens por validade, sem títulos, categorias ou notas.
    --formato mensal-tsv agrega por mês e situação, sem dias individuais ou identificação.
    --somente-datas exporta um evento genérico por data, sem notas, categorias ou alarmes.
    --diagnosticos lista a primeira falha de cada linha em TSV, sem seus valores.
    --saida cria um novo arquivo; use --sobrescrever apenas para substituição intencional.
    --self-test executa verificações; --help ou -h mostra esta ajuda.
    Saída: 0 = sucesso; 2 = erro de uso, entrada ou operação.
""".trimIndent() + "\n"

fun executeCommand(args: Array<String>): String {
    require(args.isNotEmpty()) { "Informe um comando; consulte --help" }
    if (args.size == 1 && args[0] in setOf("--help", "-h")) return CLI_HELP
    if (args.size == 2 && runCatching { parseDay(args[0]) }.isSuccess) {
        return calendar(readDocuments(File(args[1])), parseDay(args[0]))
    }
    return when (args[0]) {
        "validar" -> {
            require(args.size == 2 || (args.size == 3 && args[2] in setOf("--diagnosticos", "--diagnosticos-json"))) {
                "Uso: validar arquivo.tsv [--diagnosticos|--diagnosticos-json]"
            }
            val file = File(args[1])
            if (args.size == 3) diagnosticReport(file, json = args[2] == "--diagnosticos-json") else "Documentos válidos: ${readDocuments(file).size}\n"
        }
        "calendario" -> {
            require(args.size >= 3) {
                "Uso: calendario DATA arquivo.tsv [--dias N] [--categoria NOME] [--atencao] [--lembrete-ativo] [--validade-entre INÍCIO FIM] [--status SITUAÇÃO] [--sem-notas] [--somente-datas] [--saida arquivo.ics] [--sobrescrever]"
            }
            val today = parseDay(args[1])
            val options = queryOptions(args, 3, export = true)
            val input = File(args[2])
            val selected = listDocuments(
                readDocuments(input), today, options.days, options.category, options.onlyAttention,
                options.onlyActiveReminders, options.expiryRange, options.status
            ).map { it.document }
            val content = renderCalendar(selected, today, includeNotes = !options.omitNotes, datesOnly = options.datesOnly)
            if (options.outputFile == null) content else {
                saveCalendarFile(input, options.outputFile, content, options.overwrite)
                "Calendário salvo\n"
            }
        }
        "listar" -> {
            require(args.size >= 3) { "Uso: listar DATA arquivo.tsv [--dias N] [--categoria NOME] [--atencao] [--lembrete-ativo] [--validade-entre INÍCIO FIM] [--status SITUAÇÃO] [--limite N] [--pagina N] [--sem-identificacao]" }
            val today = parseDay(args[1])
            val options = queryOptions(args, 3, list = true)
            val rows = listDocuments(
                readDocuments(File(args[2])), today, options.days, options.category, options.onlyAttention,
                options.onlyActiveReminders, options.expiryRange, options.status
            )
            val pageRows = options.limit?.let { limit ->
                val start = ((options.page - 1L) * limit).coerceAtMost(rows.size.toLong())
                val end = (start + limit).coerceAtMost(rows.size.toLong())
                rows.subList(start.toInt(), end.toInt())
            } ?: rows
            if (options.omitIdentifiers) {
                (listOf("validade\tdias_restantes\tstatus") + pageRows.map {
                    "${it.document.date}\t${it.daysRemaining}\t${it.status}"
                }).joinToString("\n", postfix = "\n")
            } else (listOf("titulo\tvalidade\tcategoria\tdias_restantes\tstatus") + pageRows.map {
                "${it.document.title}\t${it.document.date}\t${it.document.category}\t${it.daysRemaining}\t${it.status}"
            }).joinToString("\n", postfix = "\n")
        }
        "relatorio" -> {
            require(args.size >= 3) { "Uso: relatorio DATA arquivo.tsv [--dias N] [--categoria NOME] [--atencao] [--lembrete-ativo] [--validade-entre INÍCIO FIM] [--status SITUAÇÃO] [--sem-categorias] [--formato json|csv|markdown|diario-tsv|mensal-tsv]" }
            val today = parseDay(args[1])
            val options = queryOptions(args, 3, report = true)
            val rows = listDocuments(
                readDocuments(File(args[2])), today, options.days, options.category, options.onlyAttention,
                options.onlyActiveReminders, options.expiryRange, options.status
            )
            if (options.reportFormat == ReportFormat.DAILY_TSV) encodeDailyReport(rows)
            else if (options.reportFormat == ReportFormat.MONTHLY_TSV) encodeMonthlyReport(rows)
            else {
                val report = buildReport(rows)
                if (options.reportFormat != ReportFormat.TEXT) {
                    encodeAggregateReport(report, today, options.days, options.reportFormat)
                } else buildString {
                    appendLine("Total: ${report.total}")
                    appendLine("Vencidos: ${report.expired}")
                    appendLine("Vencem hoje: ${report.dueToday}")
                    appendLine("Próximos: ${report.upcoming}")
                    appendLine("Em dia: ${report.valid}")
                    if (!options.omitCategories) report.byCategory.forEach { (category, count) -> appendLine("$category: $count") }
                }
            }
        }
        "adicionar" -> {
            require(args.size >= 4) { "Uso: adicionar arquivo.tsv TITULO DATA [CATEGORIA] [NOTAS] [LEMBRETE]" }
            val file = File(args[1])
            val document = documentFromArgs(args, 2)
            editDocuments(file, allowCreate = true) { addDocument(it, document) }
            "Documento adicionado\n"
        }
        "remover" -> {
            require(args.size == 4 || (args.size == 5 && args[4] == "--simular")) {
                "Uso: remover arquivo.tsv TITULO DATA [--simular]"
            }
            val file = File(args[1])
            val date = parseDay(args[3])
            if (args.size == 5) {
                previewEdit(file) { removeDocument(it, args[2], date) }
                "Simulação: 1 documento seria removido; cadastro não alterado\n"
            } else {
                editDocuments(file) { removeDocument(it, args[2], date) }
                "Documento removido\n"
            }
        }
        "renovar" -> {
            require(args.size == 5 || (args.size == 6 && args[5] == "--simular")) {
                "Uso: renovar arquivo.tsv TITULO DATA_ANTIGA NOVA_DATA [--simular]"
            }
            val file = File(args[1])
            val originalDate = parseDay(args[3])
            val newDate = parseDay(args[4])
            require(newDate > originalDate) { "A nova validade deve ser posterior à atual" }
            val key = documentKey(Document(args[2], originalDate))
            val renew: (List<Document>) -> List<Document> = { current ->
                val existing = current.firstOrNull { documentKey(it) == key }
                    ?: throw IllegalArgumentException("Documento não encontrado")
                updateDocument(current, existing.title, originalDate, existing.copy(date = newDate))
            }
            if (args.size == 6) {
                // Check the complete would-be TSV, including its encoded byte
                // limit, without acquiring a writer lock or creating any file.
                previewEdit(file, renew)
                "Simulação: 1 documento seria renovado; cadastro não alterado\n"
            } else {
                editDocuments(file, transform = renew)
                "Documento renovado\n"
            }
        }
        "atualizar" -> {
            require(args.size >= 6) { "Uso: atualizar arquivo.tsv TITULO DATA_ANTIGA NOVO_TITULO NOVA_DATA [CATEGORIA] [NOTAS] [LEMBRETE]" }
            val file = File(args[1])
            val replacement = documentFromArgs(args, 4)
            val originalDate = parseDay(args[3])
            editDocuments(file) { updateDocument(it, args[2], originalDate, replacement) }
            "Documento atualizado\n"
        }
        else -> throw IllegalArgumentException("Comando desconhecido; consulte --help")
    }
}

// CLI protocols remain UTF-8 even when the terminal uses another encoding.
private fun writeUtf8(stream: java.io.PrintStream, text: String): Boolean {
    stream.write(text.toByteArray(StandardCharsets.UTF_8))
    // PrintStream records I/O failures internally rather than throwing IOException.
    return !stream.checkError()
}

fun main(args: Array<String>) {
    try {
        if (args.contentEquals(arrayOf("--self-test"))) {
            DocumentTests.runAll()
            return
        }
        if (!writeUtf8(System.out, executeCommand(args))) {
            // A mutation or calendar publication can already be committed even
            // though its receipt could not reach stdout; do not invite a retry.
            writeUtf8(System.err, "Erro: Falha ao escrever a saída; confira o cadastro ou destino antes de repetir.\n")
            kotlin.system.exitProcess(2)
        }
    } catch (error: InvalidRows) {
        if (!writeUtf8(System.out, error.report)) {
            writeUtf8(System.err, "Erro: Falha ao escrever o diagnóstico.\n")
        }
        kotlin.system.exitProcess(2)
    } catch (error: Exception) {
        val message = when (error) {
            is IOException -> "Falha de leitura ou gravação; confira as permissões, o diretório e o sistema de arquivos"
            is IllegalArgumentException -> error.message ?: "Entrada inválida"
            else -> "Falha ao executar o comando"
        }
        writeUtf8(System.err, "Erro: $message${System.lineSeparator()}")
        kotlin.system.exitProcess(2)
    }
}
