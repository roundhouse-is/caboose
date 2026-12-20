package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class SizeClass { Compact, Medium, Expanded }
enum class NavKind { Bar, Rail, Sidebar }

/**
 * Window size rules from the adaptive design. Pure, so the rules are tested without a device.
 * Width classes follow the Material breakpoints (600 and 840 dp). A short window (landscape phone)
 * never counts as Expanded, and a large font scale raises the width a split needs.
 */
object Adaptive {
    const val MEDIUM_DP = 600
    const val EXPANDED_DP = 840
    const val SHORT_DP = 480
    const val CONTENT_MAX_DP = 720
    const val RAIL_DP = 80
    const val SIDEBAR_DP = 264
    /** The narrowest a thread or a detail pane is allowed to get beside something else. */
    const val DETAIL_MIN_DP = 320
    private const val LIST_MIN_DP = 240
    private const val BIG_FONT = 1.3f
    private const val BODY_SP = 16
    private const val TIGHT_DP = 700

    fun widthClass(widthDp: Int) = when { widthDp >= EXPANDED_DP -> SizeClass.Expanded; widthDp >= MEDIUM_DP -> SizeClass.Medium; else -> SizeClass.Compact }
    fun heightClass(heightDp: Int) = if (heightDp < SHORT_DP) SizeClass.Compact else SizeClass.Medium

    /** With the keyboard open there is no height left for the bar above a chat. */
    fun tight(heightDp: Int, fontScale: Float) = bigFont(fontScale) && heightDp < TIGHT_DP

    fun effective(widthDp: Int, heightDp: Int): SizeClass {
        val w = widthClass(widthDp)
        return if (w == SizeClass.Expanded && heightClass(heightDp) == SizeClass.Compact) SizeClass.Medium else w
    }

    fun nav(c: SizeClass) = when (c) { SizeClass.Compact -> NavKind.Bar; SizeClass.Medium -> NavKind.Rail; SizeClass.Expanded -> NavKind.Sidebar }

    fun navDp(c: SizeClass) = when (nav(c)) { NavKind.Bar -> 0; NavKind.Rail -> RAIL_DP; NavKind.Sidebar -> SIDEBAR_DP }

    fun bigFont(fontScale: Float) = fontScale > BIG_FONT
    /** Big text needs half as much width again before a second pane is worth having. */
    private fun room(dp: Int, fontScale: Float) = if (bigFont(fontScale)) dp * 3 / 2 else dp

    /** Two panes fit when the space beside the navigation holds a list and a readable detail. */
    fun split(c: SizeClass, widthDp: Int, fontScale: Float): Boolean =
        c != SizeClass.Compact && widthDp - navDp(c) >= room(LIST_MIN_DP + DETAIL_MIN_DP, fontScale)

    /** The list gives up width before the detail does. */
    fun listPaneDp(c: SizeClass, widthDp: Int): Int =
        (widthDp - navDp(c) - DETAIL_MIN_DP).coerceIn(LIST_MIN_DP, if (c == SizeClass.Expanded) 360 else 320)

    /** Navigation labels are chrome with a fixed slot, so their growth stops at 130%. Content scales fully. */
    fun navFontScale(fontScale: Float) = minOf(fontScale, BIG_FONT)

    /**
     * The size of a heading of [size] sp. It is large from the start, so it grows to 130% like the navigation and leaves the rest of the
     * height to the content, but it never gets smaller than the text below it.
     */
    fun headingSp(size: Int, fontScale: Float): Float = if (!bigFont(fontScale)) size.toFloat() else maxOf(size * BIG_FONT / fontScale, minOf(size, BODY_SP).toFloat())
    /**
     * Whether the names of the tabs fit beside each other. Each stands in the middle of its [slot] and may be wider than it, as long as
     * [GAP_DP] stays free to its neighbours and at the edges. So a long name uses the room of a short one and no tab moves.
     */
    fun namesFit(widths: List<Float>, slot: Float): Boolean =
        widths.zipWithNext().all { (a, b) -> (a + b) / 2 + GAP_DP <= slot } && listOfNotNull(widths.firstOrNull(), widths.lastOrNull()).all { it / 2 + GAP_DP / 2 <= slot / 2 }
    const val GAP_DP = 5f

    /** The turntable of Live at its full size, the space around it, what the words below it need at 100%, and where it gets too small to read. */
    const val DIAL_DP = 280
    private const val DIAL_GAPS_DP = 36
    private const val DIAL_WORDS_DP = 100
    private const val DIAL_MIN_DP = 96
    /** How large the turntable may be in [heightDp], so that the words below it stay in sight. 0 leaves it out. */
    fun dialDp(heightDp: Float, fontScale: Float): Float =
        (heightDp - DIAL_GAPS_DP - DIAL_WORDS_DP * fontScale).let { if (it < DIAL_MIN_DP) 0f else minOf(it, DIAL_DP.toFloat()) }

    /** An icon beside words grows with them, up to half as large again. */
    fun iconDp(size: Int, fontScale: Float): Float = size * fontScale.coerceIn(1f, 1.5f)
    /** Pictures in a row of a grid: 3, and 2 at the largest text sizes, where everything else on the screen is larger too. */
    fun tiles(fontScale: Float) = if (bigFont(fontScale)) 2 else 3
}

data class Win(val widthDp: Int, val heightDp: Int, val fontScale: Float) {
    val size get() = Adaptive.effective(widthDp, heightDp)
    val nav get() = Adaptive.nav(size)
    val split get() = Adaptive.split(size, widthDp, fontScale)
    val listDp get() = Adaptive.listPaneDp(size, widthDp)
    val short get() = size != SizeClass.Compact && Adaptive.heightClass(heightDp) == SizeClass.Compact
    val bigFont get() = Adaptive.bigFont(fontScale)
}

@Composable
fun rememberWin(): Win {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp, c.fontScale) { Win(c.screenWidthDp, c.screenHeightDp, c.fontScale) }
}

/** The screen is in a [Constrained] that cuts what is drawn past its edge. */
internal val LocalCentred = staticCompositionLocalOf { false }

/**
 * Centres a single-column screen in a readable width on large windows. Compact is untouched.
 * One call site for [content] at every size: saved state is keyed by position, so a branch here would lose it on rotation.
 */
@Composable
fun Constrained(win: Win, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val wide = win.size != SizeClass.Compact
    Box(modifier.fillMaxSize().then(if (wide) Modifier.background(C.bg).clipToBounds() else Modifier), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = if (wide) Adaptive.CONTENT_MAX_DP.dp else Dp.Infinity).fillMaxSize()) { CompositionLocalProvider(LocalCentred provides wide, content = content) }
    }
}

/** A part that stands beside another one. A screen reader says its name, and reads it to its end before it goes to the next, not line by line across both. */
fun Modifier.pane(name: String): Modifier = semantics { paneTitle = name; isTraversalGroup = true }

/**
 * A list, with its detail beside it when [split]. Both are named for screen readers. [list] has one call site, so its
 * state survives a change between one pane and two.
 */
@Composable
fun ListDetail(win: Win, split: Boolean, listName: String, detailName: String, listDp: Int = win.listDp, detail: @Composable () -> Unit, list: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize()) {
        Box((if (split) Modifier.width(listDp.dp).pane(listName) else Modifier.weight(1f)).fillMaxHeight()) { Constrained(win) { list() } }
        if (split) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
            Box(Modifier.weight(1f).fillMaxHeight().pane(detailName)) { Constrained(win) { detail() } }
        }
    }
}

/** The text is so large that a screen has to give it the room. */
@Composable
fun bigText() = Adaptive.bigFont(LocalConfiguration.current.fontScale)

/** At most [n] lines, or as many as it takes with large text, where a line holds only a few words. */
@Composable
fun upTo(n: Int) = if (bigText()) Int.MAX_VALUE else n

/** A one-line label for a fixed slot: it gets smaller rather than losing its last letters. */
@Composable
internal fun FitLabel(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val conf = LocalConfiguration.current
    var k by remember(text, conf.fontScale, conf.screenWidthDp) { mutableFloatStateOf(1f) }
    Text(text, modifier, color, style = style.copy(fontSize = style.fontSize * k, letterSpacing = if (k < 1f) 0.sp else style.letterSpacing),
        maxLines = 1, softWrap = false, onTextLayout = { if (it.hasVisualOverflow && k > 0.5f) k -= 0.06f })
}

@Composable
internal fun CappedFont(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, Adaptive.navFontScale(d.fontScale))) { content() }
}

@Composable
fun NavRail(current: String, live: Boolean, timetableCount: Int = 0, timetableOverdue: Int = 0, onGo: (Dest) -> Unit) {
    CappedFont {
        Row(Modifier.fillMaxHeight().background(C.bg).pane("Navigation")) {
            Column(Modifier.width(Adaptive.RAIL_DP.dp).fillMaxHeight().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Dest.entries.filter { live || it != Dest.Live }.forEach { d ->
                    val on = d.route == current || (d == Dest.Chat && current == "chat")
                    val badge = if (d == Dest.Timetable) timetableCount else 0
                    val spoken = if (badge > 0) "${d.label}, $badge for today" + (if (timetableOverdue > 0) ", $timetableOverdue overdue" else "") else d.label
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { role = Role.Tab; selected = on; contentDescription = spoken }.clickable { onGo(d) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (d == Dest.Live) {
                            Arch(Modifier.size(40.dp, 46.dp), color = C.accent) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(22.dp))
                                }
                            }
                        } else {
                            Box(Modifier.width(32.dp).height(4.dp).background(if (on) C.accent else androidx.compose.ui.graphics.Color.Transparent))
                            Box(Modifier.padding(top = 2.dp)) {
                                Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (on) C.text else C.text3), modifier = Modifier.size(24.dp))
                                if (badge > 0) TabBadge(badge, Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-4).dp))
                            }
                        }
                        FitLabel(if (bigText()) d.label else d.label.uppercase(), T.label.copy(letterSpacing = 0.sp), if (d == Dest.Live) C.accentText else if (on) C.text else C.text3)
                    }
                }
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(C.text))
        }
    }
}
