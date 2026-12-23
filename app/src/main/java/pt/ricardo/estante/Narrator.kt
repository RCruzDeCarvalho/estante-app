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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.Locale

/** Texto de um capítulo, partido em parágrafos para ler em voz alta. Sem Android, para se poder testar. */
object SpeechText {
    private val entities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "laquo" to "«", "raquo" to "»",
        "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "shy" to "", "middot" to "·"
    )

    fun decode(s: String) = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: ""
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: ""
            else -> entities[e] ?: m.value
        }
    }

    fun paragraphs(html: String): List<String> {
        val opts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        var t = html
            .replace(Regex("<head\\b.*?</head>", opts), " ")
            .replace(Regex("<(script|style)\\b.*?</\\1>", opts), " ")
            .replace(Regex("</?(p|div|br|h[1-6]|li|blockquote|tr|section|article|dd|dt)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
        t = decode(t)
        val out = ArrayList<String>()
        t.split('\n').map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }.forEach { p ->
            if (p.length <= 2500) out.add(p)
            else {
                // Parágrafos enormes: partir por frases
                val sb = StringBuilder()
                Regex("[^.!?…]+[.!?…]*\\s*").findAll(p).forEach { s ->
                    if (sb.length + s.value.length > 2000 && sb.isNotEmpty()) { out.add(sb.toString().trim()); sb.clear() }
                    sb.append(s.value)
                }
                if (sb.isNotBlank()) out.add(sb.toString().trim())
            }
        }
        return out
    }

    val languages = listOf(Locale("pt", "PT"), Locale.UK, Locale("es", "ES"), Locale.FRENCH, Locale.ITALIAN)

    private val markers = mapOf(
        "pt" to setOf("não", "que", "uma", "com", "para", "os", "ele", "ela", "mas", "também", "muito", "então", "ao", "do", "da", "dos", "das", "no", "na", "em", "é", "foi", "estava", "seu", "sua", "como", "isso", "quando"),
        "en" to setOf("the", "and", "of", "to", "is", "was", "that", "with", "for", "his", "her", "it", "you", "not", "he", "she", "had", "have", "be", "were", "this", "they", "i", "my", "at", "on", "but", "from", "what", "would"),
        "es" to setOf("el", "los", "las", "una", "con", "para", "pero", "muy", "también", "y", "del", "su", "por", "es", "estaba", "fue", "lo", "como", "cuando", "pues"),
        "fr" to setOf("le", "les", "des", "une", "est", "et", "dans", "pour", "pas", "qui", "avec", "il", "elle", "je", "était", "sur", "au", "du", "ce", "mais"),
        "it" to setOf("il", "gli", "una", "che", "non", "per", "con", "della", "sono", "anche", "ma", "è", "era", "nel", "alla", "questo", "come", "lo", "si", "ho")
    )

    /** Adivinha a língua pelas palavras mais comuns. null = texto curto ou ambíguo de mais. */
    fun guess(text: String): Locale? {
        val words = Regex("\\p{L}+").findAll(text.lowercase().take(40000)).map { it.value }.toList()
        val scores = markers.mapValues { (_, set) -> words.count { it in set } }
        val sorted = scores.entries.sortedByDescending { it.value }
        val best = sorted.firstOrNull() ?: return null
        val second = sorted.getOrNull(1)?.value ?: 0
        if (best.value < 4 || best.value < second * 1.3) return null
        return languages.first { it.language == best.key }
    }

    fun language(text: String): Locale = guess(text) ?: Locale("pt", "PT")
}

/**
 * Leitura em voz alta com a voz de síntese do telemóvel.
 * Lê capítulo a capítulo, guarda a posição como na leitura normal e continua com o ecrã desligado,
 * porque corre num serviço com notificação (com Pausa e Parar).
 */
object Narrator {
    data class State(
        val bookId: String, val fileId: String, val title: String,
        val chapter: Int, val para: Int, val total: Int, val playing: Boolean, val rate: Float
    ) {
        val frac get() = if (total <= 1) 0f else para.toFloat() / (total - 1)
    }

    val state = MutableStateFlow<State?>(null)
    val message = MutableStateFlow<String?>(null)

    private var tts: TextToSpeech? = null
    private var ready = false
    private var app: Context? = null
    private var chapters: List<Chapter> = emptyList()
    private var dir: File? = null
    private var paras: List<String> = emptyList()
    private var reader = "ricardo"
    private var pending: (() -> Unit)? = null
    private var locale: Locale? = null
    private var bookId = ""

    /** Quanto do parágrafo actual já foi dito (0 a 1), para virar a página a meio de um parágrafo comprido. */
    val within = MutableStateFlow(0f)

    /** Língua em uso, para o botão no leitor. */
    val lang = MutableStateFlow<Locale?>(null)

    val rates = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.8f)

    private fun engine(c: Context, then: () -> Unit) {
        app = c.applicationContext
        if (tts != null && ready) { then(); return }
        pending = then
        if (tts != null) return
        tts = TextToSpeech(c.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) { message.value = "Este telemóvel não tem voz de síntese. Instala o \"Speech Services by Google\" na Play Store."; tts = null; return@TextToSpeech }
            tts!!.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {
                    val (c2, p) = id.split(':').let { it[0].toInt() to it[1].toInt() }
                    within.value = 0f
                    state.value?.let { s -> if (s.chapter == c2) { state.value = s.copy(para = p); if (p % 4 == 0) save() } }
                }
                override fun onDone(id: String) {
                    val (c2, p) = id.split(':').let { it[0].toInt() to it[1].toInt() }
                    val s = state.value ?: return
                    if (s.playing && s.chapter == c2 && p >= paras.size - 1) nextChapter()
                }
                @Deprecated("Deprecated in Java") override fun onError(id: String) {}
                override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                    val p = id.substringAfter(':').toIntOrNull() ?: return
                    val len = paras.getOrNull(p)?.length ?: return
                    if (len < 300) return     // parágrafos curtos cabem numa página
                    val f = (start.toFloat() / len).coerceIn(0f, 1f)
                    if (kotlin.math.abs(f - within.value) > 0.04f) within.value = f
                }
            })
            pending?.invoke(); pending = null
        }
    }

    /** O texto do parágrafo que está a ser lido, para o leitor o encontrar no ecrã. */
    fun currentText(): String? = state.value?.let { paras.getOrNull(it.para) }

    private fun norm(t: String) = t.replace("\u00AD", "").replace(Regex("\\s+"), " ").trim()

    /** startText: o início do primeiro parágrafo visível no ecrã; se vier, começa-se aí. */
    fun start(c: Context, b: Book, f: EFile, chs: List<Chapter>, chapter: Int, frac: Float, readerId: String, startText: String? = null) {
        AudioPlayer.stop()     // um som de cada vez
        val prefs = Prefs(c)
        reader = readerId
        chapters = chs
        dir = Shelf.prepared(c, f)
        bookId = b.id
        locale = null
        engine(c) {
            loadChapter(chapter)
            val guess = (frac * (paras.size - 1)).toInt().coerceIn(0, (paras.size - 1).coerceAtLeast(0))
            val key = startText?.let { norm(it).take(50) }?.takeIf { it.length >= 3 }
            val start = key?.let { k ->
                paras.indices.filter { norm(paras[it]).contains(k) }.minByOrNull { kotlin.math.abs(it - guess) }
            } ?: guess
            state.value = State(b.id, f.id, b.title, chapter, start, paras.size, true, prefs.ttsRate)
            val chosen = prefs.ttsLang(b.id)
            useLanguage(if (chosen.isNotBlank()) Locale.forLanguageTag(chosen) else bookLanguage())
            speakFrom(start)
            ReadAloudService.start(c)
        }
    }

    /** A língua do livro todo: junta texto de vários capítulos (o primeiro é muitas vezes só a capa). */
    private fun bookLanguage(): Locale {
        val d = dir ?: return Locale("pt", "PT")
        val sb = StringBuilder()
        val picks = if (chapters.size <= 8) chapters else (0 until 8).map { chapters[it * chapters.size / 8] }
        for (ch in picks) {
            val ps = runCatching { SpeechText.paragraphs(File(d, ch.path).readText()) }.getOrDefault(emptyList())
            sb.append(ps.joinToString(" ").take(6000)).append(' ')
        }
        return SpeechText.language(sb.toString())
    }

    /** Escolhe a voz: primeiro uma instalada no telemóvel para essa língua e país, depois qualquer uma da língua. */
    private fun useLanguage(l: Locale) {
        val t = tts ?: return
        locale = l; lang.value = l
        val voices = runCatching { t.voices }.getOrNull().orEmpty().filter { it.locale.language == l.language }
        val v = voices.sortedWith(compareBy(
            { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true },
            { it.isNetworkConnectionRequired },
            { it.locale.country != l.country },
            { -it.quality }
        )).firstOrNull()
        if (v != null && t.setVoice(v) == TextToSpeech.SUCCESS) return
        val r = t.setLanguage(l)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            message.value = "Não há voz instalada para ${l.getDisplayLanguage(Locale("pt"))}. Instala-a em Definições, Voz de síntese."
        }
    }

    /** O botão da língua no leitor: passa à seguinte e lembra-se dela para este livro. */
    fun nextLanguage(c: Context) {
        val cur = locale ?: Locale("pt", "PT")
        val ls = SpeechText.languages
        val n = ls[(ls.indexOfFirst { it.language == cur.language } + 1) % ls.size]
        Prefs(c).setTtsLang(bookId, n.toLanguageTag())
        useLanguage(n)
        val s = state.value ?: return
        if (s.playing) speakFrom(s.para)
    }

    private fun loadChapter(i: Int) {
        val d = dir ?: return
        val ch = chapters.getOrNull(i) ?: return
        paras = runCatching { SpeechText.paragraphs(File(d, ch.path).readText()) }.getOrDefault(emptyList())
        if (paras.isEmpty()) paras = listOf(ch.title)
    }

    private fun speakFrom(p: Int) {
        val t = tts ?: return
        val s = state.value ?: return
        t.stop()
        t.setSpeechRate(s.rate)
        for (k in p until paras.size) {
            t.speak(paras[k], TextToSpeech.QUEUE_ADD, null, "${s.chapter}:$k")
        }
    }

    private fun nextChapter() {
        val s = state.value ?: return
        if (s.chapter >= chapters.size - 1) {
            save(); state.value = s.copy(playing = false, para = s.total - 1)
            message.value = "Chegaste ao fim do livro."
            ReadAloudService.update(app)
            return
        }
        loadChapter(s.chapter + 1)
        state.value = s.copy(chapter = s.chapter + 1, para = 0, total = paras.size)
        speakFrom(0)
        ReadAloudService.update(app)
    }

    fun pause() {
        val s = state.value ?: return
        tts?.stop(); save()
        state.value = s.copy(playing = false)
        ReadAloudService.update(app)
    }

    fun resume() {
        val s = state.value ?: return
        state.value = s.copy(playing = true)
        speakFrom(s.para)
        ReadAloudService.update(app)
    }

    fun toggle() { if (state.value?.playing == true) pause() else resume() }

    fun setRate(c: Context, r: Float) {
        Prefs(c).ttsRate = r
        val s = state.value ?: return
        state.value = s.copy(rate = r)
        if (s.playing) speakFrom(s.para)
    }

    /** Saltar para outro capítulo (pelo índice do livro). */
    fun jump(chapter: Int) {
        val s = state.value ?: return
        tts?.stop()
        loadChapter(chapter)
        state.value = s.copy(chapter = chapter, para = 0, total = paras.size)
        if (s.playing) speakFrom(0)
    }

    fun skip(d: Int) {
        val s = state.value ?: return
        val p = (s.para + d).coerceIn(0, (paras.size - 1).coerceAtLeast(0))
        state.value = s.copy(para = p)
        if (s.playing) speakFrom(p)
    }

    fun stop() {
        tts?.stop(); save()
        state.value = null
        app?.let { ReadAloudService.stop(it) }
    }

    private fun save() {
        val s = state.value ?: return
        val total = chapters.sumOf { it.size.coerceAtLeast(1) }.toFloat().coerceAtLeast(1f)
        val pct = (((chapters.take(s.chapter).sumOf { it.size.coerceAtLeast(1) } + (chapters.getOrNull(s.chapter)?.size ?: 0) * s.frac) / total) * 100).toInt().coerceIn(0, 100)
        val b = Library.get(s.bookId) ?: return
        Library.updateState(s.bookId, reader) { st ->
            st.copy(epos = "${s.chapter}:${"%.4f".format(Locale.ROOT, s.frac)}", pct = pct, page = if (b.pages > 0) b.pages * pct / 100 else st.page)
        }
    }
}

/** Serviço que mantém a leitura em voz alta a funcionar com o ecrã desligado. */
class ReadAloudService : Service() {
    companion object {
        private const val CH = "leitura"
        private const val ID = 42

        fun start(c: Context) {
            val i = Intent(c, ReadAloudService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }

        /** Só actualiza a notificação, sem voltar a arrancar o serviço. */
        fun update(c: Context?) {
            c ?: return
            val n = build(c) ?: return
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, n) }
        }

        fun stop(c: Context) { c.stopService(Intent(c, ReadAloudService::class.java)) }

        fun build(c: Context): Notification? {
            val s = Narrator.state.value ?: return null
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(NotificationChannel(CH, "Leitura em voz alta", NotificationManager.IMPORTANCE_LOW))
            }
            fun pi(action: String, code: Int) = PendingIntent.getService(
                c, code, Intent(c, ReadAloudService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else Notification.Builder(c)
            return b.setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle(s.title)
                .setContentText(if (s.playing) "A ler em voz alta" else "Em pausa")
                .setContentIntent(open)
                .setOngoing(s.playing)
                .addAction(Notification.Action.Builder(null, if (s.playing) "Pausa" else "Continuar", pi("pausa", 1)).build())
                .addAction(Notification.Action.Builder(null, "Parar", pi("parar", 2)).build())
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "pausa" -> Narrator.toggle()
            "parar" -> { Narrator.stop(); stopSelf(); return START_NOT_STICKY }
        }
        val n = build(this)
        if (n == null) { stopSelf(); return START_NOT_STICKY }
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(ID, n)
        return START_NOT_STICKY
    }
}
