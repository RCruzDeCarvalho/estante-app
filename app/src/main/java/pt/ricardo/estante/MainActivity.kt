package pt.ricardo.estante

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Quem está a usar este telemóvel e como se chamam os dois leitores. */
data class Readers(val me: String, val other: String, val meName: String, val otherName: String)

val LocalReaders = staticCompositionLocalOf { Readers("ricardo", "leonor", "Ricardo", "Leonor") }
val LocalToast = staticCompositionLocalOf<(String) -> Unit> { {} }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Capas: guardadas nos ficheiros da app (o Android não as apaga para libertar espaço, ao contrário da cache),
        // sem prazo de validade, e mantêm-se quando a app é actualizada. Só desaparecem se a app for desinstalada.
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(applicationContext)
                .diskCache { coil.disk.DiskCache.Builder().directory(filesDir.resolve("capas_guardadas")).maxSizeBytes(400L * 1024 * 1024).build() }
                .respectCacheHeaders(false)
                .crossfade(true)
                .build()
        )
        Library.load(this)
        Covers.init(this)
        Categorias.init(this)
        Sinopses.init(this)
        enableEdgeToEdge()
        setContent { EstanteTheme { App() } }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            // Primeiro sincroniza, depois procura livros novos e nomes mudados na pasta do Drive
            if (Sync.run(applicationContext) !is Sync.Out.Fail) Drive.autoScan(applicationContext)
        }
    }

    override fun onPause() {
        super.onPause()
        Sync.soon(applicationContext, 0)   // fora do ecrã: sair da app não pode interromper a gravação
    }
}

private enum class Tab(val label: String) { SHELF("Estante"), READING("A ler"), NUMBERS("Números"), MORE("Mais") }

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var readerVersion by remember { mutableIntStateOf(0) }
    val readers = remember(readerVersion) {
        Readers(prefs.reader, prefs.otherReader, prefs.readerName(prefs.reader), prefs.readerName(prefs.otherReader))
    }
    val all by Library.all.collectAsState()
    val books = remember(all) { all.filter { !it.deleted } }
    var tab by rememberSaveable { mutableStateOf(Tab.SHELF) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var reading by rememberSaveable { mutableStateOf<String?>(null) }   // "livro|ficheiro"
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val toast: (String) -> Unit = { msg -> scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(msg) } }
    val reduced = rememberReducedMotion()

    // Livros novos (importados, do Drive ou acrescentados à mão) ganham categoria e hashtags
    androidx.compose.runtime.LaunchedEffect(all.size) {
        // Uma vez só: as capas marcadas como "não há" nas versões 1.2 e 1.3 voltam a ser procuradas
        val mp = ctx.getSharedPreferences("definicoes", android.content.Context.MODE_PRIVATE)
        if (mp.getInt("migracao", 0) < 14) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                synchronized(Library) { Library.replaceAll(Library.all.value.map { if (it.cover == "-") it.copy(cover = "") else it }) }
            }
            mp.edit().putInt("migracao", 14).apply()
        }
        if (mp.getInt("migracao", 0) < 18) {
            val me = prefs.reader
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                synchronized(Library) {
                    val now = System.currentTimeMillis()
                    Library.replaceAll(Library.all.value.map { b ->
                        val digital = b.files.isNotEmpty() || b.format != Fmt.PAPER
                        if (!b.deleted && digital && b.state(me).status.isBlank())
                            b.copy(states = b.states + (me to b.state(me).copy(status = St.TO_READ, updated = now)))
                        else b
                    })
                }
            }
            mp.edit().putInt("migracao", 18).apply()
        }
        if (mp.getInt("migracao", 0) < 37) {
            // A procura de filmes e séries melhorou (volumes, séries, trilogias): volta a ver os que ficaram sem nada
            synchronized(Library) {
                Library.replaceAll(Library.all.value.map { if (it.adaptations.isEmpty() && it.adaptChecked > 0) it.copy(adaptChecked = 0) else it })
            }
            mp.edit().putInt("migracao", 37).apply()
        }
        if (mp.getInt("migracao", 0) < 41) {
            // A sincronização por um ficheiro escolhido no telemóvel perdia a autorização: passa a ir pelo Drive
            val pr = Prefs(ctx)
            if (pr.syncUri != null && pr.syncUri != Sync.DRIVE && pr.scriptUrl.startsWith("https://")) { pr.syncUri = Sync.DRIVE; pr.syncError = null }
            mp.edit().putInt("migracao", 41).apply()
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Classify.classifyMissing() }
        Net.setKey(prefs.booksKey)
        CoverPhotos.uploadPending(ctx)   // capas tiradas sem internet ou antes de ligar o Drive
        Categorias.start()   // livros em Outros, em segundo plano
        Sinopses.start()     // sinopses que faltam
        Adaptacoes.start()   // filmes e séries (Wikidata, devagar)
        Covers.start()       // capas que faltam, em segundo plano (as duas partilham o ritmo dos pedidos)
    }

    // Mensagens das conversões em segundo plano
    androidx.compose.runtime.LaunchedEffect(Unit) {
        Converter.finished.collect { m -> if (m != null) { toast(m); Converter.finished.value = null } }
    }

    // Livros novos e nomes mudados que a procura automática encontrou no Drive
    androidx.compose.runtime.LaunchedEffect(Unit) {
        Drive.news.collect { m -> if (m != null) { toast(m); Drive.news.value = null } }
    }

    // Avisos do leitor de audiolivros e dos downloads
    androidx.compose.runtime.LaunchedEffect(Unit) {
        AudioPlayer.message.collect { m -> if (m != null) { toast(m); AudioPlayer.message.value = null } }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        AudioStore.message.collect { m -> if (m != null) { toast(m); AudioStore.message.value = null } }
    }

    // No menu de raiz, a seta para trás leva primeiro à Estante e depois pergunta se é para sair
    var confirmExit by remember { mutableStateOf(false) }
    BackHandler(enabled = open == null && reading == null) {
        if (tab != Tab.SHELF) tab = Tab.SHELF else confirmExit = true
    }
    if (confirmExit) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Sair da Estante?") },
        text = {
            Text(
                if (Converter.job.value != null || Narrator.state.value != null || AudioPlayer.state.value != null)
                    "A conversão, a leitura em voz alta ou o audiolivro continuam em segundo plano."
                else "Até à próxima leitura."
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmExit = false; (ctx as? android.app.Activity)?.finish() }) { Text("Sair") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmExit = false }) { Text("Ficar") } }
    )

    BackHandler(enabled = open != null && reading == null) { open = null }
    BackHandler(enabled = reading != null) { reading = null }
    val openReader: (String, EFile) -> Unit = { bookId, f -> reading = "$bookId|${f.id}" }

    CompositionLocalProvider(LocalReaders provides readers, LocalToast provides toast) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t, onClick = { tab = t },
                                icon = {
                                    Icon(
                                        when (t) {
                                            Tab.SHELF -> Icons.Outlined.LocalLibrary
                                            Tab.READING -> Icons.Outlined.AutoStories
                                            Tab.NUMBERS -> Icons.Outlined.Insights
                                            Tab.MORE -> Icons.Outlined.Tune
                                        }, null
                                    )
                                },
                                label = { Text(t.label) }
                            )
                        }
                    }
                }
            ) { pad ->
                // Trocar de separador acontece muitas vezes: só um fade curto
                AnimatedContent(
                    targetState = tab, label = "tab",
                    transitionSpec = { fadeIn(tween(if (reduced) 0 else 140)) togetherWith fadeOut(tween(if (reduced) 0 else 90)) },
                    modifier = Modifier.padding(pad)
                ) { t ->
                    when (t) {
                        Tab.SHELF -> LibraryScreen(books, onOpen = { open = it }, onAdd = { adding = true })
                        Tab.READING -> ReadingScreen(books, onOpen = { open = it }, onRead = openReader)
                        Tab.NUMBERS -> StatsScreen(books, onOpen = { open = it })
                        Tab.MORE -> MoreScreen(books, prefs, onOpen = { open = it }, onReadersChanged = { readerVersion++ })
                    }
                }
            }

            // Ficha do livro: entra da direita, como uma página que se vira
            AnimatedVisibility(
                visible = open != null,
                enter = if (reduced) fadeIn(tween(0)) else slideInHorizontally(tween(300, easing = Ease.Enter)) { it / 3 } + fadeIn(tween(200)),
                exit = if (reduced) fadeOut(tween(0)) else slideOutHorizontally(tween(180, easing = Ease.Exit)) { it / 4 } + fadeOut(tween(150))
            ) {
                val id = remember { mutableStateOf(open) }
                if (open != null) id.value = open
                id.value?.let { bid -> BookScreen(bid, onClose = { open = null }, onRead = { f -> openReader(bid, f) }) }
            }

            reading?.let { key ->
                val bid = key.substringBefore('|'); val fid = key.substringAfter('|')
                val f = Library.get(bid)?.files?.firstOrNull { it.id == fid }
                if (f == null) reading = null
                else if (f.isAudio) AudioScreen(bid, onClose = { reading = null })
                else androidx.compose.runtime.key(key) { ReaderScreen(bid, f, onClose = { reading = null }) }
            }

            FinishDialog()

            if (adding) AddBookSheet(
                onDismiss = { adding = false },
                onAdded = { adding = false; open = it }
            )

            // Por cima de tudo, para as mensagens também aparecerem na ficha do livro
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (open == null) 80.dp else 8.dp))
        }
    }
}
