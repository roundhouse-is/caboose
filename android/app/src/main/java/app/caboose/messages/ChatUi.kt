package app.caboose.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.Caps
import app.caboose.data.Prefs
import app.caboose.ui.*
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.UUID

private val rDay = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)

@Composable
internal fun ChatRow(s: ChatSummary, now: Long, onOpen: () -> Unit, onSummarise: () -> Unit, onDraft: () -> Unit) {
    Panel(Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(if (s.newCount > 0) C.amber else C.edge)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.contact.name, style = T.bold, color = C.text)
                        if (s.contact.group) Tag("Group")
                    }
                    Text("${Say.app(s.app)}${if (s.contact.group) " group" else ""}. ${s.text}", style = T.small, color = C.text2)
                }
            }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlineButton("Summarise", onClick = onSummarise)
                OutlineButton("Draft a reply", onClick = onDraft)
            }
        }
    }
}

@Composable
private fun Tag(text: String) {
    Box(Modifier.border(2.dp, C.edge, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
        Text(text.uppercase(), style = T.label, color = C.text2)
    }
}

@Composable
internal fun ChatPage(
    c: Contact, app: MsgApp, kept: ChatData, onKept: (ChatData) -> Unit, onPerson: () -> Unit,
    mode: String, done: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val conv = c.conv(app)
    val record = ChatKeep.chat(kept, app, conv)
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val unread = record?.let(ChatKeep::unread) ?: 0
    var rangeKey by rememberSaveable(c.id, app.name) { mutableStateOf(if (unread > 0) RangeKind.SinceRead.key else RangeKind.Today.key) }
    val kind = RangeKind.of(rangeKey) ?: RangeKind.Today
    val view = ChatKeep.view(kept, c, app, kind, now, zone)
    var request by remember { mutableIntStateOf(if (mode == "summarise") 1 else 0) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SummaryResult?>(null) }
    var shown by remember { mutableStateOf<RangeView?>(null) }
    fun ask() { request++ }

    LaunchedEffect(request, rangeKey) {
        if (request <= 0) return@LaunchedEffect
        running = true; result = null
        val nowRun = System.currentTimeMillis()
        val v = ChatKeep.view(ChatStore.get(ctx).data(nowRun), c, app, RangeKind.of(rangeKey) ?: RangeKind.Today, nowRun, zone)
        shown = v
        val r = Summariser.ask(Prefs.get(ctx).value, c.name, app, c.group, v, nowRun, zone)
        result = r; running = false
    }

    var draftOpen by rememberSaveable(c.id, app.name) { mutableStateOf(mode == "draft") }
    var instruction by rememberSaveable(c.id) { mutableStateOf("") }
    var drafting by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var draftNote by remember { mutableStateOf("") }
    var draftId by remember { mutableStateOf("") }
    var askedDraft by remember { mutableStateOf(false) }
    var clearAsk by remember { mutableStateOf(false) }; var clearFault by remember { mutableStateOf(false) }

    Note("${Say.app(app)}${if (c.group) " group" else ""}. Caboose stays quiet when messages arrive here.", Modifier.padding(top = 8.dp))
    TextAction("Settings for ${c.name}") { onPerson() }

    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RangeKind.entries.forEach { r ->
            Chip(r.label, kind == r) { rangeKey = r.key; result = null; shown = null; if (request > 0) ask() }
        }
    }

    if (view.lines.isEmpty() && !running && result == null) {
        Panel(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(view.emptyTitle, style = T.bold, color = C.text)
                Text(view.emptyBody, style = T.small, color = C.text2)
            }
        }
        PrimaryButton("Open ${Say.app(app)}", Modifier.fillMaxWidth().padding(top = 10.dp)) { DraftSend.openApp(ctx, app) }
    } else {
        Spacer(Modifier.height(12.dp))
        val v = shown ?: view
        kept.olderWords?.let {
            Panel(Modifier.padding(bottom = 10.dp), border = C.amber, fill = C.amberBg) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) { Lamp(C.amber); Text(it, style = T.small, color = C.text) }
            }
        }
        if (running) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.amber, pulse = true); Text("Summarising.", style = T.body, color = C.text)
            }
        } else if (result != null) {
            Text(v.title, style = T.bold, color = C.text)
            val r = result!!
            if (r.ok) {
                Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.points.forEach { p -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•", style = T.body, color = C.text); Text(p, style = T.body, color = C.text) } }
                }
            } else {
                Text("Your server did not answer, so there is no summary.", style = T.body, color = C.text, modifier = Modifier.padding(top = 6.dp))
                Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    r.fallback.forEach { line -> Text(line, style = T.small, color = C.text) }
                }
            }
            val gapText = ChatKeep.gapLine(app, v.lines, v.gaps, now, zone)
            val amber = v.gaps.isNotEmpty()
            Panel(Modifier.padding(top = 10.dp), border = if (amber) C.amber else C.line, fill = if (amber) C.amberBg else C.surface) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    if (amber) Lamp(C.amber)
                    Text(gapText, style = T.small, color = C.text)
                }
            }
        } else {
            Text("${view.lines.size} messages kept in this range.", style = T.body, color = C.text)
            PrimaryButton("Summarise", Modifier.fillMaxWidth().padding(top = 8.dp)) { ask() }
            val gapText = ChatKeep.gapLine(app, view.lines, view.gaps, now, zone)
            if (view.gaps.isNotEmpty()) {
                Panel(Modifier.padding(top = 8.dp), border = C.amber, fill = C.amberBg) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) { Lamp(C.amber); Text(gapText, style = T.small, color = C.text) }
                }
            }
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PrimaryButton("Draft a reply", onClick = { draftOpen = true })
            OutlineButton("Open ${Say.app(app)}") { DraftSend.openApp(ctx, app) }
        }
    }

    if (draftOpen) {
        Group("Draft a reply") {
            val lines = ChatKeep.lastLines(record, 12)
            if (lines.isEmpty()) {
                Note("No messages kept for this chat yet. Caboose can draft once WhatsApp has shown a message here.")
            } else {
                Panel {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        lines.forEach { line -> Text(line, style = T.small, color = C.text2) }
                    }
                }
                Note("What should it say?", Modifier.padding(top = 8.dp))
                Field(instruction, "Optional: make it 8, not 7", singleLine = false, label = "What should it say?") { instruction = it.take(Limits.MAX_DRAFT) }
                PrimaryButton(if (drafting) "Drafting" else "Draft", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !drafting) {
                    drafting = true; draftNote = ""
                    scope.launch {
                        val nowAsk = System.currentTimeMillis()
                        val rec = ChatKeep.chat(ChatStore.get(ctx).data(nowAsk), app, conv)
                        val v = Drafter.askChat(Prefs.get(ctx).value, c, app, c.group, ChatKeep.lastLines(rec, 12), instruction)
                        drafting = false
                        if (!v.ok) { draft = ""; draftNote = "Your server did not answer, so there is no draft."; askedDraft = true }
                        else if (v.sensitive || v.draft.isBlank()) { draft = ""; draftNote = "The draft was held back. Write it yourself in ${Say.app(app)}."; askedDraft = true }
                        else {
                            draft = v.draft; draftNote = ""; askedDraft = true
                            draftId = UUID.randomUUID().toString().take(8)
                            val rd = RequestedDraft(draftId, c.id, c.name, app, conv, c.group, draft, nowAsk)
                            val next = ChatStore.get(ctx).update { d, at -> ChatKeep.addDraft(d, rd, at) }
                            onKept(next)
                        }
                    }
                }
                if (draftNote.isNotBlank()) Note(draftNote)
                if (draft.isNotBlank()) {
                    Panel(Modifier.padding(top = 10.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.group) Text("Goes to the whole group", style = T.small, color = C.text2)
                            Text(draft, style = T.body, color = C.text)
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                PrimaryButton("Send to ${c.name}" + if (c.group) " (the whole group)" else "") {
                                    val text = draft
                                    scope.launch {
                                        val action = MessageListener.replyFor(app, conv)
                                        val live = action != null
                                        val sent = DraftSend.send(text, live, { action?.let { Replier.fire(it, text, ctx) } ?: false }, { Replier.copy(ctx, text) }, { DraftSend.openApp(ctx, app) }, Consent.UserTap)
                                        val at = System.currentTimeMillis()
                                        if (sent) {
                                            MsgStore.get(ctx).add(LogEntry(at, c.name, app, Event.SentByYou))
                                            draftNote = "Sent to ${c.name}."
                                        } else {
                                            MsgStore.get(ctx).add(LogEntry(at, c.name, app, Event.Expired, note = "reply gone, draft copied"))
                                            draftNote = "Copied. Open ${Say.app(app)} and paste it."
                                        }
                                        val left = draftId; val next = ChatStore.get(ctx).update { d, now -> ChatKeep.removeDraft(d, left, now) }
                                        onKept(next); draft = ""; draftId = ""
                                    }
                                }
                                OutlineButton(if (drafting) "Copy" else "Copy") { Replier.copy(ctx, draft); draftNote = "Copied." }
                                TextAction("Dismiss", C.text2) {
                                    if (draftId.isNotBlank()) { val left = draftId; onKept(ChatStore.get(ctx).update { d, now -> ChatKeep.removeDraft(d, left, now) }) }
                                    draft = ""; draftId = ""; draftNote = ""
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // What does not open cannot be deleted either, and a promise to do it later would be lost with the app.
    if (kept.shut == null) Group("This chat") {
        OutlineButton("Clear this chat", Modifier.fillMaxWidth().padding(top = 4.dp), C.accentText) { clearFault = false; clearAsk = true }
    }
    if (clearAsk) AlertDialog(onDismissRequest = { clearAsk = false }, containerColor = C.surface, title = { Text("Clear ${c.name}?", style = T.bold, color = C.text) },
        text = { Text("Caboose deletes the kept messages and gaps for this chat. This cannot be undone." + if (clearFault) "\n\nThis phone could not delete them now. Nothing was changed. Try again." else "", style = T.small, color = if (clearFault) C.accentText else C.text2) },
        confirmButton = { TextAction("Clear", C.accentText) { ChatStore.get(ctx).delete { d, at -> ChatKeep.clearChat(d, app, conv, at) }?.let { onKept(it); clearAsk = false; done() } ?: run { clearFault = true } } },
        dismissButton = { TextAction("Cancel", C.text2) { clearAsk = false } })
}
