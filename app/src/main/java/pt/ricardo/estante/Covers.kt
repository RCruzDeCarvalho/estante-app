package pt.ricardo.estante

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Regras comuns às procuras na internet: o Google Books é partilhado pelas duas
 * (capas e categorias), por isso a pausa e o ritmo dos pedidos são os mesmos para ambas.
 */
object Net {
    @Volatile var googlePauseUntil = 0L
    @Volatile var keyBad = false
    private val hasKey get() = Lookup.googleKey.isNotBlank() && !keyBad

    /** Muda a chave do Google Books: acaba qualquer pausa, para se experimentar logo. */
    fun setKey(k: String) {
        Lookup.googleKey = k.trim(); keyBad = false; googlePauseUntil = 0L
    }
    private val lock = Mutex()
    private var last = 0L

    val googleOn get() = System.currentTimeMillis() > googlePauseUntil

    /** Espera pela vez, para as duas procuras juntas não passarem de um pedido por segundo e pouco. */
    suspend fun turn() = lock.withLock {
        val gap = (if (!googleOn) 600L else if (hasKey) 700L else 1300L) - (System.currentTimeMillis() - last)
        if (gap > 0) delay(gap)
        last = System.currentTimeMillis()
    }

    /** Procura com pausa automática do Google quando ele pede calma. null = sem internet. */
    suspend fun enrich(b: Book, status: MutableStateFlow<String>, wantDesc: Boolean = false): Lookup.Enriched? {
        turn()
        val useGoogle = googleOn
        val e = try { Lookup.enrich(b, useGoogle, wantDesc) } catch (_: Lookup.Busy) {
            // Sem chave, a quota partilhada volta depressa. Com chave, é a quota do dia que acabou.
            googlePauseUntil = System.currentTimeMillis() + (if (hasKey) 3 * 3_600_000L else 30 * 60_000L)
            runCatching { Lookup.enrich(b, useGoogle = false, wantDesc = wantDesc) }.getOrNull()
        } catch (_: Lookup.BadKey) {
            keyBad = true
            Lookup.googleKey = ""      // segue sem chave até ser corrigida em Mais
            runCatching { Lookup.enrich(b, useGoogle, wantDesc) }.getOrNull()
        }
        status.value = when {
            keyBad -> "O Google não aceitou a tua chave. A procurar sem ela"
            googleOn && hasKey -> "À procura no Google Books (com a tua chave) e no Open Library"
            googleOn -> "À procura no Google Books e no Open Library"
            hasKey -> "A quota de hoje da tua chave acabou. Entretanto, a procurar no Open Library"
            else -> "O Google Books pediu uma pausa. Entretanto, a procurar no Open Library"
        }
        return e
    }
}

/**
 * Uma procura em segundo plano, com memória própria (ficheiro) do que já procurou:
 * um livro procurado com resposta do Google não volta a ser procurado sozinho;
 * um procurado só no Open Library volta a ser tentado passado um dia.
 */
abstract class Pass(private val fileName: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val status = MutableStateFlow("À procura no Google Books e no Open Library")
    private var job: Job? = null

    private data class Try(val at: Long, val google: Boolean)
    private val tries = HashMap<String, Try>()
    private var file: File? = null

    fun init(c: Context) {
        if (file != null) return
        val f = File(c.applicationContext.filesDir, fileName)
        file = f
        // A versão 1.7 guardava tudo num só ficheiro: as duas procuras herdam essa memória
        val old = File(c.applicationContext.filesDir, "procuras.tsv")
        if (!f.exists() && old.exists()) runCatching { old.copyTo(f) }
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

    /** Esquece os livros procurados só no Open Library, para o Google os ver já (ex.: chave nova). */
    @Synchronized fun forgetWithoutGoogle() {
        tries.entries.removeAll { !it.value.google }
        runCatching { file?.writeText(tries.entries.joinToString("\n") { "${it.key}\t${it.value.at}\t${if (it.value.google) 1 else 0}" }) }
    }

    /** Esta procura quer também a sinopse (faz mais perguntas, por isso só a das sinopses). */
    open val wantDesc = false

    /** O livro precisa desta procura? force = também os que já foram procurados. */
    abstract fun wants(b: Book, force: Boolean): Boolean

    /** Aplica o resultado ao livro. Devolve o livro novo e se encontrou algo. */
    abstract fun apply(cur: Book, e: Lookup.Enriched): Pair<Book, Boolean>

    fun stop() { job?.cancel(); job = null; progress.value = null }

    fun start(force: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) { if (force) stop() else return }
        val todo = Library.all.value.filter { !it.deleted && wants(it, force) && (force || !recentlyTried(it.id)) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        progress.value = 0 to todo.size
        job = scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    val cur0 = Library.get(b.id) ?: continue
                    if (!wants(cur0, force)) continue          // entretanto já ficou resolvido
                    val e = Net.enrich(cur0, status, wantDesc)
                    if (e == null) { status.value = "Sem ligação à internet. Continua quando houver"; break }
                    remember(b.id, e.sure)
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur ->
                            var (nb, ok) = apply(cur, e)
                            if (ok) found++
                            // Qualquer procura aproveita a sinopse que vier na resposta
                            if (nb.synopsis.isBlank() && e.desc.isNotBlank()) nb = nb.copy(synopsis = e.desc)
                            if (nb != cur) Library.upsert(nb)
                        }
                    }
                }
            } finally {
                if (job == coroutineContext[Job]) { progress.value = null; job = null }
                done?.invoke(found)
            }
        }
    }
}

/** Capas em falta. */
object Covers : Pass("procuras_capas.tsv") {
    override fun wants(b: Book, force: Boolean) = b.cover.isBlank() || (force && b.cover == "-")

    override fun apply(cur: Book, e: Lookup.Enriched): Pair<Book, Boolean> {
        if (cur.cover.isNotBlank() && cur.cover != "-") return cur to false
        // "-" (não há capa) só quando o Google respondeu mesmo; senão fica para outra vez
        val c = e.cover.ifBlank { if (e.sure) "-" else cur.cover }
        return cur.copy(cover = c) to e.cover.isNotBlank()
    }
}

/** Livros em Outros (que não foram arrumados à mão). */
object Categorias : Pass("procuras_categorias.tsv") {
    override fun wants(b: Book, force: Boolean) = b.category == "Outros" && !b.catManual

    override fun apply(cur: Book, e: Lookup.Enriched): Pair<Book, Boolean> {
        var nb = cur
        // Aproveita a capa, se faltar, já que veio na mesma resposta
        if (cur.cover.isBlank() && e.cover.isNotBlank()) nb = nb.copy(cover = e.cover)
        if (e.text.isBlank() || !wants(cur, true)) return nb to false
        val r = Classify.classify(cur, e.text)
        if (r.category == "Outros") return nb to false
        return nb.copy(category = r.category, tags = if (cur.tagsManual) cur.tags else (cur.tags + r.tags).distinct().take(5)) to true
    }
}

/** Sinopses em falta. */
object Sinopses : Pass("procuras_sinopses.tsv") {
    override val wantDesc = true
    override fun wants(b: Book, force: Boolean) = b.synopsis.isBlank()
    override fun apply(cur: Book, e: Lookup.Enriched): Pair<Book, Boolean> =
        if (cur.synopsis.isBlank() && e.desc.isNotBlank()) cur.copy(synopsis = e.desc) to true else cur to false
}
