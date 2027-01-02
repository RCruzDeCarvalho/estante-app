package pt.ricardo.estante

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Estados de leitura, por leitor. */
object St {
    const val TO_READ = "por-ler"
    const val READING = "a-ler"
    const val READ = "lido"
    const val DROPPED = "abandonado"

    fun label(s: String) = when (s) {
        TO_READ -> "Por ler"
        READING -> "A ler"
        READ -> "Lido"
        DROPPED -> "Abandonado"
        else -> "Sem estado"
    }

    /** Peso para não andar para trás numa reimportação do Goodreads. */
    fun rank(s: String) = when (s) {
        READ -> 3; DROPPED -> 3; READING -> 2; TO_READ -> 1; else -> 0
    }
}

object Fmt {
    const val PAPER = "papel"
    const val EBOOK = "ebook"
    const val AUDIO = "audio"
    fun label(f: String) = when (f) { EBOOK -> "E-book"; AUDIO -> "Audiolivro"; else -> "Papel" }
}

/** O que um leitor fez com um livro. */
data class RState(
    val status: String = "",
    val rating: Int = 0,           // 0 = sem nota, 1..5
    val started: String = "",      // yyyy-MM-dd
    val finished: String = "",     // yyyy-MM-dd
    val readCount: Int = 0,
    val page: Int = 0,             // página actual, para "a ler"
    val review: String = "",
    val pct: Int = 0,              // progresso no livro digital, 0..100
    val epos: String = "",         // posição no livro digital ("3:0.42" = capítulo 3, 42 %; "p:57" = página 57 do PDF; "a:id:ms" = faixa e milissegundos)
    val updated: Long = 0L
)

/** Um ficheiro do livro na pasta Books do Google Drive (só se lê, nunca se altera). */
data class EFile(val id: String, val name: String, val size: Long, val ext: String, val path: String = "")

data class Loan(val to: String, val since: String)

/**
 * Citação. Se foi guardada a ler, sabe onde está: ficheiro, capítulo, posição no capítulo (0 a 1)
 * e percentagem no livro. As escritas à mão têm só o texto e, se quiseres, a página.
 */
data class Quote(
    val t: Long, val text: String, val page: Int = 0,
    val file: String = "", val ch: Int = -1, val at: Float = 0f, val pct: Int = -1
) {
    val located get() = file.isNotBlank() && ch >= 0
}

/** Filme ou série baseado no livro (vem do Wikidata). */
data class Adaptation(val title: String, val year: Int = 0, val kind: String = "", val imdb: String = "")

/** Pedido para abrir o leitor numa citação (lido uma vez pelo leitor). */
object ReaderJump {
    @Volatile var pending: Pair<String, Quote>? = null
}

data class Book(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val author: String = "",
    val isbn13: String = "",
    val isbn10: String = "",
    val pages: Int = 0,
    val year: Int = 0,             // ano da primeira publicação, se se souber
    val publisher: String = "",
    val cover: String = "",        // URL da capa, se tiver uma escolhida
    val format: String = Fmt.PAPER,
    val owned: Boolean = true,
    val location: String = "",     // "Sala, estante 2", "Quarto"...
    val shelves: List<String> = emptyList(),
    val goodreadsId: String = "",
    val added: String = "",        // yyyy-MM-dd
    val notes: String = "",
    val synopsis: String = "",
    val adaptations: List<Adaptation> = emptyList(),
    val adaptChecked: Long = 0L,     // quando se procuraram adaptações (0 = nunca)
    val quotes: List<Quote> = emptyList(),
    val loan: Loan? = null,
    val files: List<EFile> = emptyList(),
    val category: String = "",
    val tags: List<String> = emptyList(),     // hashtags, sem o #
    val catManual: Boolean = false,           // mudada à mão: a arrumação automática não lhe mexe
    val tagsManual: Boolean = false,          // etiquetas mudadas à mão
    val titleManual: Boolean = false,         // título corrigido à mão: não acompanha o nome do ficheiro no Drive
    val authorManual: Boolean = false,        // o mesmo, para o autor
    val states: Map<String, RState> = emptyMap(),   // leitor -> estado
    val updated: Long = 0L,
    val deleted: Boolean = false
) {
    fun state(reader: String) = states[reader] ?: RState()
    val isbn get() = isbn13.ifBlank { isbn10 }
    fun coverUrl(): String = when {
        cover.startsWith("drive:") || cover.startsWith("local:") -> ""   // capa nossa: ver CoverPhotos
        cover.isNotBlank() && cover != "-" -> cover
        isbn.isNotBlank() -> "https://covers.openlibrary.org/b/isbn/$isbn-M.jpg?default=false"
        else -> ""
    }
}

fun today(): String = LocalDate.now().toString()

fun parseDay(s: String): LocalDate? = try {
    if (s.isBlank()) null else LocalDate.parse(s.take(10))
} catch (_: Exception) { null }

fun normKey(title: String, author: String): String {
    fun n(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .replace(Regex("\\(.*?\\)"), "")
        .replace(Regex("[^a-z0-9]"), "")
    return n(title).take(40) + "|" + n(author.substringAfterLast(' '))
}

// ---------- JSON ----------

object Json {
    fun state(s: RState) = JSONObject()
        .put("status", s.status).put("rating", s.rating).put("started", s.started)
        .put("finished", s.finished).put("readCount", s.readCount).put("page", s.page)
        .put("review", s.review).put("pct", s.pct).put("epos", s.epos).put("updated", s.updated)

    fun state(o: JSONObject) = RState(
        status = o.optString("status"), rating = o.optInt("rating"), started = o.optString("started"),
        finished = o.optString("finished"), readCount = o.optInt("readCount"), page = o.optInt("page"),
        review = o.optString("review"), pct = o.optInt("pct"), epos = o.optString("epos"), updated = o.optLong("updated")
    )

    fun book(b: Book): JSONObject {
        val st = JSONObject()
        b.states.forEach { (k, v) -> st.put(k, state(v)) }
        val fs = JSONArray()
        b.files.forEach { fs.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size).put("ext", it.ext).put("path", it.path)) }
        val q = JSONArray()
        b.quotes.forEach {
            q.put(JSONObject().put("t", it.t).put("text", it.text).put("page", it.page)
                .put("file", it.file).put("ch", it.ch).put("at", it.at.toDouble()).put("pct", it.pct))
        }
        return JSONObject()
            .put("id", b.id).put("title", b.title).put("author", b.author)
            .put("isbn13", b.isbn13).put("isbn10", b.isbn10).put("pages", b.pages).put("year", b.year)
            .put("publisher", b.publisher).put("cover", b.cover).put("format", b.format)
            .put("owned", b.owned).put("location", b.location)
            .put("shelves", JSONArray(b.shelves)).put("goodreadsId", b.goodreadsId)
            .put("added", b.added).put("notes", b.notes).put("synopsis", b.synopsis).put("quotes", q)
            .put("adaptations", JSONArray().apply { b.adaptations.forEach { a -> put(JSONObject().put("title", a.title).put("year", a.year).put("kind", a.kind).put("imdb", a.imdb)) } })
            .put("adaptChecked", b.adaptChecked)
            .put("loan", b.loan?.let { JSONObject().put("to", it.to).put("since", it.since) } ?: JSONObject.NULL)
            .put("files", fs).put("category", b.category).put("tags", JSONArray(b.tags)).put("catManual", b.catManual)
            .put("tagsManual", b.tagsManual).put("titleManual", b.titleManual).put("authorManual", b.authorManual)
            .put("states", st).put("updated", b.updated).put("deleted", b.deleted)
    }

    fun book(o: JSONObject): Book {
        val st = HashMap<String, RState>()
        o.optJSONObject("states")?.let { s -> s.keys().forEach { k -> st[k] = state(s.getJSONObject(k)) } }
        val sh = o.optJSONArray("shelves")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val qs = o.optJSONArray("quotes")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Quote(it.optLong("t"), it.optString("text"), it.optInt("page"),
                    it.optString("file"), it.optInt("ch", -1), it.optDouble("at", 0.0).toFloat(), it.optInt("pct", -1))
            }
        } ?: emptyList()
        val fs = o.optJSONArray("files")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { EFile(it.optString("id"), it.optString("name"), it.optLong("size"), it.optString("ext"), it.optString("path")) }
        } ?: emptyList()
        val loan = o.optJSONObject("loan")?.let { Loan(it.optString("to"), it.optString("since")) }
        return Book(
            id = o.getString("id"), title = o.optString("title"), author = o.optString("author"),
            isbn13 = o.optString("isbn13"), isbn10 = o.optString("isbn10"), pages = o.optInt("pages"),
            year = o.optInt("year"), publisher = o.optString("publisher"), cover = o.optString("cover"),
            format = o.optString("format", Fmt.PAPER), owned = o.optBoolean("owned", true),
            location = o.optString("location"), shelves = sh, goodreadsId = o.optString("goodreadsId"),
            added = o.optString("added"), notes = o.optString("notes"), synopsis = o.optString("synopsis"), quotes = qs,
            adaptations = o.optJSONArray("adaptations")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Adaptation(it.optString("title"), it.optInt("year"), it.optString("kind"), it.optString("imdb")) } } ?: emptyList(),
            adaptChecked = o.optLong("adaptChecked"), loan = loan, files = fs,
            category = Classify.canon(o.optString("category")), tagsManual = o.optBoolean("tagsManual"), catManual = o.optBoolean("catManual"),
            titleManual = o.optBoolean("titleManual"), authorManual = o.optBoolean("authorManual"),
            tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            states = st, updated = o.optLong("updated"), deleted = o.optBoolean("deleted")
        )
    }

    /** settings: o que se guarda das definições (ver Prefs.shared). */
    fun library(books: List<Book>, settings: JSONObject? = null): String {
        val a = JSONArray()
        books.forEach { a.put(book(it)) }
        return JSONObject().put("app", "estante").put("version", 1)
            .put("saved", System.currentTimeMillis()).put("books", a)
            .apply { if (settings != null) put("settings", settings) }.toString()
    }

    fun parseShared(text: String): JSONObject = try {
        JSONObject(text).optJSONObject("settings") ?: JSONObject()
    } catch (_: Exception) { JSONObject() }

    /** As definições do ficheiro que ganham às deste telemóvel: as que aqui faltam e as mudadas mais tarde. */
    fun newerShared(mine: JSONObject, other: JSONObject): Map<String, Pair<Any, Long>> {
        val out = LinkedHashMap<String, Pair<Any, Long>>()
        other.keys().forEach { k ->
            val o = other.optJSONObject(k) ?: return@forEach
            val v = o.opt("v") ?: return@forEach
            val m = mine.optJSONObject(k)
            if (m == null || o.optLong("t") > m.optLong("t")) out[k] = v to o.optLong("t")
        }
        return out
    }

    fun parseLibrary(text: String): List<Book>? = try {
        val o = JSONObject(text)
        if (o.optString("app") != "estante") null
        else {
            val a = o.getJSONArray("books")
            (0 until a.length()).map { book(a.getJSONObject(it)) }
        }
    } catch (_: Exception) { null }
}

// ---------- Armazenamento ----------

object Library {
    private val _books = MutableStateFlow<List<Book>>(emptyList())
    /** Todos os livros, incluindo os apagados (para a sincronização). */
    val all: StateFlow<List<Book>> = _books
    private var file: File? = null

    fun load(c: Context) {
        if (file != null) return
        val f = File(c.applicationContext.filesDir, "estante.json")
        file = f
        if (f.exists()) Json.parseLibrary(f.readText())?.let { _books.value = it }
    }

    @Synchronized
    fun replaceAll(books: List<Book>) {
        _books.value = books
        save()
    }

    private fun save() {
        val f = file ?: return
        val tmp = File(f.parentFile, "estante.tmp")
        tmp.writeText(Json.library(_books.value))
        tmp.renameTo(f)
    }

    fun get(id: String) = _books.value.firstOrNull { it.id == id && !it.deleted }

    @Synchronized
    fun upsert(b: Book) {
        val nb = b.copy(updated = System.currentTimeMillis())
        val list = _books.value.toMutableList()
        val i = list.indexOfFirst { it.id == b.id }
        if (i >= 0) list[i] = nb else list.add(nb)
        _books.value = list
        save()
    }

    @Synchronized
    fun updateState(id: String, reader: String, f: (RState) -> RState) {
        val b = get(id) ?: return
        val ns = f(b.state(reader)).copy(updated = System.currentTimeMillis())
        val list = _books.value.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        list[i] = b.copy(states = b.states + (reader to ns))
        _books.value = list
        save()
    }

    fun delete(id: String) {
        val b = get(id) ?: return
        upsert(b.copy(deleted = true))
    }
}

/** Definições guardadas em SharedPreferences. */
class Prefs(c: Context) {
    private val p = c.applicationContext.getSharedPreferences("definicoes", Context.MODE_PRIVATE)

    var reader: String
        get() = p.getString("reader", "ricardo")!!
        set(v) { p.edit().putString("reader", v).apply() }

    fun readerName(id: String): String =
        p.getString("name_$id", null) ?: if (id == "leonor") "Leonor" else "Ricardo"

    fun setReaderName(id: String, name: String) { p.edit().putString("name_$id", name).putLong("at_name_$id", System.currentTimeMillis()).apply() }

    val otherReader get() = if (reader == "ricardo") "leonor" else "ricardo"

    fun goal(reader: String, year: Int) = p.getInt("goal_${reader}_$year", 0)
    fun setGoal(reader: String, year: Int, n: Int) { p.edit().putInt("goal_${reader}_$year", n).putLong("at_goal_${reader}_$year", System.currentTimeMillis()).apply() }

    private fun isShared(k: String) = k.startsWith("goal_") || k.startsWith("name_") || k == "custom_categories"

    /** Metas, nomes e categorias criadas por nós: vão com os livros na cópia do Drive. Chaves e endereços não. */
    fun shared(): JSONObject {
        val o = JSONObject()
        p.all.forEach { (k, v) -> if (v != null && isShared(k)) o.put(k, JSONObject().put("v", v).put("t", p.getLong("at_$k", 0L))) }
        return o
    }

    fun adoptShared(other: JSONObject) {
        val e = p.edit()
        Json.newerShared(shared(), other).forEach { (k, vt) ->
            val (v, t) = vt
            val good = isShared(k) && if (k.startsWith("goal_")) v is Int else v is String
            if (!good) return@forEach
            if (v is Int) e.putInt(k, v) else e.putString(k, v as String)
            e.putLong("at_$k", t)
        }
        e.apply()
    }

    /** Estante do Goodreads que quer dizer "tenho este livro em casa". */
    var ownedShelf: String
        get() = p.getString("owned_shelf", "biblioteca-cruz")!!
        set(v) { p.edit().putString("owned_shelf", v).apply() }

    var syncDriveId: String
        get() = p.getString("sync_drive_id", "")!!
        set(v) { p.edit().putString("sync_drive_id", v).apply() }

    var syncUri: String?
        get() = p.getString("sync_uri", null)
        set(v) { p.edit().putString("sync_uri", v).apply() }

    var lastSync: Long
        get() = p.getLong("last_sync", 0L)
        set(v) { p.edit().putLong("last_sync", v).apply() }

    var syncError: String?
        get() = p.getString("sync_error", null)
        set(v) { p.edit().putString("sync_error", v).apply() }

    // Livros digitais
    var scriptUrl: String
        get() = p.getString("script_url", "")!!
        set(v) { p.edit().putString("script_url", v.trim()).apply() }

    var scriptKey: String
        set(v) { p.edit().putString("script_key", v.trim()).apply() }
        get() = p.getString("script_key", null) ?: run {
            val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val k = (1..28).map { chars[kotlin.random.Random.nextInt(chars.length)] }.joinToString("")
            p.edit().putString("script_key", k).apply(); k
        }

    var coversFolder: String
        get() = p.getString("covers_folder", "")!!
        set(v) { p.edit().putString("covers_folder", v).apply() }

    /** Categorias criadas por nós, além das da app. */
    var customCategories: List<String>
        get() = p.getString("custom_categories", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) { p.edit().putString("custom_categories", v.distinct().joinToString("\n")).putLong("at_custom_categories", System.currentTimeMillis()).apply() }

    /** Língua da voz escolhida à mão para um livro ("" = automática). */
    fun ttsLang(bookId: String) = p.getString("tts_lang_$bookId", "")!!
    fun setTtsLang(bookId: String, tag: String) { p.edit().putString("tts_lang_$bookId", tag).apply() }

    /** Chave própria da API do Google Books (opcional). */
    var booksKey: String
        get() = p.getString("books_key", "")!!
        set(v) { p.edit().putString("books_key", v.trim()).apply() }

    var driveFolder: String
        get() = p.getString("drive_folder", "15j0jbhEDh-Kl6oar7zBTsC4qtvgVbD5u")!!
        set(v) { p.edit().putString("drive_folder", v.trim()).apply() }

    var lastDriveScan: Long
        get() = p.getLong("last_drive_scan", 0L)
        set(v) { p.edit().putLong("last_drive_scan", v).apply() }

    /** Ler por páginas (deslizar para o lado) em vez de rolar o texto. */
    var pagedReader: Boolean
        get() = p.getBoolean("paged_reader", true)
        set(v) { p.edit().putBoolean("paged_reader", v).apply() }

    var removeWhenRead: Boolean
        get() = p.getBoolean("remove_when_read", true)
        set(v) { p.edit().putBoolean("remove_when_read", v).apply() }

    var fontScale: Int
        get() = p.getInt("font_scale", 100)
        set(v) { p.edit().putInt("font_scale", v).apply() }

    var readerTheme: String
        get() = p.getString("reader_theme", "papel")!!
        set(v) { p.edit().putString("reader_theme", v).apply() }

    var ttsRate: Float
        get() = p.getFloat("tts_rate", 1.0f)
        set(v) { p.edit().putFloat("tts_rate", v).apply() }

    /** Velocidade dos audiolivros. */
    var audioRate: Float
        get() = p.getFloat("audio_rate", 1.0f)
        set(v) { p.edit().putFloat("audio_rate", v).apply() }

    var gridView: Boolean
        get() = p.getBoolean("grid_view", false)
        set(v) { p.edit().putBoolean("grid_view", v).apply() }

    var lastImport: Long
        get() = p.getLong("last_import", 0L)
        set(v) { p.edit().putLong("last_import", v).apply() }
}

/** Junta duas bibliotecas: o mais recente ganha, livro a livro e leitor a leitor. */
fun mergeLibraries(a: List<Book>, b: List<Book>): List<Book> {
    val out = LinkedHashMap<String, Book>()
    a.forEach { out[it.id] = it }
    b.forEach { other ->
        val mine = out[other.id]
        if (mine == null) { out[other.id] = other; return@forEach }
        val base = if (other.updated > mine.updated) other else mine
        val states = HashMap<String, RState>()
        (mine.states.keys + other.states.keys).forEach { k ->
            val x = mine.states[k]; val y = other.states[k]
            states[k] = when {
                x == null -> y!!
                y == null -> x
                y.updated > x.updated -> y
                else -> x
            }
        }
        out[other.id] = base.copy(states = states, updated = maxOf(mine.updated, other.updated))
    }
    return out.values.toList()
}
