package pt.ricardo.estante

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Normalizer

private enum class Filter(val label: String) {
    ALL("Todos"), TO_READ("Por ler"), READING("A ler"), READ("Lidos"), LENT("Emprestados"), OTHER("Lidos pela outra pessoa")
}

private enum class Sort(val label: String) {
    RECENT("Acrescentados há menos tempo"), TITLE("Título"), AUTHOR("Autor"),
    WAITING("À espera há mais tempo"), RATING("Nota"), FINISHED("Lidos há menos tempo")
}

private fun fold(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(books: List<Book>, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val r = LocalReaders.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var sort by rememberSaveable { mutableStateOf(Sort.RECENT) }
    var formatF by rememberSaveable { mutableStateOf("") }   // "", "papel" ou "digital"
    var category by rememberSaveable { mutableStateOf("") }
    var sortMenu by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var grid by remember { mutableStateOf(prefs.gridView) }
    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val cols = ((widthDp - 28) / 112).coerceIn(3, 6)
    val list = rememberLazyListState()

    val shown = remember(books, query, filter, sort, formatF, category, r) {
        val q = fold(query.trim())
        val tagQ = q.startsWith("#")
        books.asSequence()
            .filter { b ->
                when {
                    q.isBlank() -> true
                    tagQ -> b.tags.any { fold(it).startsWith(q.drop(1)) }
                    else -> fold(b.title).contains(q) || fold(b.author).contains(q) || b.isbn13 == q || fold(b.location).contains(q) ||
                        b.tags.any { fold(it) == q }
                }
            }
            .filter { b ->
                when (formatF) {
                    "papel" -> b.format == Fmt.PAPER && b.owned
                    "digital" -> b.format != Fmt.PAPER || b.files.isNotEmpty()
                    else -> true
                }
            }
            .filter { b -> category.isBlank() || b.category == category }
            .filter { b ->
                val s = b.state(r.me).status
                when (filter) {
                    Filter.ALL -> true
                    Filter.TO_READ -> s == St.TO_READ
                    Filter.READING -> s == St.READING
                    Filter.READ -> s == St.READ
                    Filter.LENT -> b.loan != null
                    Filter.OTHER -> b.state(r.other).status == St.READ
                }
            }
            .let { seq ->
                when (sort) {
                    Sort.RECENT -> seq.sortedByDescending { it.added }
                    Sort.TITLE -> seq.sortedBy { fold(it.title) }
                    Sort.AUTHOR -> seq.sortedBy { fold(it.author.substringAfterLast(' ')) }
                    Sort.WAITING -> seq.sortedBy { if (it.state(r.me).status == St.TO_READ) it.added.ifBlank { "9" } else "9999" }
                    Sort.RATING -> seq.sortedByDescending { it.state(r.me).rating }
                    Sort.FINISHED -> seq.sortedByDescending { it.state(r.me).finished }
                }
            }
            .toList()
    }
    val expanded by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Estante", style = MaterialTheme.typography.headlineLarge)
                            val paper = books.count { it.owned && it.format == Fmt.PAPER }
                            Text(
                                "${books.size} livros, $paper em papel cá em casa",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { grid = !grid; prefs.gridView = grid }) {
                            Icon(if (grid) Icons.Outlined.ViewList else Icons.Outlined.GridView, if (grid) "Ver em lista" else "Ver capas")
                        }
                        Box {
                            IconButton(onClick = { sortMenu = true }) { Icon(Icons.Outlined.SwapVert, "Ordenar") }
                            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                Sort.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(s.label, color = if (s == sort) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { sort = s; sortMenu = false }
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("Título, autor, sítio ou #etiqueta") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Limpar") } },
                        singleLine = true, shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, end = 8.dp)
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 12.dp)
                ) {
                    item {
                        FilterChip(selected = formatF == "papel", onClick = { formatF = if (formatF == "papel") "" else "papel" }, label = { Text("Só em papel") })
                    }
                    item {
                        FilterChip(selected = formatF == "digital", onClick = { formatF = if (formatF == "digital") "" else "digital" }, label = { Text("Só digitais") })
                    }
                    items(Filter.entries.toList()) { f ->
                        val label = if (f == Filter.OTHER) "Lidos por ${r.otherName}" else f.label
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(label) })
                    }
                }
            }
            item {
                val counts = books.groupingBy { it.category.ifBlank { "Outros" } }.eachCount().entries.sortedByDescending { it.value }
                if (counts.size > 1) LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    item {
                        androidx.compose.material3.SuggestionChip(onClick = { category = "" },
                            label = { Text("Todas as categorias") },
                            colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(
                                containerColor = if (category.isBlank()) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background))
                    }
                    items(counts.toList()) { (c, n) ->
                        androidx.compose.material3.SuggestionChip(onClick = { category = if (category == c) "" else c },
                            label = { Text("$c · $n") },
                            colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(
                                containerColor = if (category == c) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background))
                    }
                }
            }
            if (shown.isEmpty()) item {
                if (books.isEmpty()) EmptyNote(
                    "A estante está vazia",
                    "Carrega em Acrescentar para ler o código de barras de um livro, ou importa a tua biblioteca do Goodreads em Mais."
                ) else EmptyNote("Nada por aqui", "Nenhum livro corresponde a esta procura.")
            }
            if (grid) {
                items(shown.chunked(cols), key = { row -> row.first().id }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).animateItem(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { b -> CoverCell(b, Modifier.weight(1f)) { onOpen(b.id) } }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else items(shown, key = { it.id }) { b ->
                BookRow(b, onClick = { onOpen(b.id) }, modifier = Modifier.animateItem())
            }
        }
        ExtendedFloatingActionButton(
            onClick = onAdd, expanded = expanded,
            icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Acrescentar") },
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
        )
    }
}

@Composable
fun BookRow(b: Book, onClick: () -> Unit, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    val r = LocalReaders.current
    val s = b.state(r.me)
    val o = b.state(r.other)
    androidx.compose.material3.Surface(onClick = onClick, color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(b, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(b.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(s.status)
                    if (s.rating > 0) Stars(s.rating, 12.dp)
                    if (b.loan != null) Text("Com ${b.loan.to}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    else if (o.status == St.READ && s.status != St.READ) Text("${r.otherName} já leu", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (b.format != Fmt.PAPER) Text(Fmt.label(b.format), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                }
                if (b.tags.isNotEmpty()) Text(
                    b.tags.take(3).joinToString("  ") { "#$it" }, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
                extra?.invoke()
            }
        }
    }
}

/** Uma capa na vista de estante, com o título por baixo e o estado de leitura num pontinho. */
@Composable
fun CoverCell(b: Book, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val r = LocalReaders.current
    val s = b.state(r.me).status
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val w = maxWidth
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)) {
            Box {
                Cover(b, w)
                val dot = when (s) {
                    St.READ -> MaterialTheme.colorScheme.primary
                    St.READING -> MaterialTheme.colorScheme.secondary
                    else -> null
                }
                if (dot != null) Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(dot).border(1.5.dp, MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape)
                )
                if (b.files.isNotEmpty() || b.format != Fmt.PAPER) Text(
                    if (b.format == Fmt.AUDIO) "ÁUDIO" else "DIGITAL",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                        .clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            Text(b.title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}
