package app.caboose.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.QueuedMessage
import app.caboose.folders.Exchanges
import app.caboose.folders.FolderTool
import app.caboose.turns.Turns
import kotlinx.coroutines.flow.combine

/**
 * How a chat shows as the sheet of a question asked from a folder page, see docs/design/folder-work.md. [seen] is the newest answer the person
 * had seen when the sheet opened: the New line stands above the first one after it. [dictate] starts the mic once, [retry] asks again when the answer failed. [onOpen] goes on with
 * another question of the folder in this sheet.
 */
class ChatSheet(val folder: String, val seen: Long, val dictate: Boolean, val retry: Boolean, val onClose: () -> Unit, val onOpen: (String) -> Unit)

/** What a question of a folder needs for its row in Work. */
private class Asked(val c: Conversation, val answer: Message?, val fault: Message?, val noted: Boolean)

/** The questions of folder [id] as the rows of its Work, kept current. */
@Composable
internal fun rememberWork(id: Long): List<Exchanges.Row> {
    val ctx = LocalContext.current
    val db = remember { AppDb.get(ctx) }
    val chats by remember(id) { db.dao().exchanges(id) }.collectAsStateWithLifecycle(emptyList())
    val said by remember(id) { db.dao().exchangeMessages(id) }.collectAsStateWithLifecycle(emptyList())
    val queue by remember { db.queue().all() }.collectAsStateWithLifecycle(emptyList())
    val running by Turns.running.collectAsStateWithLifecycle()
    // A running answer says what it does as it goes, and one that waits for an OK says so.
    val live by remember(running) { combine(running.map { t -> t.live }.ifEmpty { listOf(kotlinx.coroutines.flow.flowOf(null)) }) { it.toList() } }.collectAsStateWithLifecycle(emptyList())
    val s = Prefs.get(ctx).flow.collectAsStateWithLifecycle().value
    val seen = s.chatSeen; val floor = s.seenFloor
    return remember(chats, said, queue, running, live, seen, floor) {
        val by = said.groupBy { it.conversationId }
        chats.map { c ->
            val l = by[c.id].orEmpty()
            val answer = l.lastOrNull { it.role == "assistant" && it.kind != "error" }
            val fault = l.lastOrNull { it.role == "assistant" }?.takeIf { it.kind == "error" }
            Asked(c, answer, fault, l.any { it.kind == FolderTool.KIND && noted(it.content) })
        }.map { a -> row(a, running.firstOrNull { it.chat == a.c.id }?.live?.value, running.any { it.chat == a.c.id && it.busy }, queue.any { it.conversationId == a.c.id }, app.caboose.data.isUnseenAnswer(a.answer?.id, seen[a.c.id], floor)) }
    }
}

/** True when a card of the folder tool kept something that is still there. */
private fun noted(card: String): Boolean {
    val r = FolderTool.receipt(card) ?: return FolderTool.noted(card).isNotEmpty()
    return !r.undone && r.action in setOf("note", "change", "add") && (r.entries.isNotEmpty() || r.mails.isNotEmpty())
}

private fun row(a: Asked, live: LiveTurn?, busy: Boolean, waits: Boolean, unseen: Boolean): Exchanges.Row {
    val (state, line) = when {
        live?.gate != null -> Exchanges.State.Waiting to WAITING
        busy -> Exchanges.State.Working to (live?.line?.ifBlank { null } ?: WRITING)
        waits -> Exchanges.State.Failed to KEPT
        a.fault != null -> Exchanges.State.Failed to a.fault.content
        else -> Exchanges.State.Done to Exchanges.line(a.answer?.content.orEmpty(), a.noted)
    }
    return Exchanges.Row(a.c.id, a.c.title, line, state, a.c.updatedAt, unseen && state == Exchanges.State.Done)
}

internal const val WAITING = "Waiting for your OK"
internal const val WRITING = "Writing the answer"
internal const val KEPT = "Your server did not answer. Your question is kept."

/** Work on the folder page: what needs the person, what runs, two recent lines and one line for the rest. Nothing when nothing was asked. */
@Composable
internal fun WorkPart(rows: List<Exchanges.Row>, onOpen: (Exchanges.Row) -> Unit, onRetry: (Exchanges.Row) -> Unit, onAll: () -> Unit) {
    val now = System.currentTimeMillis()
    val big = bigText()
    val p = remember(rows, big) { Exchanges.part(rows, now, big) }
    if (!p.shown) return
    Column(Modifier.semantics { contentDescription = "Work" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("Work")
        Panel {
            var first = true
            @Composable fun group(title: String, l: List<Exchanges.Row>) {
                if (l.isEmpty()) return
                if (!first) Rule(); first = false
                Stencil(title, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp).semantics { heading() })
                l.forEachIndexed { i, r -> if (i > 0) Rule(); WorkRow(r, now, { onOpen(r) }, { onRetry(r) }) }
            }
            group("Needs you · ${p.needs.size}", p.needs)
            group("Working · ${p.working.size}", p.working)
            group("Recent", p.recent)
            p.summary?.let { s ->
                if (!first) Rule()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(RoundedCornerShape(8.dp)).clickable(onClickLabel = "show all questions", role = Role.Button, onClick = onAll)
                    .padding(horizontal = 14.dp, vertical = 10.dp).clearAndSetSemantics { contentDescription = "$s. Show all" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                    Text("Show all", style = T.body, color = C.text)
                    Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** One question: its mark, title, line and time. A failed one has Try again under it. */
@Composable
internal fun WorkRow(r: Exchanges.Row, now: Long, onOpen: () -> Unit, onRetry: () -> Unit) {
    val needs = r.state == Exchanges.State.Waiting || r.state == Exchanges.State.Failed
    val time = if (r.state == Exchanges.State.Working) Exchanges.started(r.at, now) else Exchanges.stamp(r.at, now)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(RoundedCornerShape(8.dp)).clickable(onClickLabel = "open this question", role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp).clearAndSetSemantics { contentDescription = listOfNotNull(r.title, r.line.ifBlank { null }, time, if (r.unseen) "New answer" else null).joinToString(". ") },
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 7.dp).size(10.dp), contentAlignment = Alignment.Center) {
                when {
                    needs || r.state == Exchanges.State.Working -> Lamp(C.amber)
                    r.unseen -> Box(Modifier.size(9.dp).clip(CircleShape).background(C.accent))
                    else -> Box(Modifier.size(9.dp).clip(CircleShape).border(1.5.dp, C.edge, CircleShape))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(r.title, style = T.bold, color = C.text)
                if (r.line.isNotBlank()) Text(r.line, style = if (needs) T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) else T.small, color = if (needs) C.amberText else C.text2)
                Text(time, style = T.small, color = C.text2)
            }
            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.padding(top = 3.dp).size(18.dp))
        }
        if (r.state == Exchanges.State.Failed) PrimaryButton("Try again", Modifier.padding(start = 34.dp, end = 14.dp, bottom = 12.dp), spoken = "Try again: ${r.title}", onClick = onRetry)
    }
}

/** Show all: every question of the folder, newest first, after a search field. */
@Composable
internal fun WorkAll(folder: String, rows: List<Exchanges.Row>, onOpen: (Exchanges.Row) -> Unit, onRetry: (Exchanges.Row) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var q by rememberSaveable { mutableStateOf("") }
    val now = System.currentTimeMillis()
    val groups = remember(rows, q) { Exchanges.groups(Exchanges.search(rows, q), now) }
    Column(Modifier.fillMaxSize().background(C.bg).navigationBarsPadding()) {
        ScreenBar("Work · $folder", calm = true, fit = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("search") { SearchField(q, "Search this folder", spoken = "Search the questions of this folder") { q = it } }
            if (groups.isEmpty()) item("none") { Text("No question has these words.", style = T.body, color = C.text2, modifier = Told.padding(vertical = 8.dp)) }
            for ((title, l) in groups) item(title) {
                Part(title) { l.forEachIndexed { i, r -> if (i > 0) Rule(); WorkRow(r, now, { onOpen(r) }, { onRetry(r) }) } }
            }
        }
    }
}

/** The box at the foot of a folder page. It looks like the text box of a chat, and opens the sheet of a new question. */
@Composable
internal fun MessageBox(solid: Boolean, modifier: Modifier, canDictate: Boolean, onDictate: () -> Unit, onType: () -> Unit) {
    val big = bigText()
    Column(modifier.fillMaxWidth().boxGround(solid).padding(start = if (big) 8.dp else 16.dp, end = if (big) 8.dp else 16.dp, top = 4.dp, bottom = 12.dp).navigationBarsPadding()) {
        if (solid) { Rule(color = C.line); Spacer(Modifier.height(4.dp)) }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(C.surface).border(2.dp, C.edge, RoundedCornerShape(28.dp)).holdsTouch().padding(horizontal = if (big) 2.dp else 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "write a question about this folder", role = Role.Button, onClick = onType)
                .semantics { contentDescription = "Message" }, contentAlignment = Alignment.CenterStart) {
                FitLabel("Message", T.body, C.text3, Modifier.padding(start = 16.dp))
            }
            if (canDictate) IconBtn(Ic.Mic, "Dictate", onClick = onDictate)
        }
    }
}

/** The sheet of a question over the folder page. It takes the whole screen at the largest text. */
@Composable
internal fun ExchangeSheet(vm: ChatVm, app: AppVm, sheet: ChatSheet) {
    BackHandler(onBack = sheet.onClose)
    val big = bigText()
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        // The page stays in sight above the sheet, and a tap on it closes the question.
        Box(Modifier.fillMaxSize().background(C.bg.copy(alpha = 0.6f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "close the question", onClick = sheet.onClose))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (big) 1f else 0.86f).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(C.bg)
            .border(2.dp, C.line, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))) {
            ChatScreen(vm, app, onLibrary = null, sheet = sheet)
        }
    }
}

/** The top of the sheet: the question's name and Close. While an answer is [going], one quiet line says that closing does not stop it. */
@Composable
internal fun SheetBar(title: String, onClose: () -> Unit, going: Boolean = false) = Column {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
        TextAction("Close", C.text, "Close this question", onClose)
    }
    if (going) Text(KEEPS_GOING, style = T.small, color = C.text2, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
    Rule()
}

internal const val KEEPS_GOING = "Keeps going if you close this."

/** A new question before its first message. */
@Composable
internal fun SheetStart(folder: String, folded: String?, modifier: Modifier, /** For what lies over its end. */ room: Dp, onOpen: (String) -> Unit) =
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp).padding(bottom = room), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (folded != null) FoldedLine(folded, onOpen)
        Text("Ask about $folder.", style = T.body, color = C.text2)
    }

/** The question that quiet ended in this sheet, folded to one line that opens it again. */
@Composable
internal fun FoldedLine(id: String, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val c by remember(id) { AppDb.get(ctx).dao().conversationFlow(id) }.collectAsStateWithLifecycle(null)
    val title = c?.title ?: return
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(RoundedCornerShape(8.dp)).clickable(onClickLabel = "open it", role = Role.Button) { onOpen(id) }
        .clearAndSetSemantics { contentDescription = "Earlier question: $title" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Earlier question: $title", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp))
    }
}

/** Where what came while the person was away begins. */
@Composable
internal fun NewLine() = Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.weight(1f).height(2.dp).background(C.accent))
    Text("New", style = T.label, color = C.accentText)
    Box(Modifier.weight(1f).height(2.dp).background(C.accent))
}

/** The end of a question that was closed. Typing goes on with it, so there is no button. */
@Composable
internal fun ClosedLine(at: Long) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Rule()
    Text(Exchanges.closed(at, System.currentTimeMillis()), style = T.small, color = C.text2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

/** The message the New line stands above: the first answer after [seen], found once when the question is opened, so an answer that comes while it is open gets none. */
@Composable
internal fun newLineAt(chat: String?, messages: List<Message>, seen: Long): Long? {
    val ready = messages.isNotEmpty() && messages.first().conversationId == chat
    return remember(chat, ready) {
        if (!ready) null
        else Exchanges.newAt(messages.map { it.role == "assistant" && it.kind != "error" }, messages.count { it.id <= seen })?.let { messages[it].id }
    }
}
