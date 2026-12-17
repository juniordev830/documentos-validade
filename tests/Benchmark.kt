import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.Locale
import kotlin.system.measureNanoTime

fun main() {
    val today = LocalDate.parse("2026-12-31")
    val dir = Files.createTempDirectory("documentos-benchmark-").toFile()
    try {
        val file = File(dir, "sintetico.tsv")
        println("n,bytes,ler_validar_ms,classificar_ms,ordenar_ms,relatorio_ms,render_ics_ms")
        for (n in listOf(10, 100, 1_000, 5_000, 10_000)) {
            val documents = List(n) { i ->
                Document("Cadastro fictício $i", today.plusDays((i % 91).toLong() - 30),
                    "Grupo ${i % 6}", "Dado sintético", i % 31)
            }
            file.writeText(serializeDocuments(documents))
            val loaded = readDocuments(file)
            val comparator = compareBy<Document> { it.date }.thenBy { it.title }
            val shuffled = loaded.shuffled(kotlin.random.Random(42))
            val stages = listOf<() -> Any>(
                { readDocuments(file) }, { loaded.map { classifyDocument(it, today) } },
                { shuffled.sortedWith(comparator) }, { buildReport(loaded, today) }, { calendar(loaded, today) }
            )
            val medians = stages.map { stage ->
                repeat(4) { checkNotNull(stage()) }
                List(9) { measureNanoTime { checkNotNull(stage()) } }.sorted()[4] / 1_000_000.0
            }
            println(listOf(n, file.length()).joinToString(",") + "," +
                medians.joinToString(",") { "%.3f".format(Locale.ROOT, it) })
        }
    } finally {
        dir.deleteRecursively()
    }
}
