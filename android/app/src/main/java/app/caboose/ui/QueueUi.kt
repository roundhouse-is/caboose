package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.agent.SendQueue
import app.caboose.data.QueuedMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val RECHECK_MS = 15_000L

/** Looks again for each server in use that is away, now and until it answers. */
private suspend fun AppVm.recheckAway() {
    recheck()
    GatewayLink.all.map { l -> l.values.any { it.link == Link.Down } }.distinctUntilChanged().collectLatest { if (it) lookForSpare(); while (it) { delay(RECHECK_MS); recheck() } }
}

/** The same for a screen that shows how the servers are. */
@Composable
fun RecheckAway(app: AppVm) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(app, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { app.recheckAway() } }
}

/** Runs while the chat is on screen: looks again for each server in use that is away, and sends what waits once it answers. */
@Composable
fun QueueRunner(vm: ChatVm, app: AppVm) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(vm, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { app.recheckAway() }
            vm.runQueue()
        }
    }
}

/** The one line above the composer while the gateway is away, or while another chat holds waiting messages. */
@Composable
fun QueueBanner(link: Link, note: String, all: List<QueuedMessage>, chat: String?, server: String = "", home: Boolean = false, by: String = "", onRetry: () -> Unit, onOpen: (String) -> Unit) {
    val offline = link == Link.Down
    val b = SendQueue.banner(offline, all, chat, server, home, by) ?: return
    Notice(C.amberBg, C.amber, {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(b.text, style = T.small, color = C.text)
            if (offline && server.isBlank() && !home) Text(note.ifBlank { "Cannot reach the server." }, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
        }
    }) {
        b.open?.let { id -> TextAction("Open") { onOpen(id) } }
        if (offline) TextAction("Retry now", onClick = onRetry)
    }
}

/** A line across the screen that says what is wrong, with what can be done at its end. With large text that goes below, so the words keep the width. */
@Composable
fun Notice(ground: Color, lamp: Color, words: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(ground).padding(horizontal = 16.dp, vertical = 2.dp)) {
    val big = bigText()
    Row(Modifier.padding(top = if (big) 6.dp else 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(lamp); Box(Modifier.weight(1f)) { words() }; if (!big) actions()
    }
    if (big) Row(Modifier.align(Alignment.End)) { actions() }
}

/** Asked once, under a message that waits. Waiting goes on until there is a yes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpareCard(a: Spare.Ask, onAnswer: (Boolean) -> Unit) = Panel(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(Spare.title(a), style = T.bold, color = C.text)
        Text(Spare.body(a), style = T.small, color = C.text2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextAction("Wait for my computer") { onAnswer(false) }
            TextAction("Ask ${a.name}") { onAnswer(true) }
        }
    }
}

/** A message that waits: the usual bubble, with its state and the only Edit in the thread. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QueuedRow(q: QueuedMessage, vm: ChatVm) {
    val (typed, files) = remember(q.content) { splitDocs(q.content) }
    val editing by vm.editing.collectAsStateWithLifecycle()
    val stale = SendQueue.stale(q, System.currentTimeMillis())
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        q.photoPaths.forEach { FileImage(it, Modifier.fillMaxWidth(0.6f), 600, desc = "Attached photo") }
        files.forEach { (name, status) -> DocCard(name, status) }
        if (typed.isNotBlank()) Box(Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) {
            SentWords(typed)
        }
        // What does not fit goes to the next line, so no word is broken.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(C.amber)
                if (stale) Text("Old. Send anyway?", style = T.small, color = C.text) else Stencil("Queued", C.text)
            }
            if (stale) TextAction("Send") { vm.sendAnyway(q) }
            TextAction("Edit", C.text2) { vm.editing.value = q.id }
            TextAction("Cancel", C.text2) { vm.cancelQueued(q) }
        }
    }
    if (editing == q.id) EditQueued(Quote.split(typed).second, onSave = { vm.editQueued(q, it) }) { vm.editing.value = null }
}

@Composable
private fun EditQueued(text: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var t by remember { mutableStateOf(text) }
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text("Edit message", style = T.bold, color = C.text) },
        text = { BasicTextField(t, { t = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().border(2.dp, C.edge, RoundedCornerShape(12.dp)).padding(12.dp).heightIn(min = 80.dp, max = 240.dp).semantics { contentDescription = "Message" }) },
        confirmButton = { TextAction("Save") { onSave(t) } },
        dismissButton = { TextAction("Keep as it was", C.text2, onClose) })
}
