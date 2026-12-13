package app.caboose.ui

import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.caboose.agent.Tiles

/**
 * What belongs to the next message opens here, above the text box, which keeps its place under the thumb while the chat gives up the
 * height. See docs/design/rich-chat.md.
 */
@Composable
fun OptionSlot(open: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val still = reducedMotion()
    AnimatedVisibility(open, enter = if (still) EnterTransition.None else expandVertically(expandFrom = Alignment.Top) + fadeIn(),
        exit = if (still) ExitTransition.None else shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()) { Column(Modifier.fillMaxWidth().padding(top = 4.dp), content = content) }
}

/** A number with a button on each side. Screen readers hear [spoken] and can adjust it in place. */
@Composable
fun Stepper(label: String, n: Int, range: IntRange, spoken: (Int) -> String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Stencil(label, modifier = Modifier.clearAndSetSemantics { })
        Spacer(Modifier.width(4.dp))
        StepButton(Ic.Minus, "Fewer ${label.lowercase()}", n > range.first) { onChange(n - 1) }
        Text("$n", style = T.monoB, color = C.text, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 24.dp).clearAndSetSemantics {
            contentDescription = spoken(n); liveRegion = LiveRegionMode.Polite
            progressBarRangeInfo = ProgressBarRangeInfo(n.toFloat(), range.first.toFloat()..range.last.toFloat(), range.last - range.first - 1)
            setProgress { v -> val to = Math.round(v).coerceIn(range); if (to == n) false else { onChange(to); true } }
        })
        StepButton(Ic.Plus, "More ${label.lowercase()}", n < range.last) { onChange(n + 1) }
    }
}

@Composable
private fun StepButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(if (enabled) C.text else C.line), modifier = Modifier.size(22.dp))
    }

@Composable
fun ImageCount(n: Int, onPick: (Int) -> Unit) = Stepper("Images", n, 1..Tiles.MAX, Tiles::spoken, onPick)

/**
 * The one row above the text box: [start] holds Read answers aloud or the number of pictures, and the auto mode switch is at the end.
 * It wraps only when large text leaves no room.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerStatus(/** Null where no model can run tools. */ auto: Boolean?, onAuto: (Boolean) -> Unit, start: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { start() }
        if (auto != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (auto) Lamp(C.amber)
            Text(if (auto) "Auto on" else "Auto mode", style = T.small, color = if (auto) C.text else C.text3, modifier = Modifier.clearAndSetSemantics { })
            CabooseSwitch(auto, "Auto mode. Runs every tool without asking", onAuto)
        }
    }
}

/** A setting in the composer, with a lamp that shows whether it is on. */
@Composable
fun LampToggle(text: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.heightIn(min = 48.dp).focusRing().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Lamp(if (on) C.green else C.line)
        Text(text, style = T.small, color = if (on) C.text else C.text2, maxLines = 1, softWrap = false)
    }

/** Keeps the newest line in view when the composer or the keyboard takes height from a chat that was read to its end. */
@Composable
fun StayAtEnd(list: LazyListState) = LaunchedEffect(list) {
    var height = 0
    var atEnd = true
    snapshotFlow { list.layoutInfo.viewportSize.height to list.canScrollForward }.collect { (h, more) ->
        if (h < height && atEnd) list.scrollBy((height - h).toFloat()) else if (h == height) atEnd = !more
        height = h
    }
}

/** What was picked for the next message, with a way to take it back. */
@Composable
fun PickedLine(text: String, note: String? = null, onRemove: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(text, style = T.small, color = C.text)
        note?.let { Text(it, style = T.small, color = C.text2) }
    }
    IconBtn(Ic.Close, "Take it back", C.text2, onRemove)
}
