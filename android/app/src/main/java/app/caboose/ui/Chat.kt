package app.caboose.ui

import app.caboose.mem.MemHub
import app.caboose.agent.Router
import app.caboose.agent.Meter
import app.caboose.agent.ContextWindow
import app.caboose.agent.GateRule
import app.caboose.agent.Catalog
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.draw.alpha
import app.caboose.agent.Tri
import app.caboose.agent.Modes
import app.caboose.agent.AnswerTag
import app.caboose.agent.Ladder
import app.caboose.agent.SendQueue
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.Manifest
import android.content.ContentValues
import android.content.Context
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
import app.caboose.data.Message
import app.caboose.agent.ResearchJob
import app.caboose.net.Json
import kotlinx.coroutines.Dispatchers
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GateCard(g: GateReq, onAllow: () -> Unit, onDeny: () -> Unit, onAlways: () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val always = GateRule.canAlways(g.step.risk) && g.tool.isNotBlank()
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.amber, CardShape).focusRequester(focus).focusRing(CardShape).focusTarget()
        .semantics { liveRegion = LiveRegionMode.Assertive; contentDescription = "Permission request. ${g.summary}" }) {
        Row(Modifier.fillMaxWidth().background(C.amber.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true)
            Stencil(if (g.step.risk == "phone") "Phone action · needs your OK" else "Needs your OK", color = C.text)
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(g.summary, style = T.bold, color = C.text)
            Text(g.step.name, style = T.mono, color = C.text2)
        }
        FlowRow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = if (always) 14.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Not now", onClick = onDeny)
            if (always) OutlineButton("Always for this tool", onClick = onAlways)
            PrimaryButton("Allow once", onClick = onAllow)
        }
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
        } else if (failed) Text("${step.name} failed. ${step.result}".take(120), style = T.body, color = C.text, modifier = Modifier.padding(vertical = 8.dp))
        else Text(receiptText(step.name, step.decision), style = T.body, color = C.text, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
fun StepsView(steps: List<ToolStep>, startOpen: Boolean = false, live: Boolean = false) {
    if (steps.isEmpty()) return
    var open by remember { mutableStateOf(startOpen) }
    val total = steps.sumOf { it.ms }
    val failed = steps.count { it.status == "failed" || it.status == "denied" }
    val lamp = when { steps.any { it.status == "running" || it.status == "waiting" } -> C.amber; failed > 0 -> C.accent; else -> C.green }
    Column {
        Row(Modifier.heightIn(min = 48.dp).focusRing().clickable { open = !open }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp, pulse = lamp == C.amber)
            Text("${steps.size} tool${if (steps.size > 1) "s" else ""}" + if (total > 0 && !live) " · ${"%.1f".format(total / 1000f)}s" else "", style = T.monoB, color = C.text2)
            Text(if (open) "hide" else "show steps", style = T.small, color = C.text3)
        }
        AnimatedVisibility(open) {
            Track(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                steps.forEach { s ->
                    val col = when (s.status) { "done" -> C.green; "failed" -> C.accent; "denied" -> C.text3; else -> C.amber }
                    TrackStop(col, pulse = s.status == "running" || s.status == "waiting") {
                        Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(s.name, style = T.monoB, color = C.text)
                                Text(when (s.status) { "waiting" -> "needs approval"; "running" -> "running"; "denied" -> "declined"; "failed" -> "failed"; else -> if (s.ms > 0) "${s.ms}ms" else "done" }, style = T.small, color = C.text3)
                            }
                            if (s.args.isNotBlank() && s.args != "{}") Text(s.args.take(160), style = T.mono.copy(fontSize = 11.5.sp), color = C.text3, maxLines = 2)
                            if (s.result.isNotBlank() && s.status != "running") Text(s.result.take(200), style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = 3)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageActions(m: Message, vm: ChatVm, canSpeak: Boolean, speaking: Boolean, assistant: Boolean, skills: Boolean = false, think: (@Composable () -> Unit)? = null) {
    val clip = LocalClipboardManager.current
    val text = splitDocs(m.content).first
    val mem by vm.prefs.flow.collectAsStateWithLifecycle()
    // Pinning and saving a decision both write to memory, so a temporary chat does not offer them.
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    if (text.isBlank()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        IconBtn(Ic.Copy, "Copy", C.text3) { clip.setText(AnnotatedString(text)) }
        if (assistant && m.kind == "text" && canSpeak) IconBtn(Ic.Speaker, if (speaking) "Stop reading" else "Read aloud", if (speaking) C.accentText else C.text3) { vm.speak(m) }
        // Regenerating an added answer would drop the first one, which Think harder promises to keep.
        if (assistant && AnswerTag.thought(m.mediaPath) == null) IconBtn(Ic.Refresh, "Regenerate from here", C.text3) { vm.regenerateFrom(m) }
        if (m.kind != "error" && !temporary) IconBtn(Ic.Pin, "Pin to memory", C.text3) { vm.saveToMemory(m) }
        if (assistant && m.kind == "text" && !temporary && MemHub.active(mem)) TextAction("Save as decision", C.text3) { sheet = true }
        if (assistant && skills && !temporary && m.kind == "text") TextAction("Save as skill", C.text3) { vm.send("Save this as a skill.", emptyList(), "Text") }
        think?.invoke()
    }
    if (sheet) SaveDecisionDialog(mem, text, { sheet = false }, { id -> receipt = id; failed = false }, { failed = true })
    if (receipt != null || failed) DecisionReceipt(mem, receipt, failed, { sheet = true }) { receipt = null; failed = false }
}

@Composable
private fun AssistantRow(m: Message, last: Boolean, vm: ChatVm, speaking: Boolean, canSpeak: Boolean, skills: Boolean = false, onSkills: () -> Unit = {}, chatModel: String = "", think: (@Composable () -> Unit)? = null, onImage: (Viewing) -> Unit) {
    val drawing by vm.drawing.collectAsStateWithLifecycle()
    val steps = remember(m.toolJson) { m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty() }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(30.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                m.kind == "error" -> Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.accent, CardShape).padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Stencil("Did not run", C.accentText) }
                    Text(m.content, style = T.small, color = C.text, modifier = Modifier.padding(top = 6.dp))
                    if (last) TextAction("Try again") { vm.regenerate() }
                }
                m.tiles != null -> {
                    TileGrid(m, active = m.id in drawing, onRetry = { vm.retryTile(m, it) }, onOpen = onImage)
                    Text(m.content, style = T.small, color = C.text3, maxLines = 2)
                    m.model?.let { Text(it, style = T.mono.copy(fontSize = 12.sp), color = C.text3) }
                }
                m.kind == "image" && m.mediaPath != null -> {
                    FileImage(m.mediaPath, Modifier.fillMaxWidth(), desc = m.content, maxHeight = 420.dp) { onImage(Viewing(listOf(m.mediaPath))) }
                    Text(m.content, style = T.small, color = C.text3, maxLines = 2)
                }
                else -> {
                    val thought = AnswerTag.thought(m.mediaPath)
                    if (thought != null) Stencil("Answered by $thought", C.text2)
                    StepsView(steps)
                    steps.filter { it.decision.isNotBlank() }.forEach { st -> Receipt(st, if (st.decision == "skipped" && st.status == "denied") ({ vm.askAgain(m, st) }) else null) }
                    if (skills) SkillChat(steps, onSkills)
                    if (m.content.isNotBlank()) Markdown(m.content)
                    if (thought != null && last && thought != chatModel) TextAction("Keep $thought for this chat") { vm.keepModel(thought) }
                    if (skills && last) SkillOfferLine(m, steps) { vm.send("Save this as a skill.", emptyList(), "Text") }
                }
            }
            MessageActions(m, vm, canSpeak, speaking, assistant = true, skills = skills, think = think)
        }
    }
}

@Composable
private fun UserRow(m: Message, vm: ChatVm, onImage: (Viewing) -> Unit) {
    val (typed, files) = remember(m.content) { splitDocs(m.content) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.kind == "image" && m.mediaPath != null) FileImage(m.mediaPath, Modifier.fillMaxWidth(0.6f), 600, desc = "Attached photo") { onImage(Viewing(listOf(m.mediaPath))) }
        files.forEach { FileChip(it) }
        if (typed.isNotBlank()) Box(Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(typed, style = T.body, color = C.onInv)
        }
        MessageActions(m, vm, canSpeak = false, speaking = false, assistant = false)
    }
}

@Composable
internal fun FileChip(name: String) {
    Row(Modifier.clip(PillShape).border(2.dp, C.line, PillShape).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Attach), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp))
        Text(name, style = T.monoB.copy(fontSize = 12.sp), color = C.text, maxLines = 1, modifier = Modifier.widthIn(max = 220.dp))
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(app: AppVm, vm: ChatVm, think: (@Composable () -> Unit)? = null, onClose: () -> Unit) {
    val pinned by vm.pin.collectAsStateWithLifecycle()
    val s by app.settings.collectAsStateWithLifecycle()
    val models by app.models.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    val list = models.filter { it.modality == "text" && (q.isBlank() || it.id.contains(q, true) || it.name.contains(q, true)) }.sortedWith(compareBy({ !it.alias }, { it.id }))
    ModalBottomSheet(onDismissRequest = onClose, containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
            Display("Model", 28)
            Text("Aliases pick the best model for the job. Pin one to override.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
            SearchField(q, "Search models") { q = it }
            LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 8.dp)) {
                items(list, key = { it.id }) { m ->
                    val on = m.id == pinned.ifBlank { s.chatModel }
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { vm.repin(m.id); onClose() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Lamp(if (on) C.accent else C.line, 10.dp)
                        Column(Modifier.weight(1f)) {
                            Text(m.id, style = T.monoB, color = C.text, maxLines = 1)
                            val bits = buildList {
                                if (m.ctx > 0) add(if (m.ctx >= 1_000_000) "${m.ctx / 1_000_000}m" else "${m.ctx / 1000}k")
                                when (Router.tools(androidx.compose.ui.platform.LocalContext.current, s, m.id)) { Tri.Yes -> add("tools"); Tri.No -> add("no tools"); else -> {} }
                                if (m.vision) add("vision")
                                if (m.reasoning) add("reasoning")
                                when (m.local) { true -> add("local"); false -> add("cloud"); else -> if (m.pool) add("pool") }
                            }
                            Text((if (m.alias) "alias · " else "") + bits.joinToString(" · "), style = T.small.copy(fontSize = 12.sp), color = C.text3, maxLines = 1)
                        }
                        if (on) Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.accent), modifier = Modifier.size(22.dp))
                    }
                    Rule()
                }
            }
            think?.invoke()
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    Row(modifier.fillMaxWidth().clip(PillShape).background(C.surface).border(2.dp, C.line, PillShape).padding(horizontal = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Search), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text3), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = T.body, color = C.text3)
            BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), singleLine = true, modifier = Modifier.fillMaxWidth())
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
fun ChatScreen(vm: ChatVm, app: AppVm, onSkills: () -> Unit = {}, onLibrary: () -> Unit) {
    val ctx = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val s by app.settings.collectAsStateWithLifecycle()
    val link by app.link.collectAsStateWithLifecycle()
    val speaking by vm.speakingId.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val convId by vm.convId.collectAsStateWithLifecycle()
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("Text") }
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
    var attach by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    var showAttach by remember { mutableStateOf(false) }
    var camUri by rememberSaveable { mutableStateOf<String?>(null) }
    var showModels by remember { mutableStateOf(false) }
    val pinned by vm.pin.collectAsStateWithLifecycle()
    var viewImage by remember { mutableStateOf<Viewing?>(null) }
    var imageCount by rememberSaveable { mutableIntStateOf(1) }
    val queue by vm.queue.collectAsStateWithLifecycle()
    val waiting = queue.filter { it.conversationId == convId }
    val offline = link == Link.Down
    val blocked = { vm.notice.tryEmit(SendQueue.NEEDS); Unit }
    QueueRunner(vm, app)
    val list = rememberLazyListState()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val kb = LocalSoftwareKeyboardController.current
    val busy = live != null
    // A pick that waits locks its card like one that was sent.
    val picks = remember(messages, queue) { (messages.filter { it.role == "user" }.map { it.mediaPath } + queue.map { it.ref }).mapNotNull { UiShow.picksOf(it) }.toMap() }
    val shownModel = pinned.ifBlank { s.chatModel }
    val convRow by vm.conv.collectAsStateWithLifecycle()
    // Estimated from the stored chat; hidden while the window is unknown (nothing loaded, or the model does not say).
    val meter = remember(convRow, messages, shownModel, caps) {
        convRow?.let { c -> Meter.of(c.sys, c.summary, messages, c.summaryUpTo, ContextWindow.of(ctx, s.url, shownModel, Catalog.find(shownModel)?.ctx ?: 0)) }
    }
    val harder = remember(messages, shownModel, caps) { Ladder.offer(messages, shownModel, caps.ladder) }
    var confirmThink by remember { mutableStateOf<Ladder.Offer?>(null) }
    val modelLabel = routeLabel(Catalog.find(shownModel)?.alias, shownModel)

    fun add(items: List<Attachment>, note: String = "") {
        val room = MAX_ATTACH - attach.size
        attach = attach + items.take(room.coerceAtLeast(0))
        val msg = if (items.size > room) "Up to $MAX_ATTACH attachments." else note
        if (msg.isNotBlank()) scope.launch { snack.showSnackbar(msg) }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACH)) { uris -> add(uris.map { Attachment.Image(it, "photo") }) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> camUri?.let { u -> if (ok) add(listOf(Attachment.Image(Uri.parse(u), "photo"))) }; camUri = null }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            when (val r = loadFile(ctx, uri, MAX_ATTACH - attach.size, caps.vision)) {
                is Loaded.Ok -> add(r.items, r.note)
                is Loaded.No -> snack.showSnackbar(r.why)
            }
        }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startDictation() }
    LaunchedEffect(Unit) { vm.transcript.collect { input = (input + " " + it).trim() } }
    val typeHere = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        Handoff.pending.collect { p ->
            if (p != null) { vm.newChat(); input = p.text; attach = listOfNotNull(p.image).map { Attachment.Image(it, "shared image") }; Handoff.consume(p); if (p.focus) { kotlinx.coroutines.delay(150); runCatching { typeHere.requestFocus(); kb?.show() } } }
        }
    }
    LaunchedEffect(Unit) { vm.notice.collect { snack.showSnackbar(it) } }
    LaunchedEffect(messages.size, waiting.size, live?.text?.length, live?.steps?.size, live?.gate) {
        val n = list.layoutInfo.totalItemsCount
        if (n > 0) list.animateScrollToItem(n - 1)
    }

    // A finished reply is announced once, not token by token: the live region only changes when a turn ends.
    var announce by remember { mutableStateOf("") }
    var wasLive by remember { mutableStateOf(false) }
    LaunchedEffect(convId) { wasLive = false; announce = "" }
    LaunchedEffect(live != null, messages.lastOrNull { it.role == "assistant" }?.id) {
        if (live != null) wasLive = true
        else if (wasLive) messages.lastOrNull { it.role == "assistant" }?.let { announce = "Caboose: " + it.content.take(600).ifBlank { "Done." }; wasLive = false }
    }
    val lastAssistant = messages.lastOrNull { it.role == "assistant" }?.id

    Box(Modifier.fillMaxSize().background(C.bg)) {
    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenBar(if (temporary) "Temporary" else title, leading = { IconBtn(Ic.Menu, "Conversations", onClick = onLibrary) }) {
            Row(Modifier.heightIn(min = 48.dp).clip(PillShape).border(2.dp, C.line, PillShape).focusRing().clickable { showModels = true }.padding(horizontal = 12.dp).semantics { contentDescription = "Model $modelLabel" + (if (modelLabel != shownModel) ", $shownModel" else "") + ". Change." },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Lamp(when (link) { Link.Ok -> C.green; Link.Checking, Link.Unknown -> C.amber; else -> C.accent })
                Text(modelLabel, style = T.monoB.copy(fontSize = 12.sp), maxLines = 1, color = C.text, modifier = Modifier.widthIn(max = 96.dp))
            }
            if (skillsOn && !temporary && messages.size >= 2) IconBtn(Ic.Tool, "Save chat as skill") { vm.send("Save the steps of this chat as a skill.", emptyList(), "Text") }
            IconBtnLong(Ic.Plus, "New chat", "New temporary chat", { vm.newTemporaryChat(); input = ""; attach = emptyList(); mode = "Text" }) { vm.newChat(); input = ""; attach = emptyList() }
        }
        if (temporary) TemporaryNote()
        MemChatStrip(convId, temporary, s)
        MailCodeCard()
        ScreenLane.TaskCard()
        if (link == Link.Refused) {
            Row(Modifier.fillMaxWidth().background(C.accent.copy(alpha = 0.14f)).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(C.accent); Text(linkNote.ifBlank { "Roundhouse is unreachable." }, style = T.small, color = C.text, modifier = Modifier.weight(1f)); TextAction("Retry") { app.refresh() }
            }
        }

        if (messages.isEmpty() && live == null && waiting.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.Start) {
                ArchMark(54.dp)
                Spacer(Modifier.height(18.dp))
                Display("What are we working on?", 40)
                Spacer(Modifier.height(20.dp))
                // The card reads Nowledge Mem, which a temporary chat never does.
                if (!temporary) WorkingMemoryCard(app.prefs, s) { line -> input = "> $line\n" }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.filter { (caps.image || !it.startsWith("Draw")) && !(temporary && it.startsWith("Remind me")) }.forEach { sg -> Chip(sg, false) { if (sg.startsWith("Draw")) mode = "Image"; vm.send(sg, emptyList(), if (sg.startsWith("Draw")) "Image" else "Text") } }
                }
                if (!temporary) {
                    Spacer(Modifier.height(16.dp))
                    TextAction("Start a temporary chat") { vm.newTemporaryChat(); input = ""; attach = emptyList(); mode = "Text" }
                }
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(messages, key = { it.id }) { m ->
                    Column {
                    when {
                        m.kind == "memory" -> MemoryChip(m) { vm.undoMemory(m) }
                        m.kind == "ui" -> UiCardView(m, picks[m.id], enabled = !busy) { vm.pickCard(m, it) }
                        m.kind == ResearchJob.KIND -> ResearchCard(m, onAnswer = { vm.answerResearch(m, it) }, onEdit = { vm.editResearch(m, it) }, onStart = {
                            if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                            vm.startResearch(m)
                        }, onCancel = { vm.cancelResearch(m) })
                        m.kind == "audio" -> AudioRow(m, m.id in making) { vm.remakeAudio(m) }
                        m.role == "user" -> UserRow(m, vm) { viewImage = it }
                        else -> AssistantRow(m, last = m.id == lastAssistant && !busy, vm = vm, speaking = speaking == m.id, canSpeak = caps.tts, skills = skillsOn, onSkills = onSkills, chatModel = shownModel,
                            think = harder?.takeIf { it.answer.id == m.id && !busy }?.let { o -> { ThinkButton(offline, blocked) { confirmThink = o } } }) { viewImage = it }
                    }
                    if (m.id == convRow?.summaryUpTo) CompactionMarker()
                    }
                }
                items(waiting, key = { "q${it.id}" }) { QueuedRow(it, vm) }
                live?.let { lt ->
                    item("live") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ArchMark(30.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                StepsView(lt.steps, startOpen = true, live = true)
                                lt.steps.filter { it.decision.isNotBlank() && it.status != "running" && it.status != "waiting" }.forEach { Receipt(it) }
                                if (lt.text.isNotBlank()) Markdown(lt.text)
                                if (lt.working.isNotBlank() && lt.text.isBlank() && lt.steps.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text(lt.working, style = T.small, color = C.text3) }
                                lt.gate?.let { g -> GateCard(g, { vm.resolveGate(true) }, { vm.resolveGate(false) }, { vm.resolveGate(true, always = true) }) }
                            }
                        }
                    }
                }
            }
            Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce })
            }
        }

        QueueBanner(link, linkNote, queue, convId, onRetry = { app.refresh(quiet = true) }) { vm.open(it) }
        // Composer
        Column(Modifier.fillMaxWidth().background(C.bg).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Rule(color = C.line)
            meter?.let { UsageMeter(it) }
            if (caps.image || caps.tts || canSearch || canPhone || (caps.research && !temporary)) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Text", mode == "Text") { mode = "Text" }
                if (caps.image) GatewayChip("Image", mode == "Image", offline, blocked) { mode = "Image" }
                Chip(if (s.autoMode) "Auto on" else "Auto off", s.autoMode) { app.prefs.update { it.copy(autoMode = !it.autoMode) } }
                if (caps.tts) GatewayChip("Audio", mode == "Audio", offline, blocked) { mode = "Audio" }
                if (canSearch) Chip("Search", mode == "Search") { mode = "Search" }
                if (canPhone) Chip("Phone", mode == "Phone") { mode = "Phone" }
                if (caps.research && !temporary) GatewayChip("Research", mode == "Research", offline, blocked) { mode = "Research" }
                if (caps.tts) Chip(if (s.speakReplies) "Voice on" else "Voice off", s.speakReplies) { app.prefs.update { it.copy(speakReplies = !it.speakReplies) } }
            }
            if (mode == "Image") ImageCount(imageCount) { imageCount = it }
            if (offline && mode in SendQueue.needsGateway) NeedsGateway()
            if (attach.isNotEmpty()) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                attach.forEachIndexed { i, a ->
                    when (a) {
                        is Attachment.Image -> AttachThumb(a.uri)
                        is Attachment.Doc -> FileChip(a.name + if (a.truncated) " (cut)" else "")
                    }
                    IconBtn(Ic.Close, "Remove ${a.name}", C.text2) { attach = attach.filterIndexed { j, _ -> j != i } }
                }
            }
            if (mode == "Audio" && input.length > AudioStore.MAX_CHARS) Text("Too long for one clip. Split it.", style = T.small, color = C.accentText, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(C.surface).border(2.dp, C.line, RoundedCornerShape(28.dp)).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
                if (attach.size < MAX_ATTACH) IconBtn(Ic.Plus, "Attach") { showAttach = true } else Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (input.isEmpty()) Text(when { recording -> "Listening, tap the mic to finish"; transcribing -> "Transcribing"; mode == "Image" -> "Describe an image"; mode == "Audio" -> "Text to speak"; mode == "Search" -> "Ask the web"; mode == "Phone" -> "What should the phone do"; mode == "Research" -> "What should I look into?"; offline -> "Message Caboose. It will send when you are back online."; else -> "Message Caboose" }, style = T.body, color = C.text3)
                    BasicTextField(input, { input = it }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = 6,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default), modifier = Modifier.fillMaxWidth().focusRequester(typeHere).semantics { contentDescription = "Message" })
                }
                if (input.isBlank() && attach.isEmpty() && !busy) {
                    if (caps.stt) Box(Modifier.size(48.dp).clip(CircleShape).background(if (recording) C.accent else Color.Transparent).focusRing(CircleShape).clickable(role = Role.Button) {
                        if (recording) vm.stopDictation()
                        else if (offline) blocked()
                        else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startDictation() else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }.semantics { contentDescription = if (recording) "Stop dictation" else "Dictate" }, contentAlignment = Alignment.Center) {
                        if (transcribing) CircularProgressIndicator(Modifier.size(22.dp), color = C.accent, strokeWidth = 2.dp)
                        else Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (recording) Ic.Stop else Ic.Mic), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (recording) C.onAccent else C.text), modifier = Modifier.size(24.dp))
                    }
                } else {
                    val tooLong = (mode == "Audio" && input.length > AudioStore.MAX_CHARS) || (offline && mode in SendQueue.needsGateway)
                    Box(Modifier.size(48.dp).clip(CircleShape).background(if (tooLong) C.line else C.accent).focusRing(CircleShape).clickable(enabled = busy || !tooLong, role = Role.Button) {
                        if (busy) vm.cancel() else {
                            // Research and Audio never call the chat model; every mode is one-shot.
                            val took = when (mode) { "Research" -> { vm.planResearch(input); true }; "Audio" -> { vm.makeAudio(input); true }; else -> vm.send(input, attach, mode, count = imageCount) }
                            if (took) { input = ""; attach = emptyList(); mode = "Text"; imageCount = 1; kb?.hide() }
                        }
                    }.semantics { contentDescription = if (busy) "Stop" else if (mode == "Research") "Plan research" else "Send" }, contentAlignment = Alignment.Center) {
                        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (busy) Ic.Stop else Ic.Send), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.onAccent), modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp))
    }
    if (showAttach) ModalBottomSheet(onDismissRequest = { showAttach = false }, containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Display("Attach", 28)
            Text("Up to $MAX_ATTACH per message. Text files are read in full up to a limit; PDFs go as page images.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            if (caps.vision) {
                AttachRow(Ic.Image, "Photo") { showAttach = false; pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                AttachRow(Ic.Cam, "Camera") {
                    showAttach = false
                    val f = vm.cameraFile()
                    val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    camUri = u.toString(); takePhoto.launch(u)
                }
            }
            AttachRow(Ic.Attach, "File") { showAttach = false; pickFile.launch(arrayOf("text/*", "application/pdf", "image/*", "application/json", "application/xml", "application/octet-stream")) }
        }
    }
    if (showModels) ModelSheet(app, vm, harder?.takeIf { !busy }?.let { o -> { ThinkButton(offline, blocked) { showModels = false; confirmThink = o } } }) { showModels = false }
    confirmThink?.let { o -> ThinkSheet(o, Meter.used(convRow?.sys.orEmpty(), convRow?.summary.orEmpty(), messages, convRow?.summaryUpTo ?: 0), { confirmThink = null }) { vm.thinkHarder(o) } }
    viewImage?.let { ImageViewer(it, canSave = !temporary) { viewImage = null } }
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

@Composable private fun AttachRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(icon), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(24.dp))
        Text(label, style = T.bold, color = C.text)
    }
}

@Composable private fun AttachThumb(uri: Uri) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) } }.getOrNull() } }
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(C.surface2)) { bmp?.let { Image(it.asImageBitmap(), "Attached photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}
