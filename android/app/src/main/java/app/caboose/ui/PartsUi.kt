package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.caboose.agent.Part
import app.caboose.agent.PartWords
import app.caboose.agent.Parts
import app.caboose.agent.ToolStep

/**
 * A job in parts: a list that ticks itself off while the answer is on its way, and one line above the answer after it. See
 * docs/design/subtasks.md.
 */
@Composable
fun PartsView(s: ToolStep, live: Boolean) {
    var open by rememberSaveable(s.id) { mutableStateOf(false) }
    if (!live) {
        val bad = s.parts.any { it.state != Part.DONE }
        Row(Modifier.heightIn(min = 48.dp).focusRing().clickable { open = !open }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(if (bad) C.amber else C.green)
            Text(PartWords.folded(s) + took(s.ms)?.let { ", $it" }.orEmpty(), style = T.small, color = C.text2, modifier = Modifier.weight(1f, fill = false))
            Text(if (open) "hide" else "show", style = T.small, color = C.text3)
        }
        if (!open) return
    }
    val large = LocalDensity.current.fontScale >= 1.5f
    Panel(if (live) Modifier else Modifier.padding(bottom = 10.dp)) {
        if (live) {
            val title = @Composable { Text(PartWords.title(s), style = T.bold, color = C.text) }
            val count = @Composable { Text(PartWords.count(s), style = T.small, color = C.text2) }
            if (large) Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { title(); count() }
            else Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { title(); count() }
            Heard(s)
        }
        s.parts.forEachIndexed { i, p ->
            if (live || i > 0) Rule(color = C.line)
            PartRow(p, running = s.status == "running", large)
        }
    }
}

@Composable
private fun PartRow(p: Part, running: Boolean, large: Boolean) {
    var open by rememberSaveable(p.name) { mutableStateOf(false) }
    val line = PartWords.line(p, running)
    val stop = running && !p.ended && p.key.isNotEmpty()
    val tells = p.said.isNotBlank()
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (tells) Modifier.focusRing().clickable(role = Role.Button, onClickLabel = if (open) "Hide what it reported" else "Show what it reported") { open = !open } else Modifier)
        .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // In the middle where the button is the tallest thing in the row.
        Row(Modifier.weight(1f).then(if (stop && !large) Modifier.align(Alignment.CenterVertically) else Modifier), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Mark(p, running)
            Column(Modifier.weight(1f)) {
                // One sentence for a screen reader: the name, how it stands and what it does.
                Column(Modifier.clearAndSetSemantics { contentDescription = "${p.name}, ${if (p.site.isEmpty()) "" else "${p.site}, "}${if (running && p.state == Part.WORKING) "working, " else ""}$line" }) {
                    Text(p.name, style = T.bold, color = C.text)
                    if (p.site.isNotEmpty()) Text(p.site, style = T.mono, color = C.text2)
                    Text(line, style = T.small, color = if (p.state == Part.FAILED) C.text else C.text2)
                }
                // A screen reader needs the name, because there are up to three of these buttons.
                if (stop && large) Box(Modifier.offset(x = (-8).dp).clearAndSetSemantics { contentDescription = "Stop ${p.name}"; role = Role.Button; onClick { Parts.stop(p.key); true } }) { TextAction("Stop this part") { Parts.stop(p.key) } }
            }
        }
        if (stop && !large) StopPart(p.name) { Parts.stop(p.key) }
        if (tells) Icon(Ic.Chevron, null, Modifier.padding(end = 12.dp, top = 2.dp).size(20.dp).then(if (open) Modifier.rotate(90f) else Modifier), tint = C.text2)
    }
    // The words are those of the part, which may come from a page. They are shown as they are, without links or pictures.
    if (open && tells) Column(Modifier.padding(start = 48.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Stencil("What it reported")
        SelectionContainer { Text(p.said, style = T.body, color = C.text) }
    }
}

@Composable
internal fun StopPart(name: String, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).focusRing(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "Stop $name" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(30.dp).border(2.dp, C.text3, CircleShape), contentAlignment = Alignment.Center) { Box(Modifier.size(9.dp).background(C.text)) }
    }

/** Each state has a shape of its own, so that the colour is not all there is. */
@Composable
internal fun Mark(p: Part, running: Boolean) {
    val state = if (!running && !p.ended) Part.STOPPED else p.state
    val grey = C.text3
    Box(Modifier.padding(top = 1.dp).size(22.dp), contentAlignment = Alignment.Center) {
        when (state) {
            Part.WAITING -> Box(Modifier.size(18.dp).drawBehind { drawCircle(grey, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))) })
            Part.WORKING -> Box(Modifier.size(20.dp).border(2.dp, C.amber, CircleShape), contentAlignment = Alignment.Center) { Lamp(C.amber, pulse = true) }
            Part.DONE -> Icon(Ic.Check, null, tint = C.green)
            Part.FAILED -> Icon(Ic.Close, null, tint = C.accentText)
            else -> Box(Modifier.size(14.dp).drawBehind { drawLine(grey, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5.dp.toPx()) })
        }
    }
}

/** A screen reader hears that the parts have begun, and then each one that ends. Not every line in between. */
@Composable
internal fun Heard(s: ToolStep) {
    var was by remember(s.id) { mutableStateOf(emptyList<Part>()) }
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(s.parts) { PartWords.heard(was, s.parts).let { if (it.isNotEmpty()) view.announceForAccessibility(it) }; was = s.parts }
}
