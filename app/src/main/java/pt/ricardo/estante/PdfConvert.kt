package pt.ricardo.estante

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Converte um PDF com texto num EPUB simples, para se poder ler com letra ajustável e ouvir em voz alta.
 * PDFs digitalizados (só imagens) não têm texto e não se convertem.
 */
object PdfConvert {
    class NoText : Exception("Este PDF não tem texto (deve ser digitalizado), por isso não dá para converter.")

    suspend fun convert(c: Context, pdf: File, out: File, title: String, author: String, progress: (Float) -> Unit): Int =
        withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(c.applicationContext)
            val pages = ArrayList<String>()
            val outline = HashMap<Int, String>()
            PDDocument.load(pdf).use { doc ->
                val n = doc.numberOfPages
                // Índice interno do PDF (marcadores), se existir
                runCatching {
                    var item: PDOutlineItem? = doc.documentCatalog.documentOutline?.firstChild
                    while (item != null) {
                        val page = item.findDestinationPage(doc)
                        if (page != null) {
                            val idx = doc.pages.indexOf(page)
                            if (idx >= 0 && !outline.containsKey(idx)) outline[idx] = item.title.trim()
                        }
                        item = item.nextSibling
                    }
                }
                val strip = PDFTextStripper().apply {
                    sortByPosition = true
                    paragraphStart = PdfStructure.PARA.toString()
                    lineSeparator = "\n"
                }
                for (i in 1..n) {
                    strip.startPage = i; strip.endPage = i
                    pages.add(runCatching { strip.getText(doc) }.getOrDefault(""))
                    if (i % 5 == 0) progress(i.toFloat() / n * 0.9f)
                }
            }
            if (pages.sumOf { it.count(Char::isLetter) } < 500) throw NoText()
            val chapters = PdfStructure.build(pages, outline)
            val lang = SpeechText.language(pages.take(30).joinToString(" ")).language
            EpubWriter.write(out, title, author, chapters, lang)
            progress(1f)
            chapters.size
        }
}
