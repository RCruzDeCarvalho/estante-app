package pt.ricardo.estante

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/** Números de um leitor num ano. */
data class YearStats(
    val year: Int,
    val books: Int,
    val pages: Int,
    val perMonth: IntArray,           // 12 meses
    val avgRating: Double,
    val longest: Book?,
    val shortest: Book?,
    val topAuthors: List<Pair<String, Int>>,
    val formats: Map<String, Int>
)

data class AllStats(
    val readTotal: Int,
    val pagesTotal: Int,
    val toRead: Int,
    val toReadOwnedPaper: Int,
    val oldestWaiting: Book?,
    val oldestWaitingYears: Int,
    val ratingHist: IntArray,         // índice 1..5
    val years: List<Int>,             // anos com leituras, do mais recente para o mais antigo
    val favouriteAuthors: List<Pair<String, Double>>   // média de nota, com pelo menos 2 livros
)

object Insights {
    fun finishedIn(b: Book, reader: String, year: Int): Boolean {
        val s = b.state(reader)
        return s.status == St.READ && parseDay(s.finished)?.year == year
    }

    fun year(books: List<Book>, reader: String, year: Int): YearStats {
        val read = books.filter { !it.deleted && finishedIn(it, reader, year) }
        val months = IntArray(12)
        read.forEach { b -> parseDay(b.state(reader).finished)?.let { months[it.monthValue - 1]++ } }
        val rated = read.map { it.state(reader).rating }.filter { it > 0 }
        val withPages = read.filter { it.pages > 0 }
        return YearStats(
            year = year,
            books = read.size,
            pages = read.sumOf { it.pages },
            perMonth = months,
            avgRating = if (rated.isEmpty()) 0.0 else rated.average(),
            longest = withPages.maxByOrNull { it.pages },
            shortest = withPages.minByOrNull { it.pages },
            topAuthors = read.groupingBy { firstAuthor(it.author) }.eachCount()
                .entries.sortedByDescending { it.value }.take(3).map { it.key to it.value },
            formats = read.groupingBy { it.format }.eachCount()
        )
    }

    fun firstAuthor(a: String) = a.split(',').first().trim().ifBlank { "Autor desconhecido" }

    fun all(books: List<Book>, reader: String): AllStats {
        val live = books.filter { !it.deleted }
        val read = live.filter { it.state(reader).status == St.READ }
        val toRead = live.filter { it.state(reader).status == St.TO_READ }
        val oldest = toRead.filter { parseDay(it.added) != null }.minByOrNull { it.added }
        val hist = IntArray(6)
        read.forEach { hist[it.state(reader).rating.coerceIn(0, 5)]++ }
        val years = read.mapNotNull { parseDay(it.state(reader).finished)?.year }.distinct().sortedDescending()
        val fav = read.filter { it.state(reader).rating > 0 }
            .groupBy { firstAuthor(it.author) }
            .filter { it.value.size >= 2 }
            .map { (a, l) -> a to l.map { it.state(reader).rating }.average() }
            .sortedByDescending { it.second }.take(5)
        return AllStats(
            readTotal = read.size,
            pagesTotal = read.sumOf { it.pages },
            toRead = toRead.size,
            toReadOwnedPaper = toRead.count { it.owned && it.format == Fmt.PAPER },
            oldestWaiting = oldest,
            oldestWaitingYears = oldest?.let { ChronoUnit.YEARS.between(parseDay(it.added), LocalDate.now()).toInt() } ?: 0,
            ratingHist = hist,
            years = years,
            favouriteAuthors = fav
        )
    }

    // ---------- Próxima leitura ----------

    data class Pick(val book: Book, val reasons: List<String>, val score: Double)

    enum class Length(val label: String, val range: IntRange?) {
        ANY("Qualquer", null), SHORT("Curto", 1..250), MEDIUM("Médio", 251..450), LONG("Longo", 451..100_000)
    }

    /**
     * Sugere livros por ler. Dá mais peso aos que estão à espera há muito tempo,
     * aos de autores a quem o leitor costuma dar boa nota e aos que o outro leitor adorou.
     * Livros da casa sem estado para este leitor também entram (a Leonor pode querer ler os do Ricardo).
     */
    fun suggest(
        books: List<Book>, reader: String, other: String, otherName: String,
        length: Length, paperOnly: Boolean, seed: Int, count: Int = 3
    ): List<Pick> {
        val live = books.filter { !it.deleted }
        val authorAvg = live.filter { it.state(reader).rating > 0 }
            .groupBy { firstAuthor(it.author) }
            .mapValues { (_, l) -> l.map { it.state(reader).rating }.average() to l.size }
        val rnd = Random(seed)
        val now = LocalDate.now()
        val candidates = live.filter { b ->
            val s = b.state(reader).status
            (s == St.TO_READ || (s.isBlank() && b.owned)) &&
                (!paperOnly || (b.format == Fmt.PAPER && b.owned)) &&
                (length.range == null || (b.pages > 0 && b.pages in length.range)) &&
                b.loan == null
        }
        return candidates.map { b ->
            val reasons = ArrayList<String>()
            var score = rnd.nextDouble() * 2.0
            parseDay(b.added)?.let { d ->
                val y = ChronoUnit.YEARS.between(d, now).toInt()
                score += minOf(y, 10) * 0.25
                if (y >= 3) reasons.add("Está à espera há $y anos")
            }
            authorAvg[firstAuthor(b.author)]?.let { (avg, n) ->
                score += (avg - 3.0) * 1.2
                if (avg >= 4.0) reasons.add("Dás em média ${"%.1f".format(avg)}★ a ${firstAuthor(b.author)} ($n ${if (n == 1) "livro" else "livros"})")
            }
            val o = b.state(other)
            if (o.status == St.READ && o.rating >= 4) {
                score += o.rating - 3.0
                reasons.add("$otherName deu-lhe ${o.rating}★")
            }
            if (b.owned && b.format == Fmt.PAPER) {
                score += 0.4
                reasons.add(if (b.location.isNotBlank()) "Está em casa (${b.location})" else "Está em casa, em papel")
            }
            if (b.pages in 1..200) reasons.add("Lê-se depressa, ${b.pages} páginas")
            if (reasons.isEmpty()) reasons.add("Porque não?")
            Pick(b, reasons, score)
        }.sortedByDescending { it.score }.take(count)
    }
}
