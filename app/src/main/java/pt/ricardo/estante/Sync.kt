package pt.ricardo.estante

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sincronização entre os telemóveis do Ricardo e da Leonor através de um ficheiro JSON
 * no Google Drive, escolhido com o selector de ficheiros do Android (sem login nem chaves).
 * Cada sincronização lê o ficheiro, junta com o que está no telemóvel e volta a escrever os dois.
 * Serve também de cópia de segurança.
 */
object Sync {
    sealed class Out {
        data class Ok(val books: Int) : Out()
        data class Fail(val why: String) : Out()
        data object NoFile : Out()
    }

    fun attach(c: Context, uri: Uri) {
        try {
            c.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) { }
        Prefs(c).syncUri = uri.toString()
    }

    suspend fun run(c: Context): Out = withContext(Dispatchers.IO) {
        val prefs = Prefs(c)
        val uri = prefs.syncUri?.let { Uri.parse(it) } ?: return@withContext Out.NoFile
        try {
            val text = c.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val remote = if (text.isBlank()) emptyList() else Json.parseLibrary(text)
                ?: return@withContext Out.Fail("O ficheiro escolhido não é uma cópia da Estante.").also { prefs.syncError = (it as Out.Fail).why }
            val merged = synchronized(Library) {
                mergeLibraries(Library.all.value, remote).also { Library.replaceAll(it) }
            }
            c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Json.library(merged).toByteArray()) }
            prefs.lastSync = System.currentTimeMillis()
            prefs.syncError = null
            Out.Ok(merged.count { !it.deleted })
        } catch (e: Exception) {
            val why = "Não consegui chegar ao ficheiro (${e.message ?: e.javaClass.simpleName})."
            prefs.syncError = why
            Out.Fail(why)
        }
    }
}
