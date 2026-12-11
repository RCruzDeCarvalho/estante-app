package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SinopseTest {
    @Test
    fun limpa() {
        assertEquals("Um livro bom.\n\nSegunda parte.", Lookup.plain("<p>Um livro &lt;b&gt;bom&lt;/b&gt;.</p><p>Segunda   parte.</p>"))
    }
    @Test
    fun doFicheiro() {
        for ((f, ext) in listOf("/tmp/samples/a.epub" to "epub", "/tmp/samples/a.mobi" to "mobi")) {
            val src = File(f); if (!src.exists()) continue
            val d = File("/tmp/sin_$ext"); d.deleteRecursively()
            Ebooks.prepare(src, ext, d)
            println("SINOPSE $ext: " + Ebooks.description(d).take(200))
        }
    }
}
