package app.caboose.ui

import android.app.UiModeManager
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/** Over this way the page goes out behind the box. A box of one line has the whole ground from its middle on. */
private val FADE = 16.dp
/** Between the page and the first line, and between two lines. */
private val GAP = 4.dp

private const val CONTRAST_TEXT = "high_text_contrast_enabled"

/**
 * True when the page must end above the box at its foot, on a ground of its own: the phone asks for more contrast, or a screen reader is on,
 * which scrolls by what it takes for the height of the page.
 */
@Composable
internal fun solidFoot(): Boolean {
    val ctx = LocalContext.current
    var solid by remember { mutableStateOf(asksForSolid(ctx)) }
    DisposableEffect(ctx) {
        fun look() { solid = asksForSolid(ctx) }
        val text = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) = look() }
        ctx.contentResolver.registerContentObserver(Settings.Secure.getUriFor(CONTRAST_TEXT), false, text)
        val reader = AccessibilityManager.TouchExplorationStateChangeListener { look() }
        val readers = ctx.getSystemService(AccessibilityManager::class.java).also { it.addTouchExplorationStateChangeListener(reader) }
        val colours = if (Build.VERSION.SDK_INT >= 34) UiModeManager.ContrastChangeListener { look() }.also { ctx.getSystemService(UiModeManager::class.java).addContrastChangeListener(ctx.mainExecutor, it) } else null
        look()
        onDispose {
            ctx.contentResolver.unregisterContentObserver(text)
            readers.removeTouchExplorationStateChangeListener(reader)
            if (Build.VERSION.SDK_INT >= 34 && colours != null) ctx.getSystemService(UiModeManager::class.java).removeContrastChangeListener(colours)
        }
    }
    return solid
}

private fun asksForSolid(ctx: Context): Boolean =
    listens(ctx) || runCatching { Settings.Secure.getInt(ctx.contentResolver, CONTRAST_TEXT, 0) == 1 }.getOrDefault(false) ||
        Build.VERSION.SDK_INT >= 34 && ctx.getSystemService(UiModeManager::class.java).contrast >= 0.5f

/**
 * Under the box at the foot and the lines on it. The page shows right above and beside the first of them, and goes out behind its upper part, so
 * that no cut line of words stands between two of them or under the box.
 */
@Composable
internal fun Modifier.boxGround(solid: Boolean): Modifier {
    val bg = C.bg
    return if (solid) background(bg) else drawBehind {
        val top = GAP.toPx(); val end = top + FADE.toPx()
        drawRect(Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg), top, end), Offset(0f, top), Size(size.width, FADE.toPx()))
        drawRect(bg, Offset(0f, end), Size(size.width, size.height - end))
    }
}

/** A finger on this does not reach what lies under it. */
internal fun Modifier.holdsTouch(): Modifier = pointerInput(Unit) {}

/** Room around this that is there only while it holds something. */
internal fun Modifier.room(side: Dp, top: Dp): Modifier = layout { m, c ->
    val x = side.roundToPx(); val y = top.roundToPx()
    val p = m.measure(c.offset(-2 * x, -y))
    if (p.height == 0) layout(p.width, 0) {} else layout(p.width + 2 * x, p.height + y) { p.place(x, y) }
}

/** A line over the box, on a [ground] of its own. It takes no room while it is empty. */
@Composable
internal fun Modifier.floats(ground: Color): Modifier = room(if (bigText()) 8.dp else 16.dp, GAP).clip(CardShape).background(ground).border(2.dp, C.line, CardShape).holdsTouch()

/** Keeps what gets the cursor inside [page] clear of the [foot] that lies over its end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClearOf(foot: Dp, page: @Composable () -> Unit) {
    val px = with(LocalDensity.current) { foot.toPx() }; val usual = LocalBringIntoViewSpec.current
    val spec = remember(px, usual) { object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = usual.calculateScrollDistance(offset, size, (containerSize - px).coerceAtLeast(0f))
    } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = page)
}
