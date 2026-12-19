package app.caboose.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.*
import app.caboose.R

/**
 * Text is read on every ground here at 4.5 to 1 or more, marks and edges at 3 to 1. `ContrastTest` holds them to it. Grounds are solid, so
 * nothing shines through them.
 */
@Immutable
data class CabooseColors(
    val bg: Color, val surface: Color, val surface2: Color,
    /** The grounds of a notice, a fault and what is done. */
    val amberBg: Color, val redBg: Color, val greenBg: Color,
    /** [line] only parts things. [edge] is the outline of what can be tapped or typed in. */
    val line: Color, val edge: Color,
    val text: Color, val text2: Color, val text3: Color,
    /** [accent] is for marks, [accentFill] goes under words and icons. */
    val accent: Color, val accentFill: Color, val accentText: Color, val onAccent: Color,
    val inv: Color, val onInv: Color, val amber: Color, val amberText: Color, val green: Color, val dark: Boolean,
)

val DarkC = CabooseColors(
    bg = Color(0xFF141412), surface = Color(0xFF1C1C19), surface2 = Color(0xFF272723), amberBg = Color(0xFF382D13), redBg = Color(0xFF311914), greenBg = Color(0xFF1A2C21),
    line = Color(0xFF36362F), edge = Color(0xFF7C7C71),
    text = Color(0xFFF6F3EA), text2 = Color(0xFFB9B7A9), text3 = Color(0xFF9C9C90),
    accent = Color(0xFFE23A22), accentFill = Color(0xFFD6341D), accentText = Color(0xFFFF6A54), onAccent = Color(0xFFFFFBF2),
    inv = Color(0xFFF6F3EA), onInv = Color(0xFF141412), amber = Color(0xFFF5B21B), amberText = Color(0xFFF5B21B), green = Color(0xFF3DBE7F), dark = true,
)
val LightC = CabooseColors(
    bg = Color(0xFFF6F3EA), surface = Color(0xFFFFFBF2), surface2 = Color(0xFFECE8DB), amberBg = Color(0xFFF6E9C9), redBg = Color(0xFFF3D9CE), greenBg = Color(0xFFD7E1D4),
    line = Color(0xFFDEDACB), edge = Color(0xFF7F7F73),
    text = Color(0xFF141412), text2 = Color(0xFF57574E), text3 = Color(0xFF606056),
    accent = Color(0xFFE23A22), accentFill = Color(0xFFD6341D), accentText = Color(0xFFB82914), onAccent = Color(0xFFFFFBF2),
    inv = Color(0xFF141412), onInv = Color(0xFFF6F3EA), amber = Color(0xFFA66C00), amberText = Color(0xFF805300), green = Color(0xFF166E47), dark = false,
)
val Coal950 = Color(0xFF0C0C0A)

val LocalC = staticCompositionLocalOf { DarkC }
val C: CabooseColors @Composable get() = LocalC.current

@OptIn(ExperimentalTextApi::class)
private fun archivo(w: Int, width: Float = 100f) = Font(
    R.font.archivo, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(width)),
)
@OptIn(ExperimentalTextApi::class)
private fun mono(w: Int) = Font(R.font.jbmono, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Body = FontFamily(archivo(400), archivo(500), archivo(600), archivo(700), archivo(800))
val DisplayFont = FontFamily(archivo(900, 68f))
val Mono = FontFamily(mono(400), mono(600))

object T {
    /** The default trims the first and last line, which made two texts above each other touch and sat text high in a field. */
    private val fullLine = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    val body = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp, lineHeightStyle = fullLine)
    val small = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 20.sp, lineHeightStyle = fullLine)
    val bold = body.copy(fontWeight = FontWeight.Bold)
    val label = TextStyle(fontFamily = Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.3.sp, lineHeight = 15.sp)
    val mono = TextStyle(fontFamily = Mono, fontSize = 13.sp, lineHeight = 18.sp, lineHeightStyle = fullLine)
    val monoB = mono.copy(fontWeight = FontWeight.SemiBold)
    fun display(size: Int) = display(size.toFloat())
    fun display(size: Float) = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Black, fontSize = size.sp, lineHeight = (size * 0.95f).sp)
}

/** The look the app shows: an explicit choice wins over the phone's own light or dark setting. */
fun appDark(theme: String, systemDark: Boolean): Boolean = when (theme) { "dark" -> true; "light" -> false; else -> systemDark }

private tailrec fun android.content.Context?.activity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
fun CabooseTheme(mode: String, content: @Composable () -> Unit) {
    val dark = appDark(mode, isSystemInDarkTheme())
    val view = LocalView.current
    DisposableEffect(dark) {
        val window = view.context.activity()?.window
        if (window != null) androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        onDispose { }
    }
    val c = if (dark) DarkC else LightC
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        // The words of a plain button have the colour `primary`.
        primary = c.accentText, onPrimary = c.bg, background = c.bg, onBackground = c.text,
        surface = c.surface, onSurface = c.text, surfaceVariant = c.surface2, onSurfaceVariant = c.text2,
        outline = c.edge, secondary = c.text, error = c.accentText,
        surfaceContainerLow = c.surface, surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface2,
        // The message at the foot of the screen.
        inverseSurface = c.inv, inverseOnSurface = c.onInv, inversePrimary = (if (dark) LightC else DarkC).accentText,
    )
    CompositionLocalProvider(LocalC provides c) {
        MaterialTheme(colorScheme = scheme, typography = Typography().copy(bodyLarge = T.body, bodyMedium = T.small), content = content)
    }
}
