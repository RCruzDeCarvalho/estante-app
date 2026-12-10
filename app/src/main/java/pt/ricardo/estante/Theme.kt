package pt.ricardo.estante

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Papel, tinta e encadernação. */
object Palette {
    val Paper = Color(0xFFF7F1E6)
    val PaperDeep = Color(0xFFEDE4D3)
    val Ink = Color(0xFF22201C)
    val Binding = Color(0xFF2F4A3A)     // verde de encadernação
    val Burgundy = Color(0xFF8C2F39)
    val Gold = Color(0xFFB8893B)
    val Muted = Color(0xFF6E665A)

    val NightBg = Color(0xFF161512)
    val NightSurface = Color(0xFF211F1B)
    val NightGreen = Color(0xFF9DBFA8)
    val NightGold = Color(0xFFD9B26A)

    /** Cores das capas desenhadas para livros sem imagem. */
    val spines = listOf(
        Color(0xFF2F4A3A), Color(0xFF8C2F39), Color(0xFF3B4F7A), Color(0xFF7A5C2E),
        Color(0xFF5B3F63), Color(0xFF2E6366), Color(0xFF6B3A2A), Color(0xFF4A4A3A)
    )
}

object Ease {
    val Enter = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

private val Serif = FontFamily.Serif

private val Type = Typography(
    headlineLarge = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    headlineSmall = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.2.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp)
)

@Composable
fun EstanteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) darkColorScheme(
        primary = Palette.NightGreen, onPrimary = Color(0xFF10261A),
        primaryContainer = Color(0xFF2B3D31), onPrimaryContainer = Color(0xFFCFE5D6),
        secondary = Palette.NightGold, onSecondary = Color(0xFF2A1E05),
        secondaryContainer = Color(0xFF3D3220), onSecondaryContainer = Color(0xFFF2DDB0),
        tertiary = Color(0xFFE2A0A6),
        background = Palette.NightBg, onBackground = Color(0xFFECE6DA),
        surface = Palette.NightBg, onSurface = Color(0xFFECE6DA),
        surfaceVariant = Color(0xFF2C2924), onSurfaceVariant = Color(0xFFC4BBAC),
        surfaceContainer = Palette.NightSurface, surfaceContainerHigh = Color(0xFF2A2722),
        surfaceContainerLow = Color(0xFF1B1A16), surfaceContainerHighest = Color(0xFF33302A),
        outline = Color(0xFF7D7568), outlineVariant = Color(0xFF3F3B34)
    ) else lightColorScheme(
        primary = Palette.Binding, onPrimary = Palette.Paper,
        primaryContainer = Color(0xFFD5E3D8), onPrimaryContainer = Color(0xFF0F2619),
        secondary = Palette.Gold, onSecondary = Color.White,
        secondaryContainer = Color(0xFFF1E2C2), onSecondaryContainer = Color(0xFF3A2A08),
        tertiary = Palette.Burgundy,
        background = Palette.Paper, onBackground = Palette.Ink,
        surface = Palette.Paper, onSurface = Palette.Ink,
        surfaceVariant = Palette.PaperDeep, onSurfaceVariant = Palette.Muted,
        surfaceContainer = Color(0xFFF1EADC), surfaceContainerHigh = Color(0xFFEBE3D3),
        surfaceContainerLow = Color(0xFFF4EEE2), surfaceContainerHighest = Color(0xFFE5DCCA),
        outline = Color(0xFF9A9080), outlineVariant = Color(0xFFDDD3C1)
    )
    MaterialTheme(colorScheme = colors, typography = Type, content = content)
}

/** Respeita "Remover animações" nas definições do sistema. */
@Composable
fun rememberReducedMotion(): Boolean {
    val c = LocalContext.current
    return remember {
        Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

fun <T> enterSpec(reduced: Boolean, ms: Int = 220): AnimationSpec<T> = if (reduced) snap() else tween(ms, easing = Ease.Enter)
