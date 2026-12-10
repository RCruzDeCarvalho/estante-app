package pt.ricardo.estante

import org.junit.Test
import java.io.File

class DriveMergeTest {
    @Test
    fun juntar() {
        val gr = File("/tmp/gr.csv"); val names = File("/tmp/names.txt")
        if (!gr.exists() || !names.exists()) return
        Library.replaceAll(emptyList())
        Goodreads.import(gr.readText(), "ricardo", "biblioteca-cruz")
        val before = Library.all.value.size
        val remote = names.readLines().mapIndexed { i, n -> Drive.RemoteFile("id$i", n, 1000, "") }
        val r = Drive.merge(remote)
        println("antes $before, $r, depois ${Library.all.value.size}")
        Library.all.value.filter { it.files.isNotEmpty() && it.goodreadsId.isNotBlank() }.forEach { b ->
            println("JUNTO: ${b.title} <- ${b.files.joinToString { it.name }}")
        }
        val again = Drive.merge(remote)
        println("segunda vez: $again")
    }
}
