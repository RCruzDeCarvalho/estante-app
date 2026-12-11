package pt.ricardo.estante

import java.io.File
import java.util.zip.ZipFile

/**
 * Banda desenhada: CBZ (zip) e CBR (rar) são pastas de imagens comprimidas.
 * Tiram-se as imagens, pela ordem natural dos nomes (2 antes de 10), para a pasta de leitura.
 */
object Comics {
    private val image = Regex("(?i).*\\.(jpe?g|png|gif|webp|bmp)$")

    /** Ordem natural: "p2.jpg" antes de "p10.jpg". */
    private val natural = Comparator<String> { a, b ->
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger().compareTo(y.toBigInteger())).takeIf { it != 0 } ?: x.length.compareTo(y.length)
            else x.compareTo(y)
            if (c != 0) return@Comparator c
        }
        ra.size.compareTo(rb.size)
    }

    class Rar5 : Exception("Este ficheiro usa o formato RAR5, que a app ainda não sabe abrir")

    fun extract(src: File, dir: File): List<Chapter> {
        val head = src.inputStream().use { i -> ByteArray(8).also { i.read(it) } }
        val pages = when {
            head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> zip(src, dir)   // muitos .cbr são afinal zip
            String(head, 0, 4, Charsets.ISO_8859_1) == "Rar!" -> {
                if (head[6].toInt() == 1) throw Rar5()
                rar(src, dir)
            }
            else -> zip(src, dir)
        }
        if (pages.isEmpty()) throw IllegalStateException("Não encontrei imagens neste ficheiro")
        return pages.mapIndexed { i, f -> Chapter("Página ${i + 1}", f.name, f.length()) }
    }

    private fun out(dir: File, i: Int, name: String) =
        File(dir, "p%04d.%s".format(i + 1, name.substringAfterLast('.').lowercase()))

    private fun zip(src: File, dir: File): List<File> = ZipFile(src).use { z ->
        val names = z.entries().toList().filter { !it.isDirectory && image.matches(it.name) && !it.name.contains("__MACOSX") }
            .sortedWith(compareBy(natural) { it.name })
        names.mapIndexed { i, e -> out(dir, i, e.name).also { f -> z.getInputStream(e).use { inp -> f.outputStream().use { inp.copyTo(it) } } } }
    }

    private fun rar(src: File, dir: File): List<File> {
        com.github.junrar.Archive(src).use { a ->
            val heads = a.fileHeaders.filter { !it.isDirectory && image.matches(it.fileName) }
                .sortedWith(compareBy(natural) { it.fileName.replace('\\', '/') })
            return heads.mapIndexed { i, h -> out(dir, i, h.fileName).also { f -> f.outputStream().use { a.extractFile(h, it) } } }
        }
    }
}
