package pt.ricardo.estante

import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Transforma o texto de um PDF (uma string por página) em capítulos e parágrafos.
 * Os capítulos vêm, por esta ordem, do índice interno do PDF, do "Sumário" impresso,
 * de títulos como "Capítulo 3" ou, em último caso, de blocos de 20 páginas.
 * Sem Android, para se poder testar.
 */
object PdfStructure {
    const val PARA = '¶'   // marca de parágrafo posta pelo extractor, quando ele a consegue detectar

    private fun norm(s: String) = Classify.fold(s).replace(Regex("[^a-z0-9]"), "")

    private val chapterRe = Regex(
        """^(cap[ií]tulo|chapter|parte|part|livro|book|pr[óo]logo|ep[íi]logo|prologue|epilogue|pref[áa]cio|introdu[çc][ãa]o|posf[áa]cio)\b.{0,50}$""",
        RegexOption.IGNORE_CASE
    )

    /** Linhas que se repetem no topo ou no fundo de muitas páginas (título do livro, autor). */
    private fun runningLines(pages: List<List<String>>): Set<String> {
        val count = HashMap<String, Int>()
        pages.forEach { ls ->
            (ls.take(2) + ls.takeLast(2)).map { norm(it.replace(Regex("\\d+"), "")) }.filter { it.length > 3 }.toSet()
                .forEach { count[it] = (count[it] ?: 0) + 1 }
        }
        val min = maxOf(5, pages.size / 4)
        return count.filter { it.value >= min }.keys
    }

    /** Entradas do "Sumário" / "Índice" / "Contents", se existir nas primeiras páginas. */
    private fun tocEntries(pages: List<List<String>>): List<String> {
        for (ls in pages.take(15)) {
            val first = ls.firstOrNull { it.isNotBlank() } ?: continue
            if (Regex("^(sum[áa]rio|[íi]ndice|contents|table of contents|[íi]ndice geral)$", RegexOption.IGNORE_CASE).matches(first.trim())) {
                return ls.drop(1).map { it.replace(Regex("[.\\s]*\\d+$"), "").trim() }.filter { it.length in 2..70 }
            }
        }
        return emptyList()
    }

    fun build(rawPages: List<String>, outline: Map<Int, String> = emptyMap()): List<Pair<String, List<String>>> {
        val pages = rawPages.map { p -> p.replace("​", "").split('\n').map { it.trimEnd() } }
        val running = runningLines(pages)
        val cleaned = pages.map { ls ->
            ls.filter { l ->
                val t = l.trim()
                !(t.matches(Regex("\\d{1,4}")) && (ls.indexOf(l) <= 1 || ls.indexOf(l) >= ls.size - 2)) &&   // números de página
                    !(norm(t.replace(Regex("\\d+"), "")) in running && t.length < 80)
            }.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }   // a mudança de página não é mudança de parágrafo
        }

        // Onde começa cada capítulo
        val starts = LinkedHashMap<Int, String>()
        if (outline.size >= 2) starts.putAll(outline.toSortedMap())
        else {
            val toc = tocEntries(cleaned).map { norm(it) to it }.filter { it.first.isNotEmpty() }
            val tocPage = cleaned.indexOfFirst { ls -> ls.firstOrNull { it.isNotBlank() }?.trim()?.let { Regex("(?i)^(sum[áa]rio|[íi]ndice|contents)").containsMatchIn(it) } == true }
            if (toc.size >= 3) {
                val wanted = toc.toMutableList()
                cleaned.forEachIndexed { i, ls ->
                    if (i <= tocPage) return@forEachIndexed
                    val head = ls.firstOrNull { it.isNotBlank() }?.trim() ?: return@forEachIndexed
                    val k = wanted.indexOfFirst { it.first == norm(head) }
                    if (k >= 0) { starts[i] = wanted[k].second; wanted.removeAt(k) }
                }
            }
            if (starts.size < 2) {
                starts.clear()
                cleaned.forEachIndexed { i, ls ->
                    val head = ls.take(3).firstOrNull { chapterRe.matches(it.trim()) }?.trim()
                    if (head != null) starts[i] = head
                }
            }
            if (starts.size < 2 || starts.size > cleaned.size / 2) {
                starts.clear()
                for (i in cleaned.indices step 20) starts[i] = "Páginas ${i + 1}–${minOf(i + 20, cleaned.size)}"
            }
        }
        if (0 !in starts) starts[0] = "Início"
        val sorted = starts.toSortedMap()
        val keys = sorted.keys.toList()

        return keys.mapIndexedNotNull { k, from ->
            val to = if (k + 1 < keys.size) keys[k + 1] else cleaned.size
            val title = sorted[from]!!
            var lines = cleaned.subList(from, to).flatten()
            // Tirar o próprio título do início do texto
            val firstIdx = lines.indexOfFirst { it.isNotBlank() }
            if (firstIdx >= 0 && norm(lines[firstIdx]) == norm(title)) lines = lines.drop(firstIdx + 1)
            val paras = paragraphs(lines)
            if (paras.isEmpty() && k > 0) null else title to paras
        }
    }

    /** Junta linhas em parágrafos, desfaz hifenização e separa falas. */
    fun paragraphs(lines: List<String>): List<String> {
        val ls = lines.map { it.trim() }
        val lengths = ls.filter { it.length > 20 }.map { it.length }.sorted()
        val typical = if (lengths.isEmpty()) 60 else lengths[lengths.size * 3 / 4]
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { val t = cur.toString().replace(Regex("\\s+"), " ").trim(); if (t.isNotEmpty()) out.add(t); cur.clear() }
        var prevShort = true
        for (l0 in ls) {
            var l = l0
            if (l.isEmpty()) { flush(); prevShort = true; continue }
            var forced = false
            if (l.startsWith(PARA)) { flush(); forced = true; l = l.trimStart(PARA).trim() }
            val dialogue = l.startsWith("—") || l.startsWith("– ") || l.startsWith("«") || l.startsWith("- ")
            if (!forced && (prevShort || dialogue) && cur.isNotEmpty()) flush()
            if (l.matches(Regex("\\d{1,3}|[*•·]+|[IVXLC]{1,6}"))) { flush(); out.add(l); prevShort = true; continue }   // separadores de cena
            if (cur.endsWith("-") && l.firstOrNull()?.isLowerCase() == true) { cur.setLength(cur.length - 1); cur.append(l) }
            else { if (cur.isNotEmpty()) cur.append(' '); cur.append(l) }
            prevShort = l.length < typical * 0.75 && Regex("[.!?…:»\"”)]$").containsMatchIn(l)
        }
        flush()
        return out
    }
}

/** Escreve um EPUB simples (EPUB 3 com toc.ncx para leitores antigos). */
object EpubWriter {
    private fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun write(out: File, title: String, author: String, chapters: List<Pair<String, List<String>>>, lang: String = "pt") {
        val id = "urn:uuid:" + UUID.randomUUID()
        ZipOutputStream(out.outputStream()).use { z ->
            // "mimetype" tem de ser o primeiro e sem compressão
            val mt = "application/epub+zip".toByteArray()
            val e = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED; size = mt.size.toLong(); compressedSize = mt.size.toLong()
                crc = CRC32().apply { update(mt) }.value
            }
            z.putNextEntry(e); z.write(mt); z.closeEntry()
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }

            put("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""")
            put("OEBPS/estilo.css", "body{font-family:serif;line-height:1.5;margin:0 5%}h2{text-align:center;margin:2em 0 1em}p{margin:0 0 .6em;text-indent:1.2em}p.sep{text-align:center;text-indent:0}")
            val names = chapters.indices.map { "c%03d.xhtml".format(it + 1) }
            chapters.forEachIndexed { i, (t, ps) ->
                val body = ps.joinToString("\n") { p ->
                    if (p.matches(Regex("\\d{1,3}|[*•·]+|[IVXLC]{1,6}"))) "<p class=\"sep\">${x(p)}</p>" else "<p>${x(p)}</p>"
                }
                put("OEBPS/${names[i]}", """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="$lang" lang="$lang"><head><meta charset="utf-8"/><title>${x(t)}</title>
<link rel="stylesheet" type="text/css" href="estilo.css"/></head>
<body><h2>${x(t)}</h2>
$body
</body></html>""")
            }
            put("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><meta charset="utf-8"/><title>Índice</title></head>
<body><nav epub:type="toc" id="toc"><h1>Índice</h1><ol>
${chapters.indices.joinToString("\n") { "<li><a href=\"${names[it]}\">${x(chapters[it].first)}</a></li>" }}
</ol></nav></body></html>""")
            put("OEBPS/toc.ncx", """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="$id"/></head>
<docTitle><text>${x(title)}</text></docTitle><navMap>
${chapters.indices.joinToString("\n") { "<navPoint id=\"n${it + 1}\" playOrder=\"${it + 1}\"><navLabel><text>${x(chapters[it].first)}</text></navLabel><content src=\"${names[it]}\"/></navPoint>" }}
</navMap></ncx>""")
            put("OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
  <dc:identifier id="uid">$id</dc:identifier><dc:title>${x(title)}</dc:title><dc:creator>${x(author)}</dc:creator>
  <dc:language>$lang</dc:language><meta property="dcterms:modified">2000-01-01T00:00:00Z</meta>
  <meta name="generator" content="Estante (convertido de PDF)"/>
</metadata>
<manifest>
  <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
  <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
  <item id="css" href="estilo.css" media-type="text/css"/>
${names.indices.joinToString("\n") { "  <item id=\"c${it + 1}\" href=\"${names[it]}\" media-type=\"application/xhtml+xml\"/>" }}
</manifest>
<spine toc="ncx">
${names.indices.joinToString("\n") { "  <itemref idref=\"c${it + 1}\"/>" }}
</spine>
</package>""")
        }
    }
}
