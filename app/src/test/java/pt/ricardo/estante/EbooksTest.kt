package pt.ricardo.estante

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EbooksTest {
    @Test
    fun mobiEEpub() {
        val mobi = File("/tmp/samples/a.mobi")
        if (mobi.exists()) {
            val m = Ebooks.readMobi(mobi.readBytes())
            println("MOBI: '${m.title}' / '${m.author}', ${m.html.length} chars, ${m.images.size} imagens")
            println(m.html.take(600))
            val dir = File("/tmp/out_mobi"); dir.deleteRecursively(); dir.mkdirs()
            val ch = Ebooks.prepare(mobi, "mobi", dir)
            println("capítulos: ${ch.size} " + ch.take(5))
            assertTrue(ch.isNotEmpty())
            assertTrue(m.html.contains("<p") || m.html.contains("<P"))
        }
        val epub = File("/tmp/samples/a.epub")
        if (epub.exists()) {
            val dir = File("/tmp/out_epub"); dir.deleteRecursively(); dir.mkdirs()
            val ch = Ebooks.prepare(epub, "epub", dir)
            println("EPUB capítulos: $ch")
            assertTrue(ch.isNotEmpty())
            // segunda vez usa o índice
            assertTrue(Ebooks.prepare(epub, "epub", dir) == ch)
        }
    }

    @Test
    fun nomes() {
        val f = File("/tmp/names.txt")
        if (!f.exists()) return
        f.readLines().shuffled(kotlin.random.Random(3)).take(40).forEach { n ->
            val (t, a) = Ebooks.parseName(n)
            println("$a  ||  $t")
        }
    }
}
