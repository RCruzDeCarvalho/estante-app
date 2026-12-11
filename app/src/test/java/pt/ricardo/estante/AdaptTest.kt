package pt.ricardo.estante

import org.junit.Test

class AdaptTest {
    @Test
    fun procura() {
        if (System.getenv("ADAPT") == null) return
        for ((t, a) in listOf("O Senhor dos Anéis - Volume 3 - O Retorno do Rei" to "J. R. R. Tolkien", "A Irmandade do Anel (O Senhor dos Anéis, #1)" to "J.R.R. Tolkien",
                "O Regresso do Rei (O Senhor dos Anéis, #3)" to "J.R.R. Tolkien", "Ensaio sobre a Cegueira" to "José Saramago")) {
            println("ADAPT $t -> " + Adaptacoes.find(Book(title = t, author = a))?.map { "${it.title} ${it.year} ${it.kind}" })
            Thread.sleep(1500)
        }
    }
}
