package app.caboose.browser

import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.collectAsState
import app.caboose.ui.C
import app.caboose.ui.CardShape
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.PillShape
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Stencil
import app.caboose.ui.T

private val Red = Color(0xFFE5484D)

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
    Dialog(onDismissRequest = { if (running) confirmClose = true else Browser.hide() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (running) confirmClose = true else Browser.hide() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = C.text) }
                Text(ui.url.substringAfter("://").take(60), style = T.mono, color = C.text2, maxLines = 1, modifier = Modifier.weight(1f))
            }
            StateStrip(ui)
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { _ -> Browser.view()!!.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize())
            }
            ui.approval?.let { ApprovalCard(it) }
            Trace(ui.trace)
            Controls(ui)
        }
    }
    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("The browser is working") },
        text = { Text("Stop it, or keep watching. Caboose does not browse in the background.") },
        confirmButton = { TextButton(onClick = { confirmClose = false; Browser.stop(); Browser.hide() }) { Text("Stop", color = Red) } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Keep watching") } },
    )
}

@Composable
private fun StateStrip(ui: BrowserUi) {
    val color = when (ui.mode) { Mode.Running, Mode.Waiting, Mode.Yours -> C.amber; Mode.Stopped -> C.text3; Mode.Idle -> C.text3 }
    val copy = when (ui.mode) {
        Mode.Idle -> "Ready."
        Mode.Running -> "Working. Step ${ui.step}."
        Mode.Waiting -> "Needs your OK."
        Mode.Yours -> "You are driving. Hand back when you are done."
        Mode.Stopped -> "Stopped. Nothing more will be done."
    }
    Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = if (color == C.amber) 0.14f else 0.05f)).padding(horizontal = 14.dp, vertical = 8.dp)
        .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "${ui.mode.tag}. $copy" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(color, pulse = ui.mode == Mode.Running)
        Stencil(ui.mode.tag, color = C.text)
        Text(copy, style = T.small, color = C.text2)
    }
}

@Composable
private fun ApprovalCard(a: Approval) {
    Column(Modifier.fillMaxWidth().padding(10.dp).clip(CardShape).border(BorderStroke(2.dp, C.amber), CardShape).background(C.surface)
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = "${a.title}. ${a.host}. ${a.lines.joinToString(". ")}. ${a.consequence}" }) {
        Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true); Stencil(a.title, color = C.text)
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.host, style = T.mono, color = C.text2)
            a.lines.forEach { Text(it, style = T.bold, color = C.text) }
            Text(a.consequence, style = T.small, color = C.text2)
        }
        Row(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Not now") { Browser.answer("no") }
            if (a.always) OutlineButton("Always for this site") { Browser.answer("always") }
            PrimaryButton("Allow once") { Browser.answer("once") }
        }
    }
}

@Composable
private fun Trace(trace: List<TraceStep>) {
    if (trace.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Stencil("Trace")
        trace.takeLast(3).forEach { Text("${if (it.state == "running") "*" else "o"} ${it.verb}: ${it.target}  ${it.state}", style = T.mono, color = C.text2, maxLines = 1) }
    }
}

@Composable
private fun Controls(ui: BrowserUi) {
    Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        when (ui.mode) {
            Mode.Yours -> OutlineButton("Hand back", Modifier.weight(1f)) { Browser.handBack() }
            Mode.Stopped -> OutlineButton("Run again", Modifier.weight(1f)) { Browser.rearm() }
            Mode.Running -> OutlineButton("Take over", Modifier.weight(1f)) { Browser.takeOver() }
            else -> Box(Modifier.weight(1f))
        }
        // Stop is always drawn and always red. The agent has no way to hide or press it.
        Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(PillShape).background(Red).semantics { contentDescription = "Stop Caboose" }
            .clickable(onClickLabel = "Stop", role = Role.Button) { Browser.stop() }, contentAlignment = Alignment.Center) {
            Text("STOP", style = T.bold, color = Color.White)
        }
    }
}
