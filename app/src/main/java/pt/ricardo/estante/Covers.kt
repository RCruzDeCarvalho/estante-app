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
    val status = MutableStateFlow("À procura no Google Books e no Open Library")
    @Volatile private var googlePauseUntil = 0L

    /** Livros já procurados para arrumar (para não repetir sempre os mesmos). */
    private val tried = HashSet<String>()

    private fun isOther(b: Book) = b.category == "Outros" && !b.catManual

    private fun needs(b: Book, retry: Boolean) =
        !b.deleted && b.id !in tried && (b.cover.isBlank() || (retry && b.cover == "-") || isOther(b))

    /**
     * onlyOthers = true: só os livros em Outros (botão "Arrumar os de Outros").
     * Caso contrário, capas em falta e Outros, com os de Outros primeiro.
     */
    fun start(retry: Boolean = false, onlyOthers: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) return
        if (retry || onlyOthers) tried.clear()
        val live = Library.all.value.filter { !it.deleted }
        val todo = if (onlyOthers) live.filter { isOther(it) }
        else live.filter { needs(it, retry) }.sortedByDescending { isOther(it) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        progress.value = 0 to todo.size
        scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    val useGoogle = System.currentTimeMillis() > googlePauseUntil
                    val e: Lookup.Enriched? = try { Lookup.enrich(b, useGoogle) } catch (_: Lookup.Busy) {
                        // O Google Books atingiu o limite de pedidos: pausa de 30 minutos, entretanto só Open Library
                        googlePauseUntil = System.currentTimeMillis() + 30 * 60_000L
                        status.value = "O Google Books pediu uma pausa. Entretanto, a procurar no Open Library."
                        runCatching { Lookup.enrich(b, useGoogle = false) }.getOrNull()
                    }
                    if (useGoogle && System.currentTimeMillis() > googlePauseUntil && e != null) status.value = "À procura no Google Books e no Open Library"
                    if (e == null) { status.value = "Sem ligação à internet. Continua quando houver."; break }
                    tried.add(b.id)
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur ->
                            var nb = cur
                            if (!onlyOthers && (cur.cover.isBlank() || cur.cover == "-") || onlyOthers && cur.cover.isBlank()) {
                                // "-" (não há capa) só quando o Google respondeu mesmo; senão fica para outra vez
                                val c = e.cover.ifBlank { if (e.sure) "-" else cur.cover }
                                if (c != cur.cover) nb = nb.copy(cover = c)
                                if (e.cover.isNotBlank()) found++
                            }
                            if (cur.category == "Outros" && !cur.catManual && e.text.isNotBlank()) {
                                val r = Classify.classify(cur, e.text)
                                if (r.category != "Outros") nb = nb.copy(category = r.category, tags = (cur.tags + r.tags).distinct().take(5))
                            }
                            if (nb != cur) Library.upsert(nb)
                        }
                    }
                    delay(if (System.currentTimeMillis() > googlePauseUntil) 1200 else 600)
                }
            } finally {
                progress.value = null
                done?.invoke(found)
            }
        }
    }
}
