package pt.ricardo.estante

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Filmes e séries baseados nos livros, procurados no Wikidata (gratuito, sem chave).
 * Encontra o livro pelo título e confirma pelo apelido do autor, e depois junta as obras
 * que dizem "baseado em" esse livro e que são filmes, séries ou telefilmes.
 */
object Adaptacoes {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    private var job: Job? = null

    private val screen = Regex("(?i)filme|film|série|series|serie|televis|telefilme|minissérie|miniseries|curta|anima|anime|telenovela|movie")

    /**
     * Formas do título a experimentar, da mais precisa para a mais larga:
     * "O Senhor dos Anéis - Volume 3 - O Retorno do Rei" → "O Retorno do Rei", depois "O Senhor dos Anéis";
     * "O Regresso do Rei (O Senhor dos Anéis, #3)" → "O Regresso do Rei", depois a série "O Senhor dos Anéis".
     */
    private fun variants(title: String): List<String> {
        val volume = Regex("(?i)^(vol\\.?|volume|livro|book|tomo|parte|part)\\b.*|^\\d+$")
        val base = title.substringBefore(" (").trim()
        val segs = base.split(" - ").map { it.substringBefore(":").trim() }.filter { it.isNotBlank() && !volume.matches(it) }
        val series = Regex("\\(([^)#]+?)(,\\s*#.*)?\\)").find(title)?.groupValues?.get(1)?.trim().orEmpty()
        return (listOfNotNull(segs.lastOrNull(), base.substringBefore(":").trim(), series, segs.firstOrNull()))
            .map { it.trim() }.filter { it.length >= 3 }.distinct().take(3)
    }

    private fun esc(s: String) = s.replace("\\", "").replace("\"", "")

    // Uma língua de cada vez: juntar as duas na mesma pergunta fazia o Wikidata demorar mais de um minuto
    private fun query(title: String, author: String, lang: String): String = """
        SELECT ?w ?wLabel ?tLabel (MIN(YEAR(?d)) AS ?y) (SAMPLE(?im) AS ?imdb) WHERE {
          SERVICE wikibase:mwapi { bd:serviceParam wikibase:endpoint "www.wikidata.org"; wikibase:api "EntitySearch";
              mwapi:search "${esc(title)}"; mwapi:language "$lang". ?book wikibase:apiOutputItem mwapi:item. }
          ?book wdt:P50 ?au . ?au rdfs:label ?al . FILTER(REGEX(LCASE(STR(?al)), "${esc(author)}"))
          { ?w wdt:P144 ?book } UNION { ?book wdt:P527 ?part . ?w wdt:P144 ?part }
          ?w wdt:P31 ?t .
          OPTIONAL { ?w wdt:P577 ?d } OPTIONAL { ?w wdt:P345 ?im }
          SERVICE wikibase:label { bd:serviceParam wikibase:language "pt,en". }
        } GROUP BY ?w ?wLabel ?tLabel LIMIT 60
    """.trimIndent()

    /** null = sem resposta (sem internet ou o Wikidata ocupado). */
    fun find(b: Book): List<Adaptation>? {
        // Apelido do autor, sem acentos e só o princípio: "Queirós" e "Queiroz" batem os dois
        val surname = Classify.fold(Insights.firstAuthor(b.author).trim().substringAfterLast(' '))
            .filter { it.isLetter() }.take(5)
        if (surname.length < 3) return emptyList()
        val all = LinkedHashMap<String, Adaptation>()
        for (t in variants(b.title)) for (lang in listOf("pt", "en")) {
            if (all.isNotEmpty()) break
            val csv = fetch(query(t, surname, lang)) ?: return null
            csv.lineSequence().drop(1).filter { it.isNotBlank() }.forEach { line ->
                val f = parseCsv(line)
                if (f.size < 5) return@forEach
                val id = f[0]; val name = f[1]; val kind = f[2]; val year = f[3].toIntOrNull() ?: 0; val imdb = f[4]
                if (name.startsWith("Q") && name.drop(1).all(Char::isDigit)) return@forEach   // sem nome
                if (imdb.isBlank() && !screen.containsMatchIn(kind)) return@forEach          // música, peças…
                if (Regex("(?i)jogo|game|r[aá]dio|projet|project|abandon|inacabad|franquia|franchise|trilogia|trilogy").containsMatchIn(kind)) return@forEach
                val old = all[id]
                val k = if (old != null && !screen.containsMatchIn(old.kind) && screen.containsMatchIn(kind)) kind else old?.kind ?: kind
                all[id] = Adaptation(name, if (old != null && old.year > 0) old.year else year, k, imdb.ifBlank { old?.imdb ?: "" })
            }
        }
        return all.values.sortedBy { if (it.year == 0) 9999 else it.year }
    }

    private fun fetch(q: String): String? = try {
        val c = URL("https://query.wikidata.org/sparql?query=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 45_000
        c.setRequestProperty("Accept", "text/csv")
        c.setRequestProperty("User-Agent", "Estante/3 (app pessoal de livros; Android)")
        if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else null
    } catch (_: Exception) { null }

    private fun parseCsv(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out.map { it.substringAfterLast("/entity/").let { v -> if (it.startsWith("http://www.wikidata.org/entity/")) v else it } }
    }

    /** Procura um livro já, e guarda o resultado. */
    fun check(b: Book): List<Adaptation>? {
        val r = find(b) ?: return null
        synchronized(Library) {
            Library.get(b.id)?.let { cur -> Library.upsert(cur.copy(adaptations = r, adaptChecked = System.currentTimeMillis())) }
        }
        return r
    }

    /** Em segundo plano, devagar (um pedido de cada vez), os livros nunca vistos. Revê-se ao fim de 6 meses. */
    fun start(force: Boolean = false, done: ((Int) -> Unit)? = null) {
        if (progress.value != null) return
        val old = System.currentTimeMillis() - 180L * 24 * 3600_000
        val todo = Library.all.value.filter { !it.deleted && it.author.isNotBlank() && (force || it.adaptChecked < old) }
        if (todo.isEmpty()) { done?.invoke(0); return }
        progress.value = 0 to todo.size
        job = scope.launch {
            var found = 0
            try {
                for ((i, b) in todo.withIndex()) {
                    progress.value = i to todo.size
                    val r = check(b)
                    if (r == null) { delay(60_000); continue }     // Wikidata ocupado ou sem rede: espera e segue
                    if (r.isNotEmpty()) found++
                    delay(1500)
                }
            } finally { progress.value = null; job = null; done?.invoke(found) }
        }
    }
}
