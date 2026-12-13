package app.caboose.ui

import app.caboose.documents.DocCard

import androidx.compose.ui.text.style.TextOverflow
import app.caboose.net.CostMeter
import app.caboose.audio.Speakable
import app.caboose.mem.MemHub
import app.caboose.mem.MemSpaces
import app.caboose.browser.BrowserCard
import app.caboose.agent.ImageChange
import app.caboose.agent.ToolNames
import app.caboose.agent.Meter
import app.caboose.agent.KeepRules
import app.caboose.agent.PastChats
import app.caboose.agent.GateRule
import app.caboose.agent.Catalog
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.draw.alpha
import app.caboose.agent.Modes
import app.caboose.agent.PictureCost
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.SearchCheck
import app.caboose.agent.SendQueue
import app.caboose.agent.TempChat
import app.caboose.agent.CardText
import app.caboose.agent.UiShow
import app.caboose.audio.AudioStore
import app.caboose.agent.Telemetry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.focusRequester
import app.caboose.surfaces.Handoff
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.ToolStep
import app.caboose.automation.ScreenLane
import app.caboose.skills.SkillPrefs
import app.caboose.turns.NoticeOffer
import app.caboose.turns.Turns
import androidx.lifecycle.compose.LifecycleStartEffect
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.agent.ResearchJob
import app.caboose.net.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun FileImage(path: String, modifier: Modifier = Modifier, maxPx: Int = 1024, desc: String? = null, maxHeight: Dp = Dp.Unspecified, onClick: (() -> Unit)? = null) {
    var bmp by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
                var s = 1; while (o.outWidth / s > maxPx * 2) s *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
        }
    }
    Box(modifier.clip(CardShape).background(C.surface2).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)) {
        bmp?.let { Image(it.asImageBitmap(), desc, Modifier.fillMaxWidth().heightIn(max = maxHeight), contentScale = if (maxHeight == Dp.Unspecified) ContentScale.FillWidth else ContentScale.Fit) }
            ?: Box(Modifier.fillMaxWidth().height(160.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GateCard(g: GateReq, onAllow: () -> Unit, onDeny: () -> Unit, onAlways: () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // The choice must be in view whatever the window: the thread itself only scrolls to the top of its last item.
    val buttons = remember { BringIntoViewRequester() }
    val win = rememberWin()
    LaunchedEffect(win) {
        // Twice, because the keyboard may still be leaving.
        repeat(2) { delay(400); buttons.bringIntoView() }
    }
    val always = GateRule.canAlways(g.step.risk) && g.tool.isNotBlank()
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.amber, CardShape).focusRequester(focus).focusRing(CardShape).focusTarget()
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = "Permission request. ${g.summary}" }) {
        Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true)
            Stencil(if (g.step.risk == "phone") "Phone action · needs your OK" else "Needs your OK", color = C.text)
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            val head = g.summary.substringBefore('\n')
            Text(head, style = T.bold, color = C.text)
            if (!head.startsWith(ToolNames.plain(g.step.name))) Text(ToolNames.plain(g.step.name), style = T.small, color = C.text2)
            g.summary.substringAfter('\n', "").lines().filter { it.isNotBlank() }.forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }
        }
        ApprovalButtons(Modifier.bringIntoViewRequester(buttons), "Always for this tool".takeIf { always }, g.yes, onDeny, onAlways, onAllow)
    }
}

/** What a decided gate leaves behind: one line, green when it ran, grey when skipped. */
@Composable
fun Receipt(step: ToolStep, onAskAgain: (() -> Unit)? = null) {
    val skipped = step.decision == "skipped" || step.status == "denied"
    val failed = step.status == "failed"
    val edge = when { skipped -> C.line; failed -> C.accent; else -> C.green }
    Row(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, edge, CardShape).background(if (skipped || failed) Color.Transparent else C.green.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 4.dp)
        .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(if (skipped) C.text3 else if (failed) C.accent else C.green)
        if (skipped) {
            Text("Skipped.", style = T.body, color = C.text, modifier = Modifier.weight(1f))
            if (onAskAgain != null) TextAction("Ask again", onClick = onAskAgain)
        } else if (failed) Text("${ToolNames.plain(step.name)}: failed. ${step.result}".take(120), style = T.body, color = C.text, modifier = Modifier.padding(vertical = 8.dp))
        else Text(receiptText(step.name, step.decision, step.result), style = T.body, color = C.text, modifier = Modifier.padding(vertical = 8.dp))
    }
}

/** What a finished step did, where that says more than its name and its result. */
private fun stepTitle(s: ToolStep): String? = app.caboose.docs.DocTool.title(s) ?: PastChats.title(s)

/** The way to a saved chat that a search found. Quiet, because it stands under an answer and is not a part of it. */
@Composable
private fun ChatLink(title: String, to: String) =
    Row(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClickLabel = "Open chat") { ToChat.open(to) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Ic.Chat, null, Modifier.size(16.dp), tint = C.text3)
        Text(title, style = T.small.copy(textDecoration = TextDecoration.Underline), color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }

@Composable
fun StepsView(steps: List<ToolStep>, startOpen: Boolean = false, live: Boolean = false) {
    // A first step that waits has its own card, which says the same.
    if (steps.all { it.status == "waiting" }) return
    var open by remember { mutableStateOf(startOpen) }
    val panel = LocalPanel.current
    val total = steps.sumOf { it.ms }
    val failed = steps.count { it.status == "failed" }
    val lamp = when { steps.any { it.status == "running" || it.status == "waiting" } -> C.amber; failed == steps.size -> C.accent; steps.all { it.status == "denied" } -> C.text3; else -> C.green }
    Column {
        Row(Modifier.heightIn(min = 48.dp).focusRing().clickable { open = !open }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp, pulse = lamp == C.amber)
            Text(if (steps.size == 1) stepTitle(steps[0]) ?: ToolNames.full(steps[0].name) else "${steps.size} steps" + if (failed > 0) ", $failed failed" else "", style = T.small, color = C.text2, modifier = Modifier.weight(1f, fill = false))
            Text(listOfNotNull(if (live) null else took(total), if (open) "hide" else "show").joinToString("  "), style = T.small, color = C.text3)
        }
        AnimatedVisibility(open) {
            Track(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                steps.forEach { s ->
                    val col = when (s.status) { "done" -> C.green; "failed" -> C.accent; "denied" -> C.text3; else -> C.amber }
                    TrackStop(col, pulse = s.status == "running" || s.status == "waiting") {
                        Column(if (panel == null) Modifier else Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(RoundedCornerShape(4.dp)).clickable(onClickLabel = "Show details") { panel.pick(s) }) {
                            // The pages of a file say all there is to say. Its words are not shown here.
                            val read = remember(s.result) { stepTitle(s) }
                            val chats = remember(s.result) { PastChats.chats(s) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(read ?: ToolNames.full(s.name), style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text, modifier = Modifier.weight(1f, fill = false))
                                Text(when (s.status) { "waiting" -> "needs approval"; "running" -> "running"; "denied" -> "skipped"; "failed" -> "failed"; else -> took(s.ms) ?: "done" }, style = T.small, color = C.text3)
                            }
                            chats.forEach { (title, to) -> ChatLink(title, to) }
                            // While a step waits, the card under it says what it would do.
                            val args = remember(s.args) { ToolNames.args(s.args) }
                            if (args.isNotBlank() && read == null && s.status != "waiting") Text(args, style = T.small, color = C.text3, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            // While a step runs this is its progress, which is one line to be read whole.
                            if (s.result.isNotBlank() && read == null) Text(s.result.take(200), style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = if (s.status == "running") Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Under "This model could not read the photo": another model, or a claim that this one can, which sends the photo again. */
@Composable
private fun PhotoChoices(model: String, vm: ChatVm, app: AppVm) {
    val s by app.settings.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    if (s.chatModel != model) TextAction("Try again") { vm.regenerate() }
    else {
        TextAction("Pick another model") { note = ""; picking = true }
        TextAction("It can, try again") { Catalog.photo(s.of(ModelJob.Chat).id, model, refused = false); vm.regenerate() }
    }
    Spoken(note)
    if (picking) JobPicker(app, ModelJob.Chat, s.of(ModelJob.Chat), say = { note = it }) { picking = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantRow(m: Message, last: Boolean, /** Nobody answered before it. */ first: Boolean, vm: ChatVm, app: AppVm, onPage: (String) -> Unit, speaking: Boolean, canSpeak: Boolean, canDraw: Boolean, skills: Boolean = false, onSkills: () -> Unit = {}, unsearched: Boolean = false, another: List<MsgAction> = emptyList(), onServer: (String) -> String = { "" }, next: String = "", goOn: (() -> Unit)? = null, retry: Boolean = true, onSource: (Long) -> Unit = {}, onModels: () -> Unit = {}, onImage: (Viewing) -> Unit) {
    val drawing by vm.drawing.collectAsStateWithLifecycle()
    val steps = remember(m.toolJson) { m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(30.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                m.kind == "error" -> Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.accent, CardShape).padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Stencil(Fault.title(m), C.accentText) }
                    Text(m.content, style = T.small, color = C.text, modifier = Modifier.padding(top = 6.dp))
                    val blind = Fault.blind(m); val service = Fault.service(m)
                    if (last) when {
                        blind != null -> PhotoChoices(blind, vm, app)
                        service != null && retry -> Fault.asked(m).let { tag -> ServiceChoices(service.first, service.second, app, onPage, onRetry = { vm.regenerate() }, onOther = another.lastOrNull()?.run.takeIf { tag != null }, once = tag != null) }
                        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (goOn != null) TextAction("Go on", onClick = goOn)
                            if (retry) TextAction("Try again") { vm.regenerate() }
                        }
                    }
                }
                m.tiles != null -> {
                    TileGrid(m, active = m.id in drawing, onRetry = { vm.retryTile(m, it) }, onOpen = onImage)
                    Text(m.content, style = T.small, color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    m.model?.let { Text(it, style = T.mono.copy(fontSize = 12.sp), color = C.text3) }
                }
                m.kind == "image" && m.mediaPath != null -> {
                    FileImage(m.mediaPath, Modifier.fillMaxWidth(), desc = m.content, maxHeight = 420.dp) { onImage(Viewing(listOf(m.mediaPath))) }
                    Text(m.content, style = T.small, color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                else -> {
                    val added = AnswerTag.added(m.mediaPath)
                    if (added != null) AnotherAnswer(added, AnswerTag.server(m.mediaPath)?.let(onServer).orEmpty(), first)
                    StepsView(steps)
                    steps.filter { it.decision.isNotBlank() }.forEach { st -> Receipt(st, if (st.decision == "skipped" && st.status == "denied" && KeepRules.whole(st)) ({ vm.askAgain(m, st) }) else null) }
                    if (skills) SkillChat(steps, onSkills)
                    if (m.content.isNotBlank()) AnswerText(m.content, vm::sharing, vm::askAbout)
                    PageButtons(steps, m.content)
                    remember(m.content, steps) { PastChats.unlinked(m.content, steps) }.takeIf { it.isNotEmpty() }?.let { l -> Column { l.forEach { (title, to) -> ChatLink(title, to) } } }
                    if (unsearched) Text(SearchCheck.NOTE, style = T.small, color = C.text3)
                    val lists by Catalog.lists.collectAsStateWithLifecycle(); val chats by Catalog.chat.collectAsStateWithLifecycle()
                    val served = m.model?.ifBlank { null }?.takeIf { AnswerTag.unusual(m.mediaPath, it, lists[chats]?.models.orEmpty()) }
                    val foot = listOfNotNull(served, m.cost?.takeIf { it > 0 }?.let(CostMeter::line)).joinToString(" · ")
                    if (foot.isNotEmpty()) Text(foot, style = T.mono.copy(fontSize = 12.sp), color = C.text3)
                    if (skills && last) SkillOfferLine(m, steps) { vm.send("Save this as a skill.", emptyList(), "Text") }
                }
            }
            MadeLine(m, canDraw, onSource, onModels) { vm.newPicture(m) }
            // Nothing is finished yet, so there is nothing to act on.
            if (m.id !in drawing) MessageActions(m, vm, last, canSpeak, speaking, skills, canDraw, another)
            if (next.isNotEmpty() && last) {
                Text(next, style = T.small, color = C.text3)
                val temporary by vm.temporary.collectAsStateWithLifecycle(); val now by app.settings.collectAsStateWithLifecycle()
                // An answer in place of the own computer is no second opinion.
                val habit = if (temporary || first) null else AskAnother.habit(now, m)
                if (habit != null) {
                    LaunchedEffect(m.id) { if (now.secondOffer == 0L) app.prefs.update { it.copy(secondOffer = m.id) } }
                    Box(Modifier.offset(x = (-8).dp)) { TextAction("Always ask ${habit.model} for a second opinion", C.text) { app.prefs.update { it.choose(ModelJob.Second, habit.model, habit.server) }; vm.notice.tryEmit("Ask another model asks ${habit.model} now. Change it in Settings, Models.") } }
                }
            }
        }
    }
}

@Composable
internal fun UserBubble(text: String, modifier: Modifier = Modifier) =
    Box(modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) { SentWords(text) }

@Composable
private fun UserRow(m: Message, vm: ChatVm, onImage: (Viewing) -> Unit) {
    val (typed, files) = remember(m.content) { splitDocs(m.content) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.kind == "image" && m.mediaPath != null) FileImage(m.mediaPath, Modifier.fillMaxWidth(0.6f), 600, desc = "Attached photo") { onImage(Viewing(listOf(m.mediaPath))) }
        files.forEach { (name, status) -> DocCard(name, status, Modifier.widthIn(max = 320.dp)) }
        // The menu sits beside the words, so it adds no height.
        if (typed.isNotBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            // Close to the bubble, so it reads as part of it.
            Box(Modifier.offset(x = 10.dp)) { MessageActions(m, vm, last = false, canSpeak = false, speaking = false, skills = false) }
            UserBubble(app.caboose.vision.Look.shown(typed), Modifier.weight(1f, fill = false))
        }
    }
}

/** A memory written during the chat, kept in the thread. */
@Composable
private fun MemoryChip(m: Message, onUndo: () -> Unit) {
    val bar = C.accent
    Row(Modifier.fillMaxWidth().padding(start = 42.dp).clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(bar, size = Size(4.dp.toPx(), size.height)) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Stencil("Remembered · on this phone"); Text(m.content, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }
        TextAction("Undo", onClick = onUndo)
    }
}

internal fun shareImage(ctx: Context, path: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", File(path))
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share image"))
}
internal fun saveImage(ctx: Context, path: String) {
    val cv = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, File(path).name); put(MediaStore.Images.Media.MIME_TYPE, if (path.endsWith("png")) "image/png" else "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Caboose")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return
    ctx.contentResolver.openOutputStream(uri)?.use { o -> File(path).inputStream().use { it.copyTo(o) } }
    android.widget.Toast.makeText(ctx, "Saved to Pictures/Caboose", android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    Row(modifier.fillMaxWidth().clip(PillShape).background(C.surface).border(2.dp, C.line, PillShape).padding(horizontal = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Search), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text3), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = T.body, color = C.text3, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), singleLine = true, modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
        }
        if (value.isNotEmpty()) IconBtn(Ic.Close, "Clear", C.text3) { onChange("") }
    }
}

private val suggestions = listOf(
    "What is happening in the news today?", "Draw a small red train at dusk", "Set a 20 minute timer",
    "Explain how a roundhouse turntable works", "Remind me what you know about me",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(vm: ChatVm, app: AppVm, onSkills: () -> Unit = {}, onSettings: () -> Unit = {}, onModels: () -> Unit = onSettings, onPage: (String) -> Unit = {}, gear: Boolean = true, onTalk: (() -> Unit)? = null, onLibrary: (() -> Unit)?) {
    val ctx = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val s by app.settings.collectAsStateWithLifecycle()
    val link by app.link.collectAsStateWithLifecycle()
    val speaking by vm.speakingId.collectAsStateWithLifecycle()
    val drawing by vm.drawing.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val convId by vm.convId.collectAsStateWithLifecycle()
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var input by vm.draft
    var mode by vm.mode
    val caps by app.caps.collectAsStateWithLifecycle()
    val skillsOn = caps.skills && SkillPrefs.get(ctx).on.collectAsStateWithLifecycle().value
    val linkNote by app.linkNote.collectAsStateWithLifecycle()
    // A mode whose backing model has gone away is dropped, so nothing is left selected that can only fail.
    val toolOn = { n: String -> s.toolOn[n] != false && s.toolPerm[n] != "off" }
    val canSearch = caps.tools && toolOn("web_search")
    val canPhone = caps.tools && Modes.phoneTools.any(toolOn)
    LaunchedEffect(caps.image, caps.tts, canSearch, canPhone, caps.research) {
        if ((!caps.image && mode == "Image") || (!caps.tts && mode == "Audio") || (!canSearch && mode == "Search") || (!canPhone && mode == "Phone") || (!caps.research && mode == "Research")) mode = "Text"
    }
    // Research runs as a background job with its own notifications and saved report, which a temporary chat cannot have.
    LaunchedEffect(temporary) { if (temporary && mode == "Research") mode = "Text" }
    val making by vm.making.collectAsStateWithLifecycle()
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var attach by vm.attached
    var showAttach by remember { mutableStateOf(false) }
    var camUri by rememberSaveable { mutableStateOf<String?>(null) }
    var viewImage by remember { mutableStateOf<Viewing?>(null) }
    var imageCount by rememberSaveable(convId) { mutableIntStateOf(1) }
    val queue by vm.queue.collectAsStateWithLifecycle()
    val waiting = queue.filter { it.conversationId == convId }
    val offline = link == Link.Down
    val density = androidx.compose.ui.platform.LocalDensity.current
    var bothFit by remember { mutableStateOf(true) }
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    // Each feature waits for the server of its own job, so one that is away dims only what it does.
    /** Blank with one server, and while the network is what is missing. */
    val awayName = if (network) s.label(ModelJob.Chat) else ""
    val spare by vm.spare.collectAsStateWithLifecycle()
    val atHome = remember(s, lists) { Spare.home(s, lists) != null }
    fun away(job: ModelJob) = links[s.of(job).id]?.link == Link.Down
    fun needs(job: ModelJob) = SendQueue.needs(s.label(job))
    // The app decides this by itself. Here it can be told.
    val menu = listOfNotNull(Todo("Search", Ic.Search, "Search the web").takeIf { canSearch }, Todo("Image", Ic.Palette, "Make a picture", needs(ModelJob.Images).takeIf { away(ModelJob.Images) }).takeIf { caps.image },
        Todo("Research", Ic.Library, "Research a question", needs(ModelJob.Chat).takeIf { offline }).takeIf { caps.research && !temporary }, Todo("Audio", Ic.Wave, "Make a clip of my words", needs(ModelJob.Tts).takeIf { away(ModelJob.Tts) }).takeIf { caps.tts },
        Todo("Phone", Ic.Tool, "Do something on this phone").takeIf { canPhone })
    fun blocked(job: ModelJob) { vm.notice.tryEmit(needs(job)) }
    QueueRunner(vm, app)
    val papers by vm.papers.ids.collectAsStateWithLifecycle()
    val turn by vm.turn.collectAsStateWithLifecycle()
    LifecycleStartEffect(turn) { Turns.show(turn); onStopOrDispose { Turns.hide(turn); vm.left() } }
    val list = rememberLazyListState()
    StayAtEnd(list)
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    DocumentUndo(vm.papers, snack)
    val kb = LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keys = hasKeyboard()
    val busy = live != null
    val spareAsk = (spare as? Spare.Ask)?.takeIf { waiting.isNotEmpty() && !busy }
    // A pick that waits locks its card like one that was sent.
    val picks = remember(messages, queue) { (messages.filter { it.role == "user" }.map { it.mediaPath } + queue.map { it.ref }).mapNotNull { UiShow.picksOf(it) }.toMap() }
    val shownModel = s.chatModel
    val convRow by vm.conv.collectAsStateWithLifecycle()
    val kept by vm.kept.collectAsStateWithLifecycle()
    val unsearched = remember(messages) { SearchCheck.missed(messages) }
    val usual = s.pick(ModelJob.Chat).copy(model = s.chatModel)
    val firsts = remember(messages) { AskAnother.firsts(messages) }
    val second = remember(messages, s, lists) { AskAnother.offer(messages, usual)?.takeIf { AskAnother.offered(s, lists, it) } }
    // While somebody else answers, the next message does not go to the usual model.
    val next = if (vm.spare.collectAsStateWithLifecycle().value is Spare.Use) "" else remember(messages, shownModel) { AskAnother.next(messages, shownModel) }
    var asking by remember { mutableStateOf<Pair<AskAnother.Offer, String>?>(null) }
    val reads = { Meter.used(convRow?.sys.orEmpty(), convRow?.summary.orEmpty(), messages, convRow?.summaryUpTo ?: 0, kept) }
    val another = remember(second, s, lists, links) { second?.let { o ->
        val tap = AskAnother.tap(s, lists, o, links.filterValues { it.link == Link.Down }.keys)
        if (tap.ask == null) listOf(MsgAction("Ask another model") { asking = o to tap.why })
        else listOf(MsgAction("Ask another model", note = AskAnother.who(s, tap.ask)) { vm.askAnother(o, tap.ask, AskAnother.reread(reads())) }, MsgAction("Pick another model") { asking = o to "" })
    }.orEmpty() }

    fun add(items: List<Attachment>, note: String = "") {
        scope.launch {
            val good = items.filter { it !is Attachment.Image || readablePhoto(ctx, it.uri) }
            val room = MAX_ATTACH - attach.size
            attach = attach + good.take(room.coerceAtLeast(0))
            val msg = if (good.size < items.size) photoNote(items.size - good.size) else if (good.size > room) "Up to $MAX_ATTACH attachments." else note
            if (msg.isNotBlank()) snack.showSnackbar(msg)
        }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACH)) { uris -> add(uris.map { Attachment.Image(it, "photo") }) }
    fun photoTaken(ok: Boolean) {
        val u = camUri?.let(Uri::parse) ?: return
        camUri = null
        if (ok) add(listOf(Attachment.Image(u, "photo"))) else runCatching { ctx.contentResolver.delete(u, null, null) }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> photoTaken(ok) }
    fun openCamera() {
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", vm.cameraFile())
        camUri = u.toString()
        try { takePhoto.launch(u) } catch (_: ActivityNotFoundException) { photoTaken(false); scope.launch { snack.showSnackbar("No camera app found.") } }
    }
    // The manifest declares the camera for Live, and Android then refuses to open the camera app until the permission is granted.
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) openCamera() else scope.launch {
            if (snack.showSnackbar("Camera is blocked.", "Open settings", duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) openAppSettings(ctx)
        }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attachFile(uri)
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // After a lasting no Android shows no question any more, so the way to change it is offered here.
        if (ok) vm.startDictation() else scope.launch {
            if (snack.showSnackbar("Dictation needs the microphone.", "Open settings", duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) openAppSettings(ctx)
        }
    }
    LaunchedEffect(Unit) { vm.transcript.collect { input = (input + " " + it).trim() } }
    val typeHere = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        Handoff.pending.collect { p ->
            if (p != null) { vm.newChat(); input = p.text; attach = emptyList(); p.image?.let { add(listOf(Attachment.Image(it, "shared image"))) }; p.file?.let { vm.attachFile(it.uri, it) }; Handoff.consume(p); if (p.focus) { kotlinx.coroutines.delay(150); runCatching { typeHere.requestFocus(); kb?.show() } } }
        }
    }
    // Turning or folding the phone rebuilds the screen and drops focus. With a keyboard it would land on New chat, where Enter throws the draft away.
    var typing by rememberSaveable { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // The loss during that rebuild comes before the state is saved, and must not count as leaving the field.
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { if (typing) { delay(150); runCatching { typeHere.requestFocus() } } }
    LaunchedEffect(Unit) { ComposerFocus.wanted.collect { if (it) { delay(50); if (!vm.papers.covers) { runCatching { typeHere.requestFocus() }; ComposerFocus.wanted.value = false } } } }
    // A reason takes longer to read than "Copied".
    LaunchedEffect(Unit) { vm.notice.collect { snack.showSnackbar(it, duration = if (it.length > 60) androidx.compose.material3.SnackbarDuration.Long else androidx.compose.material3.SnackbarDuration.Short) } }
    LaunchedEffect(s.memSpaceGone) { if (s.memSpaceGone.isNotBlank()) { snack.showSnackbar(MemSpaces.goneLine(s.memSpaceGone), duration = androidx.compose.material3.SnackbarDuration.Long); app.prefs.update { it.copy(memSpaceGone = "") } } }
    val follow = rememberFollow(list, live != null, sent = waiting.lastOrNull()?.id ?: messages.lastOrNull { it.role == "user" }?.id, ask = live?.gate != null, chat = convId) { vm.talked.also { vm.talked = false } }

    // A finished reply is announced once, not token by token: the live region only changes when a turn ends.
    var announce by remember { mutableStateOf("") }
    var wasLive by remember { mutableStateOf(false) }
    LaunchedEffect(convId) { wasLive = false; announce = "" }
    LaunchedEffect(live != null, messages.lastOrNull { it.role == "assistant" }?.id) {
        if (live != null) wasLive = true
        else if (wasLive) messages.lastOrNull { it.role == "assistant" }?.let { announce = "Caboose: " + Speakable.of(it.content).take(600).ifBlank { "Done." }; wasLive = false }
    }
    val photos = attach.count { it is Attachment.Image }
    val attachFault = attachNote(mode, attach.size)
    val reading by vm.readingFile.collectAsStateWithLifecycle()
    val cannotSend = reading != null || attachFault != null || (mode == "Image" && input.isBlank() && photos == attach.size) || (mode == "Audio" && input.length > AudioStore.MAX_CHARS) || (mode in SendQueue.needsGateway && away(SendQueue.job(mode)))
    fun submit() {
        // Research and Audio never call the chat model; every mode is one-shot.
        val took = when (mode) { "Research" -> { vm.planResearch(input); true }; "Audio" -> { vm.makeAudio(input); true }; else -> vm.send(input, attach, mode, count = imageCount, about = if (vm.quotes(mode)) vm.quote.value else "") }
        if (took) { input = ""; attach = emptyList(); mode = "Text"; imageCount = 1; kb?.hide(); typing = false
            // A text box that keeps the focus opens the keyboard again when a window over the chat, such as the browser, closes. With real keys it stays, to type on.
            if (!keys) focus.clearFocus() }
    }
    val lastAssistant = messages.lastOrNull { it.role == "assistant" }?.id

    Box(Modifier.fillMaxSize().background(C.bg)) {
    // A phone on its side keeps a strip above the keyboard that is just high enough for the text box.
    val short = rememberWin().short
    val squeezed = short && WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().then(if (squeezed) Modifier.statusBarsPadding() else Modifier).imePadding()) {
        if (!squeezed) ScreenBar(if (temporary) "Temporary" else title, fit = temporary || convId == null, leading = onLibrary?.let { go -> { IconBtn(Ic.Menu, "Conversations", onClick = go) } }) {
            if (TempChat.canSwitch(convId, live != null)) IconToggle(Ic.ChatTemp, "Temporary chat", temporary, vm::setTemporary)
            PanelToggle()
            IconBtnLong(Ic.Plus, "New chat", "New temporary chat", { vm.newTemporaryChat(); input = ""; attach = emptyList(); mode = "Text" }) { vm.clearDraft(); vm.newChat() }
            if (gear) IconBtn(Ic.Gear, "Settings", onClick = onSettings)
        }
        if (temporary) TemporaryNote()
        MemChatStrip(convId, temporary, s)
        MailCodeCard()
        SignInAgain { vm.notice.tryEmit(it) }
        ScreenLane.TaskCard()
        BrowserCard()
        if (link == Link.Refused) {
            Row(Modifier.fillMaxWidth().background(C.accent.copy(alpha = 0.14f)).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.accent); Text(linkNote.ifBlank { "Your server is not answering." }, style = T.small, color = C.text, modifier = Modifier.weight(1f)); TextAction("Settings", onClick = onModels)
            }
        }
        // Never moved to another model without a word: chats keep the chosen one until somebody picks.
        if (link != Link.Refused) ServerLogic.chatGone(s, lists)?.let { why ->
            Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.amber); Text(why, style = T.small, color = C.text, modifier = Modifier.weight(1f)); TextAction("Settings", onClick = onModels)
            }
        }

        // The keyboard and large text leave no room for it.

        if (messages.isEmpty() && live == null && waiting.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.Start) {
                var glance by remember { mutableStateOf(false) }
                // With the card on the page the suggestions need the room of the mark.
                if (!glance) { ArchMark(54.dp); Spacer(Modifier.height(18.dp)) }
                val start by vm.skill.collectAsStateWithLifecycle()
                start?.let { SkillStartNote(it) } ?: Display("What are we working on?", 40)
                Spacer(Modifier.height(20.dp))
                // The card reads Nowledge Mem, which a temporary chat never does.
                if (!temporary && start == null) WorkingMemoryCard(app.prefs, s) { glance = it }
                if (start == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.filter { (caps.image || !it.startsWith("Draw")) && !(temporary && it.startsWith("Remind me")) }.forEach { sg -> Chip(sg, false, lines = 3) { if (sg.startsWith("Draw") && PictureCost.by(s) == null) mode = "Image"; vm.send(sg, emptyList(), if (sg.startsWith("Draw")) "Image" else "Text") } }
                }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize().nestedScroll(rememberFollowScroll(follow, list)), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(messages, key = { it.id }) { m ->
                    Column {
                    when {
                        m.kind == "memory" -> MemoryChip(m) { vm.undoMemory(m) }
                        m.kind == DocCard.KIND -> DocumentRow(m, DocCard.of(m)?.doc.let { papers == null || it in papers!! }, vm.papers::open)
                        m.kind == "ui" -> UiCardView(m, picks[m.id], enabled = !busy, files = vm::sharing) { vm.pickCard(m, it) }
                        m.kind == ResearchJob.KIND -> ResearchCard(m, onAnswer = { vm.answerResearch(m, it) }, onEdit = { vm.editResearch(m, it) }, onStart = {
                            if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                            vm.startResearch(m)
                        }, onCancel = { vm.cancelResearch(m) })
                        m.kind == "audio" -> AudioRow(m, m.id in making) { vm.remakeAudio(m) }
                        m.role == "user" -> UserRow(m, vm) { viewImage = it }
                        else -> AssistantRow(m, last = m.id == lastAssistant && !busy, first = m.id in firsts, vm = vm, app = app, onPage = onPage, speaking = speaking == m.id, canSpeak = caps.tts, canDraw = caps.image, skills = skillsOn, onSkills = onSkills, unsearched = m.id in unsearched,
                            another = if (second?.answer?.id == m.id && !busy) another else emptyList(), onServer = { id -> s.server(id)?.takeIf { it.id != usual.server }?.let { s.label(it) }.orEmpty() }, next = next,
                            goOn = { vm.send(Fault.GO_ON, emptyList(), "Text"); Unit }.takeIf { Fault.canGoOn(messages, m) },
                            retry = Fault.asked(m)?.let(AnswerTag::server).let { it == null || s.server(it) != null },
                            onSource = { id -> val at = messages.indexOfFirst { it.id == id }; if (at >= 0) scope.launch { list.animateScrollToItem(at) } else vm.notice.tryEmit("That picture is no longer in this chat.") }, onModels = onModels) { viewImage = it }
                    }
                    if (m.id == convRow?.summaryUpTo) CompactionMarker()
                    }
                }
                items(waiting, key = { "q${it.id}" }) { QueuedRow(it, vm) }
                spareAsk?.let { a -> item("spare") { SpareCard(a) { yes -> vm.answerSpare(a, yes) } } }
                // Tiles being drawn say so themselves.
                live?.takeUnless { it.onlyWorking && messages.any { m -> m.id in drawing } }?.let { lt ->
                    item("live") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ArchMark(30.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                StepsView(lt.steps, startOpen = true, live = true)
                                lt.steps.filter { it.decision.isNotBlank() && it.status != "running" && it.status != "waiting" }.forEach { Receipt(it) }
                                remember(lt.text) { CardText.soFar(lt.text) }.let { if (it.isNotBlank()) Markdown(it) }
                                PageButtons(lt.steps, lt.text)
                                lt.docs.forEach { d -> DocumentCard(d.name, DocWords.line(d), busy = d.busy) { vm.papers.open(d) } }
                                if (lt.working.isNotBlank() && lt.text.isBlank() && lt.steps.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text(lt.working, style = T.small, color = C.text3) }
                                if (lt.note.isNotBlank()) Text(lt.note, style = T.small, color = C.text2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                lt.gate?.let { g -> GateCard(g, { vm.resolveGate(true) }, { vm.resolveGate(false) }, { vm.resolveGate(true, always = true) }) }
                            }
                        }
                    }
                }
            }
            // Under the marks of the answers, where no words are.
            JumpDown(follow, list, Modifier.align(Alignment.BottomStart).padding(start = 5.dp, bottom = 12.dp))
            Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce })
            }
        }

        NoticeOffer()
        // The card says as much, and needs the room.
        if (spareAsk == null) QueueBanner(link, linkNote, queue, convId, awayName, home = network && atHome, by = (spare as? Spare.Use)?.name.orEmpty(), onRetry = { app.refresh(quiet = true) }) { vm.open(it) }
        // Composer
        Column(Modifier.fillMaxWidth().background(C.bg).padding(start = 16.dp, end = 16.dp, bottom = 8.dp).onSizeChanged { bothFit = bothFit(it.width / density.density, density.fontScale) }) {
            Rule(color = C.line)
            // An approval or the keyboard in a short window needs the height more than the options do.
            val roomy = !short || (live?.gate == null && !squeezed)
            val audioLong = mode == "Audio" && input.length > AudioStore.MAX_CHARS
            val needsServer = mode in SendQueue.needsGateway && away(SendQueue.job(mode))
            OptionSlot(roomy && mode == "Image") { ImageStart(vm, messages, photos, caps.vision) }
            OptionSlot(needsServer) { NeedsGateway(needs(SendQueue.job(mode))) }
            OptionSlot(attachFault != null) { attachFault?.let { Text(it, style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 4.dp)) } }
            OptionSlot(audioLong) { Text("Too long for one clip. Split it.", style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 4.dp)) }
            OptionSlot(vm.quote.value.isNotEmpty() && vm.quotes(mode)) { QuoteStrip(vm.quote.value) { vm.quote.value = "" } }
            OptionSlot(pickedLine(mode) != null) { PickedLine(pickedLine(mode).orEmpty(), if (mode == "Image") PictureCost.line(s) else null) { mode = "Text" } }
            OptionSlot(reading != null) { reading?.let { ReadingLine(it, vm::stopReading) } }
            OptionSlot(attach.isNotEmpty()) { Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                attach.forEachIndexed { i, a ->
                    when (a) {
                        is Attachment.Image -> AttachThumb(a.uri)
                        is Attachment.Doc -> { DocCard(a.name, a.text.status, Modifier.widthIn(max = 320.dp)) { attach = attach - a }; return@forEachIndexed }
                    }
                    IconBtn(Ic.Close, "Remove ${a.name}", C.text2) { attach = attach.filterIndexed { j, _ -> j != i } }
                }
            } }
            // Auto mode is always in view while it is on, so nobody forgets that nothing asks first.
            val aloud = caps.tts && bothFit
            if (s.autoMode || (roomy && (caps.tools || aloud || mode == "Image"))) ComposerStatus(s.autoMode.takeIf { it || caps.tools }, { v -> app.prefs.update { it.copy(autoMode = v) } }) {
                if (roomy && mode == "Image") ImageCount(imageCount) { imageCount = it } else if (roomy && aloud) LampToggle("Read answers aloud", s.speakReplies) { v -> app.prefs.update { it.copy(speakReplies = v) } }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(C.surface).border(2.dp, C.line, RoundedCornerShape(28.dp)).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
                if (attach.size < MAX_ATTACH || menu.isNotEmpty()) IconBtn(Ic.Plus, "Add") { showAttach = true } else Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (input.isEmpty()) Text(when { recording -> "Listening, tap the mic to finish"; transcribing -> "Transcribing"; mode == "Image" && attach.isEmpty() && vm.changing(messages) != null -> "Say what to change"; mode == "Image" -> "Describe an image"; mode == "Audio" -> "Text to speak"; mode == "Search" -> "Ask the web"; mode == "Phone" -> "What should the phone do"; mode == "Research" -> "What should I look into?"; offline && spare !is Spare.Use -> if (atHome && network) "Sends when your computer is back" else if (awayName.isBlank()) "Sends when you are online" else "Sends when $awayName answers"; else -> "Message Caboose" }, style = T.body, color = C.text3)
                    BasicTextField(input, { input = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = 6,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default), modifier = Modifier.fillMaxWidth().focusRequester(typeHere).onFocusChanged { if (it.isFocused || (focused && life.currentState == androidx.lifecycle.Lifecycle.State.RESUMED)) typing = it.isFocused; focused = it.isFocused }.sendOnEnter { if (!busy && (input.isNotBlank() || attach.isNotEmpty()) && !cannotSend) submit() }.semantics { contentDescription = "Message" })
                }
                if (input.isBlank() && attach.isEmpty() && !busy) {
                    if (caps.stt) Box(Modifier.size(48.dp).clip(CircleShape).background(if (recording) C.accent else Color.Transparent).focusRing(CircleShape).clickable(role = Role.Button) {
                        if (recording) vm.stopDictation()
                        else if (away(ModelJob.Stt)) blocked(ModelJob.Stt)
                        else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startDictation() else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }.semantics { contentDescription = if (recording) "Stop dictation" else "Dictate" }, contentAlignment = Alignment.Center) {
                        if (transcribing) CircularProgressIndicator(Modifier.size(22.dp), color = C.accent, strokeWidth = 2.dp)
                        else Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (recording) Ic.Stop else Ic.Mic), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (recording) C.onAccent else C.text), modifier = Modifier.size(24.dp))
                    }
                    if (onTalk != null && caps.live && !recording && !transcribing && (convId != null || temporary)) IconBtn(Ic.Wave, "Talk in this chat") { focus.clearFocus(); onTalk() }
                } else {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(if (cannotSend) C.line else C.accent).focusRing(CircleShape).clickable(enabled = busy || !cannotSend, role = Role.Button) {
                        if (busy) vm.cancel() else submit()
                    }.semantics { contentDescription = if (busy) "Stop" else if (mode == "Research") "Plan research" else "Send" }, contentAlignment = Alignment.Center) {
                        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (busy) Ic.Stop else Ic.Send), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.onAccent), modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp))
    }
    if (showAttach) AddSheet({ showAttach = false }, attach.size < MAX_ATTACH, caps.vision, { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera() else camPerm.launch(Manifest.permission.CAMERA) },
        { pickFile.launch(arrayOf("text/*", *docMime.keys.toTypedArray(), "application/msword", "image/*", "application/json", "application/xml", "application/octet-stream")) },
        menu, if (caps.tts && !bothFit) s.speakReplies else null, { v -> app.prefs.update { it.copy(speakReplies = v) } }) { mode = it; ComposerFocus.wanted.value = true }
    asking?.let { (o, why) -> AskAnotherSheet(app, o, why, reads(), { asking = null }) { vm.askAnother(o, it) } }
    viewImage?.let { ImageViewer(it, canSave = !temporary, onChange = if (caps.image && ImageChange.drew(messages, it.paths.first())) vm::change else null) { viewImage = null } }
}

/** Shown for as long as a temporary chat is open. It says what is and is not kept, in one place the user cannot miss. */
@Composable
private fun TemporaryNote() {
    Row(Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(C.amber)
        Text("Temporary chat. Nothing is saved or synced, and it is gone when you close the app or start another chat.", style = T.small, color = C.text, modifier = Modifier.weight(1f))
    }
}

@Composable private fun AttachThumb(uri: Uri) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.IO) { runCatching { app.caboose.vision.Photo.decode(ctx, uri, 256) }.getOrNull() } }
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(C.surface2)) { bmp?.let { Image(it.asImageBitmap(), "Attached photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}
