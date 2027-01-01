package pt.ricardo.estante

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTest {
    private val s = RState(status = St.READING, started = "2026-12-20", updated = 5)

    @Test
    fun paginaEPercentagemAndamAPar() {
        Progress.atPage(s, 150, 300).let { assertEquals(150, it.page); assertEquals(50, it.pct) }
        Progress.atPercent(s, 40, 300).let { assertEquals(120, it.page); assertEquals(40, it.pct) }
        // Uma página nova manda sobre uma percentagem antiga
        assertEquals(10, Progress.percent(300, Progress.atPage(s.copy(pct = 80), 30, 300)))
        assertEquals(100, Progress.atPage(s, 300, 300).pct)
        assertEquals(99, Progress.atPage(s, 299, 300).pct)
    }

    @Test
    fun semNumeroDePaginas() {
        assertEquals("Página 57", Progress.label(0, Progress.atPage(s.copy(pct = 20), 57, 0)))
        assertEquals("35%", Progress.label(0, Progress.atPercent(s.copy(page = 57), 35, 0)))
        assertEquals("Ainda sem progresso", Progress.label(0, s))
    }

    @Test
    fun acabarVaiEVoltaDoDrive() {
        val done = Progress.finish(s, 300, "2027-01-01").copy(rating = 4, review = "Gostei, \"muito\".")
        assertEquals(St.READ, done.status); assertEquals(1, done.readCount); assertEquals(300, done.page)
        val b = Book(id = "a", title = "Duna", pages = 300, states = mapOf("ricardo" to done))
        // Telemóvel acabado de instalar: estante vazia mais o ficheiro do Drive
        val back = mergeLibraries(emptyList(), Json.parseLibrary(Json.library(listOf(b), JSONObject()))!!).single()
        assertEquals(done, back.state("ricardo"))
    }

    @Test
    fun definicoesMaisRecentesGanham() {
        fun o(v: Any, t: Long) = JSONObject().put("v", v).put("t", t)
        val mine = JSONObject().put("goal_ricardo_2027", o(12, 10)).put("name_leonor", o("Leonor", 9))
        val other = JSONObject().put("goal_ricardo_2027", o(20, 11)).put("name_leonor", o("Nonô", 3)).put("custom_categories", o("Natal", 0))
        val text = Json.library(emptyList(), other)
        assertEquals(mapOf("goal_ricardo_2027" to (20 to 11L), "custom_categories" to ("Natal" to 0L)), Json.newerShared(mine, Json.parseShared(text)))
        assertEquals(0, Json.newerShared(mine, Json.parseShared("")).size)
    }
}
