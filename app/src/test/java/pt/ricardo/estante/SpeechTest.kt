package pt.ricardo.estante

import org.junit.Test
import java.io.File

class SpeechTest {
    @Test
    fun paragrafos() {
        for (d in listOf("/tmp/out_mobi", "/tmp/out_epub")) {
            val dir = File(d); val ch = Ebooks.loadIndex(dir) ?: continue
            val c = ch[minOf(1, ch.size - 1)]
            val ps = SpeechText.paragraphs(File(dir, c.path).readText())
            println("FALA $d ${c.title}: ${ps.size} parágrafos, língua ${SpeechText.language(ps.joinToString(" "))}")
            ps.take(3).forEach { println("FALA   « ${it.take(120)}") }
        }
        println("FALA " + SpeechText.language("The quick brown fox and the dog were in the house of his mother, and it was not good for you"))
    }
}
