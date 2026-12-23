package pt.ricardo.estante

/**
 * Audiolivros gravados (MP3, M4B…) na pasta dos livros do Drive.
 * Cada pasta é um audiolivro e os ficheiros são as faixas, pela ordem dos números no nome.
 * O título e o autor vêm do nome da pasta ("Autor - Título"). Sem Android, para se poder testar.
 */
object Audiobooks {
    val exts = setOf("mp3", "m4b", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav")
    private val imageExts = setOf("jpg", "jpeg", "png", "webp")

    /** label é o nome da pasta (ou do ficheiro solto, sem extensão). cover é o id da imagem no Drive, ou "". */
    data class Group(val label: String, val tracks: List<EFile>, val cover: String)

    private val disc = Regex("""(?i)^(cd|disc|disk|disco|parte|part)[\s_.-]*\d+$""")
    private val shelfName = Regex("""(?i)^(audio\s?books?|audio\s?livros?|áudio\s?livros?)$""")

    /** A pasta que junta os audiolivros, e não um deles. */
    fun isShelf(folder: String) = shelfName.matches(folder)

    /** A pasta do livro: "Duna/CD 1" pertence a "Duna". */
    fun home(path: String): String {
        val last = path.substringAfterLast('/')
        return if ('/' in path && disc.matches(last)) path.substringBeforeLast('/') else path
    }

    /** Ordem natural: "2" vem antes de "10". */
    val natural = Comparator<String> { a, b ->
        val re = Regex("\\d+|\\D+")
        val x = re.findAll(a.lowercase()).map { it.value }.toList()
        val y = re.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0].isDigit() && y[i][0].isDigit()) {
                val m = x[i].trimStart('0'); val n = y[i].trimStart('0')
                if (m.length != n.length) m.length - n.length else m.compareTo(n)
            } else x[i].compareTo(y[i])
            if (c != 0) return@Comparator c
        }
        x.size - y.size
    }

    fun groups(remote: List<Drive.RemoteFile>): List<Group> {
        val audio = remote.filter { it.ext in exts }
        val homes = audio.map { home(it.path) }.toSet()
        val images = remote.filter { it.ext in imageExts }.groupBy { it.path }
        fun ef(f: Drive.RemoteFile) = EFile(f.id, f.name, f.size, f.ext, f.path)
        return audio.groupBy { home(it.path) }.toSortedMap().flatMap { (h, fs) ->
            // Ficheiros soltos na raiz, na pasta "Audiobooks" ou ao lado de outras pastas com áudio: um livro cada um
            val loose = h.isBlank() || ('/' !in h && Classify.isNumbered(h)) || shelfName.matches(h.substringAfterLast('/')) || homes.any { it.startsWith("$h/") }
            if (loose) fs.sortedWith(compareBy(natural) { it.name }).map { Group(it.name.substringBeforeLast('.'), listOf(ef(it)), "") }
            else listOf(
                Group(
                    h.substringAfterLast('/'),
                    fs.sortedWith(compareBy(natural) { it.path + "/" + it.name }).map(::ef),
                    cover(images[h].orEmpty().ifEmpty { fs.flatMap { images[it.path].orEmpty() } })
                )
            )
        }
    }

    /** A imagem com nome de capa, se houver, e de entre essas a maior. */
    private fun cover(l: List<Drive.RemoteFile>): String =
        (l.filter { Regex("(?i)cover|capa|folder|front").containsMatchIn(it.name) }.ifEmpty { l }).maxByOrNull { it.size }?.id ?: ""

    /** "Autor - Título" → título e autor. A extensão falsa protege os pontos do nome ("J.R.R. Tolkien"). */
    fun parse(label: String) = Ebooks.parseName("$label.x")

    data class Merged(val added: Int, val joined: Int, val renamed: Int)

    /**
     * Junta os audiolivros à lista. Um audiolivro é sempre uma ficha à parte do livro em papel ou e-book,
     * porque a posição é outra; só se junta a uma ficha que já seja de audiolivro e ainda não tenha ficheiros.
     */
    fun merge(books: MutableList<Book>, remote: List<Drive.RemoteFile>, reader: String, now: Long, newId: (String) -> String): Merged {
        var added = 0; var joined = 0; var renamed = 0
        val active = HashMap<String, Int>(); val gone = HashSet<String>()
        books.forEachIndexed { i, b -> b.files.forEach { if (b.deleted) gone.add(it.id) else active[it.id] = i } }
        val claimed = HashSet<Int>()
        for (g in groups(remote)) {
            val own = g.tracks.mapNotNull { active[it.id] }.filter { it !in claimed }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            if (own != null) {
                claimed.add(own)
                val old = books[own]
                if (old.files == g.tracks) continue
                var b = follow(old.copy(files = g.tracks), old, g)
                if (b.title != old.title || b.author != old.author) {
                    renamed++
                    if (!b.catManual) {
                        val c = Classify.classify(b)
                        b = b.copy(category = c.category, tags = if (b.tagsManual) b.tags else (c.tags + b.tags).distinct().take(5))
                    }
                }
                books[own] = b.copy(cover = cover(b, g), updated = now)
                continue
            }
            if (g.tracks.any { it.id in gone }) continue     // tirado da estante: não volta
            val (title, author) = parse(g.label)
            if (title.isBlank()) continue
            val key = normKey(title, author)
            val i = books.indexOfFirst { !it.deleted && it.format == Fmt.AUDIO && it.files.isEmpty() && normKey(it.title, it.author) == key }
            if (i >= 0) {
                books[i] = books[i].copy(files = g.tracks, cover = cover(books[i], g), updated = now)
                claimed.add(i); joined++
            } else {
                books.add(Book(
                    id = newId(g.tracks.first().id), title = title, author = author, format = Fmt.AUDIO, owned = true,
                    files = g.tracks, cover = g.cover.let { if (it.isBlank()) "" else "drive:$it" }, added = today(), updated = now,
                    states = if (reader.isNotBlank()) mapOf(reader to RState(status = St.TO_READ, updated = now)) else emptyMap()
                ))
                claimed.add(books.size - 1); added++
            }
        }
        return Merged(added, joined, renamed)
    }

    private fun cover(b: Book, g: Group) = if ((b.cover.isBlank() || b.cover == "-") && g.cover.isNotBlank()) "drive:${g.cover}" else b.cover

    /** Se a pasta mudou de nome, o título e o autor acompanham, menos os que foram corrigidos à mão. */
    private fun follow(b: Book, old: Book, g: Group): Book {
        val f = old.files.firstOrNull() ?: return b
        val folder = home(f.path).substringAfterLast('/')
        val file = f.name.substringBeforeLast('.')
        // Com uma só faixa, o nome pode ter vindo da pasta ou do ficheiro: vale o que deu o título
        val before = if (old.files.size > 1) listOf(folder) else listOf(folder, file)
        if (g.label in before) return b
        val (t, a) = parse(g.label)
        val was = before.map(::parse)
        val fromFile = old.goodreadsId.isBlank()
        val keepTitle = old.titleManual || !fromFile || was.none { it.first == old.title }
        val keepAuthor = old.authorManual || !fromFile || was.none { it.second == old.author }
        return b.copy(
            title = if (keepTitle || t.isBlank()) old.title else t,
            author = if (keepAuthor || (a.isBlank() && old.author != t)) old.author else a,
            titleManual = keepTitle, authorManual = keepAuthor
        )
    }

    /** Nomes das faixas: "Faixa 1", "Faixa 2"… se só mudar o número; senão, o nome do ficheiro limpo. */
    fun trackTitles(files: List<EFile>): List<String> {
        val names = files.map { it.name.substringBeforeLast('.') }
        val same = names.map { it.replace(Regex("\\d+"), "#") }.toSet().size == 1
        return names.mapIndexed { i, n ->
            if (same) "Faixa ${i + 1}"
            else n.replace('_', ' ').replace(Regex("""^\s*\d+[\s.-]+"""), "").replace(Regex("\\s+"), " ").trim().ifBlank { "Faixa ${i + 1}" }
        }
    }

    // Posição guardada: "a:<id da faixa>:<milissegundos>". Com o id, aguenta faixas acrescentadas ou renomeadas.
    fun epos(fileId: String, ms: Int) = "a:$fileId:$ms"

    fun position(files: List<EFile>, epos: String): Pair<Int, Int> {
        if (!epos.startsWith("a:")) return 0 to 0
        val i = files.indexOfFirst { it.id == epos.removePrefix("a:").substringBeforeLast(':') }
        return if (i < 0) 0 to 0 else i to (epos.substringAfterLast(':').toIntOrNull() ?: 0)
    }

    /** Percentagem do livro, pelo tamanho dos ficheiros (a duração só se sabe depois de os abrir). */
    fun percent(files: List<EFile>, track: Int, frac: Float): Int {
        val total = files.sumOf { it.size.coerceAtLeast(1) }.toDouble()
        if (total <= 0 || track !in files.indices) return 0
        return ((files.take(track).sumOf { it.size.coerceAtLeast(1) } + files[track].size.coerceAtLeast(1) * frac.toDouble()) / total * 100).toInt().coerceIn(0, 100)
    }
}

val EFile.isAudio get() = ext in Audiobooks.exts
val Book.hasAudio get() = files.any { it.isAudio }
