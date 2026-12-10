package pt.ricardo.estante

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BookScreen(id: String, onClose: () -> Unit, onRead: (EFile) -> Unit) {
    val all by Library.all.collectAsState()
    val b = remember(all, id) { all.firstOrNull { it.id == id && !it.deleted } }
    if (b == null) { LaunchedEffect(Unit) { onClose() }; return }
    val r = LocalReaders.current
    val ctx = LocalContext.current
    val toast = LocalToast.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    val s = b.state(r.me)
    val o = b.state(r.other)

    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var lending by remember { mutableStateOf(false) }
    var addingQuote by remember { mutableStateOf(false) }
    var datePick by remember { mutableStateOf<String?>(null) }   // "started" ou "finished"
    var celebrate by remember { mutableStateOf<String?>(null) }

    fun setStatus(st: String) {
        val wasRead = s.status == St.READ
        Library.updateState(b.id, r.me) { cur ->
            when (st) {
                St.READING -> cur.copy(status = st, started = cur.started.ifBlank { today() })
                St.READ -> cur.copy(
                    status = st, finished = if (wasRead) cur.finished else today(),
                    started = cur.started, page = if (b.pages > 0) b.pages else cur.page,
                    readCount = if (wasRead) cur.readCount else cur.readCount + 1
                )
                else -> cur.copy(status = st)
            }
        }
        if (st == St.READ && !wasRead) {
            if (b.files.isNotEmpty() && Prefs(ctx).removeWhenRead) scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Shelf.remove(ctx, b) }
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            val year = LocalDate.now().year
            val n = Insights.year(Library.all.value, r.me, year).books
            val goal = Prefs(ctx).goal(r.me, year)
            celebrate = when {
                goal > 0 && n >= goal && n - 1 < goal -> "Meta de $year cumprida! $n livros."
                goal > 0 -> "Mais um! Vais em $n de $goal em $year."
                else -> "Mais um! É o ${n}.º de $year."
            }
        }
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Mais opções") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Editar dados") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { menu = false; editing = true })
                        DropdownMenuItem(text = { Text("Procurar capa") }, leadingIcon = { Icon(Icons.Outlined.ImageSearch, null) },
                            onClick = {
                                menu = false
                                scope.launch {
                                    val url = Lookup.coverFor(b)
                                    if (url != null) { Library.upsert(b.copy(cover = url)); toast("Capa encontrada") }
                                    else toast("Não encontrei capa para este livro")
                                }
                            })
                        DropdownMenuItem(text = { Text("Tirar da estante") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            onClick = { menu = false; confirmDelete = true })
                    }
                }
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()
            ) {
                // Cabeçalho
                Row {
                    Cover(b, 112.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.title, style = MaterialTheme.typography.headlineSmall)
                        Text(b.author, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp))
                        val facts = listOfNotNull(
                            if (b.pages > 0) "${b.pages} páginas" else null,
                            if (b.year != 0) b.year.toString() else null,
                            b.publisher.ifBlank { null }
                        )
                        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        if (b.isbn.isNotBlank()) Text("ISBN ${b.isbn}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline)
                    }
                }

                AnimatedVisibility(
                    visible = celebrate != null,
                    enter = if (reduced) fadeIn(tween(0)) else fadeIn(tween(250)) + scaleIn(tween(350, easing = Ease.Enter), initialScale = 0.92f) + slideInVertically(tween(350, easing = Ease.Enter)) { -it / 6 },
                    exit = fadeOut(tween(150))
                ) {
                    LaunchedEffect(celebrate) { delay(4500); celebrate = null }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("❦", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(12.dp))
                            Text(celebrate ?: "", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }

                // A minha leitura
                SectionTitle("A leitura de ${r.meName}")
                val statuses = listOf(St.TO_READ, St.READING, St.READ, St.DROPPED)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    statuses.forEachIndexed { i, st ->
                        SegmentedButton(
                            selected = s.status == st, onClick = { setStatus(if (s.status == st) "" else st) },
                            shape = SegmentedButtonDefaults.itemShape(i, statuses.size),
                            icon = {}, label = { Text(St.label(st), maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                if (s.status == St.READ || s.status == St.DROPPED || s.rating > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Stars(s.rating, 28.dp) { v -> Library.updateState(b.id, r.me) { it.copy(rating = v) } }
                    }
                }
                if (s.status == St.READING) ProgressBlock(b, s)
                if (s.status.isNotBlank() && s.status != St.TO_READ) {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { datePick = "started" }) {
                            Text(if (s.started.isBlank()) "Comecei em…" else "Comecei ${ptDate(s.started)}")
                        }
                        if (s.status == St.READ) OutlinedButton(onClick = { datePick = "finished" }) {
                            Text(if (s.finished.isBlank()) "Acabei em…" else "Acabei ${ptDate(s.finished)}")
                        }
                    }
                }
                if (s.readCount > 1) Text("Lido ${s.readCount} vezes", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                if (s.status == St.READ || s.review.isNotBlank()) {
                    DebouncedField(
                        initial = s.review, label = "O que achei", minLines = 2,
                        modifier = Modifier.padding(top = 12.dp)
                    ) { t -> Library.updateState(b.id, r.me) { it.copy(review = t) } }
                }

                // O outro leitor
                if (o.status.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(r.otherName, style = MaterialTheme.typography.titleSmall)
                                StatusPill(o.status)
                                if (o.rating > 0) Stars(o.rating, 14.dp)
                            }
                            if (o.finished.isNotBlank() && o.status == St.READ) Text("Acabou em ${ptDate(o.finished)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (o.status == St.READING && b.pages > 0 && o.page > 0) Text("Vai na página ${o.page} de ${b.pages}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (o.review.isNotBlank()) Text("“${o.review}”", style = MaterialTheme.typography.bodyMedium,
                                fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }

                if (b.files.isNotEmpty()) EbookBlock(b, s, onRead)

                CategoryBlock(b)

                // Em casa
                SectionTitle("Em casa")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Fmt.PAPER, Fmt.EBOOK, Fmt.AUDIO).forEach { f ->
                        FilterChip(selected = b.format == f, onClick = { Library.upsert(b.copy(format = f)) }, label = { Text(Fmt.label(f)) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text("Temos este livro", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = b.owned, onCheckedChange = { Library.upsert(b.copy(owned = it)) })
                }
                if (b.owned && b.format == Fmt.PAPER) {
                    DebouncedField(
                        initial = b.location, label = "Onde está (ex.: sala, estante 2)", singleLine = true,
                        modifier = Modifier.padding(top = 4.dp)
                    ) { t -> Library.get(b.id)?.let { Library.upsert(it.copy(location = t)) } }

                    if (b.loan == null) {
                        OutlinedButton(onClick = { lending = true }, modifier = Modifier.padding(top = 12.dp)) { Text("Emprestar a alguém") }
                    } else {
                        val days = parseDay(b.loan.since)?.let { java.time.temporal.ChronoUnit.DAYS.between(it, LocalDate.now()) } ?: 0
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                        ) {
                            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Emprestado a ${b.loan.to}", style = MaterialTheme.typography.titleSmall)
                                    Text(if (days == 0L) "Desde hoje" else "Há $days dias, desde ${ptDate(b.loan.since)}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { Library.upsert(b.copy(loan = null)); toast("De volta à estante") }) { Text("Devolvido") }
                            }
                        }
                    }
                }

                // Citações e notas
                SectionTitle("Citações")
                b.quotes.forEach { q ->
                    Row(Modifier.padding(vertical = 6.dp)) {
                        Box(Modifier.width(3.dp).height(40.dp).background(MaterialTheme.colorScheme.secondary))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(q.text, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
                            if (q.page > 0) Text("p. ${q.page}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { Library.upsert(b.copy(quotes = b.quotes - q)) }) {
                            Icon(Icons.Outlined.Delete, "Apagar citação", tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                TextButton(onClick = { addingQuote = true }) {
                    Icon(Icons.Outlined.FormatQuote, null); Spacer(Modifier.width(6.dp)); Text("Guardar uma citação")
                }
                DebouncedField(
                    initial = b.notes, label = "Notas", minLines = 2, modifier = Modifier.padding(top = 8.dp)
                ) { t -> Library.get(b.id)?.let { Library.upsert(it.copy(notes = t)) } }

                if (b.shelves.isNotEmpty()) {
                    SectionTitle("Estantes do Goodreads")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        b.shelves.forEach { Text("#$it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }

    // ---------- Diálogos ----------

    datePick?.let { which ->
        val initial = parseDay(if (which == "started") s.started else s.finished) ?: LocalDate.now()
        val st = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { datePick = null },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { ms ->
                        val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        Library.updateState(b.id, r.me) { if (which == "started") it.copy(started = d) else it.copy(finished = d) }
                    }
                    datePick = null
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { datePick = null }) { Text("Cancelar") } }
        ) { DatePicker(st) }
    }

    if (lending) {
        var who by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { lending = false },
            title = { Text("Emprestar") },
            text = { OutlinedTextField(who, { who = it }, label = { Text("A quem?") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = who.isNotBlank(), onClick = {
                    Library.upsert(b.copy(loan = Loan(who.trim(), today()))); lending = false
                }) { Text("Emprestar") }
            },
            dismissButton = { TextButton(onClick = { lending = false }) { Text("Cancelar") } }
        )
    }

    if (addingQuote) {
        var text by remember { mutableStateOf("") }
        var page by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingQuote = false },
            title = { Text("Citação") },
            text = {
                Column {
                    OutlinedTextField(text, { text = it }, label = { Text("Texto") }, minLines = 3)
                    OutlinedTextField(page, { page = it.filter(Char::isDigit) }, label = { Text("Página (opcional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    Library.upsert(b.copy(quotes = b.quotes + Quote(System.currentTimeMillis(), text.trim(), page.toIntOrNull() ?: 0)))
                    addingQuote = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { addingQuote = false }) { Text("Cancelar") } }
        )
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Tirar da estante?") },
        text = { Text("“${b.title}” deixa de aparecer na app, também no telemóvel de ${r.otherName} depois de sincronizar.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; Library.delete(b.id); onClose() }) { Text("Tirar") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } }
    )

    if (editing) EditBookDialog(b, onDone = { editing = false })
}

@Composable
private fun ProgressBlock(b: Book, s: RState) {
    val r = LocalReaders.current
    var page by remember(b.id) { mutableStateOf(s.page.toFloat()) }
    Column(Modifier.padding(top = 12.dp)) {
        if (b.pages > 0) {
            val pct = (page / b.pages * 100).toInt()
            Text("Página ${page.toInt()} de ${b.pages} · $pct%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = page.coerceIn(0f, b.pages.toFloat()), onValueChange = { page = it },
                onValueChangeFinished = { Library.updateState(b.id, r.me) { it.copy(page = page.toInt()) } },
                valueRange = 0f..b.pages.toFloat()
            )
        } else {
            Text("Sem número de páginas. Acrescenta-o em Editar dados para seguires o progresso.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Campo de texto que guarda sozinho, meio segundo depois de se parar de escrever. */
@Composable
fun DebouncedField(
    initial: String, label: String, modifier: Modifier = Modifier,
    singleLine: Boolean = false, minLines: Int = 1, onSave: (String) -> Unit
) {
    var t by remember(initial.isEmpty()) { mutableStateOf(initial) }
    var dirty by remember { mutableStateOf(false) }
    LaunchedEffect(t, dirty) {
        if (!dirty) return@LaunchedEffect
        delay(600)
        onSave(t.trim()); dirty = false
    }
    OutlinedTextField(
        value = t, onValueChange = { t = it; dirty = true }, label = { Text(label) },
        singleLine = singleLine, minLines = minLines, shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun EditBookDialog(b: Book, onDone: () -> Unit) {
    var title by remember { mutableStateOf(b.title) }
    var author by remember { mutableStateOf(b.author) }
    var pages by remember { mutableStateOf(if (b.pages > 0) b.pages.toString() else "") }
    var year by remember { mutableStateOf(if (b.year != 0) b.year.toString() else "") }
    var isbn by remember { mutableStateOf(b.isbn13.ifBlank { b.isbn10 }) }
    var publisher by remember { mutableStateOf(b.publisher) }
    var cover by remember { mutableStateOf(b.cover) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Editar dados") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Título") })
                OutlinedTextField(author, { author = it }, label = { Text("Autor") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pages, { pages = it.filter(Char::isDigit) }, label = { Text("Páginas") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(year, { year = it.filter { c -> c.isDigit() || c == '-' } }, label = { Text("Ano") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(isbn, { isbn = it }, label = { Text("ISBN") }, singleLine = true)
                OutlinedTextField(publisher, { publisher = it }, label = { Text("Editora") }, singleLine = true)
                OutlinedTextField(cover, { cover = it }, label = { Text("Endereço da capa (opcional)") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(enabled = title.isNotBlank(), onClick = {
                val clean = Lookup.cleanIsbn(isbn)
                Library.upsert(
                    b.copy(
                        title = title.trim(), author = author.trim(), pages = pages.toIntOrNull() ?: 0,
                        year = year.toIntOrNull() ?: 0, publisher = publisher.trim(), cover = cover.trim(),
                        isbn13 = if (clean.length == 13) clean else b.isbn13.takeIf { clean.isBlank() } ?: "",
                        isbn10 = if (clean.length == 10) clean else b.isbn10.takeIf { clean.isBlank() } ?: ""
                    )
                )
                onDone()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } }
    )
}

@Composable
private fun EbookBlock(b: Book, s: RState, onRead: (EFile) -> Unit) {
    val ctx = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(ctx) }
    val best = Shelf.best(b) ?: return
    var progress by remember { mutableStateOf<Float?>(null) }
    var version by remember { mutableStateOf(0) }
    val local = remember(b.files, version, progress) { Shelf.has(ctx, best) }
    val used = remember(b.files, version, progress) { Shelf.bytesFor(ctx, b) }

    SectionTitle("Livro digital")
    when {
        !Shelf.canRead(best) -> Text(
            "Está no Drive em ${best.ext.uppercase()}, um formato que a Estante ainda não abre.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        progress != null -> Column {
            androidx.compose.material3.LinearProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
            Text("A descarregar… ${((progress ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
        local -> Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onRead(best) }) {
                Text(if (s.pct in 1..99) "Continuar (${s.pct}%)" else "Ler")
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                scope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Shelf.remove(ctx, b) }
                    version++
                    toast("Saiu do telemóvel. O original continua no Drive.")
                }
            }) { Text("Tirar do telemóvel · ${megas(used)}") }
        }
        else -> Button(onClick = {
            progress = 0f
            scope.launch {
                try {
                    Drive.download(prefs, best, Shelf.file(ctx, best)) { p -> scope.launch { progress = p } }
                    progress = null; version++
                    onRead(best)
                } catch (e: Exception) {
                    progress = null
                    toast(e.message ?: "Não consegui descarregar")
                }
            }
        }) { Text("Descarregar e ler · ${megas(best.size)}") }
    }
    // PDF → EPUB: letra ajustável e leitura em voz alta
    if (best.ext == "pdf" && local && b.files.none { it.ext == "epub" }) {
        var conv by remember { mutableStateOf<Float?>(null) }
        var convMsg by remember { mutableStateOf("") }
        // O ecrã fica ligado enquanto converte (o reconhecimento de texto pode demorar alguns minutos)
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.DisposableEffect(conv != null) {
            view.keepScreenOn = conv != null
            onDispose { view.keepScreenOn = false }
        }
        if (conv != null) Column(Modifier.padding(top = 10.dp)) {
            androidx.compose.material3.LinearProgressIndicator(progress = { conv ?: 0f }, modifier = Modifier.fillMaxWidth())
            Text(if ((conv ?: 0f) < 1f) "$convMsg… ${((conv ?: 0f) * 100).toInt()}%" else "A guardar no Drive…",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Text("Deixa a app aberta nesta ficha até acabar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else OutlinedButton(onClick = {
            conv = 0f
            scope.launch {
                val tmp = java.io.File(Shelf.root(ctx), "${best.id}_convertido.epub")
                try {
                    val rep = PdfConvert.convert(ctx, Shelf.file(ctx, best), tmp, b.title, b.author) { p, m -> scope.launch { conv = p; convMsg = m } }
                    val n = rep.chapters
                    val name = best.name.substringBeforeLast('.') + ".epub"
                    val (id, onDrive) = try { Drive.upload(prefs, tmp, name) to true } catch (e: Exception) {
                        toast(e.message ?: "Não consegui guardar no Drive"); ("local_" + best.id) to false
                    }
                    val ef = EFile(id, name, tmp.length(), "epub", if (onDrive) "Convertidos pela Estante" else "Só neste telemóvel")
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        Shelf.file(ctx, ef).parentFile?.mkdirs(); tmp.renameTo(Shelf.file(ctx, ef))
                    }
                    Library.get(b.id)?.let { Library.upsert(it.copy(files = it.files + ef)) }
                    toast("Convertido em $n capítulos" + (if (rep.ocrPages > 0) ", ${rep.ocrPages} páginas por reconhecimento de texto" else "") + if (onDrive) " e guardado no Drive, em Estante - convertidos." else ".")
                } catch (e: Throwable) {
                    tmp.delete()
                    toast(if (e is Exception && e.message != null) e.message!! else "Não consegui converter este PDF (pode estar protegido com palavra-passe)")
                }
                conv = null; version++
            }
        }, modifier = Modifier.padding(top = 10.dp)) { Text("Converter para EPUB") }
        Text("O EPUB deixa mudar o tamanho da letra e ouvir em voz alta. Se o PDF for digitalizado, o texto é reconhecido no próprio telemóvel. Imagens e tabelas perdem-se. O PDF original fica como está.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
    Text(
        (if (Shelf.onSdCard(ctx)) "A cópia para ler fica no cartão SD. " else "Não encontrei cartão SD, por isso a cópia fica na memória do telemóvel. ") +
            "O ficheiro original no Drive nunca é alterado nem apagado.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
    )
    if (b.files.size > 1) Text(
        "No Drive: " + b.files.joinToString(" · ") { it.ext.uppercase() + " " + megas(it.size) },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 4.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryBlock(b: Book) {
    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    SectionTitle("Categoria e etiquetas")
    Box {
        OutlinedButton(onClick = { menu = true }) { Text(b.category.ifBlank { "Escolher categoria" }) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Classify.categories.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c, color = if (c == b.category) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    onClick = { menu = false; Library.upsert(b.copy(category = c, catManual = true)) }
                )
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
        b.tags.forEach { t ->
            androidx.compose.material3.InputChip(
                selected = false, onClick = {},
                label = { Text("#$t") },
                trailingIcon = {
                    Icon(androidx.compose.material.icons.Icons.Outlined.Close, "Tirar #$t",
                        modifier = Modifier.size(16.dp).clickable { Library.upsert(b.copy(tags = b.tags - t, catManual = true)) })
                }
            )
        }
        androidx.compose.material3.AssistChip(onClick = { adding = true }, label = { Text("+ etiqueta") })
    }
    if (adding) {
        var v by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Nova etiqueta") },
            text = { OutlinedTextField(v, { v = it.removePrefix("#") }, prefix = { Text("#") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = v.isNotBlank(), onClick = {
                    val t = v.trim().lowercase().replace(Regex("\\s+"), "")
                    if (t.isNotBlank()) Library.upsert(b.copy(tags = (b.tags + t).distinct(), catManual = true))
                    adding = false
                }) { Text("Juntar") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } }
        )
    }
}
