package pt.ricardo.estante

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.zip.ZipFile

/** Um capítulo já preparado para ler: um ficheiro HTML na pasta do livro. */
data class Chapter(val title: String, val path: String, val size: Long)

/**
 * Prepara livros digitais para o leitor. EPUB é descompactado tal como está.
 * MOBI é convertido em HTML (texto em PalmDOC ou HUFF/CDIC, com imagens).
 * O resultado fica numa pasta própria, com um índice "_estante.tsv".
 * Só se escreve dentro dessa pasta. O ficheiro original não é alterado.
 */
object Ebooks {
    val readable = setOf("epub", "mobi", "azw", "azw3", "prc", "pdf", "txt", "html", "htm", "cbr", "cbz")
    val comics = setOf("cbr", "cbz")

    fun index(dir: File) = File(dir, "_estante.tsv")

    fun loadIndex(dir: File): List<Chapter>? {
        val f = index(dir)
        if (!f.exists()) return null
        return f.readLines().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 3) null else Chapter(p[0], p[1], p[2].toLongOrNull() ?: 0)
        }.takeIf { it.isNotEmpty() }
    }

    /** Sinopse que vem dentro do ficheiro do livro (EPUB dc:description, MOBI EXTH 103). */
    fun description(dir: File): String = File(dir, "sinopse.txt").takeIf { it.exists() }?.readText().orEmpty()

    private fun saveDescription(dir: File, raw: String) {
        val t = Lookup.plain(raw)
        if (t.length >= 40) File(dir, "sinopse.txt").writeText(t)
    }

    private fun saveIndex(dir: File, ch: List<Chapter>) {
        index(dir).writeText(ch.joinToString("\n") { "${it.title.replace('\t', ' ').replace('\n', ' ')}\t${it.path}\t${it.size}" })
    }

    /** Prepara o livro (se ainda não estiver) e devolve os capítulos. */
    fun prepare(src: File, ext: String, dir: File): List<Chapter> {
        loadIndex(dir)?.let { return it }
        dir.deleteRecursively(); dir.mkdirs()
        val ch = when (ext.lowercase()) {
            "epub" -> epub(src, dir)
            "mobi", "azw", "azw3", "prc" -> mobi(src.readBytes(), dir)
            "txt" -> {
                val text = src.readText(guessCharset(src.readBytes()))
                val f = File(dir, "texto.html")
                f.writeText("<html><head><meta charset=\"utf-8\"></head><body>" +
                    text.split(Regex("\\n\\s*\\n")).joinToString("") { "<p>" + esc(it.trim()) + "</p>" } + "</body></html>")
                listOf(Chapter("Texto", f.name, f.length()))
            }
            "cbr", "cbz" -> Comics.extract(src, dir)
            "html", "htm" -> { src.copyTo(File(dir, "livro.html"), true); listOf(Chapter("Livro", "livro.html", src.length())) }
            else -> emptyList()
        }
        if (ch.isEmpty()) throw IllegalStateException("Não encontrei texto neste ficheiro")
        saveIndex(dir, ch)
        return ch
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun guessCharset(b: ByteArray): Charset =
        try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)); Charsets.UTF_8 } catch (_: Exception) { Charset.forName("windows-1252") }

    // ---------- EPUB ----------

    private val attrRe = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private fun attrs(tag: String): Map<String, String> =
        attrRe.findAll(tag).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }

    private fun resolve(base: String, href: String): String {
        val clean = URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8")
        val parts = (if (base.isEmpty()) clean else "$base/$clean").split('/')
        val out = ArrayList<String>()
        parts.forEach { p -> when (p) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1); else -> out.add(p) } }
        return out.joinToString("/")
    }

    fun epub(src: File, dir: File): List<Chapter> {
        val root = dir.canonicalPath + File.separator
        ZipFile(src).use { z ->
            z.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                val out = File(dir, e.name)
                if (!out.canonicalPath.startsWith(root)) return@forEach   // proteção contra caminhos maliciosos
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
        }
        val container = File(dir, "META-INF/container.xml").takeIf { it.exists() }?.readText() ?: ""
        val opfPath = Regex("""full-path\s*=\s*"([^"]+)"""").find(container)?.groupValues?.get(1)
            ?: dir.walk().firstOrNull { it.extension == "opf" }?.relativeTo(dir)?.path
            ?: return emptyList()
        val opfFile = File(dir, opfPath)
        val opf = opfFile.readText()
        val base = opfPath.substringBeforeLast('/', "")
        Regex("""<dc:description\b[^>]*>(.*?)</dc:description>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(opf)?.groupValues?.get(1)?.let { saveDescription(dir, it) }

        data class Item(val href: String, val type: String, val props: String)
        val items = HashMap<String, Item>()
        Regex("""<(?:\w+:)?item\b[^>]*>""").findAll(opf).forEach { m ->
            val a = attrs(m.value)
            val id = a["id"] ?: return@forEach
            items[id] = Item(resolve(base, a["href"] ?: return@forEach), a["media-type"] ?: "", a["properties"] ?: "")
        }
        val spine = Regex("""<(?:\w+:)?itemref\b[^>]*>""").findAll(opf).mapNotNull { m -> attrs(m.value)["idref"]?.let { items[it] } }
            .filter { it.type.contains("html") || it.href.endsWith("html") || it.href.endsWith("htm") }
            .map { it.href }.distinct().toList()

        // Títulos dos capítulos: nav do EPUB 3 ou toc.ncx do EPUB 2
        val titles = HashMap<String, String>()
        items.values.firstOrNull { "nav" in it.props.split(' ') }?.let { nav ->
            val f = File(dir, nav.href)
            if (f.exists()) {
                val navBase = nav.href.substringBeforeLast('/', "")
                Regex("""<a\b([^>]*)>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).forEach { m ->
                    val href = attrs(m.groupValues[1])["href"] ?: return@forEach
                    val key = resolve(navBase, href)
                    val label = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                    if (label.isNotBlank()) titles.putIfAbsent(key, label)
                }
            }
        }
        if (titles.isEmpty()) items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }?.let { ncx ->
            val f = File(dir, ncx.href)
            if (f.exists()) {
                val ncxBase = ncx.href.substringBeforeLast('/', "")
                Regex("""<navPoint\b.*?<text>(.*?)</text>.*?<content\b([^>]*)>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).forEach { m ->
                    val src0 = attrs(m.groupValues[2])["src"] ?: return@forEach
                    titles.putIfAbsent(resolve(ncxBase, src0), m.groupValues[1].trim())
                }
            }
        }
        var n = 0
        return spine.mapNotNull { href ->
            val f = File(dir, href)
            if (!f.exists()) return@mapNotNull null
            n++
            Chapter(titles[href] ?: "Parte $n", href, f.length())
        }
    }

    // ---------- MOBI ----------

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)
    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    data class MobiText(val title: String, val author: String, val html: String, val images: Map<Int, ByteArray>, val desc: String = "")

    fun readMobi(data: ByteArray): MobiText {
        val type = String(data, 60, 8, Charsets.ISO_8859_1)
        if (type != "BOOKMOBI" && type != "TEXtREAd") throw IllegalStateException("Não é um ficheiro MOBI")
        val n = u16(data, 76)
        val offs = IntArray(n) { u32(data, 78 + it * 8).toInt() }
        fun rec(i: Int): ByteArray = data.copyOfRange(offs[i], if (i + 1 < n) offs[i + 1] else data.size)
        val r0 = rec(0)
        val compression = u16(r0, 0)
        val textRecords = u16(r0, 8)
        if (u16(r0, 12) != 0) throw IllegalStateException("Este livro tem protecção DRM")
        var encoding = 1252L
        var extraFlags = 0
        var firstImage = -1
        var title = ""; var author = ""; var desc = ""
        var huffOff = 0; var huffCount = 0
        if (r0.size > 20 && String(r0, 16, 4, Charsets.ISO_8859_1) == "MOBI") {
            val hlen = u32(r0, 20).toInt()
            encoding = u32(r0, 28)
            val fnOff = u32(r0, 0x54).toInt(); val fnLen = u32(r0, 0x58).toInt()
            if (fnOff > 0 && fnOff + fnLen <= r0.size) title = String(r0, fnOff, fnLen, if (encoding == 65001L) Charsets.UTF_8 else Charset.forName("windows-1252"))
            firstImage = u32(r0, 0x6C).toInt()
            huffOff = u32(r0, 0x70).toInt(); huffCount = u32(r0, 0x74).toInt()
            if (hlen >= 0xE4 && r0.size >= 0xF4) extraFlags = u16(r0, 0xF2)
            if ((u32(r0, 0x80) and 0x40L) != 0L) {
                var o = 16 + hlen
                if (o + 12 <= r0.size && String(r0, o, 4, Charsets.ISO_8859_1) == "EXTH") {
                    val count = u32(r0, o + 8).toInt(); o += 12
                    repeat(count) {
                        if (o + 8 > r0.size) return@repeat
                        val t = u32(r0, o).toInt(); val l = u32(r0, o + 4).toInt()
                        if (l < 8 || o + l > r0.size) return@repeat
                        val v = String(r0, o + 8, l - 8, if (encoding == 65001L) Charsets.UTF_8 else Charset.forName("windows-1252"))
                        when (t) { 100 -> if (author.isBlank()) author = v; 503 -> title = v; 103 -> desc = v }
                        o += l
                    }
                }
            }
        }
        val huff = if (compression == 17480) {
            Huff(rec(huffOff), (1 until huffCount).map { rec(huffOff + it) })
        } else null
        val out = ByteArrayOutputStream()
        for (i in 1..textRecords) {
            if (i >= n) break
            var r = rec(i)
            r = r.copyOf(r.size - trailing(r, extraFlags))
            out.write(
                when (compression) {
                    1 -> r
                    2 -> palmdoc(r)
                    17480 -> huff!!.unpack(r)
                    else -> throw IllegalStateException("Compressão desconhecida ($compression)")
                }
            )
        }
        val cs = if (encoding == 65001L) Charsets.UTF_8 else Charset.forName("windows-1252")
        val html = String(out.toByteArray(), cs)
        val images = HashMap<Int, ByteArray>()
        if (firstImage in 1 until n) {
            Regex("""recindex\s*=\s*["']?(\d+)""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
                val k = m.groupValues[1].toInt()
                val idx = firstImage + k - 1
                if (idx in 0 until n && !images.containsKey(k)) images[k] = rec(idx)
            }
        }
        return MobiText(title.trim(), author.trim(), html, images, desc.trim())
    }

    private fun trailing(r: ByteArray, flags: Int): Int {
        var num = 0
        var f = flags shr 1
        while (f != 0) {
            if (f and 1 != 0) {
                var pos = r.size - num
                var bit = 0; var res = 0
                while (pos > 0) {
                    val v = r[pos - 1].toInt() and 0xff
                    res = res or ((v and 0x7f) shl bit)
                    bit += 7; pos--
                    if (v and 0x80 != 0 || bit >= 28) break
                }
                num += res
            }
            f = f shr 1
        }
        if (flags and 1 != 0 && r.size - num - 1 >= 0) num += (r[r.size - num - 1].toInt() and 0x3) + 1
        return num.coerceIn(0, r.size)
    }

    fun palmdoc(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(src.size * 2)
        val buf = ByteArray(8192 * 2)
        var len = 0
        fun put(b: Int) { if (len == buf.size) return; buf[len++] = b.toByte() }
        var i = 0
        // Os registos têm no máximo 4096 bytes descomprimidos, mas usamos um buffer próprio para copiar para trás
        while (i < src.size) {
            val c = src[i++].toInt() and 0xff
            when {
                c in 1..8 -> { repeat(c) { if (i < src.size) put(src[i++].toInt()) } }
                c < 0x80 -> put(c)
                c >= 0xC0 -> { put(' '.code); put(c xor 0x80) }
                else -> {
                    if (i >= src.size) break
                    val m = ((c shl 8) or (src[i++].toInt() and 0xff)) and 0x3FFF
                    val dist = m shr 3
                    val n = (m and 7) + 3
                    repeat(n) { if (dist in 1..len) put(buf[len - dist].toInt()) }
                }
            }
        }
        out.write(buf, 0, len)
        return out.toByteArray()
    }

    /** Descompressão HUFF/CDIC, usada por alguns MOBI feitos pela Amazon. */
    class Huff(huff: ByteArray, cdics: List<ByteArray>) {
        private val d1Len = IntArray(256)
        private val d1Term = BooleanArray(256)
        private val d1Max = LongArray(256)
        private val minCode = LongArray(33)
        private val maxCode = LongArray(33)
        private val dict = ArrayList<Pair<ByteArray, Boolean>?>()

        init {
            if (String(huff, 0, 4, Charsets.ISO_8859_1) != "HUFF") throw IllegalStateException("HUFF inválido")
            val off1 = u32(huff, 8).toInt(); val off2 = u32(huff, 12).toInt()
            for (i in 0 until 256) {
                val v = u32(huff, off1 + i * 4)
                val cl = (v and 0x1f).toInt()
                d1Len[i] = cl
                d1Term[i] = (v and 0x80L) != 0L
                d1Max[i] = (((v ushr 8) + 1) shl (32 - cl)) - 1
            }
            minCode[0] = 0; maxCode[0] = (1L shl 32) - 1
            for (cl in 1..32) {
                val mn = u32(huff, off2 + (cl - 1) * 8)
                val mx = u32(huff, off2 + (cl - 1) * 8 + 4)
                minCode[cl] = mn shl (32 - cl)
                maxCode[cl] = ((mx + 1) shl (32 - cl)) - 1
            }
            cdics.forEach { c ->
                if (String(c, 0, 4, Charsets.ISO_8859_1) != "CDIC") return@forEach
                val phrases = u32(c, 8).toInt(); val bits = u32(c, 12).toInt()
                val count = minOf(1 shl bits, phrases - dict.size)
                for (k in 0 until count) {
                    val off = u16(c, 16 + k * 2)
                    val blen = u16(c, 16 + off)
                    val start = 18 + off
                    dict.add(c.copyOfRange(start, minOf(c.size, start + (blen and 0x7fff))) to ((blen and 0x8000) != 0))
                }
            }
        }

        fun unpack(data: ByteArray): ByteArray {
            var bitsLeft = data.size * 8L
            val d = data.copyOf(data.size + 8)
            var pos = 0
            var x = u64(d, pos)
            var n = 32
            val out = ByteArrayOutputStream()
            while (true) {
                if (n <= 0) {
                    pos += 4
                    if (pos + 8 > d.size) break
                    x = u64(d, pos); n += 32
                }
                val code = (x ushr n) and 0xFFFFFFFFL
                val top = (code ushr 24).toInt()
                var cl = d1Len[top]
                var mx = d1Max[top]
                if (!d1Term[top]) {
                    while (cl < 32 && code < minCode[cl]) cl++
                    mx = maxCode[cl]
                }
                n -= cl
                bitsLeft -= cl
                if (bitsLeft < 0 || cl == 0) break
                val r = ((mx - code) ushr (32 - cl)).toInt()
                if (r !in dict.indices) break
                val e = dict[r] ?: break
                var slice = e.first
                if (!e.second) {
                    dict[r] = null
                    slice = unpack(slice)
                    dict[r] = slice to true
                }
                out.write(slice)
            }
            return out.toByteArray()
        }
    }

    private fun imgExt(b: ByteArray) = when {
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b.size > 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png"
        b.size > 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() -> "gif"
        else -> "bin"
    }

    fun mobi(data: ByteArray, dir: File): List<Chapter> {
        val m = readMobi(data)
        if (m.desc.isNotBlank()) saveDescription(dir, m.desc)
        val names = HashMap<Int, String>()
        m.images.forEach { (k, b) ->
            val name = "img_$k.${imgExt(b)}"
            File(dir, name).writeBytes(b); names[k] = name
        }
        var html = m.html
        // Imagens: <img recindex="00012"> passa a apontar para o ficheiro
        html = Regex("""<img\b([^>]*?)recindex\s*=\s*["']?(\d+)["']?([^>]*)>""", RegexOption.IGNORE_CASE).replace(html) { mm ->
            val k = mm.groupValues[2].toInt()
            names[k]?.let { "<img src=\"$it\"${mm.groupValues[1]}${mm.groupValues[3]}>" } ?: ""
        }
        // Tirar a moldura do documento; os capítulos levam a sua
        html = html.replace(Regex("""<head\b.*?</head>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""</?(html|body)\b[^>]*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<guide\b.*?</guide>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
        val pieces = html.split(Regex("""<mbp:pagebreak\s*/?>""", RegexOption.IGNORE_CASE))
            .map { it.replace(Regex("""</?mbp:[^>]*>""", RegexOption.IGNORE_CASE), "") }
        // Juntar pedaços pequenos para não haver centenas de "capítulos" de uma linha
        val merged = ArrayList<String>()
        val cur = StringBuilder()
        pieces.forEach { p ->
            cur.append(p)
            if (cur.length > 6000) { merged.add(cur.toString()); cur.clear() }
        }
        if (cur.isNotBlank()) merged.add(cur.toString())
        return merged.mapIndexed { i, body ->
            val name = "cap_%03d.html".format(i + 1)
            val f = File(dir, name)
            f.writeText("<html><head><meta charset=\"utf-8\"><title>${esc(m.title)}</title></head><body>$body</body></html>")
            val heading = Regex("""<h[1-3]\b[^>]*>(.*?)</h[1-3]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(body)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.replace(Regex("\\s+"), " ")?.trim()
            Chapter(heading?.takeIf { it.isNotBlank() && it.length < 80 } ?: "Parte ${i + 1}", name, f.length())
        }
    }

    // ---------- Nomes dos ficheiros ----------

    /** "Autor - Título (2012).epub" → título e autor. */
    fun parseName(fileName: String): Pair<String, String> {
        var s = fileName.substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("""\s*-\s*libgen\.\w+$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\((?:PT-BR|PT-PT|\d{4}[^)]*)\)\s*"""), " ")
            .replace(Regex("\\s+"), " ").trim()
        val parts = s.split(" - ")
        if (parts.size < 2) return s to ""
        // "Conversas com Deus - Livro 1": a segunda parte é o volume, não o título
        if (parts.size == 2 && Regex("""(?i)^(livro|book|vol\.?|volume|parte|tomo)\s*\d+$""").matches(parts[1].trim())) return s to ""
        val author = parts[0].trim()
        var title = parts.drop(1).joinToString(" - ").trim()
        title = title.replace(Regex("""^Book \d+\s*-\s*""", RegexOption.IGNORE_CASE), "")
        // Nomes de séries ficam no título, mas "Livro 1 - " no princípio sai
        return title to author
    }
}
