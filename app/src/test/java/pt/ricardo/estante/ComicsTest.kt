package pt.ricardo.estante

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ComicsTest {
    @Test
    fun abreCbr() {
        val src = File("/tmp/samples/sin.cbr"); if (!src.exists()) return
        val d = File("/tmp/sin_cbr"); d.deleteRecursively(); d.mkdirs()
        val ch = Comics.extract(src, d)
        println("CBR paginas=${ch.size} primeiras=${ch.take(3).map { it.path + " " + it.size }}")
        assertTrue(ch.size > 10)
    }
}
