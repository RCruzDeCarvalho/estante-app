package pt.ricardo.estante

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

private enum class Mode { MENU, SEARCH, MANUAL, PREVIEW }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddBookSheet(onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by remember { mutableStateOf(Mode.MENU) }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Found>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Found?>(null) }
    var status by remember { mutableStateOf(St.TO_READ) }

    fun save(f: Found) {
        val existing = Library.all.value.firstOrNull { b ->
            !b.deleted && ((f.isbn13.isNotBlank() && b.isbn13 == f.isbn13) || normKey(b.title, b.author) == normKey(f.title, f.author))
        }
        if (existing != null) {
            toast("Já estava na estante")
            onAdded(existing.id); return
        }
        val b = f.toBook().let { if (status.isNotBlank()) it.copy(states = mapOf(r.me to RState(status = status, started = if (status == St.READING) today() else "", updated = System.currentTimeMillis()))) else it }
        Library.upsert(b)
        onAdded(b.id)
    }

    fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A)
            .enableAutoZoom()
            .build()
        scope.launch {
            val raw = try { GmsBarcodeScanning.getClient(ctx, opts).startScan().await().rawValue } catch (_: Exception) { null }
                ?: return@launch
            if (!Lookup.isIsbn(raw)) { toast("Esse código não parece ser de um livro"); return@launch }
            val isbn = Lookup.cleanIsbn(raw)
            Library.all.value.firstOrNull { !it.deleted && (it.isbn13 == isbn || it.isbn10 == isbn) }?.let {
                toast("Já está na estante"); onAdded(it.id); return@launch
            }
            busy = true
            val f = Lookup.byIsbn(isbn)
            busy = false
            if (f == null) {
                toast("Não encontrei este ISBN. Escreve os dados à mão.")
                preview = Found("", "", isbn13 = if (isbn.length == 13) isbn else "", isbn10 = if (isbn.length == 10) isbn else "")
                mode = Mode.MANUAL
            } else { preview = f; mode = Mode.PREVIEW }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            when (mode) {
                Mode.MENU -> {
                    Text("Acrescentar um livro", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(16.dp))
                    BigOption(Icons.Outlined.QrCodeScanner, "Ler o código de barras", "Aponta a câmara à contracapa") { scan() }
                    BigOption(Icons.Outlined.Search, "Procurar pelo título", "Título, autor ou ISBN") { mode = Mode.SEARCH }
                    BigOption(Icons.Outlined.EditNote, "Escrever à mão", "Para livros que não aparecem em lado nenhum") {
                        preview = Found("", ""); mode = Mode.MANUAL
                    }
                    if (busy) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp)); Text("À procura do livro…")
                    }
                }

                Mode.SEARCH -> {
                    Text("Procurar", style = MaterialTheme.typography.headlineSmall)
                    fun go() {
                        if (query.isBlank()) return
                        busy = true; searched = true
                        scope.launch { results = Lookup.search(query.trim()); busy = false }
                    }
                    OutlinedTextField(
                        query, { query = it }, placeholder = { Text("Ex.: Saramago Memorial") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { go() }),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    )
                    if (busy) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else if (searched && results.isEmpty()) Text("Não encontrei nada. Experimenta outras palavras, ou escreve à mão.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
                    LazyColumn(Modifier.heightIn(max = 460.dp).padding(top = 8.dp)) {
                        items(results) { f ->
                            ListItem(
                                headlineContent = { Text(f.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(listOfNotNull(f.author.ifBlank { null }, if (f.year > 0) f.year.toString() else null, f.publisher.ifBlank { null }).joinToString(" · "), maxLines = 1) },
                                leadingContent = { Cover(f.toBook(), 40.dp) },
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                modifier = Modifier.clickable { preview = f; mode = Mode.PREVIEW }
                            )
                        }
                    }
                    TextButton(onClick = { mode = Mode.MENU }) { Text("Voltar") }
                }

                Mode.PREVIEW, Mode.MANUAL -> {
                    val f0 = preview ?: Found("", "")
                    var title by remember(f0) { mutableStateOf(f0.title) }
                    var author by remember(f0) { mutableStateOf(f0.author) }
                    var pages by remember(f0) { mutableStateOf(if (f0.pages > 0) f0.pages.toString() else "") }
                    Text(if (mode == Mode.PREVIEW) "Encontrei este" else "Dados do livro", style = MaterialTheme.typography.headlineSmall)
                    Row(Modifier.padding(top = 12.dp)) {
                        Cover(f0.copy(title = title.ifBlank { "?" }, author = author).toBook(), 72.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                            OutlinedTextField(author, { author = it }, label = { Text("Autor") }, singleLine = true)
                            OutlinedTextField(pages, { pages = it.filter(Char::isDigit) }, label = { Text("Páginas") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        }
                    }
                    Text("Para ${r.meName}:", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(St.TO_READ, St.READING, St.READ).forEach { st ->
                            FilterChip(selected = status == st, onClick = { status = st }, label = { Text(St.label(st)) })
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                        OutlinedButton(onClick = { mode = Mode.MENU }) { Text("Voltar") }
                        Button(enabled = title.isNotBlank(), onClick = {
                            save(f0.copy(title = title.trim(), author = author.trim(), pages = pages.toIntOrNull() ?: 0))
                        }) { Text("Pôr na estante") }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigOption(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    PressCard(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(10.dp).size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
