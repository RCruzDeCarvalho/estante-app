package pt.ricardo.estante

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Capas nossas (fotografia ou imagem escolhida).
 * Ficam em filesDir/capas e uma cópia vai para a pasta "Apps/Estante-app/Estante - capas" no Drive.
 * No livro, a capa fica como "local:<nome>" até chegar ao Drive e depois como "drive:<id>",
 * que o outro telemóvel descarrega quando precisa. Nada no Drive é alguma vez apagado.
 */
object CoverPhotos {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val fetching = HashSet<String>()

    /** Muda quando uma capa fica disponível neste telemóvel, para os ecrãs a mostrarem. */
    val ready = MutableStateFlow(0)

    private fun dir(c: Context) = File(c.applicationContext.filesDir, "capas").apply { mkdirs() }

    fun isOurs(cover: String) = cover.startsWith("local:") || cover.startsWith("drive:")

    /** O ficheiro da capa neste telemóvel (pode ainda não existir, se veio do outro telemóvel). */
    fun file(c: Context, cover: String): File? = when {
        cover.startsWith("local:") -> File(dir(c), cover.removePrefix("local:") + ".jpg")
        cover.startsWith("drive:") -> File(dir(c), cover.removePrefix("drive:") + ".jpg")
        else -> null
    }

    /** Ficheiro temporário para a câmara escrever a fotografia. */
    fun cameraFile(c: Context) = File(c.cacheDir, "fotos/capa.jpg").apply { parentFile?.mkdirs(); delete() }

    /** Copia a imagem, endireita-a (as fotografias vêm muitas vezes deitadas) e reduz para um tamanho de capa. */
    suspend fun save(c: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val cr = c.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1000 && bounds.outHeight / (sample * 2) >= 1000) sample *= 2
        var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IllegalStateException("Não consegui abrir a imagem")
        val rot = runCatching {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        val scale = minOf(1f, 1000f / maxOf(bmp.width, bmp.height))
        if (rot != 0f || scale < 1f) {
            val m = Matrix().apply { postRotate(rot); postScale(scale, scale) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
        val name = "local_" + UUID.randomUUID().toString().take(12)
        File(dir(c), "$name.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        "local:$name"
    }

    /** Leva para o Drive as capas que ainda só estão neste telemóvel. */
    fun uploadPending(c: Context) {
        val app = c.applicationContext
        scope.launch {
            lock.withLock {
                val prefs = Prefs(app)
                if (!prefs.scriptUrl.startsWith("https://")) return@withLock
                for (b in Library.all.value.filter { !it.deleted && it.cover.startsWith("local:") }) {
                    val f = file(app, b.cover) ?: continue
                    if (!f.exists()) continue
                    val id = runCatching { Drive.uploadCover(prefs, f, "${b.title.take(60)} - ${b.id.take(8)}.jpg") }.getOrNull() ?: break
                    f.renameTo(File(dir(app), "$id.jpg"))
                    synchronized(Library) {
                        Library.get(b.id)?.let { cur -> if (cur.cover == b.cover) Library.upsert(cur.copy(cover = "drive:$id")) }
                    }
                }
            }
        }
    }

    /** Uma capa que veio do outro telemóvel: descarrega-a do Drive, uma vez. */
    fun fetch(c: Context, cover: String) {
        if (!cover.startsWith("drive:")) return
        val app = c.applicationContext
        val f = file(app, cover) ?: return
        if (f.exists()) return
        synchronized(fetching) { if (!fetching.add(cover)) return }
        scope.launch {
            val ok = runCatching { Drive.downloadCover(Prefs(app), cover.removePrefix("drive:"), f) }.isSuccess
            if (ok) ready.value++
            else synchronized(fetching) { fetching.remove(cover) }   // tenta outra vez mais tarde
        }
    }
}
