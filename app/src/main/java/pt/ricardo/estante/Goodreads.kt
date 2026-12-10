package pt.ricardo.estante

/**
 * Importação e exportação no formato CSV do Goodreads (My Books › Import and export).
 * Pode ser repetida as vezes que se quiser: os livros já existentes são reconhecidos
 * pelo id do Goodreads, pelo ISBN ou pelo título e autor, e nada se duplica.
 */
object Goodreads {

    data class Result(val added: Int, val updated: Int, val total: Int)

    /** Lê CSV com aspas, vírgulas e mudanças de linha dentro dos campos. */
    fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val f = StringBuilder()
        var q = false
        var i = 0
        val s = text.removePrefix("﻿")
        while (i < s.length) {
            val ch = s[i]
            if (q) {
                if (ch == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { f.append('"'); i++ } else q = false
                } else f.append(ch)
            } else when (ch) {
                '"' -> q = true
                ',' -> { row.add(f.toString()); f.clear() }
                '\r' -> {}
                '\n' -> { row.add(f.toString()); f.clear(); rows.add(row); row = ArrayList() }
                else -> f.append(ch)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row.add(f.toString()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    /** O Goodreads escreve os ISBN como ="9789722325332". */
    private fun cleanIsbn(s: String) = s.replace("=", "").replace("\"", "").trim()

    private fun grDate(s: String): String =
        if (s.isBlank()) "" else s.trim().replace('/', '-').let { d ->
            parseDay(d)?.toString() ?: ""
        }

    private val reservedShelves = setOf("read", "to-read", "currently-reading", "past-reads")

    /** Tudo dentro de um único bloqueio, para nenhuma outra tarefa (capas, sincronização) se meter a meio. */
    fun import(text: String, reader: String, ownedShelf: String): Result? = synchronized(Library) { importLocked(text, reader, ownedShelf) }

    private fun importLocked(text: String, reader: String, ownedShelf: String): Result? {
        val rows = parseCsv(text)
        if (rows.size < 2) return null
        val h = rows[0].map { it.trim() }
        fun col(name: String) = h.indexOf(name)
        val cTitle = col("Title"); val cAuthor = col("Author")
        if (cTitle < 0 || cAuthor < 0) return null
        val cId = col("Book Id"); val cIsbn = col("ISBN"); val cIsbn13 = col("ISBN13")
        val cRating = col("My Rating"); val cPub = col("Publisher"); val cBinding = col("Binding")
        val cPages = col("Number of Pages"); val cYear = col("Year Published"); val cOrig = col("Original Publication Year")
        val cRead = col("Date Read"); val cAdded = col("Date Added"); val cShelves = col("Bookshelves")
        val cExcl = col("Exclusive Shelf"); val cReview = col("My Review"); val cCount = col("Read Count")
        val cOwned = col("Owned Copies")

        val books = Library.all.value.toMutableList()
        val byGr = HashMap<String, Int>(); val byIsbn = HashMap<String, Int>(); val byKey = HashMap<String, Int>()
        fun index(i: Int, b: Book) {
            if (b.goodreadsId.isNotBlank()) byGr[b.goodreadsId] = i
            if (b.isbn13.isNotBlank()) byIsbn[b.isbn13] = i
            if (b.isbn10.isNotBlank()) byIsbn[b.isbn10] = i
            byKey[normKey(b.title, b.author)] = i
        }
        books.forEachIndexed { i, b -> if (!b.deleted) index(i, b) }

        var added = 0; var updated = 0; var total = 0
        val now = System.currentTimeMillis()
        for (r in rows.drop(1)) {
            fun v(c: Int) = if (c in r.indices) r[c].trim() else ""
            val title = v(cTitle)
            if (title.isBlank()) continue
            total++
            val author = v(cAuthor)
            val gid = v(cId)
            val i13 = cleanIsbn(v(cIsbn13)); val i10 = cleanIsbn(v(cIsbn))
            val shelves = v(cShelves).split(',').map { it.trim() }.filter { it.isNotBlank() }
            val binding = v(cBinding)
            val format = when {
                "audio" in binding.lowercase() || "audiobook" in shelves -> Fmt.AUDIO
                "kindle" in binding.lowercase() || "ebook" in binding.lowercase() || "digital" in shelves -> Fmt.EBOOK
                else -> Fmt.PAPER
            }
            val owned = ownedShelf.isNotBlank() && ownedShelf in shelves ||
                (v(cOwned).toIntOrNull() ?: 0) > 0
            val myShelves = shelves.filter { it !in reservedShelves && it != ownedShelf && !it.matches(Regex("\\d{4}")) && it != "digital" && it != "audiobook" }
            val status = when (v(cExcl)) {
                "read" -> St.READ; "currently-reading" -> St.READING; "to-read" -> St.TO_READ; else -> ""
            }
            val rating = v(cRating).toDoubleOrNull()?.toInt() ?: 0
            val finished = grDate(v(cRead))
            val addedDate = grDate(v(cAdded))
            // O Goodreads não exporta a data de início. Para os que estão a ser lidos,
            // a melhor aproximação é a data em que foram postos na estante.
            val started = if (status == St.READING) addedDate else ""
            val grState = RState(
                status = status, rating = rating, finished = finished, started = started,
                readCount = v(cCount).toIntOrNull() ?: 0,
                review = v(cReview).replace("<br/>", "\n").replace("<br />", "\n"),
                updated = now
            )
            val year = v(cOrig).toIntOrNull() ?: v(cYear).toIntOrNull() ?: 0

            val idx = byGr[gid] ?: byIsbn[i13] ?: byIsbn[i10] ?: byKey[normKey(title, author)]
            if (idx == null) {
                val b = Book(
                    title = title, author = author, isbn13 = i13, isbn10 = i10,
                    pages = v(cPages).toIntOrNull() ?: 0, year = year, publisher = v(cPub),
                    format = format, owned = owned,
                    shelves = myShelves, goodreadsId = gid, added = addedDate.ifBlank { today() },
                    states = if (status.isNotBlank()) mapOf(reader to grState) else emptyMap(),
                    updated = now
                )
                books.add(b); index(books.size - 1, b); added++
            } else {
                val old = books[idx]
                val cur = old.state(reader)
                // Nunca andar para trás: o que foi marcado na app prevalece se estiver mais adiantado
                val ns = if (status.isBlank()) cur else cur.copy(
                    status = if (St.rank(status) > St.rank(cur.status)) status else cur.status.ifBlank { status },
                    rating = if (cur.rating == 0) rating else cur.rating,
                    finished = cur.finished.ifBlank { finished },
                    started = cur.started.ifBlank { started },
                    readCount = maxOf(cur.readCount, grState.readCount),
                    review = cur.review.ifBlank { grState.review },
                    updated = if (cur == RState()) now else cur.updated
                )
                val nb = old.copy(
                    goodreadsId = old.goodreadsId.ifBlank { gid },
                    isbn13 = old.isbn13.ifBlank { i13 }, isbn10 = old.isbn10.ifBlank { i10 },
                    pages = if (old.pages == 0) v(cPages).toIntOrNull() ?: 0 else old.pages,
                    year = if (old.year == 0) year else old.year,
                    publisher = old.publisher.ifBlank { v(cPub) },
                    shelves = (old.shelves + myShelves).distinct(),
                    owned = old.owned || owned
                )
                val changed = nb != old || ns != cur
                if (changed) {
                    val withState = if (status.isBlank() && cur == RState()) nb
                    else nb.copy(states = nb.states + (reader to ns.copy(updated = if (ns != cur) now else cur.updated)))
                    books[idx] = withState.copy(updated = if (nb != old) now else old.updated)
                    updated++
                }
            }
        }
        Library.replaceAll(books)
        return Result(added, updated, total)
    }

    private fun esc(s: String) =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Exporta no formato que o Goodreads aceita em Import. */
    fun export(reader: String, ownedShelf: String): String {
        val sb = StringBuilder()
        sb.append("Title,Author,ISBN,ISBN13,My Rating,Publisher,Binding,Number of Pages,Original Publication Year,Date Read,Date Added,Bookshelves,Exclusive Shelf,My Review,Read Count,Owned Copies\n")
        Library.all.value.filter { !it.deleted }.forEach { b ->
            val s = b.state(reader)
            val excl = when (s.status) {
                St.READ -> "read"; St.READING -> "currently-reading"; St.TO_READ -> "to-read"; else -> return@forEach
            }
            val shelves = (b.shelves + listOfNotNull(if (b.owned && ownedShelf.isNotBlank()) ownedShelf else null)).distinct()
            val binding = when (b.format) { Fmt.EBOOK -> "Kindle Edition"; Fmt.AUDIO -> "Audiobook"; else -> "Paperback" }
            listOf(
                b.title, b.author, b.isbn10, b.isbn13, s.rating.toString(), b.publisher, binding,
                if (b.pages > 0) b.pages.toString() else "", if (b.year != 0) b.year.toString() else "",
                s.finished.replace('-', '/'), b.added.replace('-', '/'), shelves.joinToString(", "),
                excl, s.review, s.readCount.toString(), if (b.owned) "1" else "0"
            ).joinTo(sb, ",") { esc(it) }
            sb.append('\n')
        }
        return sb.toString()
    }
}
