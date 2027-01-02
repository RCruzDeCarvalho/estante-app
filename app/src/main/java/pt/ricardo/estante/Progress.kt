package pt.ricardo.estante

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Contas do progresso: a página e a percentagem andam sempre a par. */
object Progress {
    fun percent(pages: Int, s: RState): Int = when {
        s.pct > 0 -> s.pct.coerceAtMost(100)
        pages > 0 -> (s.page * 100L / pages).toInt().coerceIn(0, 100)
        else -> 0
    }

    fun atPage(s: RState, page: Int, pages: Int): RState {
        val p = if (pages > 0) page.coerceIn(0, pages) else page.coerceAtLeast(0)
        return s.copy(page = p, pct = if (pages > 0) (p * 100L / pages).toInt() else 0)
    }

    fun atPercent(s: RState, pct: Int, pages: Int): RState {
        val v = pct.coerceIn(0, 100)
        return s.copy(pct = v, page = if (pages > 0) (pages.toLong() * v / 100).toInt() else 0)
    }

    fun label(pages: Int, s: RState): String {
        val pct = percent(pages, s)
        return when {
            pages > 0 -> "Página ${s.page.coerceAtMost(pages)} de $pages · $pct%"
            pct > 0 -> "$pct%"
            s.page > 0 -> "Página ${s.page}"
            else -> "Ainda sem progresso"
        }
    }

    /** O livro acabado, com a data em que se acabou. */
    fun finish(s: RState, pages: Int, day: String): RState = s.copy(
        status = St.READ, finished = day, readCount = s.readCount + 1,
        page = if (pages > 0) pages else s.page, pct = 100
    )
}

/** Acabar um livro: marcar, tirar a cópia do telemóvel e pedir data, nota e opinião. */
object Finish {
    data class Ask(val bookId: String, val headline: String? = null)

    /** Livro à espera da janela de fim de leitura (ver FinishDialog). */
    val ask = MutableStateFlow<Ask?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Marca como lido e devolve a frase de festejo. */
    fun mark(ctx: Context, id: String, reader: String, day: String = today()): String {
        val app = ctx.applicationContext
        val b = Library.get(id) ?: return ""
        AudioPlayer.stopIf(id)      // antes de marcar, porque ao parar ainda guarda a posição
        Library.updateState(id, reader) { Progress.finish(it, b.pages, day) }
        if (b.files.isNotEmpty() && Prefs(app).removeWhenRead) scope.launch { Shelf.remove(app, b) }
        val year = parseDay(day)?.year ?: LocalDate.now().year
        val n = Insights.year(Library.all.value, reader, year).books
        val goal = Prefs(app).goal(reader, year)
        return when {
            goal > 0 && n == goal -> "Meta de $year cumprida! $n livros."
            goal > 0 -> "Mais um! Vais em $n de $goal em $year."
            else -> "Mais um! É o $n.º de $year."
        }
    }
}

/** Em que ponto vai a leitura: por página ou por percentagem. */
@Composable
fun ProgressDialog(b: Book, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val s = b.state(r.me)
    var byPage by rememberSaveable(b.id) { mutableStateOf(b.pages > 0 || (s.page > 0 && s.pct == 0) || b.format == Fmt.PAPER) }
    var page by rememberSaveable(b.id) { mutableStateOf(s.page.takeIf { it > 0 }?.toString() ?: "") }
    var total by rememberSaveable(b.id) { mutableStateOf(b.pages.takeIf { it > 0 }?.toString() ?: "") }
    var pct by rememberSaveable(b.id) { mutableStateOf(Progress.percent(b.pages, s).takeIf { it > 0 }?.toString() ?: "") }
    val p = page.toIntOrNull(); val t = total.toIntOrNull() ?: 0; val v = pct.toIntOrNull()
    val tooFar = if (byPage) p != null && t > 0 && p > t else v != null && v > 100
    val ok = !tooFar && (if (byPage) p != null else v != null)
    val digits = KeyboardOptions(keyboardType = KeyboardType.Number)

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Em que ponto vais?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = byPage, onClick = { byPage = true }, label = { Text("Página") })
                    FilterChip(selected = !byPage, onClick = { byPage = false }, label = { Text("Percentagem") })
                }
                if (byPage) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(page, { page = it.filter(Char::isDigit).take(5) }, label = { Text("Página") }, singleLine = true,
                        isError = tooFar, shape = RoundedCornerShape(12.dp), keyboardOptions = digits, modifier = Modifier.weight(1f))
                    OutlinedTextField(total, { total = it.filter(Char::isDigit).take(5) }, label = { Text("De quantas") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp), keyboardOptions = digits, modifier = Modifier.weight(1f))
                } else OutlinedTextField(pct, { pct = it.filter(Char::isDigit).take(3) }, label = { Text("Já li") }, suffix = { Text("%") }, singleLine = true,
                    isError = tooFar, shape = RoundedCornerShape(12.dp), keyboardOptions = digits, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                val hint = when {
                    tooFar && byPage -> "O livro só tem $t páginas. Se a tua edição tem mais, corrige o total."
                    tooFar -> "A percentagem vai até 100."
                    byPage && t == 0 -> "Com o total de páginas, a app mostra também a percentagem."
                    else -> null
                }
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                    color = if (tooFar) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                val pages = if (byPage) t else b.pages
                if (pages != b.pages) synchronized(Library) { Library.get(b.id)?.let { Library.upsert(it.copy(pages = pages)) } }
                Library.updateState(b.id, r.me) { cur ->
                    val n = if (byPage) Progress.atPage(cur, p ?: 0, pages) else Progress.atPercent(cur, v ?: 0, pages)
                    n.copy(started = n.started.ifBlank { today() })
                }
                Sync.soon(ctx)
                onDone()
                if (Library.get(b.id)?.state(r.me)?.pct == 100) Finish.ask.value = Finish.Ask(b.id)
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } }
    )
}

/**
 * Fim da leitura: data, classificação e opinião. Se o livro ainda não está como lido (chegou aos 100 %),
 * só fica marcado ao confirmar.
 */
@Composable
fun FinishDialog() {
    val ask by Finish.ask.collectAsState()
    val a = ask ?: return
    val b = Library.get(a.bookId) ?: return
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val toast = LocalToast.current
    val s = b.state(r.me)
    key(a.bookId) {
        val done = remember { s.status == St.READ }
        var day by rememberSaveable { mutableStateOf(if (done) s.finished.ifBlank { today() } else today()) }
        var rating by rememberSaveable { mutableIntStateOf(s.rating) }
        var review by rememberSaveable { mutableStateOf(s.review) }
        var picking by remember { mutableStateOf(false) }
        fun close() { Finish.ask.value = null }

        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(if (done) "Acabaste o livro" else "Já acabaste o livro?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(b.title, style = MaterialTheme.typography.titleMedium)
                    a.headline?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.padding(top = 12.dp)) { Text("Acabei em ${ptDate(day)}") }
                    Stars(rating, 28.dp) { rating = it }
                    OutlinedTextField(review, { review = it }, label = { Text("O que achei") }, minLines = 3, maxLines = 6,
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val msg = if (done) "Guardado" else Finish.mark(ctx, b.id, r.me, day)
                    Library.updateState(b.id, r.me) { it.copy(finished = day, rating = rating, review = review.trim()) }
                    Sync.soon(ctx)
                    close()
                    toast(msg)
                }) { Text(if (done) "Guardar" else "Marcar como lido") }
            },
            dismissButton = { TextButton(onClick = { close() }) { Text(if (done) "Agora não" else "Ainda não") } }
        )
        if (picking) DayPicker(day, onDismiss = { picking = false }) { day = it; picking = false }
    }
}

/** Calendário. Recebe e devolve yyyy-MM-dd. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPicker(initial: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val start = parseDay(initial) ?: LocalDate.now()
    val st = rememberDatePickerState(initialSelectedDateMillis = start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val ms = st.selectedDateMillis
                if (ms == null) onDismiss() else onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    ) { DatePicker(st) }
}
