package pt.ricardo.estante

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlin.math.abs

/**
 * Capa do livro. Por baixo há sempre uma capa desenhada (cor de lombada, título em serifa),
 * e a imagem real, se existir, fica por cima. Sem imagem, a desenhada é que se vê.
 */
@Composable
fun Cover(b: Book, width: Dp, modifier: Modifier = Modifier) {
    val h = width * 1.5f
    val color = Palette.spines[abs(b.title.hashCode()) % Palette.spines.size]
    val shape = RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 5.dp, bottomEnd = 5.dp)
    Box(
        modifier
            .size(width, h)
            .clip(shape)
            .background(color)
    ) {
        if (width >= 56.dp) {
            Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(
                    b.title.substringBefore(" (").substringBefore(":"),
                    color = Color(0xFFF7F1E6), fontFamily = FontFamily.Serif,
                    fontSize = if (width >= 100.dp) 15.sp else 10.sp, lineHeight = if (width >= 100.dp) 18.sp else 12.sp,
                    maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    Insights.firstAuthor(b.author), color = Color(0xCCF7F1E6),
                    fontSize = if (width >= 100.dp) 11.sp else 8.sp, maxLines = 2, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        // Lombada: uma faixa mais escura do lado esquerdo
        Box(Modifier.width(3.dp).height(h).background(Color(0x33000000)))
        if (CoverPhotos.isOurs(b.cover)) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val tick by CoverPhotos.ready.collectAsState()
            val f = remember(b.cover, tick) { CoverPhotos.file(ctx, b.cover)?.takeIf { it.exists() } }
            if (f == null) LaunchedEffect(b.cover) { CoverPhotos.fetch(ctx, b.cover) }
            else AsyncImage(model = f, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            val url = b.coverUrl()
            if (url.isNotBlank()) {
                AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
fun Stars(rating: Int, size: Dp = 16.dp, onRate: ((Int) -> Unit)? = null) {
    val haptic = LocalHapticFeedback.current
    Row(Modifier.semantics { contentDescription = if (rating == 0) "Sem nota" else "$rating estrelas" }) {
        for (i in 1..5) {
            val on = i <= rating
            val m = if (onRate != null) Modifier.size(48.dp).clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onRate(if (rating == i) 0 else i)
            } else Modifier
            Box(m, contentAlignment = Alignment.Center) {
                Icon(
                    if (on) Icons.Outlined.Star else Icons.Outlined.StarOutline, null,
                    tint = if (on) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(size)
                )
            }
        }
    }
}

@Composable
fun StatusPill(status: String) {
    if (status.isBlank()) return
    val (bg, fg) = when (status) {
        St.READ -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        St.READING -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        St.DROPPED -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        else -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg)
            .then(if (status == St.TO_READ) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50)) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) { Text(St.label(status), style = MaterialTheme.typography.labelMedium, color = fg) }
}

/** Cartão tocável que encolhe um pouco enquanto se carrega. */
@Composable
fun PressCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val reduced = rememberReducedMotion()
    val s by animateFloatAsState(if (pressed && !reduced) 0.97f else 1f, label = "press")
    Surface(
        onClick = onClick, interactionSource = src,
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.graphicsLayer { scaleX = s; scaleY = s }
    ) { content() }
}

@Composable
fun Ring(fraction: Float, size: Dp, stroke: Dp, track: Color, fill: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = stroke.toPx()
        val st = Stroke(width = w, cap = StrokeCap.Round)
        val inset = w / 2
        val arcSize = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
        val tl = androidx.compose.ui.geometry.Offset(inset, inset)
        drawArc(track, 0f, 360f, false, tl, arcSize, style = st)
        if (fraction > 0f) drawArc(fill, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, arcSize, style = st)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(top = 20.dp, bottom = 8.dp)
    )
}

@Composable
fun EmptyNote(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("❦", fontSize = 32.sp, color = MaterialTheme.colorScheme.secondary)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}

fun ptDate(s: String): String {
    val d = parseDay(s) ?: return ""
    val m = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")
    return "${d.dayOfMonth} ${m[d.monthValue - 1]} ${d.year}"
}

val monthsShort = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
