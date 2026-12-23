package pt.ricardo.estante

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Composable
fun ReadingScreen(books: List<Book>, onOpen: (String) -> Unit, onRead: (String, EFile) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val r = LocalReaders.current
    val toast = LocalToast.current
    val haptic = LocalHapticFeedback.current
    val reduced = rememberReducedMotion()
    val reading = remember(books, r) { books.filter { it.state(r.me).status == St.READING }.sortedByDescending { it.state(r.me).updated } }
    var length by rememberSaveable { mutableStateOf(Insights.Length.ANY) }
    var paperOnly by rememberSaveable { mutableStateOf(true) }
    var seed by rememberSaveable { mutableIntStateOf(LocalDate.now().dayOfYear) }
    val picks = remember(books, r, length, paperOnly, seed) {
        Insights.suggest(books, r.me, r.other, r.otherName, length, paperOnly, seed)
    }
    var pageFor by remember { mutableStateOf<Book?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp)) {
        item {
            Text("A ler", style = MaterialTheme.typography.headlineLarge)
            Text(
                when (reading.size) { 0 -> "Nenhum livro aberto de momento"; 1 -> "Um livro aberto"; else -> "${reading.size} livros abertos ao mesmo tempo" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
        }
        if (reading.isEmpty() && books.none { it.state(r.me).status == St.READ }) item {
            EmptyNote(
                "Ainda não há leituras",
                "Para trazer os livros que já leste e os que estás a ler, vai a Mais › Goodreads › Importar CSV e escolhe o ficheiro exportado do Goodreads."
            )
        }
        items(reading, key = { it.id }) { b ->
            val s = b.state(r.me)
            PressCard(onClick = { onOpen(b.id) }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(b, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(b.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Spacer(Modifier.height(8.dp))
                        if (b.pages > 0 || s.pct > 0) {
                            val f = if (s.pct > 0) s.pct / 100f else (s.page.toFloat() / b.pages).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { f }, modifier = Modifier.fillMaxWidth().height(6.dp),
                                color = MaterialTheme.colorScheme.secondary, trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                drawStopIndicator = {}
                            )
                            val since = parseDay(s.started)?.let { ChronoUnit.DAYS.between(it, LocalDate.now()) }
                            Text(
                                (if (s.pct > 0) "${s.pct}%" else "p. ${s.page} de ${b.pages}") + (since?.let { if (it > 0) " · há $it dias" else " · desde hoje" } ?: ""),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                    val ef = Shelf.best(b)?.takeIf { it.isAudio || (Shelf.canRead(it) && Shelf.has(ctx, it)) }
                    if (ef != null) TextButton(onClick = { onRead(b.id, ef) }) { Text(if (ef.isAudio) "Ouvir" else "Ler") }
                    else TextButton(onClick = { pageFor = b }) { Text("Página") }
                }
            }
        }

        item {
            SectionTitle("Próxima leitura")
            Text(
                "Sugestões tiradas do que tens por ler, com mais peso para o que espera há muito, para os autores de que gostas e para o que ${r.otherName} adorou.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                item { FilterChip(selected = paperOnly, onClick = { paperOnly = !paperOnly }, label = { Text("Em papel, cá em casa") }) }
                items(Insights.Length.entries.toList()) { l ->
                    FilterChip(selected = length == l, onClick = { length = l }, label = { Text(l.label) })
                }
            }
        }
        item {
            AnimatedContent(
                targetState = picks, label = "picks",
                transitionSpec = {
                    if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (fadeIn(tween(220, delayMillis = 60)) + slideInVertically(tween(260, easing = Ease.Enter)) { it / 20 }) togetherWith fadeOut(tween(120))
                }
            ) { list ->
                Column {
                    if (list.isEmpty()) EmptyNote("Sem sugestões", "Não há livros por ler com estes filtros. Experimenta tirar algum.")
                    list.forEach { p ->
                        PressCard(onClick = { onOpen(p.book.id) }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            Row(Modifier.padding(14.dp)) {
                                Cover(p.book, 64.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(p.book.author + if (p.book.pages > 0) " · ${p.book.pages} p." else "",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    p.reasons.take(3).forEach {
                                        Text("· $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            Library.updateState(p.book.id, r.me) { it.copy(status = St.READING, started = today(), page = 0) }
                                            toast("Boa leitura!")
                                        },
                                        modifier = Modifier.padding(top = 8.dp)
                                    ) { Text("Começar a ler") }
                                }
                            }
                        }
                    }
                }
            }
            OutlinedButton(onClick = { seed++ }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Casino, null); Spacer(Modifier.width(8.dp)); Text("Outras sugestões")
            }
        }
    }

    pageFor?.let { b ->
        var v by remember { mutableStateOf(b.state(r.me).page.takeIf { it > 0 }?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { pageFor = null },
            title = { Text("Em que página vais?") },
            text = {
                OutlinedTextField(
                    v, { v = it.filter(Char::isDigit) }, singleLine = true, shape = RoundedCornerShape(12.dp),
                    suffix = { if (b.pages > 0) Text("de ${b.pages}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = v.toIntOrNull() ?: 0
                    Library.updateState(b.id, r.me) { it.copy(page = p) }
                    if (b.pages > 0 && p >= b.pages) toast("Chegaste ao fim! Marca-o como lido na ficha.")
                    pageFor = null
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { pageFor = null }) { Text("Cancelar") } }
        )
    }
}
