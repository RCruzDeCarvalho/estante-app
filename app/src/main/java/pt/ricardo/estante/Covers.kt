package pt.ricardo.estante

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Vai buscar sozinha as capas que faltam, em segundo plano, devagar para não abusar do Google Books.
 * Livros sem capa encontrada ficam marcados com "-" para não se procurar sempre o mesmo.
 * Se a internet falhar, pára e tenta outra vez da próxima vez que a app abrir.
 */
object Covers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Progresso: (feitos, total), ou null quando não está a trabalhar. */
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)

    fun start(retry: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) return
        val todo = Library.all.value.filter { !it.deleted && (it.cover.isBlank() || (retry && it.cover == "-")) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        progress.value = 0 to todo.size
        scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    val url = Lookup.coverSearch(b) ?: break       // sem internet: fica para depois
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur ->
                            if (cur.cover.isBlank() || cur.cover == "-") {
                                Library.upsert(cur.copy(cover = url.ifBlank { "-" }))
                                if (url.isNotBlank()) found++
                            }
                        }
                    }
                    delay(350)
                }
            } finally {
                progress.value = null
                done?.invoke(found)
            }
        }
    }
}
