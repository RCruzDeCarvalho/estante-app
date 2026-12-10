package pt.ricardo.estante

import org.junit.Test
import java.io.File

class OrdemTest {
    @Test
    fun driveDepoisGoodreads() {
        val gr = File("/tmp/gr.csv"); val names = File("/tmp/names.txt")
        if (!gr.exists() || !names.exists()) return
        Library.replaceAll(emptyList())
        Drive.merge(names.readLines().mapIndexed { i, n -> Drive.RemoteFile("id$i", n, 1000, "") })
        Classify.classifyMissing()
        val r = Goodreads.import(gr.readText(), "ricardo", "biblioteca-cruz")
        println("ORDEM $r " + Library.all.value.groupingBy { it.state("ricardo").status }.eachCount())
    }
}
