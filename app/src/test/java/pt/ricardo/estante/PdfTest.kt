package pt.ricardo.estante

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfTest {
    @Test
    fun king() {
        val f = File("/tmp/samples/king.txt"); if (!f.exists()) return
        val pages = f.readText().split('\u000c')
        val ch = PdfStructure.build(pages)
        println("PDF capítulos ${ch.size}: " + ch.map { "${it.first} (${it.second.size})" })
        ch.getOrNull(5)?.second?.take(6)?.forEach { println("PDF   ¶ ${it.take(140)}") }
        val out = File("/tmp/samples/king.epub")
        EpubWriter.write(out, "O Vento pela Fechadura", "Stephen King", ch)
        val dir = File("/tmp/out_king"); dir.deleteRecursively(); dir.mkdirs()
        val back = Ebooks.prepare(out, "epub", dir)
        println("PDF epub reaberto: ${back.size} capítulos, ${out.length()} bytes")
        assertTrue(back.size == ch.size)
    }
}
