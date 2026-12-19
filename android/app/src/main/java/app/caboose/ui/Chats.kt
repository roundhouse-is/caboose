package app.caboose.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Meaning
import app.caboose.data.*
import app.caboose.agent.ExplainChats
import app.caboose.folders.HealthWords
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.turns.Turns
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val SEARCH_PAUSE_MS = 600L

/** An Explain chat's title while the lock is shut hides the paper's name. */
internal fun chatShownTitle(ctx: Context, c: Conversation): String =
    if (AppLock.applies(ctx) && AppLock.shut(ctx) && ExplainChats.of(ctx, c.id) != null) HealthWords.EXPLAIN_PLACEHOLDER else c.title

internal fun folderLabel(ctx: Context, chatId: String, folders: List<Folder>): String {
    val card = FolderChats.of(ctx, chatId)
    if (card.isEmpty()) return ""
    val id = FolderTool.folder(card)
    return folders.firstOrNull { it.id == id && FolderTool.of(card, it) }?.shown.orEmpty()
}

/** The row of one saved chat. [marked] is the chat just left: a solid ground and a 4 dp bar, never colour alone. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatRow(
    c: Conversation,
    subtitle: String,
    folderName: String = "",
    writing: Boolean = false,
    unseen: Boolean = false,
    marked: Boolean = false,
    /** The matching line of a search result, with the words in [query] in bold. */
    match: String = "",
    query: String = "",
    modifier: Modifier = Modifier,
    focus: FocusRequester? = null,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onTrack: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    val lockRevision = AppLock.revision
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val shownTitle = chatShownTitle(ctx, c)
    val menu = remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val ink = C.text
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().clip(shape).then(if (marked) Modifier.background(C.surface2).drawBehind {
            drawRect(ink, Offset(0f, 0f), Size(4.dp.toPx(), size.height))
        } else Modifier)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .then(if (focus != null) Modifier.focusRequester(focus).focusable() else Modifier)
                .combinedClickable(role = Role.Button, onClickLabel = "Open chat", onLongClickLabel = "More for this chat", onLongClick = { menu.value = true }, onClick = onOpen)
                .semantics { if (marked) selected = true }
                .padding(start = if (marked) 14.dp else 0.dp, end = 0.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (writing) Lamp(C.amber, pulse = true)
                        else if (unseen) Box(Modifier.size(9.dp).clip(CircleShape).background(C.accent).semantics { contentDescription = "Answer not seen" })
                        // Nothing cut: the bar of the chat may show only the start of it.
                        Text(shownTitle, style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val textLine = when {
                        writing -> "Writing an answer"
                        unseen -> "An answer is ready"
                        match.isNotBlank() -> match
                        else -> listOf(whenLabel(c.updatedAt), subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                    }
                    val strong = C.text
                    val shown = remember(textLine, query, strong) {
                        if (match.isBlank() || query.isBlank()) null
                        else {
                            val ranges = matchRanges(textLine, query)
                            if (ranges.isEmpty()) null else buildAnnotatedString {
                                var at = 0
                                ranges.forEach { r ->
                                    if (r.first > at) append(textLine.substring(at, r.first))
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = strong)) { append(textLine.substring(r.first, r.last + 1)) }
                                    at = r.last + 1
                                }
                                if (at < textLine.length) append(textLine.substring(at))
                            }
                        }
                    }
                    Text(shown ?: androidx.compose.ui.text.AnnotatedString(textLine), style = T.small, maxLines = upTo(2), overflow = TextOverflow.Ellipsis, color = C.text3)
                    if (folderName.isNotBlank()) Box(Modifier.padding(top = 5.dp).clip(PillShape).border(1.5.dp, C.edge, PillShape).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text(folderName, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                MoreMenu(listOfNotNull(MsgAction(if (c.pinned) "Unpin chat" else "Pin chat", run = onPin), onTrack?.let { MsgAction("Keep track of this", note = "A folder for what this chat is about", run = it) }, MsgAction("Delete chat", run = onDelete)), C.text3, "More for chat: $shownTitle", menu)
            }
        }
        Rule()
    }
}

/** A temporary chat that has words while the list is shown. It ends when another chat opens. */
@Composable
internal fun TemporaryChatRow(writing: Boolean, marked: Boolean = false, modifier: Modifier = Modifier, focus: FocusRequester? = null, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val ink = C.text
    val edge = C.edge
    Box(modifier.fillMaxWidth().clip(shape).then(if (marked) Modifier.background(C.surface2) else Modifier).drawBehind {
        if (marked) drawRect(ink, Offset(0f, 0f), Size(4.dp.toPx(), size.height))
        val w = 2.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx()), 0f)
        drawRoundRect(edge, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(14.dp.toPx()), style = Stroke(w, pathEffect = dash))
    }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).then(if (focus != null) Modifier.focusRequester(focus).focusable() else Modifier).clickable(role = Role.Button, onClickLabel = "Open temporary chat", onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = "Temporary chat. Not saved. Gone when you open another chat." }
            .padding(start = if (marked) 14.dp else 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (writing) Lamp(C.amber, pulse = true)
                    Text("Temporary chat", style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(if (writing) "Writing an answer" else "Not saved. Gone when you open another chat", style = T.small, color = C.text3, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The list of chats that is the root of the Chat tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(
    chat: ChatVm,
    markedId: String?,
    /** A counter that asks for the search box to take focus, from Recent chats. */
    focusSearch: Int = 0,
    onOpenChat: (String) -> Unit,
    onOpenTemporary: () -> Unit,
    onNewChat: () -> Unit,
    onDocument: (DocItem) -> Unit,
) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    var going by remember { mutableStateOf<Set<String>>(emptySet()) }
    val convs = remember(saved, going) { saved.filter { it.id !in going } }
    val answers by remember { dao.lastAnswers() }.collectAsStateWithLifecycle(emptyList())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lockRevision = AppLock.revision
    val running by Turns.running.collectAsStateWithLifecycle()
    val writingIds = remember(running) { running.mapNotNull { it.chat }.toSet() }
    val answerById = remember(answers) { answers.associate { it.conversationId to it.answerId } }
    val answerText = remember(answers) { answers.associate { it.conversationId to answerLine(it.content) } }
    val folderNames = remember(convs, folders) { convs.associate { it.id to folderLabel(ctx, it.id, folders) } }
    val temporary by chat.temporary.collectAsStateWithLifecycle()
    val tempConvId by chat.convId.collectAsStateWithLifecycle()
    val tempMessages by chat.messages.collectAsStateWithLifecycle()
    val tempActive = temporary && tempConvId != null && tempMessages.isNotEmpty()
    val snack = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val markedFocus = remember { FocusRequester() }
    var q by rememberSaveable { mutableStateOf("") }
    val find = remember { FocusRequester() }
    var hits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var matchLines by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val allPapers by remember { documents.items() }.collectAsStateWithLifecycle(null)
    var paperHits by remember { mutableStateOf<List<DocHit>>(emptyList()) }
    val searching = q.trim().length >= 2
    LaunchedEffect(q, focusSearch) { if (focusSearch > 0 && q.isEmpty()) runCatching { find.requestFocus() } }
    LaunchedEffect(q) {
        if (searching) {
            val rows = dao.searchMessageHits(likeEscape(q.trim()))
            hits = rows.map { it.conversationId }.toSet()
            matchLines = rows.groupBy { it.conversationId }.mapValues { (_, ms) -> ms.firstNotNullOfOrNull { matchingLine(it.content, q.trim()) }.orEmpty() }
        } else {
            hits = emptySet(); matchLines = emptyMap()
        }
    }
    LaunchedEffect(q, allPapers) { paperHits = if (searching) documents.find(q.trim(), allPapers.orEmpty()) else emptyList() }
    var near by remember { mutableStateOf<Meaning.Near?>(null) }
    LaunchedEffect(q) { near = null; if (searching) { delay(SEARCH_PAUSE_MS); near = Meaning.near(AppDb.get(ctx).meanings(), Prefs.get(ctx).value, q.trim()) } }
    val foundPapers = remember(q, allPapers, paperHits) { searchDocuments(q, allPapers.orEmpty(), paperHits) }
    val found = remember(q, convs, hits, folderNames) { search(q, convs, hits, emptyList(), emptyList(), folderNames) }
    val foundFolders = remember(q, folders, searching) { if (searching) folders.filter { it.shown.contains(q.trim(), true) || it.name.contains(q.trim(), true) } else emptyList() }
    val alikeChats = remember(near, convs, found) { val by = convs.associateBy { it.id }; similar(near?.chats.orEmpty(), by.keys, found.chats.map { it.id }).map(by::getValue) }
    val tracks = remember { chat.tracks() }

    fun remove(c: Conversation) = scope.launch {
        going = going + c.id
        var undo = false
        try { undo = snack.offerUndo(ctx, DocWords.deleted(chatShownTitle(ctx, c), documents.count(c.id))) }
        finally { if (undo) going = going - c.id else chat.deleteChat(c.id) }
    }

    @Composable fun row(c: Conversation) = ChatRow(
        c = c,
        subtitle = answerText[c.id].orEmpty(),
        folderName = folderNames[c.id].orEmpty(),
        writing = c.id in writingIds,
        unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id]),
        marked = c.id == markedId,
        match = matchLines[c.id].orEmpty(),
        query = q.trim(),
        onOpen = { chat.open(c.id); onOpenChat(c.id) },
        onPin = { scope.launch { dao.setPinned(c.id, !c.pinned) } },
        onTrack = if (tracks) ({ chat.open(c.id); onOpenChat(c.id); chat.keepTrack() }) else null,
        onDelete = { remove(c) },
    )

    // The marked row takes focus after the list has laid it out. A chat just left may sit outside the first screen.
    LaunchedEffect(markedId, convs, tempActive, found.chats) {
        if (markedId == null || searching) return@LaunchedEffect
        var at = 1
        var found = false
        if (tempActive) { if (markedId == tempConvId) found = true else at++ }
        var last = ""
        if (!found) for (c in convs) {
            val g = historyGroup(c.updatedAt, c.pinned)
            if (g != last) { last = g; at++ }
            if (c.id == markedId) { found = true; break }
            at++
        }
        if (!found) return@LaunchedEffect
        runCatching {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > at }
            listState.scrollToItem(at)
        }
        repeat(30) {
            withFrameNanos { }
            if (runCatching { markedFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    val squeezed = rememberWin().short && WindowInsets.isImeVisible
    Box(Modifier.fillMaxSize().background(C.bg).then(if (squeezed) Modifier.statusBarsPadding() else Modifier).imePadding()) {
        Column(Modifier.fillMaxSize()) {
            if (!squeezed) ScreenBar("Chats", actions = {
                OutlineButton("New chat", Modifier.padding(end = 8.dp), spoken = "New chat", onClick = onNewChat)
            })
            Column(Modifier.padding(horizontal = 16.dp, vertical = if (squeezed) 4.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SearchField(q, "Search chats", Modifier.focusRequester(find)) { q = it }
            }
            if (searching) {
                val none = found.chats.isEmpty() && foundPapers.isEmpty() && foundFolders.isEmpty(); val alike = alikeChats.isNotEmpty()
                if (none && !alike) Empty("Nothing matches", "Try other words.")
                else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (foundPapers.isNotEmpty()) {
                        Section("Documents · ${foundPapers.size}")
                        foundPapers.forEach { (d, nearText) -> key("p${d.id}") {
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = "Open document") { onDocument(d) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Doc), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(iconSize()))
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(d.name, style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(nearText.ifBlank { d.title + " · " + whenLabel(d.updatedAt) }, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Rule()
                        } }
                    }
                    if (foundFolders.isNotEmpty()) { Section("Folders · ${foundFolders.size}", modifier = if (foundPapers.isEmpty()) Modifier else Modifier.padding(top = 8.dp)); foundFolders.forEach { f -> key("folder${f.id}") { FolderSearchRow(f) } } }
                    if (found.chats.isNotEmpty()) {
                        Section("Chats · ${found.chats.size}", modifier = if (foundPapers.isEmpty() && foundFolders.isEmpty()) Modifier else Modifier.padding(top = 8.dp))
                        found.chats.forEach { key(it.id) { row(it) } }
                    }
                    if (alike) {
                        Section("Similar", modifier = if (none) Modifier else Modifier.padding(top = 8.dp))
                        if (none) Text("Nothing has these words. This comes closest.", style = T.body, color = C.text2)
                        alikeChats.forEach { key(it.id) { row(it) } }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            } else LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp)) {
                item("folders") { if (convs.isNotEmpty() || tempActive || folders.isNotEmpty()) FolderShelf(Modifier.padding(bottom = 8.dp), snack) }
                if (tempActive) item("temp") {
                    Box(Modifier.padding(bottom = 8.dp)) {
                        TemporaryChatRow(
                            writing = tempConvId in writingIds,
                            marked = markedId == tempConvId,
                            focus = if (markedId == tempConvId) markedFocus else null,
                            onOpen = onOpenTemporary,
                        )
                    }
                }
                if (convs.isEmpty()) item("empty") { Empty("No chats yet", "Start one. It is stored on this phone.") }
                var last = ""
                convs.forEach { c ->
                    val g = historyGroup(c.updatedAt, c.pinned)
                    if (g != last) { last = g; item("h$g") { Section(g, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) } }
                    item(c.id) {
                        ChatRow(
                            c = c,
                            subtitle = answerText[c.id].orEmpty(),
                            folderName = folderNames[c.id].orEmpty(),
                            writing = c.id in writingIds,
                            unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id]),
                            marked = c.id == markedId,
                            focus = if (c.id == markedId) markedFocus else null,
                            onOpen = { chat.open(c.id); onOpenChat(c.id) },
                            onPin = { scope.launch { dao.setPinned(c.id, !c.pinned) } },
                            onTrack = if (tracks) ({ chat.open(c.id); onOpenChat(c.id); chat.keepTrack() }) else null,
                            onDelete = { remove(c) },
                        )
                    }
                }
            }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

@Composable
private fun SheetAction(text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.text)
    }
}

/** Six chats used last, then Search chats and All chats. Opened by a drag up, a long press or the screen reader action on the Chat tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentChatsSheet(
    currentId: String?,
    onDismiss: () -> Unit,
    onOpenChat: (String) -> Unit,
    onSearch: () -> Unit,
    onAll: () -> Unit,
) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    val answers by remember { dao.lastAnswers() }.collectAsStateWithLifecycle(emptyList())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lockRevision = AppLock.revision
    val running by Turns.running.collectAsStateWithLifecycle()
    val writingIds = remember(running) { running.mapNotNull { it.chat }.toSet() }
    val answerById = remember(answers) { answers.associate { it.conversationId to it.answerId } }
    val recent = remember(saved, s.chatUsed) { recentChats(saved, s.chatUsed, 6) }
    val folderNames = remember(recent, folders) { recent.associate { it.id to folderLabel(ctx, it.id, folders) } }
    val big = bigText()
    val tall = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().then(if (big) Modifier.heightIn(min = tall) else Modifier).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
                Display("Recent chats", 28, modifier = Modifier.padding(bottom = 8.dp))
                recent.forEach { c ->
                    val writing = c.id in writingIds
                    val unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id])
                    val open = c.id == currentId
                    val shownTitle = chatShownTitle(ctx, c)
                    val shape = RoundedCornerShape(14.dp)
                    val ink = C.text
                    Column(Modifier.fillMaxWidth().clip(shape).then(if (open) Modifier.background(C.surface2).drawBehind { drawRect(ink, Offset(0f, 0f), Size(4.dp.toPx(), size.height)) } else Modifier)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open chat") { onOpenChat(c.id) }.padding(start = if (open) 12.dp else 2.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (writing) Lamp(C.amber, pulse = true)
                                    else if (unseen) Box(Modifier.size(9.dp).clip(CircleShape).background(C.accent).semantics { contentDescription = "Answer not seen" })
                                    Text(shownTitle, style = T.bold, color = C.text)
                                }
                                val line = when {
                                    open -> "Open now"
                                    writing -> "Writing an answer"
                                    unseen -> "An answer is ready"
                                    else -> whenLabel(c.updatedAt)
                                }
                                Text(line, style = T.small, color = C.text3)
                                folderNames[c.id].orEmpty().takeIf { it.isNotBlank() }?.let { name ->
                                    Box(Modifier.padding(top = 4.dp).clip(PillShape).border(1.5.dp, C.edge, PillShape).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                        Text(name, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = C.text2)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Rule()
                SheetAction("Search chats", onSearch)
                Rule()
                SheetAction("All chats", onAll)
            }
        }
    }
}
