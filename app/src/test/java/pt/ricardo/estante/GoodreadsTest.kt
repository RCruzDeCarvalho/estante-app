package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GoodreadsTest {
    @Test
    fun importaOFicheiroReal() {
        val f = File("/tmp/gr.csv")
        if (!f.exists()) return
        val text = f.readText()
        val rows = Goodreads.parseCsv(text)
        println("linhas: ${rows.size}, colunas: ${rows[0].size}")
        Library.replaceAll(emptyList())
        val r1 = Goodreads.import(text, "ricardo", "biblioteca-cruz")!!
        println("1.ª: $r1")
        val books = Library.all.value
        assertEquals(301, r1.total)
        println("livros: ${books.size}")
        println("papel e nossos: ${books.count { it.owned && it.format == Fmt.PAPER }}")
        println("estados: " + books.groupingBy { it.state("ricardo").status }.eachCount())
        val pi = books.first { it.title.startsWith("Life of Pi") }
        println(pi)
        val r2 = Goodreads.import(text, "ricardo", "biblioteca-cruz")!!
        println("2.ª: $r2")
        assertEquals(0, r2.added)
        assertEquals(books.size, Library.all.value.size)
        // Marcar na app e reimportar não desfaz
        val toRead = books.first { it.state("ricardo").status == St.TO_READ }
        Library.updateState(toRead.id, "ricardo") { it.copy(status = St.READ, rating = 5) }
        Goodreads.import(text, "ricardo", "biblioteca-cruz")
        val after = Library.get(toRead.id)!!.state("ricardo")
        assertEquals(St.READ, after.status); assertEquals(5, after.rating)
        val y = Insights.year(Library.all.value, "ricardo", 2025)
        println("2025: ${y.books} livros, ${y.pages} páginas, meses ${y.perMonth.toList()}")
        val all = Insights.all(Library.all.value, "ricardo")
        println("total: ${all.readTotal} lidos, ${all.toRead} por ler, mais antigo: ${all.oldestWaiting?.title} ${all.oldestWaitingYears} anos, autores ${all.favouriteAuthors}")
        val picks = Insights.suggest(Library.all.value, "ricardo", "leonor", "Leonor", Insights.Length.ANY, true, 1)
        picks.forEach { println("sugestão: ${it.book.title} — ${it.reasons}") }
        val csv = Goodreads.export("ricardo", "biblioteca-cruz")
        val back = Goodreads.parseCsv(csv)
        println("exportação: ${back.size - 1} linhas")
        assertTrue(back.size > 290)
        // Merge
        val a = Library.all.value
        val b = a.map { if (it.id == toRead.id) it.copy(states = it.states + ("leonor" to RState(St.READ, 4, updated = 99999999999999))) else it }
        val m = mergeLibraries(a, b)
        assertEquals(4, m.first { it.id == toRead.id }.state("leonor").rating)
        assertEquals(5, m.first { it.id == toRead.id }.state("ricardo").rating)
    }
}
