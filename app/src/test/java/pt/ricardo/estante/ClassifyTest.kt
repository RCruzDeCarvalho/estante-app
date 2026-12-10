package pt.ricardo.estante

import org.junit.Test
import java.io.File

class ClassifyTest {
    @Test
    fun arrumar() {
        val gr = File("/tmp/gr.csv"); val names = File("/tmp/names.txt")
        if (!gr.exists()) return
        Library.replaceAll(emptyList())
        Goodreads.import(gr.readText(), "ricardo", "biblioteca-cruz")
        if (names.exists()) Drive.merge(names.readLines().mapIndexed { i, n -> Drive.RemoteFile("id$i", n, 1000, "") })
        Classify.classifyMissing()
        val all = Library.all.value
        println("CONTAGEM " + all.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value })
        all.shuffled(kotlin.random.Random(7)).take(45).forEach { println("CAT ${it.category} | ${it.title.take(45)} | ${it.author} | ${it.tags}") }
        all.filter { it.category == "Outros" }.take(40).forEach { println("OUTROS ${it.title.take(50)} | ${it.author}") }
    }
}
