package app.caboose.ui

import android.text.format.DateUtils
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.PastChats
import app.caboose.agent.ResearchDepth
import app.caboose.agent.ResearchJob
import app.caboose.data.ModelJob
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.VersionHead
import app.caboose.documents.Csv
import app.caboose.documents.DocKind
import app.caboose.documents.DocPictures
import app.caboose.documents.DocWeb
import app.caboose.folders.FolderThing
import app.caboose.page.LockedPage
import app.caboose.page.PageEnd
import app.caboose.page.PageSource
import app.caboose.page.PageState
import app.caboose.share.DocFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/** Where a document opens and how wide it is. */
object DocRules {
    private const val BESIDE_DP = 720
    private const val BESIDE_BIG_DP = 1_040
    /** Beside the chat where both keep a readable width, else over it. */
    fun beside(win: Win) = !win.short && win.widthDp >= if (win.bigFont) BESIDE_BIG_DP else BESIDE_DP
    /** The navigation is a rail while a document is open, so that is what stands beside the two. */
    fun widthDp(win: Win): Int = (win.widthDp - Adaptive.RAIL_DP).let { free -> (free * 55 / 100).coerceIn(Adaptive.DETAIL_MIN_DP, maxOf(Adaptive.DETAIL_MIN_DP, free - Adaptive.DETAIL_MIN_DP)) }

    /** A long text in pieces for a list, cut before a heading where one is near. Words can be selected within one. */
    internal fun pieces(blocks: List<Block>, size: Int = 40): List<List<Block>> {
        val out = mutableListOf<List<Block>>(); var now = mutableListOf<Block>()
        for (b in blocks) {
            if (now.size >= size || now.size >= size / 2 && b is Block.Heading) { out += now; now = mutableListOf() }
            now += b
        }
        if (now.isNotEmpty()) out += now
        return out
    }
    internal fun boxes(b: List<Block>) = b.count { it is Block.Bullet && it.ticked != null }

    /** What was asked when version [v] came to be, in a few words. */
    fun why(v: VersionHead, history: List<Message>): String = if (v.byUser) "An earlier version again" else
        history.lastOrNull { it.role == "user" && it.createdAt <= v.createdAt }?.let { Quote.split(splitDocs(it.content).first).second }?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let { app.caboose.agent.shorten(it.trim(), 60) }.orEmpty()
}

/** The open document over the page it was opened from, behind the lock when its chat is on a health folder. */
@Composable
fun DocumentOver(vm: ChatVm, p: DocPage, canAsk: Boolean, onChat: () -> Unit, onModels: () -> Unit) {
    val chat by vm.convId.collectAsStateWithLifecycle()
    val behind = AppLockUi.behind(chat) ?: return Box(Modifier.fillMaxSize().background(C.bg))
    AppLockUi.OpenUnderLock(behind.folder, vm.papers::close) { DocumentReader(vm, p, beside = false, canAsk, onChat, onModels) }
}

/** The open document of the chat in [vm]. [onChat] brings that chat to the screen when the document was opened elsewhere. [beside] the chat it has no text box of its own, because the chat has one. [canAsk]: the model can change it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentReader(vm: ChatVm, p: DocPage, beside: Boolean, canAsk: Boolean, onChat: () -> Unit = {}, onModels: () -> Unit = {}) {
    val desk = vm.papers
    val list = rememberLazyListState()
    val web = rememberSaveable(p.doc, saver = PageState.Saver) { PageState() }
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 120 } }
    val messages by vm.messages.collectAsStateWithLifecycle()
    var versions by rememberSaveable { mutableStateOf(false) }
    var out by rememberSaveable { mutableStateOf(false) }
    var filing by remember { mutableStateOf(false) }; var said by remember(p.doc) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(p.doc, p.at, p.version.takeIf { p.at }) { if (p.at) list.scrollToItem(0) }
    BackHandler { if (p.at) desk.show(null) else desk.close() }
    Column(Modifier.fillMaxSize().background(C.bg).then(if (beside) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars)).imePadding().pane("Document")) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 62.dp).padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (beside) IconBtn(Ic.Close, "Close document") { desk.close() } else IconBtn(Ic.Back, "Back") { desk.close() }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                // A web page need not begin with its name.
                Text(if (scrolled || p.kind == DocKind.WEB) p.name else "Document", style = T.bold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val state = if (p.busy) (if (p.doc == null) listOf("Writing", DocWords.pages(DocWords.length(p.kind, p.text))).filter { it.isNotEmpty() }.joinToString(", ") else "Changing") else DocWords.line("", p.version, p.whole)
                if (state.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (p.busy) Lamp(C.amber, pulse = true)
                    Text(state, style = T.small, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (p.doc != null && !p.busy) IconBtn(Ic.Share, "Share or save") { out = true }
            p.doc?.let { id ->
                MoreMenu(listOfNotNull(MsgAction("Versions") { versions = true }, MsgAction("Add to a folder", note = "A copy goes into it") { filing = true }, if (beside) null else MsgAction("Show in chat") { vm.conv.value?.id?.let { vm.place.value = Place(it, doc = id) }; desk.close(); onChat() }, MsgAction("Delete") { desk.remove(id) }), C.text, "More for this document")
            }
        }
        BarLine()
        if (said.isNotEmpty()) Text(said, style = T.small, color = C.text, modifier = Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 16.dp, vertical = 8.dp).then(Told))
        if (p.at) FlowRow(Modifier.fillMaxWidth().background(C.surface2).padding(start = 16.dp, end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Version ${p.version}, not the newest", style = T.small, color = C.text, modifier = Modifier.align(Alignment.CenterVertically).padding(top = 6.dp))
            TextAction("Go back to it") { desk.back(p.doc!!, p.version) }
        }
        val line = !beside && canAsk && !p.at && p.doc != null
        val researchRun = remember(messages) { messages.lastOrNull { it.kind == ResearchJob.KIND }?.content?.let(ResearchJob::decode) }
        // A web page scrolls by itself and leaves no room at its end, so it ends above the box.
        val solid = solidFoot() || p.kind == DocKind.WEB; var foot by remember { mutableIntStateOf(0) }; val high = if (line) with(LocalDensity.current) { foot.toDp() } else 0.dp; val under = if (solid) 0.dp else high
        Box(Modifier.weight(1f).fillMaxWidth()) {
        ClearOf(under) { Box(Modifier.fillMaxSize().padding(bottom = high - under)) {
        if (p.kind == DocKind.WEB) WebBody(p, web, list, vm, Modifier.fillMaxSize())
        else DocumentBody(p, list, vm, canAsk && !p.at, Modifier.fillMaxSize(), under, researchRun = researchRun, onRunDeeper = { r, d -> desk.close(); onChat(); vm.runResearchDeeper(r.question, d, given = ResearchJob.givenAddresses(r), answers = r.answers) }, onModels = { desk.close(); onModels() }) {
            if (!beside && !line) { desk.close(); onChat() }; vm.askAbout(it)
        }
        } }
        if (line) AskForChange(vm, p, solid, Modifier.align(Alignment.BottomCenter).onSizeChanged { foot = it.height }, onChat)
        }
    }
    if (out) DocumentExport(vm, p) { out = false }
    if (filing) AddToFolderSheet(scope, { FolderThing.document(p.name, p.kind, p.text) }, { said = it }) { filing = false }
    if (versions && p.doc != null) VersionSheet(desk, p, messages) { versions = false }
}

@Composable
private fun DocumentBody(
    p: DocPage,
    list: androidx.compose.foundation.lazy.LazyListState,
    vm: ChatVm,
    canAsk: Boolean,
    modifier: Modifier,
    /** For what lies over its end. */
    room: Dp,
    researchRun: app.caboose.agent.ResearchRun? = null,
    onRunDeeper: (app.caboose.agent.ResearchRun, ResearchDepth) -> Unit = { _, _ -> },
    onModels: () -> Unit = {},
    ask: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val settings by remember { Prefs.get(ctx).flow }.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val canPickResearch = remember(settings, lists) { ServerLogic.shown(settings, ModelJob.Research, lists) }
    val dir = remember(p.doc) { vm.filesDir() }
    val show: suspend (String) -> String? = { at -> p.doc?.let { vm.papers.picture(it, at, dir) } }
    val label = if (canAsk) "Change this" else "Ask about this"
    val pad = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp + room)
    @Composable fun Title() = Text(p.name, style = T.bold.copy(fontSize = 24.sp, lineHeight = 29.sp), color = C.text, modifier = Modifier.padding(top = 10.dp, bottom = 12.dp).semantics { heading() })
    when (p.kind) {
        DocKind.CSV -> {
            val rows = remember(p.text) { Csv.parse(p.text) }
            val side = rememberScrollState()
            // A column is as wide as its longest cell, within limits. Very long tables are measured at their start.
            val widths = remember(rows) { rows.firstOrNull().orEmpty().indices.map { i -> (rows.take(300).maxOf { r -> r[i].lines().maxOf { it.length } } * 8 + 22).coerceIn(56, 200) } }
            val scale = LocalDensity.current.fontScale
            LazyColumn(modifier.fillMaxWidth(), list, contentPadding = pad) {
                item("title") { Title() }
                itemsIndexed(rows) { n, r ->
                    Column {
                        Row(Modifier.padding(vertical = 9.dp).semantics(mergeDescendants = true) {}) {
                            @Composable fun cell(i: Int) = Text(r[i], style = if (n == 0) T.small.copy(fontWeight = FontWeight.Bold) else T.small, color = C.text, modifier = Modifier.width((widths[i] * scale).dp).padding(end = 12.dp))
                            if (r.isNotEmpty()) cell(0)
                            Row(Modifier.weight(1f).horizontalScroll(side)) { for (i in 1..r.lastIndex) cell(i) }
                        }
                        Box(Modifier.fillMaxWidth().height(if (n == 0) 2.dp else 1.dp).background(if (n == 0) C.text else C.line))
                    }
                }
            }
        }
        DocKind.TEXT -> {
            val parts = remember(p.text) { p.text.split("\n").chunked(60).map { Block.Code(it.joinToString("\n")) } }
            LazyColumn(modifier.fillMaxWidth(), list, contentPadding = pad) {
                item("title") { Title() }
                itemsIndexed(parts) { _, b -> Selectable(remember(b) { listOf(b) }, label, vm::sharing, ask) { Text(b.text, style = T.mono, color = C.text, modifier = Modifier.fillMaxWidth().askable(b.text)) } }
            }
        }
        else -> {
            val blocks = remember(p.text, p.busy) { parseBlocks(if (p.busy) TableShape.settled(p.text) else p.text) }
            val isReport = remember(p.text) { "\nRESEARCH · " in p.text }
            if (isReport) {
                var checkedOpen by rememberSaveable(p.doc) { mutableStateOf(false) }
                val checkIdx = remember(blocks) { blocks.indexOfFirst { it is Block.Heading && it.text.equals("How this was checked", ignoreCase = true) } }
                val mainBlocks = remember(blocks, checkIdx) { if (checkIdx >= 0) blocks.take(checkIdx) else blocks }
                val checkedBody = remember(blocks, checkIdx) { if (checkIdx >= 0) blocks.drop(checkIdx + 1) else emptyList() }
                LazyColumn(modifier.fillMaxWidth(), list, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if ((mainBlocks.firstOrNull() as? Block.Heading)?.level != 1) item("title") { Title() }
                    itemsIndexed(mainBlocks) { _, b ->
                        when {
                            b is Block.Quote && b.text.startsWith("**Light report:**") -> {
                                val why = b.text.removePrefix("**Light report:**").trim()
                                Column(Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Stencil("Light report", C.text)
                                    Text(why, style = T.small, color = C.text)
                                    val depthNow = researchRun?.parsedDepth ?: ResearchDepth.Quick
                                    ResearchDepth.next(depthNow)?.let { next ->
                                        OutlineButton("Run deeper", Modifier.fillMaxWidth()) { onRunDeeper(researchRun ?: app.caboose.agent.ResearchRun(question = p.name), next) }
                                    }
                                    if (canPickResearch) OutlineButton("Choose a research model", Modifier.fillMaxWidth(), onClick = onModels)
                                }
                            }
                            b is Block.Quote && (b.text.startsWith("**Clear answer**") || b.text.startsWith("**Partly answered**") || b.text.startsWith("**Open question**")) -> {
                                val head = b.text.lineSequence().first().trim('*')
                                val bodyText = b.text.lineSequence().drop(1).joinToString(" ").trim()
                                val clear = head.startsWith("Clear")
                                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(if (clear) C.greenBg else C.amberBg)) {
                                    Box(Modifier.width(6.dp).fillMaxHeight().background(if (clear) C.green else C.amber))
                                    Column(Modifier.weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Stencil(head, C.text)
                                        Blocks(listOf(Block.Para(bodyText)), page = PageStyle(0, null) { DocumentPicture(it, dir, null) })
                                    }
                                }
                            }
                            else -> {
                                val single = listOf(b)
                                Selectable(single, label, vm::sharing, ask) { Blocks(single, page = PageStyle(0, null) { DocumentPicture(it, dir, null) }) }
                            }
                        }
                    }
                    if (checkIdx >= 0) {
                        item("how_checked") {
                            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                Rule(thick = true)
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button) { checkedOpen = !checkedOpen }
                                        .semantics { stateDescription = if (checkedOpen) "Expanded" else "Collapsed" }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("How this was checked", style = T.bold, color = C.text)
                                    androidx.compose.foundation.Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp).rotate(if (checkedOpen) 90f else 0f))
                                }
                                if (checkedOpen && checkedBody.isNotEmpty()) {
                                    Blocks(checkedBody, Modifier.padding(bottom = 8.dp), color = C.text2, page = PageStyle(0, null) { DocumentPicture(it, dir, null) })
                                }
                            }
                        }
                    }
                }
            } else {
                val parts = remember(blocks) { DocRules.pieces(blocks) }
                val first = remember(parts) { parts.runningFold(0) { n, b -> n + DocRules.boxes(b) } }
                LazyColumn(modifier.fillMaxWidth(), list, contentPadding = pad) {
                    if ((blocks.firstOrNull() as? Block.Heading)?.level != 1) item("title") { Title() }
                    itemsIndexed(parts) { i, b ->
                        val tick = p.doc?.takeIf { !p.busy && !p.at }?.let { id -> { n: Int -> vm.papers.tick(id, n) } }
                        Selectable(b, label, vm::sharing, ask) { CompositionLocalProvider(LocalWritten provides p.busy) { Blocks(b, Modifier.padding(bottom = 10.dp), page = PageStyle(first[i], tick) { DocumentPicture(it, dir, if (tick == null) null else show) }) } }
                    }
                }
            }
        }
    }
}

/** A web page on the locked page. While it is written, and where it cannot be shown, its words stand here. */
@Composable
private fun WebBody(p: DocPage, state: PageState, list: androidx.compose.foundation.lazy.LazyListState, vm: ChatVm, modifier: Modifier) {
    val dir = remember(p.doc) { vm.filesDir() }
    var source by remember(p.doc) { mutableStateOf<PageSource?>(null) }
    var again by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf<String?>(null) }
    val engine = remember { WebView.getCurrentWebViewPackage() != null }
    // A page that exists stays as it was until the change is whole.
    if (p.doc != null && engine) LaunchedEffect(p.doc, p.text, again) { source = withContext(Dispatchers.IO) { DocFiles.source(p, dir) } }
    val stopped = state.end == PageEnd.Stopped
    if (p.doc != null && engine && !stopped) Box(modifier.fillMaxWidth()) { source?.let { s -> LockedPage(s, Modifier.fillMaxSize(), state) { opening = it } } }
    else {
        val words = remember(p.text) { DocWeb.words(p.text).split("\n") }
        LazyColumn(modifier.fillMaxWidth(), list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp)) {
            if (p.doc != null) item("why") {
                Text(if (engine) "The page could not be shown. These are its words." else "This phone has no Android System WebView, which shows pages. These are its words.", style = T.small, color = C.text2)
                if (engine) TextAction("Try again") { state.again(); source = null; again++ }
            }
            items(words.size) { Text(words[it], style = T.body, color = C.text, modifier = Modifier.padding(vertical = 4.dp)) }
        }
    }
    opening?.let { OpenLink(it) { opening = null } }
}

/** A picture of the chat, or the place of one that is on the web. That one is not loaded: its site would learn who reads this, and when. */
@Composable
private fun DocumentPicture(b: Block.Picture, dir: File, load: (suspend (String) -> String?)?) {
    val file = if (b.src.startsWith("picture:")) File(dir, DocPictures.name(b.src.removePrefix("picture:"))).takeIf { it.isFile } else null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (file != null) FileImage(file.path, Modifier.fillMaxWidth(), desc = b.alt.ifBlank { "Picture" }, maxHeight = 420.dp)
        else WebBox(b.src, load)
        if (b.alt.isNotBlank()) Text(b.alt, style = T.small, color = C.text2)
    }
}

/** Where a picture from the web would be. Its whole address is there for those who want to read it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebBox(src: String, load: (suspend (String) -> String?)?) {
    val scope = rememberCoroutineScope()
    val host = remember(src) { src.toHttpUrlOrNull()?.host }
    var whole by rememberSaveable(src) { mutableStateOf(false) }
    var busy by remember(src) { mutableStateOf(false) }
    var fault by remember(src) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.line, CardShape).padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = if (host != null) 4.dp else 14.dp)) {
        Text(if (host != null) "Picture from ${host.removePrefix("www.")}, not loaded" else if (src.startsWith("http")) "This picture cannot be loaded" else "This picture is not on this phone", style = T.small, color = C.text2)
        if (whole) Text(src, style = T.mono, color = C.text, modifier = Modifier.padding(top = 8.dp))
        if (fault.isNotEmpty()) Text(fault, style = T.small, color = C.text, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (host != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (load != null) TextAction(if (busy) "Loading" else "Show") {
                if (!busy) { busy = true; fault = ""; scope.launch { try { fault = load(src).orEmpty() } finally { busy = false } } }
            }
            TextAction(if (whole) "Hide address" else "Address", C.text) { whole = !whole }
        }
    }
}

/** One line at the bottom that sends to the chat of the document. The answer stands above it in short, with Undo when it changed the text. */
@Composable
private fun AskForChange(vm: ChatVm, p: DocPage, solid: Boolean, modifier: Modifier, onChat: () -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val kb = LocalSoftwareKeyboardController.current
    var typed by rememberSaveable(p.doc) { mutableStateOf("") }
    /** The version that was there when the last change was asked for, 0 when none was. */
    var before by rememberSaveable(p.doc) { mutableIntStateOf(0) }
    val here = remember { FocusRequester() }
    DisposableEffect(Unit) { vm.papers.covers = true; onDispose { vm.papers.covers = false } }
    LaunchedEffect(Unit) { ComposerFocus.wanted.collect { if (it) { here.focusSoon(); ComposerFocus.wanted.value = false } } }
    fun send() { if (typed.isNotBlank() && live == null && vm.send(typed, emptyList(), "Text", about = vm.quote.value)) { before = p.version; typed = ""; kb?.hide() } }
    val answer = remember(messages) { messages.drop(messages.indexOfLast { it.role == "user" } + 1).lastOrNull { it.role == "assistant" } }
    val big = rememberWin().bigFont
    val chat by vm.convId.collectAsStateWithLifecycle()
    val waits = queue.any { it.conversationId == chat }
    Column(modifier.fillMaxWidth().boxGround(solid)) {
        if (solid) Rule()
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp).clip(RoundedCornerShape(28.dp)).background(C.surface).border(2.dp, C.edge, RoundedCornerShape(28.dp)).pointerInput(Unit) { detectTapGestures { here.requestFocus() } }) {
            Column(Modifier.room(14.dp, 6.dp)) {
            if (vm.quote.value.isNotEmpty()) QuoteStrip(vm.quote.value) { vm.quote.value = "" }
            if (before > 0) Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp).heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val changed = live == null && p.version > before
                val say = when {
                    live?.gate != null -> "A question waits in the chat."
                    // Read aloud when it changes, so it does not go back and forth with each step.
                    live != null -> if (live!!.docs.any { it.busy }) "Changing" else live!!.working.takeIf { live!!.steps.isEmpty() }.orEmpty().ifBlank { "Working" }
                    waits -> "This goes out when the server answers."
                    answer == null -> "Nothing came back."
                    // Large text leaves the room to the document. The whole answer is in the chat.
                    changed && big -> "Changed"
                    else -> PastChats.plain(answer.content).replace(Regex("\\s+"), " ").trim().ifBlank { "Done." }
                }
                Lamp(if (changed) C.green else if (answer?.kind == "error" && live == null) C.accent else C.amber, pulse = live != null && live?.gate == null)
                Text(say, style = T.small, color = C.text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (changed) TextAction("Undo") { vm.papers.back(p.doc!!, before); before = 0 }
                else if (live == null || live?.gate != null) TextAction("Open chat") { vm.papers.close(); onChat() }
            }
            }
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (typed.isEmpty()) Text("Ask for a change", style = T.body, color = C.text3)
                    BasicTextField(typed, { typed = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = if (big) 3 else 5, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().focusRequester(here).sendOnEnter { send() }.semantics { contentDescription = "Ask for a change" })
                }
                val busy = live != null
                Box(Modifier.size(48.dp).clip(CircleShape).background(if (busy || typed.isNotBlank()) C.accent else C.surface2).focusRing(CircleShape).clickable(enabled = busy || typed.isNotBlank(), role = Role.Button) { if (busy) vm.cancel() else send() }
                    .semantics { contentDescription = if (busy) "Stop" else "Send" }, contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Image(rememberVectorPainter(if (busy) Ic.Stop else Ic.Send), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** The versions, the newest first. A tap shows one; going back to it is asked for there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VersionSheet(desk: DocDesk, p: DocPage, history: List<Message>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val all by remember(p.doc) { desk.versions(p.doc!!) }.collectAsStateWithLifecycle(emptyList())
    ModalBottomSheet(onDismissRequest = onDone, containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Display("Versions", 28)
            Spacer(Modifier.height(8.dp))
            all.forEachIndexed { i, v ->
                val on = v.number == p.version
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRing(RoundedCornerShape(8.dp)).clickable(role = Role.RadioButton) { desk.show(if (i == 0) null else v.number); onDone() }.semantics(mergeDescendants = true) { selected = on }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(on, null, colors = RadioButtonDefaults.colors(C.text, C.text3))
                    Column(Modifier.weight(1f)) {
                        Text("Version ${v.number}" + if (i == 0) ", the newest" else "", style = T.bold, color = C.text)
                        val at = DateUtils.formatDateTime(ctx, v.createdAt, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
                        Text(listOf(at, DocRules.why(v, history)).filter { it.isNotBlank() }.joinToString(". "), style = T.small, color = C.text2)
                    }
                }
                if (i < all.lastIndex) Rule()
            }
            Text("The last 10 are kept.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
