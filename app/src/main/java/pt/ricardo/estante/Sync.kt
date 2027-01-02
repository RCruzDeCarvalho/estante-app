package pt.ricardo.estante

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /** Valor de syncUri que quer dizer "pelo Google Drive, através do script". */
    const val DRIVE = "drive"

    /** Liga a um ficheiro escolhido no telemóvel. false = o Android não deixou guardar a autorização. */
    fun attach(c: Context, uri: Uri): Boolean {
        val ok = try {
            c.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ); true
        } catch (_: Exception) { false }
        Prefs(c).syncUri = uri.toString()
        return ok
    }

    fun useDrive(c: Context) { Prefs(c).syncUri = DRIVE; Prefs(c).syncError = null }

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var waiting: Job? = null

    /**
     * Sincroniza daqui a pouco, sem depender do ecrã que está aberto. Várias mudanças seguidas dão uma só
     * sincronização. Só se cancela a espera: uma sincronização começada vai até ao fim.
     */
    @Synchronized
    fun soon(c: Context, wait: Long = 4000) {
        val app = c.applicationContext
        waiting?.cancel()
        waiting = scope.launch {
            delay(wait)
            withContext(NonCancellable) { run(app) }
        }
    }

    /** Uma de cada vez: duas ao mesmo tempo podiam escrever no Drive uma lista já ultrapassada. */
    suspend fun run(c: Context): Out = lock.withLock { runLocked(c) }

    private suspend fun runLocked(c: Context): Out = withContext(Dispatchers.IO) {
        val prefs = Prefs(c)
        // Com o script ligado, a cópia no Drive não precisa de mais nada (numa instalação nova, é ela que traz tudo de volta)
        if (prefs.syncUri == null && prefs.scriptUrl.startsWith("https://")) prefs.syncUri = DRIVE
        val raw = prefs.syncUri ?: return@withContext Out.NoFile
        val viaDrive = raw == DRIVE
        val uri = if (viaDrive) null else Uri.parse(raw)
        try {
            val text = if (viaDrive) Drive.syncRead(prefs)
                else c.contentResolver.openInputStream(uri!!)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val remote = if (text.isBlank()) emptyList() else Json.parseLibrary(text)
                ?: return@withContext Out.Fail("O ficheiro escolhido não é uma cópia da Estante.").also { prefs.syncError = (it as Out.Fail).why }
            prefs.adoptShared(Json.parseShared(text))
            val merged = synchronized(Library) {
                mergeLibraries(Library.all.value, remote).also { Library.replaceAll(it) }
            }
            val out = Json.library(merged, prefs.shared())
            if (viaDrive) Drive.syncWrite(prefs, out)
            else c.contentResolver.openOutputStream(uri!!, "wt")!!.use { it.write(out.toByteArray()) }
            prefs.lastSync = System.currentTimeMillis()
            prefs.syncError = null
            Out.Ok(merged.count { !it.deleted })
        } catch (e: SecurityException) {
            val why = "O Android tirou à app a autorização para este ficheiro. Liga-a ao Google Drive aqui em baixo, ou escolhe o ficheiro outra vez em Mudar."
            prefs.syncError = why
            Out.Fail(why)
        } catch (e: java.io.IOException) {
            val why = "Sem internet ou o ficheiro não respondeu. Volta a tentar quando houver rede."
            prefs.syncError = why
            Out.Fail(why)
        } catch (e: Exception) {
            val why = "Não consegui sincronizar (${e.message ?: e.javaClass.simpleName})."
            prefs.syncError = why
            Out.Fail(why)
        }
    }
}
