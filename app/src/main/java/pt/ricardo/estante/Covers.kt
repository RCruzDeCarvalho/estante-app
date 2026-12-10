package pt.ricardo.estante

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import java.io.File

/**
 * Vai buscar capas e categorias em segundo plano, devagar para não abusar do Google Books.
 *
 * Guarda num ficheiro quando procurou cada livro, para não voltar a percorrer tudo cada vez que a app abre:
 * um livro procurado com resposta do Google não volta a ser procurado sozinho; um procurado só no
 * Open Library (porque o Google estava em pausa) volta a ser tentado passado um dia.
 */
object Covers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Progresso: (feitos, total), ou null quando não está a trabalhar. */
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val status = MutableStateFlow("À procura no Google Books e no Open Library")
    /** true quando a volta em curso é só a dos livros em Outros. */
    val othersOnly = MutableStateFlow(false)
    @Volatile private var googlePauseUntil = 0L
    private var job: Job? = null

    // ---------- Memória das procuras ----------

    private data class Try(val at: Long, val google: Boolean)
    private val tries = HashMap<String, Try>()
    private var file: File? = null

    fun init(c: Context) {
        if (file != null) return
        val f = File(c.applicationContext.filesDir, "procuras.tsv")
        file = f
        if (f.exists()) f.readLines().forEach { l ->
            val p = l.split('\t')
            if (p.size == 3) tries[p[0]] = Try(p[1].toLongOrNull() ?: 0, p[2] == "1")
        }
    }

    @Synchronized private fun remember(id: String, google: Boolean) {
        tries[id] = Try(System.currentTimeMillis(), google)
        runCatching { file?.writeText(tries.entries.joinToString("\n") { "${it.key}\t${it.value.at}\t${if (it.value.google) 1 else 0}" }) }
    }

    @Synchronized private fun recentlyTried(id: String): Boolean {
        val t = tries[id] ?: return false
        return t.google || System.currentTimeMillis() - t.at < 24 * 3600_000L
    }

    private fun isOther(b: Book) = b.category == "Outros" && !b.catManual

    /** Faltam ao livro capa ou categoria, e ainda não foi procurado há pouco. */
    private fun needsAuto(b: Book) =
        !b.deleted && (b.cover.isBlank() || isOther(b)) && !recentlyTried(b.id)

    fun stop() {
        job?.cancel()
        job = null
        progress.value = null
        othersOnly.value = false
    }

    /**
     * Volta automática: livros sem capa ou em Outros que não foram procurados há pouco (os de Outros primeiro).
     * onlyOthers = true: só os livros em Outros, mesmo que já procurados (botão "Arrumar os de Outros").
     *   Se a volta automática estiver a correr, é interrompida e esta passa à frente.
     * retry = true: também os que ficaram com capa desenhada ("Tentar outra vez as que faltam").
     */
    fun start(retry: Boolean = false, onlyOthers: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) {
            if ((onlyOthers || retry) && !othersOnly.value) stop() else return
        }
        val live = Library.all.value.filter { !it.deleted }
        val todo = when {
            onlyOthers -> live.filter { isOther(it) }
            retry -> live.filter { it.cover.isBlank() || it.cover == "-" || isOther(it) }
            else -> live.filter { needsAuto(it) }
        }.sortedByDescending { isOther(it) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        othersOnly.value = onlyOthers
        progress.value = 0 to todo.size
        job = scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    val useGoogle = System.currentTimeMillis() > googlePauseUntil
                    val e: Lookup.Enriched? = try { Lookup.enrich(b, useGoogle) } catch (_: Lookup.Busy) {
                        // O Google Books atingiu o limite de pedidos: pausa de 30 minutos, entretanto só Open Library
                        googlePauseUntil = System.currentTimeMillis() + 30 * 60_000L
                        status.value = "O Google Books pediu uma pausa. Entretanto, a procurar no Open Library"
                        runCatching { Lookup.enrich(b, useGoogle = false) }.getOrNull()
                    }
                    if (System.currentTimeMillis() > googlePauseUntil && e != null) status.value = "À procura no Google Books e no Open Library"
                    if (e == null) { status.value = "Sem ligação à internet. Continua quando houver"; break }
                    remember(b.id, e.sure)
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur ->
                            var nb = cur
                            if (!onlyOthers && (cur.cover.isBlank() || cur.cover == "-") || onlyOthers && cur.cover.isBlank()) {
                                // "-" (não há capa) só quando o Google respondeu mesmo; senão fica para outra vez
                                val c = e.cover.ifBlank { if (e.sure) "-" else cur.cover }
                                if (c != cur.cover) nb = nb.copy(cover = c)
                                if (e.cover.isNotBlank()) found++
                            }
                            if (isOther(cur) && e.text.isNotBlank()) {
                                val r = Classify.classify(cur, e.text)
                                if (r.category != "Outros") nb = nb.copy(category = r.category, tags = (cur.tags + r.tags).distinct().take(5))
                            }
                            if (nb != cur) Library.upsert(nb)
                        }
                    }
                    delay(if (System.currentTimeMillis() > googlePauseUntil) 1200 else 600)
                }
            } finally {
                // Só limpa o estado se esta volta não foi substituída por outra entretanto
                if (job == coroutineContext[Job]) {
                    progress.value = null
                    othersOnly.value = false
                    job = null
                }
                done?.invoke(found)
            }
        }
    }
}
