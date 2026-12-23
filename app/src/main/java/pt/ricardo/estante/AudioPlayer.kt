package pt.ricardo.estante

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Cópias das faixas no telemóvel: uma de cada vez, a pedido do leitor ou todas, para ouvir sem internet. */
object AudioStore {
    data class Progress(val bookId: String, val done: Int, val total: Int, val frac: Float)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lock = Mutex()
    private var job: Job? = null
    val progress = MutableStateFlow<Progress?>(null)
    val message = MutableStateFlow<String?>(null)

    /** Garante que a faixa está no telemóvel. */
    suspend fun ensure(c: Context, f: EFile, p: (Float) -> Unit = {}) = lock.withLock {
        if (!Shelf.has(c, f)) Drive.download(Prefs(c), f, Shelf.file(c, f), p)
    }

    /** Descarrega as faixas que faltam. Continua mesmo que se saia da ficha; se parar, retoma na faixa em que ia. */
    fun downloadAll(c: Context, b: Book) {
        if (job?.isActive == true) return
        val app = c.applicationContext
        job = scope.launch {
            try {
                b.files.forEachIndexed { i, f ->
                    progress.value = Progress(b.id, i, b.files.size, 0f)
                    ensure(app, f) { x -> progress.value = progress.value?.copy(frac = x) }
                }
                message.value = "“${b.title}” já está todo no telemóvel"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "O download parou: ${e.message ?: "sem internet"}. Podes continuar depois."
            } finally {
                progress.value = null
            }
        }
    }

    fun cancel() { job?.cancel(); job = null }
}

/**
 * Leitor de audiolivros. Toca faixa a faixa, descarregando a que faltar, guarda a posição e continua com o ecrã desligado,
 * porque corre num serviço com notificação. Responde aos botões dos auscultadores e do ecrã de bloqueio.
 * Usado sempre na thread principal.
 */
object AudioPlayer {
    data class State(
        val bookId: String, val title: String, val author: String, val track: Int, val trackTitle: String, val tracks: Int,
        val pos: Int = 0, val duration: Int = 0, val playing: Boolean = false, val loading: Boolean = false, val rate: Float = 1f
    )

    val state = MutableStateFlow<State?>(null)
    val message = MutableStateFlow<String?>(null)
    val rates = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.8f, 2.0f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private var files: List<EFile> = emptyList()
    private var titles: List<String> = emptyList()
    private var reader = "ricardo"
    private var mp: MediaPlayer? = null
    private var prepared = false
    private var loadJob: Job? = null
    private var ticker: Job? = null
    var session: MediaSession? = null
        private set
    private var focus: AudioFocusRequest? = null
    private var resumeAfterFocus = false
    private var noisyOn = false

    /** Auscultadores desligados: pausa, para não passar a tocar alto. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { pause() }
    }

    /** Abre o livro onde se ficou. Se já for o que está aberto, não mexe em nada. */
    fun open(c: Context, b: Book, readerId: String, play: Boolean) {
        if (state.value?.bookId == b.id) { if (play) resume(); return }
        stop()
        Narrator.stop()
        app = c.applicationContext
        reader = readerId
        files = b.files.filter { it.isAudio }
        if (files.isEmpty()) return
        titles = Audiobooks.trackTitles(files)
        val (track, ms) = Audiobooks.position(files, b.state(readerId).epos)
        state.value = State(b.id, b.title, b.author, track, titles[track], files.size, pos = ms, rate = Prefs(app).audioRate)
        startSession()
        load(track, ms, play)
        AudioService.start(app)
    }

    private fun startSession() {
        session = MediaSession(app, "Estante").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onStop() = this@AudioPlayer.stop()
                override fun onSkipToNext() = go(1)
                override fun onSkipToPrevious() = go(-1)
                override fun onFastForward() = skip(30)
                override fun onRewind() = skip(-10)
                override fun onSeekTo(pos: Long) = seek(pos.toInt())
            })
            isActive = true
        }
    }

    private fun load(track: Int, ms: Int, play: Boolean) {
        val s = state.value ?: return
        loadJob?.cancel()
        release()
        state.value = s.copy(track = track, trackTitle = titles[track], pos = ms, duration = 0, playing = play, loading = true)
        publish()
        loadJob = scope.launch {
            try {
                AudioStore.ensure(app, files[track])
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Não consegui descarregar esta faixa. Vê se há internet.")
                return@launch
            }
            val p = MediaPlayer()
            mp = p
            try {
                p.setAudioAttributes(attributes)
                p.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
                p.setDataSource(Shelf.file(app, files[track]).path)
            } catch (e: Exception) { fail("Não consegui abrir esta faixa."); return@launch }
            p.setOnPreparedListener {
                if (mp !== p) return@setOnPreparedListener
                prepared = true
                // Voltar um pouco atrás ao retomar uma faixa ajuda a apanhar o fio à história
                val at = (if (ms > 5000) ms - 3000 else ms).coerceIn(0, (p.duration - 1000).coerceAtLeast(0))
                if (at > 0) p.seekTo(at.toLong(), MediaPlayer.SEEK_CLOSEST)
                state.value = state.value?.copy(pos = at, duration = p.duration, loading = false)
                if (state.value?.playing == true) begin() else publish()
                prefetch(track + 1)
            }
            p.setOnCompletionListener { if (mp === p) ended() }
            p.setOnErrorListener { _, _, _ -> if (mp === p) fail("Não consegui tocar esta faixa."); true }
            p.prepareAsync()
        }
    }

    private fun fail(why: String) {
        release()
        state.value = state.value?.copy(playing = false, loading = false)
        message.value = why
        publish()
    }

    /** Vai buscar a faixa seguinte com antecedência, para não haver silêncio entre as duas. */
    private fun prefetch(track: Int) {
        val f = files.getOrNull(track) ?: return
        scope.launch { runCatching { AudioStore.ensure(app, f) } }
    }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private fun begin() {
        val p = mp ?: return
        val am = app.getSystemService(AudioManager::class.java)
        val fr = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { ch ->
                when (ch) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeAfterFocus) resume()
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    else -> if (state.value?.playing == true) { pause(); resumeAfterFocus = true }   // chamada, navegação…
                }
            }.build().also { focus = it }
        if (am.requestAudioFocus(fr) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            state.value = state.value?.copy(playing = false); message.value = "Outra app está a usar o som."; publish(); return
        }
        resumeAfterFocus = false
        if (!noisyOn) { app.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)); noisyOn = true }
        p.start()
        runCatching { p.playbackParams = p.playbackParams.setSpeed(state.value?.rate ?: 1f) }
        state.value = state.value?.copy(playing = true)
        publish()
        ticker?.cancel()
        ticker = scope.launch {
            var n = 0
            while (isActive) {
                delay(500)
                val now = mp?.takeIf { prepared } ?: break
                state.value = state.value?.copy(pos = now.currentPosition)
                if (++n % 30 == 0) save()
            }
        }
    }

    private fun ended() {
        val s = state.value ?: return
        if (s.track < files.size - 1) { state.value = s.copy(pos = 0); load(s.track + 1, 0, true); save(); return }
        ticker?.cancel()
        state.value = s.copy(playing = false, pos = s.duration)
        save()
        message.value = "Chegaste ao fim do audiolivro. Marca-o como lido na ficha."
        publish()
    }

    fun resume() {
        val s = state.value ?: return
        if (s.loading) { state.value = s.copy(playing = true); return }
        if (mp == null || !prepared) load(s.track, s.pos, true)
        else if (s.track == files.size - 1 && s.duration > 0 && s.pos >= s.duration) load(0, 0, true)   // ouvir de novo
        else if (!s.playing) begin()
    }

    fun pause() {
        val s = state.value ?: return
        resumeAfterFocus = false
        ticker?.cancel()
        if (prepared) runCatching { mp?.pause() }
        state.value = s.copy(playing = false, pos = if (prepared) mp?.currentPosition ?: s.pos else s.pos)
        save(); publish()
        scope.launch { Sync.run(app) }     // a posição fica logo guardada também no Drive
    }

    fun toggle() { if (state.value?.playing == true) pause() else resume() }

    fun seek(ms: Int) {
        val s = state.value ?: return
        val p = mp
        if (p == null || !prepared) return
        val at = ms.coerceIn(0, (s.duration - 500).coerceAtLeast(0))
        p.seekTo(at.toLong(), MediaPlayer.SEEK_CLOSEST)
        state.value = s.copy(pos = at)
        save(); publish()
    }

    /** Saltar segundos para a frente ou para trás, passando à faixa do lado se for preciso. */
    fun skip(sec: Int) {
        val s = state.value ?: return
        if (s.loading) return
        val to = s.pos + sec * 1000
        if (s.duration > 0 && to >= s.duration && s.track < files.size - 1) jump(s.track + 1) else seek(to)
    }

    /** Faixa seguinte ou anterior. Para trás, a meio de uma faixa, volta primeiro ao início dela. */
    fun go(d: Int) {
        val s = state.value ?: return
        if (d < 0 && s.pos > 4000 && prepared) seek(0)
        else jump((s.track + d).coerceIn(0, files.size - 1))
    }

    fun jump(track: Int) {
        val s = state.value ?: return
        if (track !in files.indices) return
        load(track, 0, s.playing)
        save()
    }

    fun setRate(r: Float) {
        val s = state.value ?: return
        Prefs(app).audioRate = r
        state.value = s.copy(rate = r)
        // Com o leitor em pausa, mudar a velocidade punha-o a tocar: fica para quando recomeçar
        if (s.playing && prepared) runCatching { mp?.let { it.playbackParams = it.playbackParams.setSpeed(r) } }
        publish()
    }

    fun stop() {
        val s = state.value ?: return
        if (prepared) state.value = s.copy(pos = mp?.currentPosition ?: s.pos)
        save()
        loadJob?.cancel()
        release()
        if (noisyOn) { runCatching { app.unregisterReceiver(noisy) }; noisyOn = false }
        focus?.let { app.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        resumeAfterFocus = false
        session?.run { isActive = false; release() }; session = null
        state.value = null
        AudioService.stop(app)
        scope.launch { Sync.run(app) }
    }

    /** Pára se for este o livro aberto (antes de lhe tirar as cópias do telemóvel). */
    fun stopIf(bookId: String) { if (state.value?.bookId == bookId) stop() }

    private fun release() {
        ticker?.cancel(); prepared = false
        mp?.release(); mp = null
    }

    private fun save() {
        val s = state.value ?: return
        val f = files.getOrNull(s.track) ?: return
        val pct = Audiobooks.percent(files, s.track, if (s.duration > 0) s.pos.toFloat() / s.duration else 0f)
        val ep = Audiobooks.epos(f.id, s.pos)
        val b = Library.get(s.bookId) ?: return
        if (b.state(reader).epos == ep) return
        Library.updateState(s.bookId, reader) { st ->
            st.copy(epos = ep, pct = pct, page = if (b.pages > 0) b.pages * pct / 100 else st.page)
        }
    }

    /** Diz ao Android (ecrã de bloqueio, auscultadores, notificação) o que está a tocar. */
    private fun publish() {
        val s = state.value ?: return
        val ss = session ?: return
        ss.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, s.trackTitle)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, s.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, s.title)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, s.duration.toLong()).build())
        ss.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND)
            .setState(
                if (s.loading) PlaybackState.STATE_BUFFERING else if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                s.pos.toLong(), if (s.playing && !s.loading) s.rate else 0f
            ).build())
        AudioService.update(app)
    }
}

/** Serviço que mantém o audiolivro a tocar com o ecrã desligado. */
class AudioService : Service() {
    companion object {
        private const val CH = "audiolivros"
        private const val ID = 43

        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, AudioService::class.java)) } }

        fun update(c: Context) {
            val n = build(c) ?: return
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, n) }
        }

        fun stop(c: Context) { c.stopService(Intent(c, AudioService::class.java)) }

        private fun build(c: Context): Notification? {
            val s = AudioPlayer.state.value ?: return null
            channel(c)
            fun action(icon: Int, label: String, act: String, code: Int) = Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(c, icon), label,
                PendingIntent.getService(c, code, Intent(c, AudioService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ).build()
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(s.trackTitle)
                .setContentText(s.title)
                .setContentIntent(open)
                .setOngoing(s.playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(action(android.R.drawable.ic_media_rew, "10 segundos para trás", "atras", 1))
                .addAction(if (s.playing) action(android.R.drawable.ic_media_pause, "Pausa", "pausa", 2) else action(android.R.drawable.ic_media_play, "Continuar", "pausa", 2))
                .addAction(action(android.R.drawable.ic_media_ff, "30 segundos para a frente", "frente", 3))
                .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Parar", "parar", 4))
                .setStyle(Notification.MediaStyle().setMediaSession(AudioPlayer.session?.sessionToken).setShowActionsInCompactView(0, 1, 2))
                .build()
        }

        private fun channel(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CH) == null) nm.createNotificationChannel(NotificationChannel(CH, "Audiolivros", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Quem arranca um serviço destes tem sempre de mostrar a notificação, mesmo que seja para parar logo a seguir
        val n = build(this) ?: run { channel(this); Notification.Builder(this, CH).setSmallIcon(android.R.drawable.ic_media_play).build() }
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, n)
        }
        when (intent?.action) {
            "pausa" -> AudioPlayer.toggle()
            "atras" -> AudioPlayer.skip(-10)
            "frente" -> AudioPlayer.skip(30)
            "parar" -> AudioPlayer.stop()
        }
        if (AudioPlayer.state.value == null) stopSelf()
        return START_NOT_STICKY
    }

    /** App fechada nos recentes: se estava em pausa, acaba; se estava a tocar, continua. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (AudioPlayer.state.value?.playing != true) AudioPlayer.stop()
    }
}
