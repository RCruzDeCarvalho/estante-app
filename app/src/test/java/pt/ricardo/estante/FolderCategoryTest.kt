package pt.ricardo.estante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FolderCategoryTest {
    private fun rf(id: String, path: String, name: String = "Frank Herbert - Duna (1965).epub") = Drive.RemoteFile(id, name, 1000, path)
    private fun book() = Library.all.value.single()

    @Before
    fun vazio() = Library.replaceAll(emptyList())

    @Test
    fun nomesDasPastas() {
        assertEquals("Policial e thriller", Classify.folderCategory("04. Policial e thriller/Agatha Christie"))
        assertEquals("Referência e guias práticos", Classify.folderCategory("23. Referência e guias práticos"))
        assertEquals("Poesia e teatro", Classify.folderCategory("poesia e teatro"))
        assertEquals("Jardinagem", Classify.folderCategory("25. Jardinagem"))
        listOf("", "24. Arquivo", "_Para apagar/Cópias", "Audiobooks/Sun Tzu - The Art of War", "Convertidos pela Estante", "Só neste telemóvel")
            .forEach { assertNull(it, Classify.folderCategory(it)) }
    }

    @Test
    fun todasAsPastasDaBooksJaSaoCategorias() {
        listOf("Clássicos", "Ficção literária", "Romance histórico", "Policial e thriller", "Ficção científica", "Fantasia", "Terror e suspense",
            "Poesia e teatro", "Infantojuvenil", "Banda desenhada", "Mitologia", "História", "Biografia e memórias", "Filosofia",
            "Religião e espiritualidade", "Ciência e natureza", "Sociedade e política", "Psicologia e mente", "Neurodiversidade",
            "Desenvolvimento pessoal", "Parentalidade e família", "Sobrevivência e preparação", "Referência e guias práticos"
        ).forEach { assertTrue(it, it in Classify.categories) }
    }

    @Test
    fun livroNovoEMudancaDePasta() {
        Drive.merge(listOf(rf("a", "01. Clássicos"))); Classify.classifyMissing()
        assertEquals("Clássicos", book().category)      // pelo autor seria Ficção científica
        assertEquals(1, Drive.merge(listOf(rf("a", "05. Ficção científica"))).moved)
        assertEquals("Ficção científica", book().category)
        assertEquals(0, Drive.merge(listOf(rf("a", "05. Ficção científica"))).moved)
        Drive.merge(listOf(rf("a", "_Para apagar")))
        assertEquals("Ficção científica", book().category)
    }

    @Test
    fun livrosQueJaEstavamNaApp() {
        // A 4.3 já guardava a pasta nova, mas com a categoria escolhida pelo autor
        Library.replaceAll(listOf(Book(title = "Duna", author = "Frank Herbert", format = Fmt.EBOOK, category = "Ficção científica",
            files = listOf(EFile("a", "Frank Herbert - Duna (1965).epub", 1000, "epub", "01. Clássicos")))))
        assertEquals(1, Drive.merge(listOf(rf("a", "01. Clássicos"))).moved)
        assertEquals("Clássicos", book().category)
    }

    @Test
    fun escolhidaAMaoFica() {
        Drive.merge(listOf(rf("a", "01. Clássicos")))
        Library.upsert(book().copy(category = "Fantasia", catManual = true))
        assertEquals(0, Drive.merge(listOf(rf("a", "05. Ficção científica"))).moved)
        assertEquals("Fantasia", book().category)
        // Mudar só etiquetas não prende a categoria
        Library.upsert(book().copy(catManual = false, tags = listOf("areia"), tagsManual = true))
        Drive.merge(listOf(rf("a", "05. Ficção científica")))
        assertEquals("Ficção científica", book().category); assertEquals(listOf("areia"), book().tags)
    }

    @Test
    fun audiolivros() {
        fun faixas(p: String) = (1..3).map { rf("w$it", p, "0$it - Capítulo $it.mp3") }
        Drive.merge(faixas("Sun Tzu - The Art of War")); Classify.classifyMissing()
        assertTrue(book().category in Classify.categories)
        Drive.merge(faixas("12. História/Sun Tzu - The Art of War"))
        assertEquals("História", book().category); assertEquals("The Art of War", book().title)
    }

    @Test
    fun nomeAntigoDaReferencia() {
        val b = Json.parseLibrary(Json.library(listOf(Book(title = "x", category = "Referência", tagsManual = true))))!!.single()
        assertEquals("Referência e guias práticos", b.category); assertTrue(b.tagsManual)
    }
}
