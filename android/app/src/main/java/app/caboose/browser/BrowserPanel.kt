package app.caboose.browser

import androidx.compose.ui.text.style.TextOverflow
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.LocalLifecycleOwner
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

/** The page of one task over the app. Only the person opens it. */
@Composable
fun BrowserPanelHost() {
    val t by Browser.shown.collectAsState()
    val owner = LocalLifecycleOwner.current
    // Counts each time the app comes to the screen, when the page is put back into its window.
    var up by remember { mutableIntStateOf(0) }
    val frame = remember { arrayOfNulls<ViewGroup>(1) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) { up++; Browser.panelUp.value = true }
            // Compose draws nothing more from here on, so the page is taken out by hand.
            if (e == Lifecycle.Event.ON_STOP) { Browser.panelUp.value = false; frame[0]?.let { Browser.shown.value?.tuck(it) } }
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); Browser.panelUp.value = false }
    }
    t?.let { key(it) { PagePanel(it, up, frame) } }
}

@Composable
private fun PagePanel(t: BrowserTask, up: Int, frame: Array<ViewGroup?>) {
    val ui by t.ui.collectAsState(); val page by t.page.collectAsState()
    val modes by remember { Browser.modes }.collectAsState(emptyList())
    FullScreenDialog(C.bg, Browser::hide) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            // A screen reader comes into a new window before the question is measured, and would stand on Close. Not now, Stop and Back do the same here.
            val bar = if (ui.approval == null) Modifier else Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { }
            Row(bar.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = Browser::hide, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = C.text) }
                Column(Modifier.weight(1f)) {
                    // With one task there is nothing to mix up.
                    if (modes.any { it.first !== t }) Text(nameOf(t), style = T.small, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Without words it would be a silent stop for a screen reader.
                    if (ui.url.isNotEmpty()) Text(ui.url.substringAfter("://").take(60), style = T.mono, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // One thing asks at a time: the card below says what is needed.
            ui.turn?.let { TurnCard(it, ui.host) } ?: if (ui.approval == null) t.errand?.let { ErrandLine(it, ui) } ?: StateStrip(ui) else Unit
            val bigAsk = ui.approval != null && app.caboose.ui.bigText()
            if (!bigAsk) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    page?.let { w -> key(w, up) {
                        AndroidView(factory = { c -> FrameLayout(c).also { f -> t.shown(w, f); frame[0] = f } }, modifier = Modifier.fillMaxSize(),
                            // An empty page is no stop for a screen reader.
                            update = { it.importantForAccessibility = if (ui.drawn) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS },
                            onRelease = { t.tuck(it) })
                    } }
                    // An empty view is white and takes touches. A page without a colour of its own needs that white, so it is covered and not coloured.
                    if (!ui.drawn) Box(Modifier.fillMaxSize().background(C.bg).pointerInput(Unit) {})
                }
            }
            // A question is read before the page it is about.
            Column(Modifier.then(if (bigAsk) Modifier.weight(1f, fill = false) else Modifier).then(if (ui.approval == null) Modifier else Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f })) {
                // Where the window is too short for both, the question scrolls and Stop keeps its place.
                ui.approval?.let { ApprovalCard(it, Modifier.weight(1f, fill = false)) { r -> t.answer(it, r) } }
                // The page needs the room while the user types into it.
                if (ui.mode != Mode.Yours && ui.approval == null && t.errand == null) Trace(ui.trace)
                Controls(t, ui)
            }
        }
    }
}

internal const val PRIVATE_PANEL_IDLE = "Nothing is kept when you close this."

@Composable
private fun StateStrip(ui: BrowserUi) {
    val color = when (ui.mode) { Mode.Running, Mode.Waiting, Mode.Yours -> C.amber; else -> C.text3 }
    // The panel is on screen only once the browser was used, so idle means finished here.
    val baseTag = if (ui.mode == Mode.Idle) "Done" else ui.mode.tag
    val tag = if (ui.privateTask) "Private · $baseTag" else baseTag
    val copy = when (ui.mode) {
        Mode.Idle -> if (ui.privateTask) PRIVATE_PANEL_IDLE else "The answer is in the chat."
        Mode.Running -> "Step ${ui.step}."
        Mode.Waiting -> "Needs your OK."
        else -> ui.doing()
    }
    Row(Modifier.fillMaxWidth().background(if (color == C.amber) C.amberBg else C.surface2).padding(horizontal = 14.dp, vertical = 8.dp)
        .clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$tag. $copy" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(color, pulse = ui.mode == Mode.Running)
        if (app.caboose.ui.bigText()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Stencil(tag, color = C.text)
                Text(copy, style = T.small, color = C.text2)
            }
        } else {
            Stencil(tag, color = C.text)
            Text(copy, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        }
    }
}

/** What the person came to the page for. Caboose does nothing here, so there is no lamp and no step. */
@Composable
private fun ErrandLine(e: Errand, ui: BrowserUi) {
    Text(if (ui.mode == Mode.Stopped) "The page did not open." else e.what, style = T.body, color = C.text,
        modifier = Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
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
private fun ApprovalCard(a: Approval, modifier: Modifier, answer: (String) -> Unit) {
    val showHost = a.act != null && a.host.isNotBlank() && a.lines.none { a.host in it }
    val spoken = (listOfNotNull(a.title, a.host.takeIf { showHost }) + a.lines + a.consequence).joinToString(". ") { it.trimEnd('.', '?') }
    Column(modifier.fillMaxWidth().padding(10.dp).clip(CardShape).border(BorderStroke(2.dp, C.amber), CardShape).background(C.surface).asksNow()
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = spoken }) {
        Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true); Stencil(a.title, color = C.text)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // A site approval names the host in its question.
            if (showHost) Text(a.host, style = T.mono, color = C.text2)
            a.lines.forEachIndexed { idx, line ->
                Text(line, style = if (idx == 0) T.bold else T.body, color = C.text)
            }
            Text(a.consequence, style = T.small, color = C.text2)
        }
        ApprovalButtons(always = "Always for this site".takeIf { a.always }, onNo = { answer(BrowserTask.NO) }, onAlways = { answer(BrowserTask.ALWAYS) }, onYes = { answer(BrowserTask.ONCE) })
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
private fun Controls(t: BrowserTask, ui: BrowserUi) {
    ButtonPair(Modifier.padding(10.dp), gap = 10.dp) {
        when (ui.mode) {
            Mode.Yours -> if (ui.turn != null) PrimaryButton("Continue") { t.handBack() } else OutlineButton("Hand back") { t.handBack() }
            Mode.Running -> OutlineButton("Take over") { t.takeOver() }
            Mode.Idle, Mode.Stopped -> PrimaryButton(t.errand?.back ?: "Back to the chat") { Browser.hide() }
            Mode.Waiting, Mode.Queued -> {}
        }
        // Stop is drawn for as long as there is something to stop, and always red. The agent has no way to hide or press it.
        if (ui.mode.active) Box(Modifier.heightIn(min = 56.dp).clip(PillShape).background(C.accentFill)
            .clickable(onClickLabel = "Stop", role = Role.Button) { t.stop() }, contentAlignment = Alignment.Center) {
            Text("STOP", style = T.bold, color = Color.White, modifier = Modifier.semantics { contentDescription = "Stop Caboose" })
        }
    }
}
