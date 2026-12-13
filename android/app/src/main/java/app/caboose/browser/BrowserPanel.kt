package app.caboose.browser

import androidx.compose.ui.text.style.TextOverflow
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import app.caboose.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.collectAsState
import app.caboose.ui.ApprovalButtons
import app.caboose.ui.C
import app.caboose.ui.CardShape
import app.caboose.ui.FullScreenDialog
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.PillShape
import app.caboose.ui.ButtonPair
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Stencil
import app.caboose.ui.asksNow
import app.caboose.ui.T

/** The browser panel over the app. It exists only while the agent has the browser open. */
@Composable
fun BrowserPanelHost() {
    val ui by Browser.ui.collectAsState()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, ui.visible) {
        val o = LifecycleEventObserver { _, _ -> Browser.panelResumed = ui.visible && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        owner.lifecycle.addObserver(o)
        Browser.panelResumed = ui.visible && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose { owner.lifecycle.removeObserver(o); Browser.panelResumed = false }
    }
    if (ui.visible && Browser.view() != null) Panel(ui)
}

@Composable
private fun Panel(ui: BrowserUi) {
    var confirmClose by remember { mutableStateOf(false) }
    val running = ui.mode == Mode.Running || ui.mode == Mode.Waiting
    FullScreenDialog(C.bg, { if (running) confirmClose = true else Browser.hide() }) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            // A screen reader comes into a new window before the question is measured, and would stand on Close. Not now, Stop and Back do the same here.
            val bar = if (ui.approval == null) Modifier else Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { }
            Row(bar.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (running) confirmClose = true else Browser.hide() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = C.text) }
                // Without words it would be a silent stop for a screen reader.
                if (ui.url.isNotEmpty()) Text(ui.url.substringAfter("://").take(60), style = T.mono, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            // One thing asks at a time: the card below says what is needed.
            ui.turn?.let { TurnCard(it, ui.host) } ?: if (ui.approval == null) StateStrip(ui) else Unit
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { _ -> Browser.view()!!.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize(),
                    // An empty page is no stop for a screen reader.
                    update = { it.importantForAccessibility = if (ui.drawn) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS })
                // An empty view is white and takes touches. A page without a colour of its own needs that white, so it is covered and not coloured.
                if (!ui.drawn) Box(Modifier.fillMaxSize().background(C.bg).pointerInput(Unit) {})
            }
            // A question is read before the page it is about.
            Column(if (ui.approval == null) Modifier else Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f }) {
                // Where the window is too short for both, the question scrolls and Stop keeps its place.
                ui.approval?.let { ApprovalCard(it, Modifier.weight(1f, fill = false)) }
                // The page needs the room while the user types into it.
                if (ui.mode != Mode.Yours && ui.approval == null) Trace(ui.trace)
                Controls(ui)
            }
        }
    }
    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("The browser is working") },
        text = { Text("Stop it, or close the page and let it work. The chat shows what it does, with Stop and Open.") },
        confirmButton = { TextButton(onClick = { confirmClose = false; Browser.stop(); Browser.hide() }) { Text("Stop", color = C.accentText) } },
        dismissButton = { TextButton(onClick = { confirmClose = false; Browser.hide() }) { Text("Let it work") } },
    )
}

@Composable
private fun StateStrip(ui: BrowserUi) {
    val color = when (ui.mode) { Mode.Running, Mode.Waiting, Mode.Yours -> C.amber; Mode.Stopped -> C.text3; Mode.Idle -> C.text3 }
    // The panel is on screen only once the browser was used, so idle means finished here.
    val tag = if (ui.mode == Mode.Idle) "Done" else ui.mode.tag
    val copy = when (ui.mode) {
        Mode.Idle -> "The answer is in the chat."
        Mode.Running -> "Working. Step ${ui.step}."
        Mode.Waiting -> "Needs your OK."
        Mode.Yours -> "You are driving. Hand back when you are done."
        Mode.Stopped -> "Stopped. Nothing more will be done."
    }
    Row(Modifier.fillMaxWidth().background(if (color == C.amber) C.amberBg else C.surface2).padding(horizontal = 14.dp, vertical = 8.dp)
        .clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$tag. $copy" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(color, pulse = ui.mode == Mode.Running)
        Stencil(tag, color = C.text)
        Text(copy, style = T.small, color = C.text2)
    }
}

/** Why the agent stopped and whose turn it is, in the app's own words. The page below is the user's until they tap Continue. */
@Composable
private fun TurnCard(t: YourTurn, host: String) {
    val copy = t.copy("page", "tap Continue")
    Column(Modifier.fillMaxWidth().padding(10.dp).clip(CardShape).border(BorderStroke(2.dp, C.amber), CardShape).background(C.surface)
        .clearAndSetSemantics { liveRegion = LiveRegionMode.Assertive; contentDescription = "${t.title}. $host. $copy" }) {
        Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber); Stencil(t.title, color = C.text)
        }
        Text(copy, style = T.small, color = C.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

@Composable
private fun ApprovalCard(a: Approval, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(10.dp).clip(CardShape).border(BorderStroke(2.dp, C.amber), CardShape).background(C.surface).asksNow()
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = (listOfNotNull(a.title, a.host.takeIf { a.act != null }) + a.lines + a.consequence).joinToString(". ") { it.trimEnd('.', '?') } }) {
        Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true); Stencil(a.title, color = C.text)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // A site approval names the host in its question.
            if (a.act != null) Text(a.host, style = T.mono, color = C.text2)
            a.lines.forEach { Text(it, style = T.bold, color = C.text) }
            Text(a.consequence, style = T.small, color = C.text2)
        }
        ApprovalButtons(always = "Always for this site".takeIf { a.always }, onNo = { Browser.answer("no") }, onAlways = { Browser.answer("always") }, onYes = { Browser.answer("once") })
    }
}

@Composable
private fun Trace(trace: List<TraceStep>) {
    if (trace.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Stencil("Steps")
        trace.takeLast(3).forEach { Text("${it.verb} ${it.target}, ${it.state}", style = T.small, color = C.text2, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Controls(ui: BrowserUi) {
    ButtonPair(Modifier.padding(10.dp), gap = 10.dp) {
        when (ui.mode) {
            Mode.Yours -> if (ui.turn != null) PrimaryButton("Continue") { Browser.handBack() } else OutlineButton("Hand back") { Browser.handBack() }
            Mode.Running -> OutlineButton("Take over") { Browser.takeOver() }
            Mode.Idle, Mode.Stopped -> PrimaryButton("Back to the chat") { Browser.hide() }
            Mode.Waiting -> Box(Modifier)
        }
        // Stop is drawn for as long as there is something to stop, and always red. The agent has no way to hide or press it.
        if (ui.mode.active) Box(Modifier.heightIn(min = 56.dp).clip(PillShape).background(C.accentFill)
            .clickable(onClickLabel = "Stop", role = Role.Button) { Browser.stop() }, contentAlignment = Alignment.Center) {
            Text("STOP", style = T.bold, color = Color.White, modifier = Modifier.semantics { contentDescription = "Stop Caboose" })
        }
    }
}
