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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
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

/** Escolhas de um menu, guardadas como texto para sobreviverem a rodar o ecrã. */
private fun String.picks() = split('|').filter { it.isNotBlank() }.toSet()
private fun Set<String>.joined() = joinToString("|")

/**
 * Botão que abre um menu de caixas de escolha. Nada escolhido = todos.
 * O menu fica aberto enquanto se marcam opções, para se poder escolher várias de seguida.
 */
@Composable
private fun PickMenu(
    title: String, options: List<Pair<String, String>>, picked: Set<String>,
    onChange: (Set<String>) -> Unit, modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        val label = when (picked.size) {
            0 -> title
            1 -> options.firstOrNull { it.first in picked }?.second?.substringBefore(" · ") ?: title
            else -> "$title · ${picked.size}"
        }
        FilterChip(
            selected = picked.isNotEmpty(), onClick = { open = true },
            label = { Text(label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, null) },
            modifier = Modifier.fillMaxWidth()
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 460.dp)) {
            options.forEach { (id, text) ->
                val on = id in picked
                DropdownMenuItem(
                    text = { Text(text) },
                    leadingIcon = { androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null) },
                    onClick = { onChange(if (on) picked - id else picked + id) }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (picked.isEmpty()) "Fechar" else "Limpar escolhas", color = MaterialTheme.colorScheme.primary) },
                onClick = { if (picked.isEmpty()) open = false else onChange(emptySet()) }
            )
        }
    }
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
    var sort by rememberSaveable { mutableStateOf(Sort.RECENT) }
    // Três menus de escolha múltipla. Dentro de cada um basta uma escolha bater certo; entre eles têm de bater todos.
    var formatS by rememberSaveable { mutableStateOf("") }
    var readS by rememberSaveable { mutableStateOf("") }
    var catS by rememberSaveable { mutableStateOf("") }
    val formats = formatS.picks(); val reads = readS.picks(); val cats = catS.picks()
    var sortMenu by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var grid by remember { mutableStateOf(prefs.gridView) }
    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val cols = ((widthDp - 28) / 112).coerceIn(3, 6)
    val list = rememberLazyListState()

    val shown = remember(books, query, sort, formatS, readS, catS, r) {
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
                formats.isEmpty() || formats.any { f ->
                    when (f) {
                        "papel" -> b.format == Fmt.PAPER && b.owned
                        "ebook" -> b.format == Fmt.EBOOK || (b.files.isNotEmpty() && !b.hasAudio)
                        "audio" -> b.format == Fmt.AUDIO || b.hasAudio
                        else -> false
                    }
                }
            }
            .filter { b -> cats.isEmpty() || b.category.ifBlank { "Outros" } in cats }
            .filter { b ->
                val s = b.state(r.me).status
                reads.isEmpty() || reads.any { f ->
                    when (f) {
                        "lent" -> b.loan != null
                        "other" -> b.state(r.other).status == St.READ
                        "none" -> s.isBlank()
                        "film" -> b.adaptations.isNotEmpty()
                        else -> s == f
                    }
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
                val catCounts = books.groupingBy { it.category.ifBlank { "Outros" } }.eachCount()
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PickMenu(
                        "Formato",
                        listOf("papel" to "Em papel", "ebook" to "E-books", "audio" to "Audiolivros"),
                        formats, { formatS = it.joined() }, Modifier.weight(1f)
                    )
                    PickMenu(
                        "Leitura",
                        listOf(
                            St.TO_READ to "Por ler", St.READING to "A ler", St.READ to "Lidos", St.DROPPED to "Desisti",
                            "none" to "Sem estado", "lent" to "Emprestados", "other" to "Lidos por ${r.otherName}",
                            "film" to "Com filme ou série"
                        ),
                        reads, { readS = it.joined() }, Modifier.weight(1f)
                    )
                    PickMenu(
                        "Categoria",
                        catCounts.entries.sortedByDescending { it.value }.map { (c, n) -> c to "$c · $n" },
                        cats, { catS = it.joined() }, Modifier.weight(1.1f)
                    )
                }
                val any = formats.isNotEmpty() || reads.isNotEmpty() || cats.isNotEmpty() || query.isNotBlank()
                if (any) Text(
                    "${shown.size} livros",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 22.dp, bottom = 4.dp)
                )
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
                    if (b.format == Fmt.AUDIO || b.hasAudio) "ÁUDIO" else "DIGITAL",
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
