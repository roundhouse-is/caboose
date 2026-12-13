package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb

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
    private const val BIG_FONT = 1.3f

    fun widthClass(widthDp: Int) = when { widthDp >= EXPANDED_DP -> SizeClass.Expanded; widthDp >= MEDIUM_DP -> SizeClass.Medium; else -> SizeClass.Compact }
    fun heightClass(heightDp: Int) = if (heightDp < SHORT_DP) SizeClass.Compact else SizeClass.Medium

    fun effective(widthDp: Int, heightDp: Int): SizeClass {
        val w = widthClass(widthDp)
        return if (w == SizeClass.Expanded && heightClass(heightDp) == SizeClass.Compact) SizeClass.Medium else w
    }

    fun nav(c: SizeClass) = when (c) { SizeClass.Compact -> NavKind.Bar; SizeClass.Medium -> NavKind.Rail; SizeClass.Expanded -> NavKind.Sidebar }

    /** Two panes need room: at a big font scale a Medium window keeps one pane. */
    fun split(c: SizeClass, widthDp: Int, fontScale: Float): Boolean =
        c != SizeClass.Compact && widthDp >= if (fontScale > BIG_FONT) EXPANDED_DP else MEDIUM_DP

    fun listPaneDp(c: SizeClass) = if (c == SizeClass.Expanded) 360 else 320

    /** Navigation labels are chrome with a fixed slot, so their growth stops at 130%. Content scales fully. */
    fun navFontScale(fontScale: Float) = minOf(fontScale, BIG_FONT)
}

data class Win(val widthDp: Int, val heightDp: Int, val fontScale: Float) {
    val size get() = Adaptive.effective(widthDp, heightDp)
    val nav get() = Adaptive.nav(size)
    val split get() = Adaptive.split(size, widthDp, fontScale)
}

@Composable
fun rememberWin(): Win {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp, c.fontScale) { Win(c.screenWidthDp, c.screenHeightDp, c.fontScale) }
}

/** Centres a single-column screen in a readable width on large windows. Compact is untouched. */
@Composable
fun Constrained(win: Win, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (win.size == SizeClass.Compact) { Box(modifier.fillMaxSize()) { content() }; return }
    Box(modifier.fillMaxSize().background(C.bg), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = Adaptive.CONTENT_MAX_DP.dp).fillMaxSize()) { content() }
    }
}

/** List pane beside a detail pane. Both are named for screen readers. */
@Composable
fun TwoPane(win: Win, listName: String, detailName: String, list: @Composable () -> Unit, detail: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(Adaptive.listPaneDp(win.size).dp).fillMaxHeight().semantics { paneTitle = listName }) { list() }
        Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
        Box(Modifier.weight(1f).fillMaxHeight().semantics { paneTitle = detailName }) { Constrained(win) { detail() } }
    }
}

@Composable
internal fun CappedFont(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, Adaptive.navFontScale(d.fontScale))) { content() }
}

@Composable
fun NavRail(current: String, live: Boolean, onGo: (Dest) -> Unit) {
    CappedFont {
        Row(Modifier.fillMaxHeight().background(C.bg).semantics { paneTitle = "Navigation" }) {
            Column(Modifier.width(Adaptive.RAIL_DP.dp).fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Dest.entries.filter { live || it != Dest.Live }.forEach { d ->
                    val on = d.route == current
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { role = Role.Tab; selected = on }.clickable { onGo(d) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (d == Dest.Live) {
                            Arch(Modifier.size(40.dp, 46.dp), color = C.accent) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(22.dp))
                                }
                            }
                        } else {
                            Box(Modifier.width(32.dp).height(4.dp).background(if (on) C.accent else androidx.compose.ui.graphics.Color.Transparent))
                            Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (on) C.text else C.text3), modifier = Modifier.size(24.dp).padding(top = 2.dp))
                        }
                        Text(d.label.uppercase(), style = T.label.copy(letterSpacing = 0.sp), color = if (d == Dest.Live) C.accentText else if (on) C.text else C.text3, maxLines = 1)
                    }
                }
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(C.text))
        }
    }
}

@Composable
fun NavSidebar(current: String, live: Boolean, openId: String?, onGo: (Dest) -> Unit, onNewChat: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val convs by dao.conversations().collectAsStateWithLifecycle(emptyList())
    Row(Modifier.fillMaxHeight().background(C.bg)) {
        Column(Modifier.width(Adaptive.SIDEBAR_DP.dp).fillMaxHeight().statusBarsPadding().navigationBarsPadding().semantics { paneTitle = "Conversations" }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "New chat") { onNewChat() }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(rememberVectorPainter(Ic.Chat), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(24.dp))
                Text("New chat", style = T.bold, color = C.accentText)
            }
            Rule()
            Dest.entries.filter { live || it != Dest.Live }.forEach { d ->
                val on = d.route == current
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { role = Role.Tab; selected = on }.clickable { onGo(d) }
                    .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(4.dp).height(24.dp).background(if (on) C.accent else androidx.compose.ui.graphics.Color.Transparent))
                    Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (d == Dest.Live) C.accentText else if (on) C.text else C.text3), modifier = Modifier.size(24.dp))
                    Text(d.label, style = T.bold, color = if (on) C.text else C.text2, maxLines = 1)
                }
            }
            Rule()
            Stencil("Chats", modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(convs, key = { it.id }) { c ->
                    val on = c.id == openId
                    Text(c.title, style = if (on) T.bold else T.body, color = if (on) C.text else C.text2, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = on }.clickable { onOpen(c.id) }.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
        }
        Box(Modifier.width(2.dp).fillMaxHeight().background(C.text))
    }
}
