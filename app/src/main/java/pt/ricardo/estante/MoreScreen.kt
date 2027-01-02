package pt.ricardo.estante

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MoreScreen(books: List<Book>, prefs: Prefs, onOpen: (String) -> Unit, onReadersChanged: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var coverProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var classifying by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "A importar…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                val text = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
                text?.let { Goodreads.import(it, r.me, prefs.ownedShelf) }
            }
            busy = null
            if (res == null) toast("Este ficheiro não parece ser uma exportação do Goodreads")
            else {
                prefs.lastImport = System.currentTimeMillis(); refresh++
                toast("${res.total} livros lidos: ${res.added} novos, ${res.updated} actualizados")
                Sync.run(ctx)
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Goodreads.export(r.me, prefs.ownedShelf).toByteArray()) }
                }.isSuccess
            }
            toast(if (ok) "Exportado. No Goodreads vai a My Books › Import and export." else "Não consegui escrever o ficheiro")
        }
    }
    fun syncNow() {
        busy = "A sincronizar…"
        scope.launch {
            val out = Sync.run(ctx)
            busy = null; refresh++
            toast(when (out) {
                is Sync.Out.Ok -> "Ligado. ${out.books} livros sincronizados."
                is Sync.Out.Fail -> out.why
                Sync.Out.NoFile -> "Nenhum ficheiro escolhido"
            })
        }
    }
    fun afterPick(uri: android.net.Uri?) {
        if (uri == null) return
        if (!Sync.attach(ctx, uri)) toast("O Android não deixou a app guardar a autorização deste ficheiro. É melhor usar o Google Drive.")
        syncNow()
    }
    val createSync = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { afterPick(it) }
    val openSync = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { afterPick(it) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Mais", style = MaterialTheme.typography.headlineLarge)

        // Quem lê
        SectionTitle("Neste telemóvel lê")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("ricardo", "leonor").forEachIndexed { i, id ->
                SegmentedButton(
                    selected = r.me == id, onClick = { prefs.reader = id; onReadersChanged() },
                    shape = SegmentedButtonDefaults.itemShape(i, 2), label = { Text(prefs.readerName(id)) }
                )
            }
        }
        TextButton(onClick = { renaming = r.me }) { Text("Mudar o nome de ${r.meName}") }

        // Emprestados
        val lent = books.filter { it.loan != null }.sortedBy { it.loan!!.since }
        SectionTitle("Emprestados")
        if (lent.isEmpty()) Text("Todos os livros estão em casa.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        lent.forEach { b ->
            val days = parseDay(b.loan!!.since)?.let { ChronoUnit.DAYS.between(it, LocalDate.now()) } ?: 0
            BookRow(b, onClick = { onOpen(b.id) }) {
                Text("Com ${b.loan.to} há $days dias", style = MaterialTheme.typography.labelMedium,
                    color = if (days > 60) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Sincronização
        SectionTitle("Partilhar com ${r.otherName} e cópia de segurança")
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                key(refresh) {
                    val linked = prefs.syncUri != null
                    val viaDrive = prefs.syncUri == Sync.DRIVE
                    val scriptOk = prefs.scriptUrl.startsWith("https://")
                    Text(
                        when {
                            viaDrive -> "Sincroniza pelo teu Google Drive, no ficheiro Estante - sincronizacao.json, ao abrir, ao sair da app e sempre que actualizas uma leitura. Leva os livros, o progresso, as datas, as notas, as opiniões, as citações e as metas. No telemóvel de ${r.otherName} basta pôr o mesmo URL e a mesma chave do script."
                            linked -> "Ligado a um ficheiro escolhido no telemóvel. Sincroniza sozinho ao abrir e ao sair da app."
                            else -> "Os dois telemóveis ficam iguais através de um ficheiro no teu Google Drive, que também serve de cópia de segurança."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (linked) {
                        val last = prefs.lastSync
                        Text(
                            if (last == 0L) "Ainda não sincronizou" else "Última vez " + DateUtils.getRelativeTimeSpanString(last).toString().lowercase(),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                        )
                        prefs.syncError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
                    }
                    if (!viaDrive) {
                        Button(enabled = scriptOk, onClick = { Sync.useDrive(ctx); refresh++; syncNow() }, modifier = Modifier.padding(top = 12.dp)) {
                            Text("Usar o Google Drive (recomendado)")
                        }
                        if (!scriptOk) Text("Primeiro liga o Drive na secção Livros digitais, aqui em baixo.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (linked) Button(onClick = { syncNow() }) { Text("Sincronizar agora") }
                        if (!viaDrive) OutlinedButton(onClick = { openSync.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) {
                            Text(if (linked) "Mudar de ficheiro" else "Escolher um ficheiro")
                        }
                        else TextButton(onClick = { openSync.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) {
                            Text("Usar outro ficheiro")
                        }
                    }
                }
            }
        }

        // Livros digitais
        SectionTitle("Livros digitais no Google Drive")
        DriveBlock(prefs, onDone = { refresh++ })

        // Goodreads
        SectionTitle("Goodreads")
        Text(
            "Importa a exportação do Goodreads (My Books › Import and export › Export Library) para ${r.meName}. Podes repetir sempre que quiseres. Não duplica livros e não desfaz o que marcaste aqui.",
            style = MaterialTheme.typography.bodyMedium
        )
        val counts = books.groupingBy { it.state(r.me).status }.eachCount()
        Text(
            "Neste telemóvel, para ${r.meName}: ${counts[St.READ] ?: 0} lidos, ${counts[St.READING] ?: 0} a ler, ${counts[St.TO_READ] ?: 0} por ler" +
                (counts[""]?.let { " e $it sem estado" } ?: "") + (counts[St.DROPPED]?.let { ", $it abandonados" } ?: "") + ". Total: ${books.size}.",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)
        )
        if ((counts[St.READ] ?: 0) == 0 && (counts[St.READING] ?: 0) == 0) Text(
            "Ainda não há leituras marcadas. Importa o ficheiro do Goodreads aqui em baixo.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
        )
        key(refresh) {
            if (prefs.lastImport > 0) Text("Última importação " + DateUtils.getRelativeTimeSpanString(prefs.lastImport).toString().lowercase(),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        var shelf by remember { mutableStateOf(prefs.ownedShelf) }
        var shelfEdit by remember { mutableStateOf(false) }
        OutlinedTextField(
            shelf, { shelf = it.trim() }, singleLine = true, readOnly = !shelfEdit,
            trailingIcon = {
                if (!shelfEdit) TextButton(onClick = { shelfEdit = true }) { Text("Alterar") }
                else TextButton(enabled = shelf.isNotBlank(), onClick = { prefs.ownedShelf = shelf; shelfEdit = false; toast("Estante guardada") }) { Text("Guardar") }
            },
            label = { Text("Estante do Goodreads com os livros que tens") }, shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
        )
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { importer.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values", "application/octet-stream", "*/*")) }) { Text("Importar CSV") }
            OutlinedButton(onClick = { exporter.launch("estante-${r.me}-${today()}.csv") }) { Text("Exportar CSV") }
        }

        // Categorias
        SectionTitle("Categorias e etiquetas")
        val others = books.count { it.category == "Outros" && !it.catManual }
        Text(
            "A categoria de um livro digital é a pasta em que está dentro da Books (o número da pasta não conta). Os outros são arrumados sozinhos pelo autor e pelo título. Os que mudares à mão ficam como os deixaste." +
                if (others > 0) " Há $others em Outros. Posso procurá-los no Google Books para os arrumar melhor." else "",
            style = MaterialTheme.typography.bodyMedium
        )
        val job by Categorias.progress.collectAsState()
        job?.let { (done, total) ->
            LinearProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            val st by Categorias.status.collectAsState()
            Text("$st: $done de $total. Continua mesmo que mudes de ecrã.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (others > 0) OutlinedButton(enabled = job == null, onClick = {
                Categorias.start(force = true) { scope.launch { toast("Arrumação terminada. Ficaram ${Library.all.value.count { it.category == "Outros" }} em Outros.") } }
            }) { Text("Arrumar os de Outros") }
            TextButton(onClick = {
                scope.launch {
                    withContext(Dispatchers.Default) {
                        synchronized(Library) { Library.replaceAll(Library.all.value.map { if (it.catManual) it else it.copy(category = "", tags = if (it.tagsManual) it.tags else emptyList()) }) }
                        Classify.classifyMissing()
                    }
                    toast("Arrumação refeita")
                }
            }) { Text("Refazer tudo") }
        }

        // Categorias nossas
        var newCat by remember { mutableStateOf(false) }
        var dropCat by remember { mutableStateOf<String?>(null) }
        var catsVersion by remember { mutableStateOf(0) }
        val extras = remember(books, catsVersion) { Classify.all(prefs).filter { it !in Classify.categories } }
        Text("Categorias criadas por ti", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            extras.forEach { c ->
                val n = books.count { it.category == c }
                androidx.compose.material3.InputChip(
                    selected = false, onClick = {}, label = { Text("$c ($n)") },
                    trailingIcon = {
                        Icon(Icons.Outlined.Close, "Apagar a categoria $c",
                            modifier = Modifier.size(16.dp).clickable { dropCat = c })
                    }
                )
            }
            androidx.compose.material3.AssistChip(onClick = { newCat = true }, label = { Text("+ categoria") })
        }
        if (newCat) NewCategoryDialog(onDismiss = { newCat = false }) { c ->
            prefs.customCategories = prefs.customCategories + c
            newCat = false; catsVersion++
            toast("Categoria $c criada. Escolhe-a na ficha de cada livro.")
        }
        dropCat?.let { c ->
            val n = books.count { it.category == c }
            AlertDialog(
                onDismissRequest = { dropCat = null },
                title = { Text("Apagar a categoria $c?") },
                text = { Text(if (n == 0) "Não há livros nesta categoria." else "Os $n livros que lá estão voltam a ser arrumados sozinhos pela app. Os livros não são apagados.") },
                confirmButton = {
                    TextButton(onClick = {
                        dropCat = null
                        prefs.customCategories = prefs.customCategories - c
                        scope.launch {
                            withContext(Dispatchers.Default) {
                                synchronized(Library) {
                                    Library.replaceAll(Library.all.value.map { if (it.category == c) it.copy(category = "", catManual = false, updated = System.currentTimeMillis()) else it })
                                }
                                Classify.classifyMissing()
                            }
                            catsVersion++; toast("Categoria apagada")
                        }
                    }) { Text("Apagar") }
                },
                dismissButton = { TextButton(onClick = { dropCat = null }) { Text("Cancelar") } }
            )
        }

        // Capas
        SectionTitle("Capas")
        val coverRun by Covers.progress.collectAsState()
        val missing = books.count { it.cover.isBlank() }
        val none = books.count { it.cover == "-" }
        Text(
            when {
                coverRun != null -> Covers.status.value + "…"
                missing > 0 -> "Faltam capas a $missing livros. A app vai buscá-las sozinha quando tiver internet."
                else -> "A app vai buscar sozinha as capas dos livros novos."
            } + if (none > 0 && coverRun == null) " Para $none livros não encontrei capa, por isso usam uma capa desenhada." else "",
            style = MaterialTheme.typography.bodyMedium
        )
        coverRun?.let { (done, total) ->
            LinearProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            Text("$done de $total", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
        if (coverRun == null && (missing > 0 || none > 0)) OutlinedButton(
            onClick = { Covers.start(force = true) { n -> scope.launch { toast("Encontrei $n capas") } } },
            modifier = Modifier.padding(top = 10.dp)
        ) { Text(if (missing > 0) "Procurar agora" else "Tentar outra vez as que faltam") }

        // Sinopses
        SectionTitle("Sinopses")
        val synRun by Sinopses.progress.collectAsState()
        val noSyn = books.count { it.synopsis.isBlank() }
        Text(
            when {
                synRun != null -> Sinopses.status.value + "…"
                noSyn > 0 -> "Faltam sinopses a $noSyn livros. A app procura-as no Google Books e no Open Library, e nos próprios ficheiros dos e-books quando os abres."
                else -> "Todos os livros têm sinopse."
            },
            style = MaterialTheme.typography.bodyMedium
        )
        synRun?.let { (done, total) ->
            LinearProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            Text("$done de $total", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
        if (synRun == null && noSyn > 0) OutlinedButton(
            onClick = { Sinopses.start(force = true) { n -> scope.launch { toast("Encontrei $n sinopses") } } },
            modifier = Modifier.padding(top = 10.dp)
        ) { Text("Procurar agora") }

        // Filmes e séries
        SectionTitle("Filmes e séries")
        val adRun by Adaptacoes.progress.collectAsState()
        val withFilm = books.count { it.adaptations.isNotEmpty() }
        val unchecked = books.count { it.adaptChecked == 0L && it.author.isNotBlank() }
        Text(
            (if (withFilm > 0) "$withFilm livros deram filme ou série. " else "") +
                when {
                    adRun != null -> "A procurar no Wikidata, devagar, para não abusar…"
                    unchecked > 0 -> "Faltam ver $unchecked livros. A app procura-os sozinha no Wikidata."
                    else -> "Já procurei em todos. Volto a ver de seis em seis meses."
                },
            style = MaterialTheme.typography.bodyMedium
        )
        adRun?.let { (done, total) ->
            LinearProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            Text("$done de $total", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }

        // Chave do Google Books
        SectionTitle("Chave do Google Books")
        var bkey by remember { mutableStateOf(prefs.booksKey) }
        var testing by remember { mutableStateOf(false) }
        var keyEdit by remember { mutableStateOf(prefs.booksKey.isBlank()) }
        Text(
            if (prefs.booksKey.isBlank()) "Sem chave, a app partilha com toda a gente um limite muito curto de pedidos ao Google Books. Com uma chave tua (grátis), tens quota própria."
            else if (Net.keyBad) "O Google recusou a chave guardada. Confirma que a copiaste inteira e que a Books API está activada no projecto."
            else "A app usa a tua chave nas procuras de capas e categorias.",
            style = MaterialTheme.typography.bodyMedium
        )
        OutlinedTextField(
            bkey, { bkey = it.trim() }, singleLine = true, readOnly = !keyEdit,
            label = { Text("Chave da API") }, placeholder = { Text("AIza…") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!keyEdit) OutlinedButton(onClick = { keyEdit = true }) { Text("Alterar") }
            if (keyEdit && prefs.booksKey.isNotBlank()) TextButton(onClick = { bkey = prefs.booksKey; keyEdit = false }) { Text("Cancelar") }
            if (keyEdit) OutlinedButton(enabled = !testing && bkey != prefs.booksKey, onClick = {
                testing = true
                scope.launch {
                    val ok = if (bkey.isBlank()) true else withContext(Dispatchers.IO) { Lookup.testKey(bkey) }
                    testing = false
                    when (ok) {
                        null -> toast("Sem internet para testar a chave")
                        false -> toast("O Google não aceitou esta chave")
                        true -> {
                            prefs.booksKey = bkey; Net.setKey(bkey); keyEdit = bkey.isBlank()
                            toast(if (bkey.isBlank()) "Chave removida" else "Chave aceite. Vou retomar as procuras")
                            if (bkey.isNotBlank()) { Categorias.forgetWithoutGoogle(); Covers.forgetWithoutGoogle(); Sinopses.forgetWithoutGoogle() }
                            Categorias.stop(); Covers.stop(); Sinopses.stop(); Categorias.start(); Sinopses.start(); Covers.start()
                        }
                    }
                }
            }) { Text(if (testing) "A testar…" else "Testar e guardar") }
        }

        HorizontalDivider(Modifier.padding(top = 28.dp, bottom = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text("Estante ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(24.dp))
    }

    busy?.let { msg ->
        AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(16.dp)); Text(msg)
            }
        })
    }

    renaming?.let { id ->
        var name by remember { mutableStateOf(prefs.readerName(id)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Nome") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { prefs.setReaderName(id, name.trim()); onReadersChanged(); renaming = null }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun DriveBlock(prefs: Prefs, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val me = LocalReaders.current.me
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var url by remember { mutableStateOf(prefs.scriptUrl) }
    var folder by remember { mutableStateOf(prefs.driveFolder) }
    var key by remember { mutableStateOf(prefs.scriptKey) }
    var scanning by remember { mutableStateOf(false) }
    var showSteps by remember { mutableStateOf(prefs.scriptUrl.isBlank()) }
    var used by remember { mutableStateOf(Shelf.used(ctx)) }
    var removeWhenRead by remember { mutableStateOf(prefs.removeWhenRead) }
    var confirmClear by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(prefs.scriptUrl.isBlank()) }
    var askUnlock by remember { mutableStateOf(false) }

    Text(
        "A app junta à estante os livros da tua pasta Books e das subpastas. Procura-os sozinha quando a abres, " +
            "e o botão em baixo serve para procurar já. Se mudares o nome a um ficheiro, o título acompanha, menos nos que corrigiste à mão. Uma pasta com MP3 é um audiolivro, com o nome da pasta (Autor - Título). Para ler, descarrega uma cópia para o telemóvel, " +
            "que depois podes tirar. O Drive só é lido: nada lá é alterado, movido ou apagado.",
        style = MaterialTheme.typography.bodyMedium
    )
    if (showSteps) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Ligar uma vez (5 minutos, no computador)", style = MaterialTheme.typography.titleSmall)
            listOf(
                "1. Abre script.google.com e cria um projecto novo.",
                "2. Copia o script e cola-o no lugar do código que lá está.",
                "3. Em Definições do projecto, activa \"Mostrar o ficheiro de manifesto appsscript.json\". Abre esse ficheiro e cola o manifesto. É ele que limita o script a só leitura.",
                "4. Escolhe a função autorizar, carrega em Executar e aceita.",
                "5. Implementar › Nova implementação › Aplicação Web. Executar como tu, acesso a qualquer pessoa. Copia o URL e cola-o aqui em baixo.",
                "Se reinstalaste a app, o script já existe: está no teu Drive, em Apps/Estante-app. O URL está em Implementar › Gerir implementações e a chave é o que está entre plicas na linha TOKEN. Põe os dois aqui em baixo e volta tudo."
            ).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(Drive.script(prefs))); toast("Script copiado") }) { Text("Copiar script") }
                OutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(Drive.manifest)); toast("Manifesto copiado") }) { Text("Copiar manifesto") }
            }
        }
    } else TextButton(onClick = { showSteps = true }) { Text("Ver como se liga") }

    // Protegidas: só se mudam depois de carregar em Alterar e confirmar, e só ficam guardadas com Guardar
    val locked = !editing
    OutlinedTextField(
        url, { url = it.trim() }, singleLine = true, shape = RoundedCornerShape(12.dp), readOnly = locked,
        label = { Text("URL da aplicação Web do script") }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
    )
    OutlinedTextField(
        key, { key = it.trim() }, singleLine = true, shape = RoundedCornerShape(12.dp), readOnly = locked,
        label = { Text("Chave do script") },
        supportingText = { Text("No outro telemóvel, põe aqui a mesma chave e o mesmo URL.") },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    )
    OutlinedTextField(
        folder, { folder = it.trim() }, singleLine = true, shape = RoundedCornerShape(12.dp), readOnly = locked,
        label = { Text("Pasta do Drive (id)") },
        supportingText = { Text("Se mudares a pasta, copia o script outra vez.") },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (locked) OutlinedButton(onClick = { askUnlock = true }) { Text("Alterar") }
        else {
            Button(enabled = key.isNotBlank(), onClick = {
                prefs.scriptUrl = url; prefs.scriptKey = key; prefs.driveFolder = folder
                editing = false; toast("Ligação guardada")
                // Numa instalação nova, traz logo do Drive os livros, as leituras, as notas e as opiniões
                if (url.startsWith("https://")) scope.launch {
                    when (val out = Sync.run(ctx)) {
                        is Sync.Out.Ok -> toast("Ligado. ${out.books} livros sincronizados.")
                        is Sync.Out.Fail -> toast(out.why)
                        Sync.Out.NoFile -> {}
                    }
                    onDone()
                }
            }) { Text("Guardar") }
            OutlinedButton(onClick = {
                url = prefs.scriptUrl; key = prefs.scriptKey; folder = prefs.driveFolder; editing = false
            }) { Text("Cancelar") }
        }
        if (locked) TextButton(onClick = {
            clip.setText(androidx.compose.ui.text.AnnotatedString(key)); toast("Chave copiada")
        }) { Text("Copiar chave") }
    }
    if (askUnlock) AlertDialog(
        onDismissRequest = { askUnlock = false },
        title = { Text("Alterar a ligação ao Drive?") },
        text = { Text("Se o URL, a chave ou a pasta ficarem errados, a app deixa de ver os livros do Drive até os corrigires. Os ficheiros no Drive não são tocados.") },
        confirmButton = { TextButton(onClick = { askUnlock = false; editing = true }) { Text("Alterar") } },
        dismissButton = { TextButton(onClick = { askUnlock = false }) { Text("Cancelar") } }
    )
    if (prefs.lastDriveScan > 0) Text("Última vez " + DateUtils.getRelativeTimeSpanString(prefs.lastDriveScan).toString().lowercase(),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(
        enabled = !scanning && !editing && prefs.scriptUrl.startsWith("https://"),
        onClick = {
            scanning = true
            scope.launch {
                try {
                    // Primeiro a cópia do Drive: juntar os ficheiros a uma estante vazia passava por cima das leituras lá guardadas
                    val sync = Sync.run(ctx)
                    if (sync is Sync.Out.Fail && prefs.lastSync == 0L) throw IllegalStateException(sync.why)
                    val files = Drive.list(prefs)
                    val res = Drive.merge(files, me)
                    prefs.lastDriveScan = System.currentTimeMillis()
                    showSteps = false
                    toast("${res.files} ficheiros. ${res.added} livros novos, ${res.joined} juntos a livros que já tinhas, ${res.renamed} nomes e ${res.moved} categorias actualizados.")
                    onDone()
                    Sync.run(ctx)
                } catch (e: Exception) {
                    toast(e.message ?: "Não consegui ler a pasta")
                }
                scanning = false
            }
        },
        modifier = Modifier.padding(top = 8.dp)
    ) {
        if (scanning) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
        Text(if (scanning) "A ler a pasta…" else "Juntar os livros do Drive")
    }

    Text(
        (if (Shelf.onSdCard(ctx)) "Cópias para ler, no cartão SD: " else "Cópias para ler, na memória do telemóvel (sem cartão SD): ") + megas(used),
        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 14.dp)
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Tirar a cópia do telemóvel quando marco um livro como lido", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(checked = removeWhenRead, onCheckedChange = { removeWhenRead = it; prefs.removeWhenRead = it })
    }
    if (used > 0) TextButton(onClick = { confirmClear = true }) { Text("Tirar todas as cópias do telemóvel") }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Tirar todas as cópias?") },
        text = { Text("Apaga só as cópias guardadas neste telemóvel (${megas(used)}). Os ficheiros no Google Drive ficam como estão, e podes voltar a descarregar quando quiseres.") },
        confirmButton = {
            TextButton(onClick = {
                confirmClear = false
                scope.launch {
                    AudioPlayer.stop()
                    withContext(Dispatchers.IO) { Shelf.removeAll(ctx) }
                    used = Shelf.used(ctx); toast("Cópias tiradas do telemóvel")
                }
            }) { Text("Tirar") }
        },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } }
    )
}
