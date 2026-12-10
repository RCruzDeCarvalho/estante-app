package pt.ricardo.estante

import org.junit.Test
import java.io.File

class OutrosTest {
    @Test
    fun outros() {
        val gr = File("/tmp/gr.csv"); val names = File("/tmp/names.txt")
        if (!gr.exists() || !names.exists()) return
        Library.replaceAll(emptyList())
        Goodreads.import(gr.readText(), "ricardo", "biblioteca-cruz")
        Drive.merge(names.readLines().mapIndexed { i, n -> Drive.RemoteFile("id$i", n, 1000, "") })
        Classify.classifyMissing()
        val all = Library.all.value
        println("TOTAL ${all.size} OUTROS ${all.count { it.category == "Outros" }}")
        File("/tmp/outros.txt").writeText(all.filter { it.category == "Outros" }.joinToString("\n") { "${it.author} | ${it.title}" })
    }
}
