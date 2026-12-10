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

    /** Livros já procurados para arrumar (para não repetir sempre os mesmos). */
    private val tried = HashSet<String>()

    private fun needs(b: Book, retry: Boolean) =
        !b.deleted && (b.cover.isBlank() || (retry && b.cover == "-") ||
            (b.category == "Outros" && !b.catManual && (retry || b.id !in tried)))

    fun start(retry: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) return
        val todo = Library.all.value.filter { needs(it, retry) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        progress.value = 0 to todo.size
        scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    var e: Lookup.Enriched? = null
                    var waits = 0
                    while (true) {
                        try { e = Lookup.enrich(b); break }
                        catch (_: Lookup.Busy) {
                            if (++waits > 4) break
                            progress.value = i to todo.size
                            delay(60_000L * waits)       // o Google pediu calma: espera 1, 2, 3, 4 minutos
                        }
                    }
                    if (e == null) break                 // sem internet ou o Google continua a recusar: fica para depois
                    tried.add(b.id)
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur ->
                            var nb = cur
                            if (cur.cover.isBlank() || cur.cover == "-") {
                                nb = nb.copy(cover = e.cover.ifBlank { "-" })
                                if (e.cover.isNotBlank()) found++
                            }
                            if (cur.category == "Outros" && !cur.catManual && e.text.isNotBlank()) {
                                val r = Classify.classify(cur, e.text)
                                if (r.category != "Outros") nb = nb.copy(category = r.category, tags = (cur.tags + r.tags).distinct().take(5))
                            }
                            if (nb != cur) Library.upsert(nb)
                        }
                    }
                    delay(1200)
                }
            } finally {
                progress.value = null
                done?.invoke(found)
            }
        }
    }
}
