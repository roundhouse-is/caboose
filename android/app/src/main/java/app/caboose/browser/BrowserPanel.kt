package app.caboose.browser

import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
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
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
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
import app.caboose.ui.ApprovalButtons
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
        // Android fits a dialog between the system bars, but its content is measured for the whole screen: Stop fell off the bottom.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val lightBars = C.bg.luminance() > 0.5f
        SideEffect {
            window ?: return@SideEffect
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setDimAmount(0f)
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            if (Build.VERSION.SDK_INT >= 30) window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            }
            WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = lightBars; isAppearanceLightNavigationBars = lightBars }
        }
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (running) confirmClose = true else Browser.hide() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = C.text) }
                Text(ui.url.substringAfter("://").take(60), style = T.mono, color = C.text2, maxLines = 1, modifier = Modifier.weight(1f))
            }
            // One thing asks at a time: the card below says what is needed.
            ui.turn?.let { TurnCard(it, ui.host) } ?: if (ui.approval == null) StateStrip(ui) else Unit
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { _ -> Browser.view()!!.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize())
            }
            ui.approval?.let { ApprovalCard(it) }
            // The page needs the room while the user types into it.
            if (ui.mode != Mode.Yours && ui.approval == null) Trace(ui.trace)
            Controls(ui)
        }
    }
    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("The browser is working") },
        text = { Text("Stop it, or close the page and let it work. The chat shows what it does, with Stop and Open.") },
        confirmButton = { TextButton(onClick = { confirmClose = false; Browser.stop(); Browser.hide() }) { Text("Stop", color = Red) } },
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
    Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = if (color == C.amber) 0.14f else 0.05f)).padding(horizontal = 14.dp, vertical = 8.dp)
        .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$tag. $copy" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive; contentDescription = "${t.title}. $host. $copy" }) {
        Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber); Stencil(t.title, color = C.text)
        }
        Text(copy, style = T.small, color = C.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

@Composable
private fun ApprovalCard(a: Approval) {
    Column(Modifier.fillMaxWidth().padding(10.dp).clip(CardShape).border(BorderStroke(2.dp, C.amber), CardShape).background(C.surface)
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = (listOfNotNull(a.title, a.host.takeIf { a.act != null }) + a.lines + a.consequence).joinToString(". ") { it.trimEnd('.', '?') } }) {
        Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true); Stencil(a.title, color = C.text)
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
    Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        when (ui.mode) {
            Mode.Yours -> if (ui.turn != null) PrimaryButton("Continue", Modifier.weight(1f)) { Browser.handBack() } else OutlineButton("Hand back", Modifier.weight(1f)) { Browser.handBack() }
            Mode.Running -> OutlineButton("Take over", Modifier.weight(1f)) { Browser.takeOver() }
            Mode.Idle, Mode.Stopped -> PrimaryButton("Back to the chat", Modifier.weight(1f)) { Browser.hide() }
            Mode.Waiting -> Box(Modifier.weight(1f))
        }
        // Stop is drawn for as long as there is something to stop, and always red. The agent has no way to hide or press it.
        if (ui.mode.active) Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(PillShape).background(Red).semantics { contentDescription = "Stop Caboose" }
            .clickable(onClickLabel = "Stop", role = Role.Button) { Browser.stop() }, contentAlignment = Alignment.Center) {
            Text("STOP", style = T.bold, color = Color.White)
        }
    }
}
