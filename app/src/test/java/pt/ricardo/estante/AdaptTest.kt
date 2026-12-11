package pt.ricardo.estante

import org.junit.Test

class AdaptTest {
    @Test
    fun procura() {
        if (System.getenv("ADAPT") == null) return
        for ((t, a) in listOf("Ensaio sobre a Cegueira" to "José Saramago", "The Hobbit" to "J. R. R. Tolkien",
                "Rav Hisda's Daughter, Book 1 - Apprentice" to "Maggie Anton", "Os Maias" to "Eça de Queirós", "Dune" to "Frank Herbert")) {
            println("ADAPT $t -> " + Adaptacoes.find(Book(title = t, author = a)))
            Thread.sleep(1500)
        }
    }
}
