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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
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
import app.caboose.actions.DayDesk
import app.caboose.agent.CutStep
import app.caboose.agent.Gates
import app.caboose.agent.Meaning
import app.caboose.data.*
import app.caboose.agent.ExplainChats
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.folders.PrivatePapers
import app.caboose.turns.Turns
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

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
    /** A run here was stopped in a step that may have been done. */
    look: Boolean = false,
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
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (writing || look) Lamp(C.amber, pulse = writing)
                            else if (unseen) Box(Modifier.size(9.dp).clip(CircleShape).background(C.green).semantics { contentDescription = "Answer ready" })
                            // Nothing cut: the bar of the chat may show only the start of it.
                            Text(shownTitle, style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        MoreMenu(listOfNotNull(MsgAction(if (c.pinned) "Unpin chat" else "Pin chat", run = onPin), onTrack?.let { MsgAction("Keep track of this", note = "A folder for what this chat is about", run = it) }, MsgAction("Delete chat", run = onDelete)), C.text3, "More for chat: $shownTitle", menu)
                    }
                    val textLine = when {
                        match.isNotBlank() -> match
                        writing -> "Writing an answer"
                        look -> CutStep.LOOK
                        unseen -> "Answer ready"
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

/** The one home: search, Memory, Files, folders and chats. */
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
    onOpenMemory: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    onNews: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenFolder: (Long, String) -> Unit = { _, _ -> },
    onOpenTimetable: () -> Unit = {},
    onOpenMail: (String) -> Unit = {},
    /** What comes closest in meaning, null when only words can be compared. */
    closest: suspend (Context, String) -> Meaning.Near? = { c, words -> Meaning.near(AppDb.get(c).meanings(), Prefs.get(c).value, words) },
) {
    val hasMail = rememberHasMail()
    /** The words that found nothing here and are looked for in the mailbox. */
    var mailWords by rememberSaveable { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val documents = remember { AppDb.get(ctx).documents() }
    val scope = rememberCoroutineScope()
    val saved by dao.conversations().collectAsStateWithLifecycle(emptyList())
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    val everyMem by remember { dao.memories() }.collectAsStateWithLifecycle(emptyList())
    // What was turned down is not brought up again, also not by a search.
    val mems = remember(everyMem) { everyMem.filter { !it.never } }
    var going by remember { mutableStateOf<Set<String>>(emptySet()) }
    val convs = remember(saved, going) { saved.filter { it.id !in going } }
    val looks by remember { AppDb.get(ctx).runs().chatsThat(RunHistory.UNSURE) }.collectAsStateWithLifecycle(emptyList())
    val answers by remember { dao.lastAnswers() }.collectAsStateWithLifecycle(emptyList())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lockRevision = AppLock.revision
    val running by Turns.running.collectAsStateWithLifecycle()
    val lockedChats = AppLockUi.hiddenChats(convs, folders)
    val writingIds = remember(running) { running.mapNotNull { it.chat }.toSet() }
    val answerById = remember(answers) { answers.associate { it.conversationId to it.answerId } }
    val answerText = remember(answers, lockedChats) { answers.filter { it.conversationId !in lockedChats }.associate { it.conversationId to answerLine(it.content) } }
    val folderNames = remember(convs, folders) { convs.associate { it.id to folderLabel(ctx, it.id, folders) } }
    val temporary by chat.temporary.collectAsStateWithLifecycle()
    val tempConvId by chat.convId.collectAsStateWithLifecycle()
    val tempMessages by chat.messages.collectAsStateWithLifecycle()
    val tempActive = temporary && tempConvId != null && tempMessages.isNotEmpty()
    val snack = remember { SnackbarHostState() }
    val win = rememberWin()
    val known by remember { DayDesk.flow(ctx) }.collectAsStateWithLifecycle(DayDesk.Known())
    val openGates by Gates.openFlow.collectAsStateWithLifecycle()
    val bookings = rememberBookingActs(snack, onOpenFolder)
    fun openIt(id: String) { chat.open(id); onOpenChat(id) }
    val steps = rememberStepDesk(snack, StepWays(::openIt, { id, m -> chat.openAt(Place(id, m)); onOpenChat(id) }, onOpenFolder, onOpenMail, { _, id -> if (id != null) { chat.goOnRun(id); onOpenChat(id) } }, { openIt(it); ComposerFocus.wanted.value = true }) { onOpenTimetable() })
    val (day, dayNow) = rememberDay(known, steps.struck)
    val listState = rememberLazyListState()
    val markedFocus = remember { FocusRequester() }
    var q by rememberSaveable { mutableStateOf("") }
    val find = remember { FocusRequester() }
    var finding by remember { mutableStateOf(false) }
    val texts = remember { SearchTexts(dao, documents, scope, seen = { PrivatePapers.open(ctx, it) }, rows = { app.caboose.cards.CardsAside.words(it, app.caboose.cards.CardsAside.look(ctx)) }) }
    /** What is on the screen of the search. It stays until there is something for the next letter. */
    var said by remember { mutableStateOf<TextHits?>(null) }
    val asked = said?.query.orEmpty()
    val allPapers by remember { documents.items() }.collectAsStateWithLifecycle(null)
    val withFiles by remember { dao.withFiles() }.collectAsStateWithLifecycle(null)
    val files by dao.files().collectAsStateWithLifecycle(emptyList())
    var stored by remember { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(withFiles, files) {
        val l = withFiles ?: return@LaunchedEffect
        stored = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { mediaItems(l, files, File(ctx.filesDir, "media").path) { File(it).length() }.filter { it.size > 0 } }
    }
    val titles = remember(convs) { convs.associate { it.id to it.title } }
    val entries = remember(allPapers, stored, titles) {
        (allPapers.orEmpty().map { LibraryEntry(it, null, it.title) }.filter { it.doc!!.chat in titles } +
            stored.orEmpty().filter { it.chat.isEmpty() || it.chat in titles }.map { LibraryEntry(null, it, titles[it.chat].orEmpty()) })
    }
    val media = remember(entries) { entries.mapNotNull { it.media } }
    val searching = q.trim().length >= 2
    LaunchedEffect(q, focusSearch) { if (focusSearch > 0 && q.isEmpty()) runCatching { find.requestFocus() } }
    LaunchedEffect(Unit) { dao.lastMessageId().collect { texts.changed() } }
    LaunchedEffect(allPapers, PrivatePapers.turn) { texts.changed() }
    LaunchedEffect(finding || q.isNotEmpty()) { if (finding || q.isNotEmpty()) texts.open() else texts.close() }
    LaunchedEffect(q, allPapers, PrivatePapers.turn) { if (searching) texts.find(q, allPapers.orEmpty()).collect { said = it } else said = null }
    var near by remember { mutableStateOf<Meaning.Near?>(null) }
    LaunchedEffect(q) { near = null; if (searching) { delay(SEARCH_PAUSE_MS); near = closest(ctx, q.trim()) } }
    val foundPapers = remember(allPapers, said) { searchDocuments(asked, allPapers.orEmpty(), said?.papers.orEmpty()) }
    val found = remember(said, convs, mems, media, folderNames) { search(asked, convs, said?.lines.orEmpty().keys, mems, media, folderNames) }
    val storedLocked = remember(q, folders, lockRevision) {
        val shut = AppLock.applies(ctx) && AppLock.shut(ctx)
        if (!shut) emptySet() else folders.filter { it.kind == Folder.HEALTH }.map { it.id }.toSet()
    }
    val alikeChats = remember(near, convs, found, lockedChats) { val by = convs.filter { it.id !in lockedChats }.associateBy { it.id }; similar(near?.chats.orEmpty(), by.keys, found.chats.map { it.id }).map(by::getValue) }
    val alikeMems = remember(near, mems, found) { val by = mems.associateBy { "m${it.id}" }; similar(near?.memories.orEmpty(), by.keys, found.memories.map { "m${it.id}" }).map(by::getValue) }
    // Near by its words, which a private file is not found by.
    val open = entries.filterNot { it.asks(ctx) }
    val alikeEntries = remember(near, open, found, foundPapers, lockedChats) { val by = open.filter { it.chat !in lockedChats }.associateBy { it.key }; similar(near?.entries.orEmpty(), by.keys, found.media.map { it.key } + foundPapers.map { "p${it.first.id}" }).map(by::getValue) }
    // Their page is found by their name, or by the name of somebody close to them.
    val peopleFolder = folders.firstOrNull { it.isPeople && it.state == Folder.KEPT }
    val peopleEntries by remember(peopleFolder?.id) { peopleFolder?.let { FolderDesk.dao(ctx).entries(it.id) } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val people = remember(peopleEntries) { app.caboose.folders.People.Book(peopleEntries, java.time.LocalDate.now()).people }
    val foundHits = remember(said, people, convs, folders, mems, media, entries, folderNames, lockedChats, storedLocked, foundPapers, alikeChats, alikeMems, alikeEntries) {
        val texts = said
        if (texts == null) FoundHits() else {
            val docLines = foundPapers.associate { it.first.id to it.second }
            FoundHits(
                folders = folders.map { FoundHit("f${it.id}", it.shown, closed = it.state == Folder.CLOSED, locked = it.id in storedLocked) },
                people = people.map { p -> FoundHit("${p.id}", p.name, line = p.close.joinToString("; ") { c -> listOf(c.name, c.role).filter { it.isNotBlank() }.joinToString(", ") }) },
                chats = convs.map { FoundHit(it.id, chatShownTitle(ctx, it), line = texts.lines[it.id].orEmpty(), folder = folderNames[it.id].orEmpty(), at = it.updatedAt, locked = it.id in lockedChats, late = it.id in texts.late) },
                files = allPapers.orEmpty().filter { it.chat in titles }.map { FoundHit("p${it.id}", it.name, line = docLines[it.id].orEmpty().ifEmpty { it.about }, at = it.updatedAt, locked = it.chat in lockedChats, late = "p${it.id}" in texts.late && matchScore(it.about, asked) == 0) } +
                    entries.filter { it.media != null }.map { FoundHit(it.key, it.name, line = it.media!!.caption, at = it.at, locked = it.media!!.chat in lockedChats) },
                memory = mems.map { FoundHit("m${it.id}", it.text, at = it.createdAt) },
                // They stand at the end, so they wait for all that goes above them.
                similar = if (!texts.done) emptyList() else alikeChats.map { FoundHit(it.id, chatShownTitle(ctx, it), line = answerText[it.id].orEmpty(), at = it.updatedAt) } +
                    alikeMems.map { FoundHit("m${it.id}", it.text, at = it.createdAt) } +
                    alikeEntries.map { FoundHit(it.key, it.name, line = it.doc?.about ?: it.media?.caption.orEmpty(), at = it.at) },
            )
        }
    }
    val groups = remember(asked, foundHits) { Found.groups(asked, foundHits) }
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(asked) { expanded = emptySet() }
    val folderById = remember(folders) { folders.associateBy { "f${it.id}" } }
    val docById = remember(allPapers) { allPapers.orEmpty().associateBy { "p${it.id}" } }
    val entryByKey = remember(entries) { entries.associateBy { it.key } }
    val convById = remember(convs) { convs.associateBy { it.id } }
    val memById = remember(mems) { mems.associateBy { "m${it.id}" } }
    val tracks = remember { chat.tracks() }

    fun remove(c: Conversation) = scope.launch {
        going = going + c.id
        var undo = false
        try { undo = snack.offerUndo(ctx, DocWords.deleted(chatShownTitle(ctx, c), documents.count(c.id))) }
        finally { if (undo) going = going - c.id else chat.deleteChat(c.id) }
    }
    val openThing = rememberAboutThing(snack) { chat.open(it); onOpenChat(it) }
    @Composable fun mem(m: Memory) { AboutRow(m) { openThing(m) }; Rule() }

    @Composable fun row(c: Conversation, match: String) = ChatRow(
        c = c,
        subtitle = answerText[c.id].orEmpty(),
        folderName = folderNames[c.id].orEmpty(),
        writing = c.id in writingIds,
        look = c.id in looks,
        unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id], s.seenFloor),
        marked = c.id == markedId,
        match = match,
        query = asked,
        onOpen = { chat.open(c.id); onOpenChat(c.id) },
        onPin = { scope.launch { dao.setPinned(c.id, !c.pinned) } },
        onTrack = if (tracks) ({ chat.open(c.id); onOpenChat(c.id); chat.keepTrack() }) else null,
        onDelete = { remove(c) },
    )

    // The marked row takes focus after the list has laid it out. A chat just left may sit outside the first screen.
    LaunchedEffect(markedId, convs, tempActive, found.chats) {
        if (markedId == null || searching) return@LaunchedEffect
        var at = 3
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
                if (bigText()) {
                    MoreMenu(listOf(
                        MsgAction("New chat", Ic.Plus, run = onNewChat),
                        MsgAction("Settings", Ic.Gear, run = onSettings),
                    ), C.text, "More for Chats", visible = "Menu")
                } else {
                    OutlineButton("New chat", Modifier.padding(end = 4.dp), spoken = "New chat", onClick = onNewChat)
                    IconBtn(Ic.Gear, "Settings", onClick = onSettings)
                }
            })
            Column(Modifier.padding(horizontal = 16.dp, vertical = if (squeezed) 4.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SearchField(q, if (bigText()) "Search" else "Search chats, files, About me", Modifier.focusRequester(find).onFocusChanged { finding = it.hasFocus }, spoken = "Search chats, folders, files and About me") { q = it }
            }
            mailWords?.let { w -> ChatMailPick(chat, w, onBegin = onNewChat) { mailWords = null } }
            if (searching) {
                val alike = groups.any { it.key == "similar" }
                if (groups.isEmpty()) { if (said?.done == true) Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Empty("Nothing found for \"$asked\"", "Try other words.")
                    if (hasMail) Panel(Modifier.padding(horizontal = 16.dp)) { GoRow("Look in your mailbox", "For \"$asked\"", "pick mails") { mailWords = asked } }
                } else Text("Searching", style = T.body, color = C.text2, modifier = Modifier.padding(horizontal = 16.dp)) }
                else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEachIndexed { gi, g ->
                        Section(g.title, modifier = Modifier.padding(top = if (gi == 0) 0.dp else 8.dp))
                        if (g.key == "similar" && groups.size == 1) Text("Nothing has these words. This comes closest.", style = T.body, color = C.text2)
                        val rows = if (g.key in expanded) g.all else g.rows
                        rows.forEach { h ->
                            key("${g.key}:${h.id}") {
                                when (g.key) {
                                    "folders" -> folderById[h.id]?.let { FolderSearchRow(it) }
                                    "people" -> Panel { GoRow(h.name, people.firstOrNull { "${it.id}" == h.id }?.role.orEmpty().ifEmpty { h.line }, "Open the page of ${h.name}") { peopleFolder?.let { app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Folder(it.id, "person:${h.id}") } } }
                                    "chats" -> convById[h.id]?.let { c -> row(c, h.line) }
                                    "files" -> entryByKey[h.id]?.let { e ->
                                        FileSearchRow(e, h.line) {
                                            if (e.doc != null) onDocument(e.doc)
                                            else e.place?.let { p -> chat.openAt(p); onOpenChat(p.chat) }
                                        }
                                    }
                                    "memory" -> memById[h.id]?.let { mem(it) }
                                    else -> {
                                        val c = convById[h.id]; val m = memById[h.id]; val e = entryByKey[h.id]
                                        when {
                                            c != null -> row(c, h.line)
                                            m != null -> mem(m)
                                            e != null -> FileSearchRow(e, h.line) {
                                                if (e.doc != null) onDocument(e.doc)
                                                else e.place?.let { p -> chat.openAt(p); onOpenChat(p.chat) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (g.all.size > Found.SHOWN) TextAction(if (g.key in expanded) "Show less" else "Show all ${g.count}", C.text) { expanded = if (g.key in expanded) expanded - g.key else expanded + g.key }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            } else Box(Modifier.weight(1f)) { LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 32.dp)) {
                item("ways") {
                    // The first of the day stands in the same item, so that the list does not start below it when it comes.
                    Column(Modifier.padding(bottom = 8.dp)) {
                        steps.note?.let { note -> TurnBanner(note) { steps.note = null } }
                        if (steps.replying?.third == true) ReplyWaits()
                        NewsLine(onOpen = onNews)
                        DaySection(day, dayNow, openGates, win, bookings, steps, limit = 3, onAll = onOpenTimetable)
                        if (day.items.isNotEmpty()) Spacer(Modifier.height(8.dp))
                        WayRow("About me", if (mems.isEmpty()) "None yet" else "${mems.size} saved", onOpenMemory)
                        Rule()
                        WayRow("Files", entries.count { it.chat !in lockedChats }.let { if (it > 0) "$it kept" else if (entries.isEmpty()) "None yet" else "Locked" }, onOpenFiles)
                    }
                }
                item("folders") {
                    if (convs.isNotEmpty() || tempActive || folders.isNotEmpty()) FolderShelf(home = true, modifier = Modifier.padding(bottom = 8.dp), snack = snack)
                }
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
                            look = c.id in looks,
                            unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id], s.seenFloor),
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
            // A row that runs under the bottom bar fades out instead of being cut at its edge.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(16.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, C.bg))))
            }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
        StepSheets(steps, snack)
    }
}

@Composable
private fun WayRow(name: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (name == "About me") Ic.Library else Ic.Doc), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(iconSize()))
        Text(name, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
        Text(value, style = T.small, color = C.text2)
    }
}

@Composable
private fun FileSearchRow(e: LibraryEntry, line: String, onOpen: () -> Unit) {
    val private = e.asks(LocalContext.current)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = "Open file", onClick = onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (private) Ic.Lock else e.icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(iconSize()))
        Column(Modifier.weight(1f)) {
            Text(e.name, style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val l = if (private) PrivateWords.PRIVATE else line.ifBlank { e.doc?.about ?: e.media?.caption.orEmpty() }
            if (l.isNotBlank()) Text(l, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
        }
    }
    Rule()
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
    val looks by remember { AppDb.get(ctx).runs().chatsThat(RunHistory.UNSURE) }.collectAsStateWithLifecycle(emptyList())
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
                    val look = c.id in looks
                    val unseen = isUnseenAnswer(answerById[c.id], s.chatSeen[c.id], s.seenFloor)
                    val open = c.id == currentId
                    val shownTitle = chatShownTitle(ctx, c)
                    val shape = RoundedCornerShape(14.dp)
                    val ink = C.text
                    Column(Modifier.fillMaxWidth().clip(shape).then(if (open) Modifier.background(C.surface2).drawBehind { drawRect(ink, Offset(0f, 0f), Size(4.dp.toPx(), size.height)) } else Modifier)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open chat") { onOpenChat(c.id) }.padding(start = if (open) 12.dp else 2.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (writing || look) Lamp(C.amber, pulse = writing)
                                    else if (unseen) Box(Modifier.size(9.dp).clip(CircleShape).background(C.green).semantics { contentDescription = "Answer ready" })
                                    Text(shownTitle, style = T.bold, color = C.text)
                                }
                                val line = when {
                                    open -> "Open now"
                                    writing -> "Writing an answer"
                                    look -> CutStep.LOOK
                                    unseen -> "Answer ready"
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
