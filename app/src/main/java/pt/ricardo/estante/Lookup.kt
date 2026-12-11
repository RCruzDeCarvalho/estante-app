package pt.ricardo.estante

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Dados de um livro encontrados na internet (Google Books ou Open Library). */
data class Found(
    val title: String,
    val author: String,
    val isbn13: String = "",
    val isbn10: String = "",
    val pages: Int = 0,
    val year: Int = 0,
    val publisher: String = "",
    val cover: String = ""
) {
    fun toBook() = Book(
        title = title, author = author, isbn13 = isbn13, isbn10 = isbn10, pages = pages,
        year = year, publisher = publisher, cover = cover, added = today()
    )
}

object Lookup {
    /** Chave própria da API do Google Books (opcional). Com ela, a quota passa a ser só nossa. */
    @Volatile var googleKey = ""

    private fun gb(query: String) =
        "https://www.googleapis.com/books/v1/volumes?$query" + (if (googleKey.isNotBlank()) "&key=${enc(googleKey)}" else "")

    /** O Google recusou a chave (inválida, ou a API não está activada no projecto). */
    class BadKey : Exception("Chave recusada")

    /** Testa a chave: true = aceite, false = recusada, null = sem internet. */
    fun testKey(key: String): Boolean? {
        val (code, _) = fetch("https://www.googleapis.com/books/v1/volumes?q=isbn:9789722018448&key=${enc(key.trim())}")
        return when (code) { -1 -> null; in 200..299, 429 -> true; else -> false }
    }

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Estante (app pessoal)")
        if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else null
    } catch (_: Exception) { null }

    /** O Google Books recusou por excesso de pedidos: é preciso esperar. */
    class Busy : Exception("Demasiados pedidos")

    /** (código, corpo). Código -1 = sem ligação. */
    private fun fetch(url: String): Pair<Int, String?> = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Estante (app pessoal)")
        val code = c.responseCode
        code to (if (code in 200..299) c.inputStream.bufferedReader().readText() else null)
    } catch (_: Exception) { -1 to null }

    /** Um 403 com chave pode ser quota esgotada ou chave sem a API activada: pergunta-se ao Google qual. */
    private fun keyRefused(): Boolean = testKey(googleKey) == false

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun yearOf(s: String) = Regex("\\d{4}").find(s)?.value?.toIntOrNull() ?: 0

    /** Limpa o ISBN lido do código de barras (EAN-13 de livros começa por 978 ou 979). */
    fun cleanIsbn(raw: String) = raw.filter { it.isDigit() || it == 'X' || it == 'x' }.uppercase()

    fun isIsbn(raw: String): Boolean {
        val s = cleanIsbn(raw)
        return (s.length == 13 && (s.startsWith("978") || s.startsWith("979"))) || s.length == 10
    }

    private fun googleItems(json: String?): List<Found> {
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val items = o.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val v = items.getJSONObject(i).optJSONObject("volumeInfo") ?: return@mapNotNull null
            val title = listOf(v.optString("title"), v.optString("subtitle")).filter { it.isNotBlank() }
                .let { if (it.size > 1 && it[0].length < 30) "${it[0]}: ${it[1]}" else it.firstOrNull() ?: "" }
            if (title.isBlank()) return@mapNotNull null
            val authors = v.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: ""
            var i13 = ""; var i10 = ""
            v.optJSONArray("industryIdentifiers")?.let { a ->
                for (k in 0 until a.length()) {
                    val id = a.getJSONObject(k)
                    when (id.optString("type")) {
                        "ISBN_13" -> i13 = id.optString("identifier")
                        "ISBN_10" -> i10 = id.optString("identifier")
                    }
                }
            }
            val cover = v.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifBlank { it.optString("smallThumbnail") } }
                ?.replace("http://", "https://")?.replace("&edge=curl", "") ?: ""
            Found(title, authors, i13, i10, v.optInt("pageCount"), yearOf(v.optString("publishedDate")), v.optString("publisher"), cover)
        }
    }

    private fun openLibraryIsbn(isbn: String): Found? {
        val json = get("https://openlibrary.org/api/books?bibkeys=ISBN:$isbn&format=json&jscmd=data") ?: return null
        val o = runCatching { JSONObject(json).optJSONObject("ISBN:$isbn") }.getOrNull() ?: return null
        val authors = o.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.getJSONObject(it).optString("name") } } ?: ""
        val pub = o.optJSONArray("publishers")?.optJSONObject(0)?.optString("name") ?: ""
        val cover = o.optJSONObject("cover")?.optString("medium") ?: ""
        return Found(
            o.optString("title"), authors,
            isbn13 = if (isbn.length == 13) isbn else "", isbn10 = if (isbn.length == 10) isbn else "",
            pages = o.optInt("number_of_pages"), year = yearOf(o.optString("publish_date")),
            publisher = pub, cover = cover
        )
    }

    suspend fun byIsbn(raw: String): Found? = withContext(Dispatchers.IO) {
        val isbn = cleanIsbn(raw)
        val g = googleItems(get(gb("q=isbn:$isbn"))).firstOrNull()
        val ol = if (g == null || g.cover.isBlank() || g.pages == 0) openLibraryIsbn(isbn) else null
        when {
            g == null -> ol
            ol == null -> g.copy(isbn13 = g.isbn13.ifBlank { if (isbn.length == 13) isbn else "" })
            else -> g.copy(
                cover = g.cover.ifBlank { ol.cover },
                pages = if (g.pages == 0) ol.pages else g.pages,
                isbn13 = g.isbn13.ifBlank { ol.isbn13 }
            )
        }
    }

    suspend fun search(query: String): List<Found> = withContext(Dispatchers.IO) {
        val g = googleItems(get(gb("q=${enc(query)}&maxResults=15")))
        if (g.isNotEmpty()) return@withContext g
        val json = get("https://openlibrary.org/search.json?q=${enc(query)}&limit=15&fields=title,author_name,isbn,number_of_pages_median,cover_i,first_publish_year,publisher")
            ?: return@withContext emptyList()
        val docs = runCatching { JSONObject(json).getJSONArray("docs") }.getOrNull() ?: return@withContext emptyList()
        (0 until docs.length()).map { docs.getJSONObject(it) }.map { d ->
            val isbns = d.optJSONArray("isbn")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            val coverId = d.optInt("cover_i")
            Found(
                d.optString("title"),
                d.optJSONArray("author_name")?.optString(0) ?: "",
                isbn13 = isbns.firstOrNull { it.length == 13 } ?: "",
                isbn10 = isbns.firstOrNull { it.length == 10 } ?: "",
                pages = d.optInt("number_of_pages_median"),
                year = d.optInt("first_publish_year"),
                publisher = d.optJSONArray("publisher")?.optString(0) ?: "",
                cover = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-M.jpg" else ""
            )
        }
    }

    /** Categorias e começo da descrição no Google Books, para arrumar o livro. */
    suspend fun details(b: Book): String? = withContext(Dispatchers.IO) {
        val q = if (b.isbn.isNotBlank()) "isbn:${b.isbn}"
        else "intitle:${b.title.substringBefore('(').trim()} inauthor:${b.author.substringAfterLast(' ')}"
        val json = get(gb("q=${enc(q)}&maxResults=2")) ?: return@withContext null
        val items = runCatching { JSONObject(json).optJSONArray("items") }.getOrNull() ?: return@withContext ""
        val v = items.optJSONObject(0)?.optJSONObject("volumeInfo") ?: return@withContext ""
        val cats = v.optJSONArray("categories")?.let { a -> (0 until a.length()).joinToString(" ") { a.getString(it) } } ?: ""
        "$cats ${v.optString("description").take(400)}"
    }

    private fun cleanTitle(t: String) = t.substringBefore(" (").substringBefore(":").substringBefore(" - ").trim()

    /**
     * Procura a capa de um livro já na estante. Devolve o endereço, "" se não houver capa,
     * ou null se não houve resposta (sem internet ou demasiados pedidos).
     */
    fun coverSearch(b: Book): String? {
        val queries = buildList {
            if (b.isbn.isNotBlank()) add("isbn:${b.isbn}")
            val t = cleanTitle(b.title)
            val a = b.author.split(',').first().trim().substringAfterLast(' ')
            if (t.isNotBlank()) add(if (a.isNotBlank()) "intitle:$t inauthor:$a" else "intitle:$t")
        }
        var answered = false
        for (q in queries) {
            val json = get(gb("q=${enc(q)}&maxResults=5")) ?: continue
            answered = true
            googleItems(json).firstOrNull { it.cover.isNotBlank() }?.let { return it.cover }
        }
        // Último recurso: Open Library pelo título e autor
        val t = cleanTitle(b.title)
        if (t.isNotBlank()) {
            val json = get("https://openlibrary.org/search.json?title=${enc(t)}&author=${enc(Insights.firstAuthor(b.author))}&limit=3&fields=cover_i")
            if (json != null) {
                answered = true
                val docs = runCatching { JSONObject(json).getJSONArray("docs") }.getOrNull()
                if (docs != null) for (i in 0 until docs.length()) {
                    val id = docs.getJSONObject(i).optInt("cover_i")
                    if (id > 0) return "https://covers.openlibrary.org/b/id/$id-M.jpg"
                }
            }
        }
        return if (answered) "" else null
    }

    /** Capa e texto para arrumar (categorias e descrição), numa só procura. null = sem resposta. */
    /** sure = false: não se pôde perguntar ao Google, por isso "sem capa" ainda não é certo. */
    data class Enriched(val cover: String, val text: String, val sure: Boolean = true, val desc: String = "")

    /** Texto simples a partir de HTML (as sinopses do Google vêm muitas vezes com <p> e <b>). */
    fun plain(html: String): String {
        val t = SpeechText.decode(html)
            .replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n")
            .replace(Regex("<[^>]+>"), "")
        return SpeechText.decode(t)   // às vezes vem codificado duas vezes
            .split('\n').map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
            .joinToString("\n\n").take(2500)
    }

    /** A sinopse da obra no Open Library (key = "/works/OL…W"). */
    private fun olDescription(key: String): String {
        val (_, json) = fetch("https://openlibrary.org$key.json")
        val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return ""
        val d = o.opt("description")
        val raw = when (d) { is JSONObject -> d.optString("value"); is String -> d; else -> "" }
        return plain(raw.substringBefore("----------").substringBefore("([source]"))
    }

    /**
     * Procura capa e categorias. Devolve null se não houve ligação.
     * Lança Busy se o Google Books disser que há pedidos a mais (aí espera-se e tenta-se de novo).
     * Só se conclui "não há capa" quando o Google respondeu mesmo e não a tinha.
     */
    fun enrich(b: Book, useGoogle: Boolean = true, wantDesc: Boolean = false): Enriched? {
        val queries = buildList {
            if (b.isbn.isNotBlank()) add("isbn:${b.isbn}")
            val t = cleanTitle(b.title)
            val a = b.author.split(',').first().trim().substringAfterLast(' ')
            if (t.isNotBlank()) add(if (a.isNotBlank()) "intitle:$t inauthor:$a" else "intitle:$t")
            if (t.isNotBlank() && a.isNotBlank()) add("$t $a")      // procura mais solta, se a exacta falhar
        }
        var googleOk = false
        var cover = ""; var text = ""; var desc = ""
        for (q in if (useGoogle) queries else emptyList()) {
            val (code, json) = fetch(gb("q=${enc(q)}&maxResults=3"))
            if (code == 400 && googleKey.isNotBlank()) throw BadKey()
            if (code == 403 && googleKey.isNotBlank() && json == null && keyRefused()) throw BadKey()
            if (code == 429 || code == 403) throw Busy()
            if (code == -1) return null
            if (json == null) continue
            googleOk = true
            val items = runCatching { JSONObject(json).optJSONArray("items") }.getOrNull() ?: continue
            for (i in 0 until items.length()) {
                val v = items.getJSONObject(i).optJSONObject("volumeInfo") ?: continue
                if (cover.isBlank()) cover = v.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifBlank { it.optString("smallThumbnail") } }
                    ?.replace("http://", "https://")?.replace("&edge=curl", "") ?: ""
                if (desc.isBlank()) v.optString("description").takeIf { it.length >= 60 }?.let { desc = plain(it) }
                if (text.isBlank()) {
                    val cats = v.optJSONArray("categories")?.let { a -> (0 until a.length()).joinToString(" ") { a.getString(it) } } ?: ""
                    val desc = v.optString("description").take(400)
                    if (cats.isNotBlank() || desc.isNotBlank()) text = "$cats $desc"
                }
            }
            if (cover.isNotBlank() && text.isNotBlank() && (desc.isNotBlank() || !wantDesc)) break
        }
        // Open Library: capa e assuntos
        if (cover.isBlank() || text.isBlank() || (wantDesc && desc.isBlank())) {
            val t = cleanTitle(b.title)
            if (t.isNotBlank()) {
                val (_, json) = fetch("https://openlibrary.org/search.json?title=${enc(t)}&author=${enc(Insights.firstAuthor(b.author))}&limit=3&fields=key,cover_i,subject")
                val docs = json?.let { runCatching { JSONObject(it).getJSONArray("docs") }.getOrNull() }
                if (docs != null) for (i in 0 until docs.length()) {
                    val d = docs.getJSONObject(i)
                    val id = d.optInt("cover_i")
                    if (cover.isBlank() && id > 0) cover = "https://covers.openlibrary.org/b/id/$id-M.jpg"
                    if (text.isBlank()) d.optJSONArray("subject")?.let { a -> text = (0 until minOf(a.length(), 15)).joinToString(" ") { a.getString(it) } }
                    if (wantDesc && desc.isBlank() && i == 0) d.optString("key").takeIf { it.startsWith("/works/") }?.let { desc = olDescription(it) }
                }
            }
        }
        if (useGoogle && !googleOk && cover.isBlank() && desc.isBlank()) return null      // o Google não respondeu: não dá para concluir nada
        return Enriched(cover, text, sure = useGoogle && googleOk, desc = desc)
    }

    /** Procura só a capa de um livro que já está na estante. */
    suspend fun coverFor(b: Book): String? = withContext(Dispatchers.IO) { coverSearch(b)?.ifBlank { null } }
}
