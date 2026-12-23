package pt.ricardo.estante

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Forward30
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun clock(ms: Int): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Leitor de audiolivros. Fechar o ecrã não pára o som: pára-se aqui, na notificação ou nos auscultadores. */
@Composable
fun AudioScreen(bookId: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val r = LocalReaders.current
    val all by Library.all.collectAsState()
    val b = remember(all, bookId) { all.firstOrNull { it.id == bookId && !it.deleted } }
    if (b == null) { LaunchedEffect(Unit) { onClose() }; return }
    val st by AudioPlayer.state.collectAsState()
    val s = st?.takeIf { it.bookId == bookId }
    val files = remember(b.files) { b.files.filter { it.isAudio } }
    val titles = remember(files) { Audiobooks.trackTitles(files) }
    val saved = remember(b, r.me) { Audiobooks.position(files, b.state(r.me).epos) }
    // Só começa a tocar sozinho ao ser aberto pela pessoa, não quando o Android repõe o ecrã mais tarde
    var opened by rememberSaveable(bookId) { mutableStateOf(false) }

    fun play() {
        val cur = b.state(r.me).status
        if (cur != St.READING && cur != St.READ) Library.updateState(b.id, r.me) { it.copy(status = St.READING, started = it.started.ifBlank { today() }) }
        AudioPlayer.open(ctx, Library.get(b.id) ?: b, r.me, true)
    }
    LaunchedEffect(bookId) { if (!opened) { opened = true; play() } }

    val track = s?.track ?: saved.first
    var drag by remember(track) { mutableStateOf<Float?>(null) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
                    Spacer(Modifier.weight(1f))
                    if (s != null) TextButton(onClick = { AudioPlayer.stop(); onClose() }) { Text("Parar") }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Cover(b, 168.dp)
                    Text(b.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
                    if (b.author.isNotBlank()) Text(b.author, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Text(
                        (titles.getOrNull(track) ?: "") + if (files.size > 1) " · ${track + 1} de ${files.size}" else "",
                        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp)
                    )
                    val dur = s?.duration ?: 0
                    val pos = s?.pos ?: saved.second
                    Slider(
                        value = drag ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                        onValueChange = { drag = it },
                        onValueChangeFinished = { drag?.let { AudioPlayer.seek((it * dur).toInt()) }; drag = null },
                        enabled = dur > 0
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(clock(drag?.let { (it * dur).toInt() } ?: pos), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(if (dur > 0) clock(dur) else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = { AudioPlayer.go(-1) }, enabled = s != null) { Icon(Icons.Outlined.SkipPrevious, "Faixa anterior") }
                        IconButton(onClick = { AudioPlayer.skip(-10) }, enabled = s != null, modifier = Modifier.size(56.dp)) { Icon(Icons.Outlined.Replay10, "10 segundos para trás", Modifier.size(32.dp)) }
                        FilledIconButton(onClick = { if (s == null) play() else AudioPlayer.toggle() }, modifier = Modifier.size(72.dp)) {
                            if (s?.loading == true && s.playing) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Icon(if (s?.playing == true) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (s?.playing == true) "Pausa" else "Ouvir", Modifier.size(36.dp))
                        }
                        IconButton(onClick = { AudioPlayer.skip(30) }, enabled = s != null, modifier = Modifier.size(56.dp)) { Icon(Icons.Outlined.Forward30, "30 segundos para a frente", Modifier.size(32.dp)) }
                        IconButton(onClick = { AudioPlayer.go(1) }, enabled = s != null && track < files.size - 1) { Icon(Icons.Outlined.SkipNext, "Faixa seguinte") }
                    }
                    if (s != null) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                        items(AudioPlayer.rates) { x ->
                            FilterChip(selected = s.rate == x, onClick = { AudioPlayer.setRate(x) }, label = { Text(x.toString().replace('.', ',') + "×") })
                        }
                    }
                }
            }
            if (files.size > 1) {
                item { SectionTitle("Faixas", Modifier.fillMaxWidth().padding(horizontal = 24.dp)) }
                itemsIndexed(files, key = { _, f -> f.id }) { i, _ ->
                    val on = i == track
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = s != null) { AudioPlayer.jump(i) }.padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(36.dp))
                        Text(titles[i], maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = if (on) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

/** Na ficha do livro: ouvir, descarregar tudo para ouvir sem internet e tirar do telemóvel. */
@Composable
fun AudioBlock(b: Book, s: RState, onListen: (EFile) -> Unit) {
    val ctx = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val files = remember(b.files) { b.files.filter { it.isAudio } }
    val down by AudioStore.progress.collectAsState()
    val playing by AudioPlayer.state.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val here = remember(files, version, down?.done, down == null, playing?.track) { files.filter { Shelf.has(ctx, it) } }
    val mine = down?.takeIf { it.bookId == b.id }

    SectionTitle("Audiolivro")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onListen(files.first()) }) {
            Text(when {
                playing?.bookId == b.id && playing?.playing == true -> "A tocar"
                s.pct in 1..99 -> "Continuar a ouvir (${s.pct}%)"
                s.epos.startsWith("a:") && s.pct == 0 -> "Continuar a ouvir"
                else -> "Ouvir"
            })
        }
        if (mine == null && here.size < files.size) OutlinedButton(enabled = down == null, onClick = { AudioStore.downloadAll(ctx, b) }) {
            Text(if (down != null) "A descarregar outro…" else "Descarregar · " + megas(files.filter { it !in here }.sumOf { it.size }))
        }
    }
    if (mine != null) Column(Modifier.padding(top = 10.dp)) {
        LinearProgressIndicator(progress = { (mine.done + mine.frac) / mine.total }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("A descarregar a faixa ${mine.done + 1} de ${mine.total}…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { AudioStore.cancel() }) { Text("Parar") }
        }
    } else if (here.isNotEmpty()) TextButton(onClick = {
        AudioPlayer.stopIf(b.id)
        scope.launch {
            withContext(Dispatchers.IO) { Shelf.remove(ctx, b) }
            version++
            toast("Saiu do telemóvel. O original continua no Drive.")
        }
    }) { Text("Tirar do telemóvel · ${megas(here.sumOf { it.size })}") }
    Text(
        (if (files.size == 1) "Uma faixa" else "${files.size} faixas") + ", ${here.size} no telemóvel. Cada uma é descarregada quando chega a vez dela. " +
            "Para ouvir sem internet, descarrega tudo antes. Os ficheiros no Drive nunca são alterados nem apagados.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
    )
}
