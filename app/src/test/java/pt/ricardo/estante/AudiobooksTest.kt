package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudiobooksTest {
    private fun rf(id: String, name: String, path: String, size: Long = 1000) = Drive.RemoteFile(id, name, size, path)
    private fun books() = Library.all.value.filter { !it.deleted }
    private fun sunTzu(folder: String) = (13 downTo 1).map { rf("w$it", "Art of War - %02d.mp3".format(it), "Audiobooks/$folder") }

    @Before
    fun vazio() = Library.replaceAll(emptyList())

    @Test
    fun cadaPastaUmAudiolivro() {
        val poe = "Audiobooks/Edgar Allen Poe - Works Vol 1"
        val r = Drive.merge(sunTzu("Sun Tzu - The Art of War") + listOf(
            rf("p2", "worksofpoevol1_10_poe_64kb.mp3", poe), rf("p1", "worksofpoevol1_2_poe_64kb.mp3", poe),
            rf("c1", "CoverFromInternet1.jpg", poe, 10), rf("c2", "CoverFromInternet2.jpg", poe, 900),
            rf("dat", "position.sabp.dat", poe)
        ), "ricardo")
        assertEquals(2, r.added)
        val war = books().first { it.title == "The Art of War" }
        assertEquals("Sun Tzu", war.author); assertEquals(Fmt.AUDIO, war.format)
        assertEquals((1..13).map { "w$it" }, war.files.map { it.id })
        assertEquals("Faixa 1", Audiobooks.trackTitles(war.files).first())
        val p = books().first { it.title == "Works Vol 1" }
        assertEquals("Edgar Allen Poe", p.author); assertEquals(listOf("p1", "p2"), p.files.map { it.id })
        assertEquals("drive:c2", p.cover)
    }

    @Test
    fun mudarONomeDaPasta() {
        Drive.merge(sunTzu("ArtofWar"), "ricardo")
        val b0 = books().single()
        assertEquals("ArtofWar", b0.title)
        Library.updateState(b0.id, "ricardo") { it.copy(epos = Audiobooks.epos("w3", 61000), pct = 20) }
        assertEquals(1, Drive.merge(sunTzu("Sun Tzu - The Art of War")).renamed)
        val b = books().single()
        assertEquals("The Art of War" to "Sun Tzu", b.title to b.author); assertEquals(b0.id, b.id)
        assertEquals(2 to 61000, Audiobooks.position(b.files, b.state("ricardo").epos))
        // Só mudar de sítio não muda o nome, e sem novidades nada se escreve
        val fora = sunTzu("x").map { it.copy(path = "Sun Tzu - The Art of War") }
        assertEquals(0, Drive.merge(fora).renamed)
        val antes = Library.all.value
        Drive.merge(fora); assertSame(antes, Library.all.value)
    }

    @Test
    fun tituloCorrigidoAMaoFica() {
        Drive.merge(sunTzu("ArtofWar"))
        Library.upsert(books().single().copy(title = "A Arte da Guerra", titleManual = true))
        Drive.merge(sunTzu("Sun Tzu - The Art of War"))
        assertEquals("A Arte da Guerra" to "Sun Tzu", books().single().let { it.title to it.author })
    }

    @Test
    fun faixasNovasEntramNoMesmoLivro() {
        Drive.merge(sunTzu("ArtofWar").filter { it.id != "w5" })
        assertEquals(0, Drive.merge(sunTzu("ArtofWar")).added)
        assertEquals(13, books().single().files.size)
    }

    @Test
    fun ebookEAudiolivroFicamSeparados() {
        val e = Drive.RemoteFile("e", "Sun Tzu - The Art of War.epub", 10, "")
        assertEquals(2, Drive.merge(sunTzu("Sun Tzu - The Art of War") + e).added)
        assertEquals(0, Drive.merge(sunTzu("Sun Tzu - The Art of War") + e).added)
        assertEquals(setOf(Fmt.AUDIO, Fmt.EBOOK), books().map { it.format }.toSet())
    }

    @Test
    fun discosESoltos() {
        val g = Audiobooks.groups(listOf(
            rf("b", "01.mp3", "Frank Herbert - Duna/CD 2"), rf("a", "01.mp3", "Frank Herbert - Duna/CD 1"),
            rf("s1", "Orwell - 1984.m4b", "Audiobooks"), rf("s2", "Austen - Emma.m4b", "Audiobooks")
        ))
        assertEquals(listOf(listOf("s2"), listOf("s1"), listOf("a", "b")), g.map { x -> x.tracks.map { it.id } })
        assertEquals("Frank Herbert - Duna", g.last().label)
        assertEquals("J.R.R. Tolkien", Audiobooks.parse("J.R.R. Tolkien - O Hobbit").second)
    }

    @Test
    fun tiradoDaEstanteNaoVolta() {
        Drive.merge(sunTzu("ArtofWar")); Library.delete(books().single().id)
        assertEquals(0, Drive.merge(sunTzu("Sun Tzu - The Art of War")).added)
        assertTrue(books().isEmpty())
    }

    @Test
    fun percentagem() {
        val f = listOf(EFile("a", "a", 100, "mp3"), EFile("b", "b", 300, "mp3"))
        assertEquals(0, Audiobooks.percent(f, 0, 0f)); assertEquals(25, Audiobooks.percent(f, 1, 0f)); assertEquals(100, Audiobooks.percent(f, 1, 1f))
        assertEquals(0 to 0, Audiobooks.position(f, "3:0.42"))
    }
}
