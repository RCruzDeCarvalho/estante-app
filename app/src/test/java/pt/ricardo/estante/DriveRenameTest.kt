package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DriveRenameTest {
    private fun rf(id: String, name: String, path: String = "") = Drive.RemoteFile(id, name, 1000, path)
    private fun books() = Library.all.value

    @Before
    fun vazio() = Library.replaceAll(emptyList())

    @Test
    fun nomeNovoMudaTituloESoIsso() {
        Drive.merge(listOf(rf("a", "F Herbert - Dunna.epub")), "ricardo")
        val b0 = books().single()
        Library.upsert(b0.copy(cover = "drive:x", notes = "nota", quotes = listOf(Quote(1, "q", file = "a", ch = 2))))
        Library.updateState(b0.id, "ricardo") { it.copy(status = St.READING, pct = 40, epos = "3:0.42") }

        val r = Drive.merge(listOf(rf("a", "Frank Herbert - Duna.epub", "Ficção")), "ricardo")
        val b = books().single()
        assertEquals(1, r.renamed); assertEquals(0, r.added)
        assertEquals("Duna", b.title); assertEquals("Frank Herbert", b.author)
        assertEquals(b0.id, b.id); assertEquals("drive:x", b.cover); assertEquals("nota", b.notes)
        assertEquals(1, b.quotes.size)
        assertEquals("3:0.42", b.state("ricardo").epos); assertEquals(40, b.state("ricardo").pct)
        assertEquals("Frank Herbert - Duna.epub", b.files.single().name)
    }

    @Test
    fun tituloCorrigidoAMaoFica() {
        Drive.merge(listOf(rf("a", "Herbert - dune_v2.epub")))
        // Corrigido numa versão anterior da app, que ainda não guardava a marca
        Library.upsert(books().single().copy(title = "Duna"))
        assertEquals(0, Drive.merge(listOf(rf("a", "Herbert - Duna.epub"))).renamed)
        assertTrue(books().single().titleManual)
        // Nem quando o nome do ficheiro passou entretanto a coincidir com o título
        Drive.merge(listOf(rf("a", "Herbert - Duna final.epub")))
        assertEquals("Duna", books().single().title)
        // O autor não foi corrigido, por isso acompanha
        Drive.merge(listOf(rf("a", "Frank Herbert - Duna final.epub")))
        assertEquals("Duna", books().single().title); assertEquals("Frank Herbert", books().single().author)
    }

    @Test
    fun livrosDePapelEDoGoodreadsNaoMudam() {
        Library.replaceAll(listOf(
            Book(title = "Duna", author = "Frank Herbert"),
            Book(title = "Emma", author = "Jane Austen", format = Fmt.EBOOK, goodreadsId = "7")
        ))
        assertEquals(2, Drive.merge(listOf(rf("a", "Frank Herbert - Duna.epub"), rf("b", "Jane Austen - Emma.epub"))).joined)
        assertEquals(0, Drive.merge(listOf(rf("a", "Frank Herbert - Dune.epub"), rf("b", "Jane Austen - Ema.epub"))).renamed)
        assertEquals(listOf("Duna", "Emma"), books().map { it.title })
    }

    @Test
    fun nomeSemAutor() {
        Drive.merge(listOf(rf("a", "Frank Herbert - Dunna.epub"), rf("b", "The_loving_push_-_Temple_Grandin.epub")))
        Drive.merge(listOf(rf("a", "Duna.epub"), rf("b", "The loving push.epub")))
        val (a, b) = books()
        assertEquals("Duna" to "Frank Herbert", a.title to a.author)
        assertEquals("The loving push" to "", b.title to b.author)
    }

    @Test
    fun doisTelemoveisNaoDuplicam() {
        val novo = listOf(rf("a", "Frank Herbert - Duna.epub"))
        Drive.merge(novo, "ricardo"); val dele = books()
        Library.replaceAll(emptyList())
        Drive.merge(novo, "ricardo"); val dela = books()
        assertEquals(1, mergeLibraries(dele, dela).size)
    }

    @Test
    fun semNovidadesNaoMexe() {
        val l = listOf(rf("a", "Frank Herbert - Duna.epub"))
        Drive.merge(l); val antes = books()
        val r = Drive.merge(l)
        assertSame(antes, books()); assertEquals(0, r.added + r.joined + r.renamed)
        // Livro tirado da estante: nem volta nem acompanha nomes
        Library.delete(antes.single().id)
        Drive.merge(listOf(rf("a", "Outro - Nome.epub")))
        assertEquals("Duna", books().single().title); assertTrue(books().single().deleted)
    }

    @Test
    fun marcasSobrevivemASincronizacao() {
        val b = Book(title = "Duna", titleManual = true)
        val lido = Json.parseLibrary(Json.library(listOf(b)))!!.single()
        assertTrue(lido.titleManual); assertFalse(lido.authorManual)
    }
}
