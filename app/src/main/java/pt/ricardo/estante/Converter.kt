package pt.ricardo.estante

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Conversões de PDF para EPUB em segundo plano.
 * Corre num serviço com notificação, por isso continua se saíres da app ou desligares o ecrã.
 * Cada página feita fica guardada: se o telemóvel matar a app a meio, a conversão retoma onde ficou.
 */
object Converter {
    data class Job(val bookId: String, val title: String, val frac: Float, val msg: String)

    val job = MutableStateFlow<Job?>(null)
    val finished = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(c: Context, bookId: String): Boolean {
        if (job.value != null) return false
        val b = Library.get(bookId) ?: return false
        job.value = Job(bookId, b.title, 0f, "A começar")
        ConvertService.start(c)
        val app = c.applicationContext
        scope.launch { run(app, bookId) }
        return true
    }

    private suspend fun run(c: Context, bookId: String) {
        val prefs = Prefs(c)
        val b = Library.get(bookId)
        val pdf = b?.files?.firstOrNull { it.ext == "pdf" && Shelf.has(c, it) }
        if (b == null || pdf == null) { job.value = null; ConvertService.stop(c); return }
        val tmp = File(Shelf.root(c), "${pdf.id}_convertido.epub")
        val msg = try {
            val rep = PdfConvert.convert(c, Shelf.file(c, pdf), pdf.id, tmp, b.title, b.author) { p, m ->
                job.value = job.value?.copy(frac = p, msg = m)
                ConvertService.update(c)
            }
            job.value = job.value?.copy(frac = 1f, msg = "A guardar no Drive")
            ConvertService.update(c)
            val name = pdf.name.substringBeforeLast('.') + ".epub"
            var driveError: String? = null
            val id = try { Drive.upload(prefs, tmp, name) } catch (e: Exception) { driveError = e.message; "local_" + pdf.id }
            val ef = EFile(id, name, tmp.length(), "epub", if (driveError == null) "Convertidos pela Estante" else "Só neste telemóvel")
            Shelf.file(c, ef).parentFile?.mkdirs()
            tmp.renameTo(Shelf.file(c, ef))
            Library.get(bookId)?.let { Library.upsert(it.copy(files = it.files + ef)) }
            "“${b.title}” convertido em ${rep.chapters} capítulos" +
                (if (rep.ocrPages > 0) ", ${rep.ocrPages} páginas por reconhecimento de texto" else "") +
                (if (driveError == null) ", e guardado no Drive em Apps/Estante-app/Estante - convertidos." else ". Ficou só neste telemóvel: $driveError")
        } catch (e: Throwable) {
            tmp.delete()
            "Não consegui converter “${b.title}”: " +
                (if (e is Exception && e.message != null) e.message!! else "pode estar protegido com palavra-passe.")
        }
        job.value = null
        finished.value = msg
        ConvertService.done(c, msg)
    }
}

class ConvertService : Service() {
    companion object {
        private const val CH = "conversao"
        private const val ID = 43
        private const val ID_DONE = 44

        fun start(c: Context) {
            val i = Intent(c, ConvertService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }

        fun stop(c: Context) { c.stopService(Intent(c, ConvertService::class.java)) }

        private fun channel(c: Context): NotificationManager {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "Conversões de PDF", NotificationManager.IMPORTANCE_LOW))
            return nm
        }

        private fun open(c: Context) = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE
        )

        @Suppress("DEPRECATION")
        private fun builder(c: Context) = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else Notification.Builder(c)

        fun build(c: Context): Notification? {
            val j = Converter.job.value ?: return null
            channel(c)
            val pct = (j.frac * 100).toInt()
            return builder(c).setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("A converter “${j.title}”")
                .setContentText("${j.msg} · $pct%")
                .setProgress(100, pct, false)
                .setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(open(c))
                .build()
        }

        private var lastPct = -1
        fun update(c: Context) {
            val pct = ((Converter.job.value?.frac ?: 0f) * 100).toInt()
            if (pct == lastPct) return
            lastPct = pct
            build(c)?.let { n -> runCatching { channel(c).notify(ID, n) } }
        }

        fun done(c: Context, msg: String) {
            stop(c)
            val n = builder(c).setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Conversão terminada").setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg))
                .setContentIntent(open(c)).setAutoCancel(true).build()
            runCatching { channel(c).notify(ID_DONE, n) }
        }
    }

    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build(this)
        if (n == null) { stopSelf(); return START_NOT_STICKY }
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        // Mantém o processador acordado com o ecrã desligado (no máximo 3 horas)
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "estante:conversao").apply { acquire(3 * 60 * 60 * 1000L) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }
}
