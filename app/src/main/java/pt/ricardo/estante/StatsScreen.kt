package pt.ricardo.estante

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.Locale

@Composable
fun StatsScreen(books: List<Book>, onOpen: (String) -> Unit) {
    val r = LocalReaders.current
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val thisYear = LocalDate.now().year
    var year by rememberSaveable { mutableIntStateOf(thisYear) }
    var goalVersion by remember { mutableIntStateOf(0) }
    val goal = remember(year, r, goalVersion) { prefs.goal(r.me, year) }
    val ys = remember(books, r, year) { Insights.year(books, r.me, year) }
    val all = remember(books, r) { Insights.all(books, r.me) }
    val together = remember(books, r) { books.count { it.state(r.me).status == St.READ && it.state(r.other).status == St.READ } }
    var editGoal by remember { mutableStateOf(false) }
    val reduced = rememberReducedMotion()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp)) {
        Text("Números", style = MaterialTheme.typography.headlineLarge)
        Text("De ${r.meName}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            IconButton(onClick = { year-- }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Ano anterior") }
            Text(year.toString(), style = MaterialTheme.typography.headlineMedium)
            IconButton(onClick = { year++ }, enabled = year < thisYear) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Ano seguinte") }
        }

        // Meta do ano
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                val target = if (goal > 0) ys.books.toFloat() / goal else 0f
                val anim = remember { Animatable(0f) }
                LaunchedEffect(target) { if (reduced) anim.snapTo(target) else anim.animateTo(target, androidx.compose.animation.core.tween(700, easing = Ease.Enter)) }
                Box(contentAlignment = Alignment.Center, modifier = Modifier.semantics {
                    contentDescription = if (goal > 0) "${ys.books} de $goal livros" else "${ys.books} livros"
                }) {
                    Ring(anim.value, 96.dp, 10.dp, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(ys.books.toString(), style = MaterialTheme.typography.headlineMedium)
                        if (goal > 0) Text("de $goal", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            goal == 0 -> "Sem meta para $year"
                            ys.books >= goal -> "Meta cumprida"
                            year == thisYear -> {
                                val left = goal - ys.books
                                val daysLeft = LocalDate.of(year, 12, 31).dayOfYear - LocalDate.now().dayOfYear + 1
                                "Faltam $left em $daysLeft dias"
                            }
                            else -> "Ficou a ${goal - ys.books} da meta"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text("${fmt(ys.pages)} páginas" + if (ys.avgRating > 0) " · média ${"%.1f".format(ys.avgRating)}★" else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { editGoal = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text(if (goal == 0) "Definir meta" else "Mudar meta")
                    }
                }
            }
        }

        SectionTitle("Livros por mês")
        MonthBars(ys.perMonth)

        if (ys.books > 0) {
            SectionTitle("Em $year")
            ys.longest?.let { Fact("O mais longo", "${it.title} · ${it.pages} p.") { onOpen(it.id) } }
            ys.shortest?.takeIf { it != ys.longest }?.let { Fact("O mais curto", "${it.title} · ${it.pages} p.") { onOpen(it.id) } }
            if (ys.topAuthors.isNotEmpty() && ys.topAuthors.first().second > 1)
                Fact("Autor do ano", ys.topAuthors.first().let { "${it.first} · ${it.second} livros" })
            val fm = ys.formats
            if (fm.size > 1) Fact("Formatos", fm.entries.joinToString(" · ") { "${Fmt.label(it.key)} ${it.value}" })
        }

        SectionTitle("Desde sempre")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigNumber(all.readTotal.toString(), "lidos", Modifier.weight(1f))
            BigNumber(fmt(all.pagesTotal), "páginas", Modifier.weight(1f))
            BigNumber(all.toRead.toString(), "por ler", Modifier.weight(1f))
        }
        if (together > 0) Fact("Lidos pelos dois", "$together livros que ${r.meName} e ${r.otherName} já leram")
        all.oldestWaiting?.takeIf { all.oldestWaitingYears >= 1 }?.let {
            Fact("À espera há mais tempo", "${it.title} · ${all.oldestWaitingYears} ${if (all.oldestWaitingYears == 1) "ano" else "anos"}") { onOpen(it.id) }
        }
        if (all.toReadOwnedPaper > 0) Fact("Em papel por ler", "${all.toReadOwnedPaper} livros cá em casa à tua espera")

        if (all.ratingHist.drop(1).any { it > 0 }) {
            SectionTitle("Como avalias")
            RatingBars(all.ratingHist)
        }
        if (all.favouriteAuthors.isNotEmpty()) {
            SectionTitle("Autores preferidos")
            all.favouriteAuthors.forEach { (a, avg) -> Fact(a, "média ${"%.1f".format(avg)}★") }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (editGoal) {
        var v by remember { mutableStateOf(if (goal > 0) goal.toString() else "") }
        AlertDialog(
            onDismissRequest = { editGoal = false },
            title = { Text("Meta para $year") },
            text = {
                OutlinedTextField(v, { v = it.filter(Char::isDigit).take(3) }, singleLine = true, suffix = { Text("livros") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = {
                TextButton(onClick = { prefs.setGoal(r.me, year, v.toIntOrNull() ?: 0); goalVersion++; editGoal = false }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { editGoal = false }) { Text("Cancelar") } }
        )
    }
}

private fun fmt(n: Int) = String.format(Locale("pt", "PT"), "%,d", n).replace(',', ' ')

@Composable
private fun MonthBars(months: IntArray) {
    val max = (months.maxOrNull() ?: 0).coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val nowMonth = LocalDate.now().monthValue - 1
    Column(Modifier.semantics { contentDescription = "Livros por mês: " + months.joinToString(", ") }) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val slot = size.width / 12f
            val w = slot * 0.56f
            months.forEachIndexed { i, n ->
                val h = if (n == 0) 4.dp.toPx() else (size.height - 4.dp.toPx()) * n / max
                drawRoundRect(
                    color = if (n == 0) empty else bar,
                    topLeft = Offset(i * slot + (slot - w) / 2, size.height - h),
                    size = Size(w, h), cornerRadius = CornerRadius(4.dp.toPx())
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            months.forEachIndexed { i, n ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (n > 0) n.toString() else "", style = MaterialTheme.typography.labelMedium)
                    Text(monthsShort[i], style = MaterialTheme.typography.labelMedium,
                        color = if (i == nowMonth) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun RatingBars(hist: IntArray) {
    val max = (hist.drop(1).maxOrNull() ?: 1).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 5 downTo 1) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$i★", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(32.dp))
                val c = MaterialTheme.colorScheme.secondary
                val t = MaterialTheme.colorScheme.surfaceVariant
                Canvas(Modifier.weight(1f).height(10.dp)) {
                    drawRoundRect(t, cornerRadius = CornerRadius(5.dp.toPx()))
                    if (hist[i] > 0) drawRoundRect(c, size = Size(size.width * hist[i] / max, size.height), cornerRadius = CornerRadius(5.dp.toPx()))
                }
                Text(hist[i].toString(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(36.dp).padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun BigNumber(n: String, label: String, modifier: Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp), modifier = modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(n, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Fact(label: String, value: String, onClick: (() -> Unit)? = null) {
    val content = @Composable {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(130.dp))
            Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
    if (onClick != null) Surface(onClick = onClick, color = MaterialTheme.colorScheme.background) { content() } else content()
}
