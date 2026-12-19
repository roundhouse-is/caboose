package app.caboose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

enum class Dest(val route: String, val label: String, val icon: ImageVector) {
    Chat("chat", "Chat", Ic.Chat), Library("library", "Library", Ic.Library), Live("live", "Live", Ic.Mic),
    Timetable("timetable", "Timetable", Ic.Clock), Tools("tools", "Tools", Ic.Tool),
}

/** How the names in the bar are set. All have one size. [only]: the name of the open page alone is shown. */
private class Names(val style: TextStyle, val capitals: Boolean, val only: Boolean = false)

/** Capitals as long as they fit. Large text has normal case without extra space, which is larger in the same width, and never under 12 dp. */
@Composable
private fun names(tabs: List<Dest>, slot: Float): Names {
    val measurer = rememberTextMeasurer(); val density = LocalDensity.current; val big = bigText(); val label = T.label
    return remember(tabs, slot, density, big, label) {
        fun size(dp: Float) = with(density) { dp.dp.toSp() }
        fun fits(n: Names) = Adaptive.namesFit(tabs.map { d -> measurer.measure(if (n.capitals) d.label.uppercase() else d.label, n.style, softWrap = false, density = density).size.width / density.density }, slot)
        val tries = if (big) emptyList() else listOf(1.sp, 0.sp).map { Names(label.copy(letterSpacing = it), capitals = true) }
        fun plain(dp: Float) = label.copy(fontSize = size(dp), lineHeight = size(dp * 1.2f), letterSpacing = 0.sp)
        val most = if (big) 18 else 14
        tries.firstOrNull(::fits) ?: (most downTo 12).map { Names(plain(it.toFloat()), capitals = false) }.firstOrNull(::fits) ?: Names(plain(most.toFloat()), capitals = false, only = true)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NavBar(current: String, live: Boolean = true, timetableCount: Int = 0, timetableOverdue: Int = 0, onRecent: (() -> Unit)? = null, onGo: (Dest) -> Unit) = CappedFont {
    val tabs = remember(live) { Dest.entries.filter { live || it != Dest.Live } }; val big = bigText()
    BoxWithConstraints(Modifier.fillMaxWidth().background(C.bg)) {
        val names = names(tabs, maxWidth.value / tabs.size)
        @Composable fun Name(d: Dest, color: Color, modifier: Modifier) {
            // A word may be wider than its tab. The tab says its name to a screen reader, also where the word is not shown.
            if (!names.only || d.route == current) Text(if (names.capitals) d.label.uppercase() else d.label, style = names.style, color = color, maxLines = 1, softWrap = false,
                modifier = modifier.wrapContentWidth(unbounded = true).clearAndSetSemantics {})
        }
        Column {
            Rule(thick = true)
            // The words stand at the foot, right above the gesture area.
            Row(Modifier.fillMaxWidth().navigationBarsPadding().height(if (big) 66.dp else 60.dp)) {
                tabs.forEach { d ->
                    val on = d.route == current
                    val badge = if (d == Dest.Timetable) timetableCount else 0
                    val spoken = if (badge > 0) "${d.label}, $badge for today" + (if (timetableOverdue > 0) ", $timetableOverdue overdue" else "") else d.label
                    val recent = d == Dest.Chat && onRecent != null
                    val dragFired = remember(d) { mutableStateOf(false) }
                    val threshold = with(LocalDensity.current) { 32.dp.toPx() }
                    val gesture = if (recent) Modifier
                        .pointerInput(threshold, onRecent) {
                            awaitEachGesture {
                                dragFired.value = false
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var fired = false
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!fired) {
                                        val up = down.position.y - change.position.y
                                        val side = abs(change.position.x - down.position.x)
                                        if (up >= threshold && up > side) {
                                            fired = true
                                            dragFired.value = true
                                            onRecent?.invoke()
                                        }
                                    }
                                    if (fired) change.consume()
                                    if (!change.pressed) break
                                }
                            }
                        }
                        .combinedClickable(role = Role.Tab, onLongClickLabel = "Recent chats", onLongClick = { onRecent?.invoke() }) {
                            if (dragFired.value) dragFired.value = false else onGo(d)
                        }
                    else Modifier.clickable { onGo(d) }
                    val tab = Modifier.weight(1f).fillMaxHeight().then(gesture).semantics {
                        role = Role.Tab; selected = on; contentDescription = spoken
                        if (recent) customActions = listOf(CustomAccessibilityAction("Recent chats") { onRecent?.invoke(); true })
                    }
                    if (d == Dest.Live) Box(tab) {
                        Arch(Modifier.align(Alignment.TopCenter).offset(y = (-12).dp).requiredSize(48.dp, 54.dp).border(4.dp, C.bg, ArchShape), color = C.accent) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(if (big) 28.dp else 24.dp))
                            }
                        }
                        Name(d, C.accentText, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
                    } else Box(tab) {
                        Box(Modifier.align(Alignment.TopCenter).width(36.dp).height(4.dp).background(if (on) C.accent else Color.Transparent))
                        Box(Modifier.align(if (names.only && !on) Alignment.Center else Alignment.TopCenter).padding(top = if (names.only && !on) 0.dp else 9.dp)) {
                            Image(rememberVectorPainter(d.icon), null, colorFilter = ColorFilter.tint(if (on) C.text else C.text3),
                                modifier = Modifier.size(if (big) 30.dp else 24.dp))
                            if (badge > 0) TabBadge(badge, Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-4).dp))
                        }
                        Name(d, if (on) C.text else C.text3, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TabBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .heightIn(min = 18.dp)
            .widthIn(min = 18.dp)
            .background(C.accentFill, PillShape)
            .padding(horizontal = 5.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", style = T.label.copy(fontSize = 11.sp, letterSpacing = 0.sp, lineHeight = 13.sp), color = C.onAccent, softWrap = false, maxLines = 1)
    }
}
