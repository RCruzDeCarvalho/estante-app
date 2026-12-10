package pt.ricardo.estante

import org.junit.Test
import java.io.File

class EstadosTest {
    @Test
    fun estados() {
        val gr = File("/tmp/gr.csv"); if (!gr.exists()) return
        Library.replaceAll(emptyList())
        Goodreads.import(gr.readText(), "ricardo", "biblioteca-cruz")
        val all = Library.all.value
        println("ESTADOS " + all.groupingBy { it.state("ricardo").status }.eachCount())
        println("COM FIM " + all.count { it.state("ricardo").finished.isNotBlank() })
        all.filter { it.state("ricardo").status == St.READING }.forEach { println("A LER ${it.title.take(40)} desde ${it.state("ricardo").started}") }
        all.filter { it.state("ricardo").finished.isNotBlank() }.sortedByDescending { it.state("ricardo").finished }.take(5)
            .forEach { println("LIDO ${it.title.take(40)} em ${it.state("ricardo").finished} ★${it.state("ricardo").rating}") }
    }
}
