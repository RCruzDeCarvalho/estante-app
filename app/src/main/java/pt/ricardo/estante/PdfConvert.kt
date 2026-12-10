package pt.ricardo.estante

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Converte um PDF num EPUB simples, para se poder ler com letra ajustável e ouvir em voz alta.
 * Páginas com texto são lidas directamente. Páginas que são só imagem (PDF digitalizado)
 * passam por reconhecimento de texto (OCR) feito no próprio telemóvel, sem enviar nada para fora.
 */
object PdfConvert {
    class NoText : Exception("Não consegui encontrar texto neste PDF, nem com reconhecimento de texto.")

    data class Report(val chapters: Int, val ocrPages: Int)

    private fun letters(s: String) = s.count(Char::isLetter)

    /** Pasta onde cada página convertida fica guardada, para retomar se a conversão for interrompida. */
    fun cacheDir(c: Context, pdfId: String) = File(Shelf.root(c), "${pdfId}_paginas")

    fun pagesDone(c: Context, pdfId: String): Int = cacheDir(c, pdfId).listFiles()?.count { it.name.endsWith(".txt") } ?: 0

    suspend fun convert(c: Context, pdf: File, pdfId: String, out: File, title: String, author: String, progress: (Float, String) -> Unit): Report =
        withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(c.applicationContext)
            val cache = cacheDir(c, pdfId).apply { mkdirs() }
            fun cf(i: Int) = File(cache, "p%04d.txt".format(i))
            fun ocrMark(i: Int) = File(cache, "p%04d.ocr".format(i))
            val pages = ArrayList<String>()
            val outline = HashMap<Int, String>()
            PDDocument.load(pdf).use { doc ->
                val n = doc.numberOfPages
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
                    val f = cf(i - 1)
                    if (f.exists()) { pages.add(f.readText()); continue }   // já feita numa tentativa anterior
                    strip.startPage = i; strip.endPage = i
                    val t = runCatching { strip.getText(doc) }.getOrDefault("")
                    f.writeText(t); pages.add(t)
                    if (i % 5 == 0) progress(i.toFloat() / n * 0.25f, "A ler o texto do PDF")
                }
            }

            // Páginas quase sem texto: provavelmente são imagens, vão para o OCR
            val needOcr = pages.indices.filter { letters(pages[it]) < 40 && !ocrMark(it).exists() }
            val ocrBefore = pages.indices.count { ocrMark(it).exists() }
            if (needOcr.isNotEmpty()) {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        needOcr.forEachIndexed { k, i ->
                            progress(0.25f + 0.7f * k / needOcr.size, "Reconhecimento de texto, página ${i + 1} de ${pages.size}")
                            val text = runCatching {
                                val bmp = renderer.openPage(i).let { p ->
                                    try {
                                        val w = 1600
                                        val h = (w * p.height.toFloat() / p.width).toInt().coerceIn(1, 4000)
                                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                                            it.eraseColor(Color.WHITE)
                                            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        }
                                    } finally { p.close() }
                                }
                                // Na primeira vez, o Play Services ainda pode estar a descarregar o modelo de OCR
                                var result: com.google.mlkit.vision.text.Text? = null
                                var tries = 0
                                while (result == null) {
                                    try { result = recognizer.process(InputImage.fromBitmap(bmp, 0)).await() }
                                    catch (e: Exception) {
                                        if (++tries > 30) throw e
                                        progress(0.25f, "A preparar o reconhecimento de texto (só da primeira vez)")
                                        kotlinx.coroutines.delay(3000)
                                    }
                                }
                                bmp.recycle()
                                // Cada bloco reconhecido é tratado como um parágrafo, de cima para baixo
                                result!!.textBlocks
                                    .sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
                                    .joinToString("\n") { b -> PdfStructure.PARA + b.lines.joinToString("\n") { it.text } }
                            }.getOrDefault("")
                            pages[i] = text
                            cf(i).writeText(text); ocrMark(i).createNewFile()
                        }
                    }
                }
                recognizer.close()
            }

            if (pages.sumOf { letters(it) } < 500) throw NoText()
            val chapters = PdfStructure.build(pages, outline)
            val lang = SpeechText.language(pages.take(30).joinToString(" ")).language
            EpubWriter.write(out, title, author, chapters, lang)
            progress(1f, "A guardar")
            cache.deleteRecursively()
            Report(chapters.size, needOcr.size + ocrBefore)
        }
}
