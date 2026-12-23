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
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.animation.animateContentSize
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
    var goTo by remember { mutableStateOf<Quote?>(null) }
    var dropQuote by remember { mutableStateOf<Quote?>(null) }
    var fetching by remember { mutableStateOf<Float?>(null) }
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
                AudioPlayer.stopIf(b.id)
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

                SynopsisBlock(b)
                AdaptationsBlock(b)

                // A minha leitura
                SectionTitle("A leitura de ${r.meName}")
                val statuses = listOf(St.TO_READ, St.READING, St.READ, St.DROPPED)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    statuses.forEachIndexed { i, st ->
                        SegmentedButton(
                            selected = s.status == st, onClick = { setStatus(if (s.status == st) "" else st) },
                            shape = SegmentedButtonDefaults.itemShape(i, statuses.size),
                            icon = {}, label = { Text(if (st == St.DROPPED) "Desisti" else St.label(st), maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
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

                if (b.hasAudio) AudioBlock(b, s, onRead)
                else if (b.files.isNotEmpty()) EbookBlock(b, s, onRead)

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
                if (b.quotes.isEmpty()) Text(
                    "Para guardar uma passagem enquanto lês, carrega no texto até o seleccionar e toca em Guardar citação.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                b.quotes.sortedWith(compareBy({ if (it.located) it.pct else 1000 }, { it.t })).forEach { q ->
                    QuoteRow(b, q, onGo = { goTo = q }, onDelete = { dropQuote = q })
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

    // Ir para a citação no livro: abre já se estiver no telemóvel; senão pergunta e descarrega
    goTo?.let { q ->
        val f = b.files.firstOrNull { it.id == q.file }
        when {
            f == null -> { LaunchedEffect(q) { toast("O ficheiro onde guardaste esta citação já não está na estante"); goTo = null } }
            Shelf.has(ctx, f) -> LaunchedEffect(q) { ReaderJump.pending = b.id to q; goTo = null; onRead(f) }
            fetching != null -> AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("A descarregar o livro") }, text = {
                Column {
                    androidx.compose.material3.LinearProgressIndicator(progress = { fetching ?: 0f }, modifier = Modifier.fillMaxWidth())
                    Text("${((fetching ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            })
            else -> AlertDialog(
                onDismissRequest = { goTo = null },
                title = { Text("O livro não está no telemóvel") },
                text = { Text("Para ir a esta citação é preciso descarregar o livro do Drive (${megas(f.size)}). O original no Drive não é tocado.") },
                confirmButton = {
                    TextButton(onClick = {
                        if (!online(ctx)) { toast("Sem internet. Só dá para descarregar quando houver rede."); goTo = null; return@TextButton }
                        fetching = 0f
                        scope.launch {
                            try {
                                Drive.download(Prefs(ctx), f, Shelf.file(ctx, f)) { p -> scope.launch { fetching = p } }
                                fetching = null
                                ReaderJump.pending = b.id to q; goTo = null; onRead(f)
                            } catch (e: Exception) {
                                fetching = null; goTo = null
                                toast(if (!online(ctx)) "A ligação caiu. Tenta outra vez quando houver rede." else e.message ?: "Não consegui descarregar")
                            }
                        }
                    }) { Text("Descarregar e abrir") }
                },
                dismissButton = { TextButton(onClick = { goTo = null }) { Text("Agora não") } }
            )
        }
    }
    dropQuote?.let { q ->
        AlertDialog(
            onDismissRequest = { dropQuote = null },
            title = { Text("Apagar esta citação?") },
            text = { Text("“${q.text.take(160)}${if (q.text.length > 160) "…" else ""}”", fontStyle = FontStyle.Italic) },
            confirmButton = {
                TextButton(onClick = {
                    synchronized(Library) { Library.get(b.id)?.let { cur -> Library.upsert(cur.copy(quotes = cur.quotes.filter { it.t != q.t || it.text != q.text })) } }
                    dropQuote = null
                }) { Text("Apagar") }
            },
            dismissButton = { TextButton(onClick = { dropQuote = null }) { Text("Cancelar") } }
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
    var synopsis by remember { mutableStateOf(b.synopsis) }
    val ctx = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var shotUri by remember { mutableStateOf<android.net.Uri?>(null) }
    fun useImage(u: android.net.Uri) {
        scope.launch {
            runCatching { CoverPhotos.save(ctx, u) }
                .onSuccess { cover = it }
                .onFailure { toast(it.message ?: "Não consegui usar a imagem") }
        }
    }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture()
    ) { ok -> shotUri?.let { if (ok) useImage(it) } }
    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { u -> u?.let { useImage(it) } }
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
                OutlinedTextField(synopsis, { synopsis = it }, label = { Text("Sinopse") }, minLines = 3, maxLines = 8)
                Text("Capa", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cover(b.copy(cover = cover), 56.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = {
                            val f = CoverPhotos.cameraFile(ctx)
                            val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fotos", f)
                            shotUri = u
                            runCatching { camera.launch(u) }.onFailure { toast("Não encontrei a câmara") }
                        }) { Text("Fotografar") }
                        OutlinedButton(onClick = {
                            gallery.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text("Escolher imagem") }
                    }
                }
                if (CoverPhotos.isOurs(cover)) Text(
                    if (b.hasAudio) "Imagem tua, guardada no Drive." else "Fotografia tua. Uma cópia fica guardada no Drive, na pasta Apps/Estante-app/Estante - capas.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                ) else OutlinedTextField(cover.takeIf { it != "-" } ?: "", { cover = it }, label = { Text("Ou endereço da capa na internet") }, singleLine = true)
                if (cover.isNotBlank() && cover != "-") TextButton(onClick = { cover = "" }) { Text("Tirar esta capa") }
            }
        },
        confirmButton = {
            Button(enabled = title.isNotBlank(), onClick = {
                val clean = Lookup.cleanIsbn(isbn)
                // Se o título ou o autor mudaram e a categoria não foi escolhida à mão, volta a arrumar
                val renamed = title.trim() != b.title || author.trim() != b.author
                val re = if (renamed && !b.catManual) Classify.classify(b.copy(title = title.trim(), author = author.trim())) else null
                Library.upsert(
                    b.copy(
                        category = re?.category ?: b.category,
                        tags = re?.takeIf { !b.tagsManual }?.let { (it.tags + b.tags).distinct().take(5) } ?: b.tags,
                        titleManual = b.titleManual || title.trim() != b.title,
                        authorManual = b.authorManual || author.trim() != b.author,
                        title = title.trim(), author = author.trim(), pages = pages.toIntOrNull() ?: 0, synopsis = synopsis.trim(),
                        year = year.toIntOrNull() ?: 0, publisher = publisher.trim(), cover = cover.trim().ifBlank { if (b.cover == "-") "-" else "" },
                        isbn13 = if (clean.length == 13) clean else b.isbn13.takeIf { clean.isBlank() } ?: "",
                        isbn10 = if (clean.length == 10) clean else b.isbn10.takeIf { clean.isBlank() } ?: ""
                    )
                )
                if (cover.startsWith("local:")) CoverPhotos.uploadPending(ctx)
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
    // PDF → EPUB: letra ajustável e leitura em voz alta. Corre em segundo plano (Converter).
    if (best.ext == "pdf" && local && b.files.none { it.ext == "epub" }) {
        val job by Converter.job.collectAsState()
        val mine = job?.bookId == b.id
        val already = remember(b.files, job) { PdfConvert.pagesDone(ctx, best.id) }
        val notif = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { Converter.start(ctx, b.id) }
        if (mine) Column(Modifier.padding(top = 10.dp)) {
            val j = job!!
            androidx.compose.material3.LinearProgressIndicator(progress = { j.frac }, modifier = Modifier.fillMaxWidth())
            Text("${j.msg}… ${(j.frac * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Text("Podes sair da app ou desligar o ecrã. A conversão continua e avisa numa notificação quando acabar.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else OutlinedButton(
            enabled = job == null,
            onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else Converter.start(ctx, b.id)
            },
            modifier = Modifier.padding(top = 10.dp)
        ) {
            Text(when {
                job != null -> "A converter outro livro…"
                already > 0 -> "Continuar a conversão ($already páginas feitas)"
                else -> "Converter para EPUB"
            })
        }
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
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var newCat by remember { mutableStateOf(false) }
    SectionTitle("Categoria e etiquetas")
    Box {
        OutlinedButton(onClick = { menu = true }) { Text(b.category.ifBlank { "Escolher categoria" }) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Classify.all(prefs).forEach { c ->
                DropdownMenuItem(
                    text = { Text(c, color = if (c == b.category) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    onClick = { menu = false; Library.upsert(b.copy(category = c, catManual = true)) }
                )
            }
            HorizontalDivider()
            // Desfaz a escolha à mão: a categoria volta a ser a pasta do livro na Books
            val folder = Classify.folderCategory(b)
            if (b.catManual && folder != null) DropdownMenuItem(
                text = { Text("Seguir a pasta do Drive ($folder)") },
                onClick = { menu = false; Library.upsert(b.copy(category = folder, catManual = false)) }
            )
            DropdownMenuItem(text = { Text("Nova categoria…") }, onClick = { menu = false; newCat = true })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
        b.tags.forEach { t ->
            androidx.compose.material3.InputChip(
                selected = false, onClick = {},
                label = { Text("#$t") },
                trailingIcon = {
                    Icon(androidx.compose.material.icons.Icons.Outlined.Close, "Tirar #$t",
                        modifier = Modifier.size(16.dp).clickable { Library.upsert(b.copy(tags = b.tags - t, tagsManual = true)) })
                }
            )
        }
        androidx.compose.material3.AssistChip(onClick = { adding = true }, label = { Text("+ etiqueta") })
    }
    if (newCat) NewCategoryDialog(onDismiss = { newCat = false }) { c ->
        prefs.customCategories = prefs.customCategories + c
        Library.upsert(b.copy(category = c, catManual = true))
        newCat = false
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
                    if (t.isNotBlank()) Library.upsert(b.copy(tags = (b.tags + t).distinct(), tagsManual = true))
                    adding = false
                }) { Text("Juntar") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } }
        )
    }
}


/** Pede o nome de uma categoria nova. Se já existir (sem contar acentos e maiúsculas), usa essa. */
@Composable
fun NewCategoryDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    val ctx = LocalContext.current
    var v by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nova categoria") },
        text = { OutlinedTextField(v, { v = it }, singleLine = true, placeholder = { Text("Ex.: Livros de Natal") }) },
        confirmButton = {
            TextButton(enabled = v.isNotBlank(), onClick = {
                val name = v.trim().replace(Regex("\\s+"), " ").replaceFirstChar { it.uppercase() }
                val same = Classify.all(Prefs(ctx)).firstOrNull { Classify.fold(it) == Classify.fold(name) }
                onCreate(same ?: name)
            }) { Text("Criar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}


/** Sinopse do livro, dobrada em poucas linhas até se tocar em Ler mais. */
@Composable
private fun SynopsisBlock(b: Book) {
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var open by remember(b.id) { mutableStateOf(false) }
    var searching by remember(b.id) { mutableStateOf(false) }
    SectionTitle("Sinopse")
    if (b.synopsis.isNotBlank()) {
        Text(
            b.synopsis, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = androidx.compose.ui.unit.TextUnit(22f, androidx.compose.ui.unit.TextUnitType.Sp)),
            maxLines = if (open) Int.MAX_VALUE else 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.animateContentSize().clickable { open = !open }
        )
        if (b.synopsis.length > 320) TextButton(onClick = { open = !open }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text(if (open) "Ler menos" else "Ler mais")
        }
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Ainda sem sinopse. A app vai procurá-la sozinha.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(enabled = !searching, onClick = {
            searching = true
            scope.launch {
                val e = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { Net.enrich(b, kotlinx.coroutines.flow.MutableStateFlow(""), wantDesc = true) }.getOrNull()
                }
                searching = false
                val d = e?.desc.orEmpty()
                if (d.isNotBlank()) synchronized(Library) {
                    Library.get(b.id)?.let { cur -> if (cur.synopsis.isBlank()) Library.upsert(cur.copy(synopsis = d)) }
                }
                toast(when { e == null -> "Sem internet"; d.isBlank() -> "Não encontrei sinopse. Podes escrevê-la em Editar dados."; else -> "Sinopse encontrada" })
            }
        }) { Text(if (searching) "A procurar…" else "Procurar agora") }
    }
}


/** Há rede neste momento? */
fun online(c: android.content.Context): Boolean {
    val cm = c.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/** Texto para partilhar uma citação, sempre com o livro e o autor. */
fun quoteShareText(b: Book, q: Quote): String = buildString {
    append("“").append(q.text.trim()).append("”\n\n— ")
    if (b.author.isNotBlank()) append(Insights.firstAuthor(b.author)).append(", ")
    append(b.title)
    if (q.page > 0 && !q.located) append(", p. ").append(q.page)
}

@Composable
private fun QuoteRow(b: Book, q: Quote, onGo: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.padding(vertical = 6.dp)) {
        Box(Modifier.width(3.dp).height(40.dp).background(MaterialTheme.colorScheme.secondary))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).then(if (q.located) Modifier.clickable(onClick = onGo) else Modifier)) {
            Text(q.text, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
            val where = when {
                q.located && q.pct >= 0 -> "a ${q.pct}% do livro · tocar para ir lá"
                q.located -> "tocar para ir lá no livro"
                q.page > 0 -> "p. ${q.page}"
                else -> ""
            }
            if (where.isNotBlank()) Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
        Column {
            IconButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, quoteShareText(b, q))
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Citação de ${b.title}")
                }
                ctx.startActivity(android.content.Intent.createChooser(send, "Partilhar citação"))
            }) { Icon(Icons.Outlined.Share, "Partilhar citação", tint = MaterialTheme.colorScheme.outline) }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, "Apagar citação", tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}


/** Filmes e séries baseados no livro. Só aparece quando há alguma, ou enquanto ainda não se procurou. */
@Composable
private fun AdaptationsBlock(b: Book) {
    val ctx = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var searching by remember(b.id) { mutableStateOf(false) }
    SectionTitle("No cinema e na televisão")
    fun search() {
        searching = true
        scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Adaptacoes.check(b) }
            searching = false
            toast(when { r == null -> "Sem resposta do Wikidata. Tenta mais tarde."; r.isEmpty() -> "Ainda não há filmes nem séries"; else -> "Encontrei ${r.size}" })
        }
    }
    if (b.adaptations.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        val day = if (b.adaptChecked > 0) java.time.Instant.ofEpochMilli(b.adaptChecked).atZone(java.time.ZoneId.systemDefault()).toLocalDate() else null
        Text(
            if (day == null) "Ainda não procurei se este livro deu filme ou série."
            else "Sem filmes nem séries conhecidos. Última procura a ${day.dayOfMonth}/${day.monthValue}/${day.year}. A app volta a ver de seis em seis meses.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        TextButton(enabled = !searching, onClick = { search() }) {
            Text(if (searching) "A procurar…" else if (day == null) "Procurar" else "Procurar outra vez")
        }
    }
    b.adaptations.forEach { a ->
        val open = a.imdb.isNotBlank()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().then(if (open) Modifier.clickable {
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.imdb.com/title/${a.imdb}/"))) }
            } else Modifier).padding(vertical = 8.dp)
        ) {
            Text("🎬", modifier = Modifier.padding(end = 12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, style = MaterialTheme.typography.bodyLarge)
                Text(listOfNotNull(a.kind.ifBlank { null }, if (a.year > 0) a.year.toString() else null).joinToString(" · ") +
                    if (open) " · ver no IMDb" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (b.adaptations.isNotEmpty()) TextButton(enabled = !searching, onClick = { search() }) {
        Text(if (searching) "A procurar…" else "Procurar novidades")
    }
}
