package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import app.caboose.agent.ChartData
import app.caboose.agent.Part
import app.caboose.agent.ResearchDepth
import app.caboose.agent.ResearchLineState
import app.caboose.agent.ResearchPrep
import app.caboose.agent.ResearchRun
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchPlan
import app.caboose.agent.UiShow
import app.caboose.agent.UiShow.Lamp as CardLamp
import app.caboose.audio.AudioStore
import app.caboose.audio.GrowingWav
import app.caboose.audio.Listen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import app.caboose.share.ShareFiles
import kotlinx.coroutines.withContext
import java.io.File

/** The time a research job has run, in seconds. */
private const val RESEARCH_TICK_MS = 1_000L

// Drawing for the cards of docs/architecture/generative-ui.md. Everything here is inert: no fetch, no markup, no run.

private const val CODE_LINES = 12

@Composable
private fun lampColor(l: CardLamp) = when (l) { CardLamp.Green -> C.green; CardLamp.Red -> C.accent; CardLamp.Amber -> C.amber; CardLamp.None -> Color.Transparent }

/** A lamp that is only an outline when nothing confirmed what it says. Always beside a word. */
@Composable
private fun StateLamp(l: CardLamp) {
    if (l == CardLamp.None) Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, C.text3, CircleShape)) else Lamp(lampColor(l), pulse = l == CardLamp.Amber)
}

/** The card frame: neutral surface, grey rule, a fixed client label so the model cannot style itself as a gate. */
@Composable
internal fun CardFrame(c: UiShow.Card, picked: List<Int>, actions: (@Composable RowScope.() -> Unit)? = null, source: String? = "From the assistant", content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(16.dp)
        .semantics { contentDescription = "Card: " + UiShow.summary(c, picked) }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
        if (!source.isNullOrEmpty()) {
            // Large text leaves no room for both on one line.
            if (actions == null) Stencil(source)
            else if (large) { Stencil(source); Row(content = actions) }
            else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Stencil(source, modifier = Modifier.weight(1f)); actions() }
        } else if (actions != null) {
            if (large) Row(content = actions) else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
        }
        if (c.title.isNotBlank()) Text(c.title, style = T.bold, color = C.text)
        content()
        if (c.more > 0) Text("+${c.more} more", style = T.small, color = C.text3)
    }
}

/** A card in the thread. [picked] is null while open, and the chosen indexes once the user has answered. */
@Composable
fun UiCardView(m: Message, picked: List<Int>?, enabled: Boolean, files: () -> File? = { null }, onPick: (List<Int>) -> Unit) {
    val loaded = remember(m.content) { UiShow.load(m.content) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AnswerMark(shown = false)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (loaded) {
                is UiShow.Loaded.AsText -> {
                    if (loaded.text.isNotBlank()) Markdown(loaded.text)
                    Text("Shown as text.", style = T.small, color = C.text3)
                }
                is UiShow.Loaded.Shown -> when (val c = loaded.card) {
                    is UiShow.Departures -> DeparturesView(c, picked, enabled, onPick)
                    is UiShow.Table -> {
                        CardFrame(c, emptyList()) { TableBody(c.cols, c.rows, c.caption) }
                        remember(c) { ChartData.ofCard(c) }?.let { AsChart(it, files) }
                    }
                    is UiShow.Code -> CardFrame(c, emptyList()) { CodeBody(c) }
                    is UiShow.Chart -> ChartView(c, files)
                    is UiShow.Note -> NoteView(c, picked, enabled, onPick)
                    is UiShow.Receipt -> CardFrame(c, emptyList()) { ReceiptBody(c) }
                }
            }
        }
    }
}

@Composable
private fun DeparturesView(c: UiShow.Departures, picked: List<Int>?, enabled: Boolean, onPick: (List<Int>) -> Unit) {
    var marks by remember { mutableStateOf(setOf<Int>()) }
    val locked = picked != null
    CardFrame(c, picked.orEmpty()) {
        c.rows.forEachIndexed { i, r ->
            val chosen = picked?.contains(i) == true
            val on = !locked && i in marks
            val say = listOf(r.time, r.label, r.meta).filter { it.isNotBlank() }.joinToString(" ") + ". Option ${i + 1} of ${c.rows.size}."
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .focusRing(CardShape)
                .clickable(enabled = enabled && !locked, role = Role.Button) { if (c.multi) marks = if (i in marks) marks - i else marks + i else onPick(listOf(i)) }
                .clearAndSetSemantics { contentDescription = say; if (chosen) stateDescription = "Picked" else if (on) stateDescription = "Selected" }
                .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val over = bigText()
                if (r.time.isNotBlank() && !over) Text(r.time, style = T.monoB, color = if (locked && !chosen) C.text3 else C.amberText, modifier = Modifier.widthIn(min = 48.dp))
                Column(Modifier.weight(1f)) {
                    if (r.time.isNotBlank() && over) Text(r.time, style = T.monoB, color = if (locked && !chosen) C.text3 else C.amberText)
                    Text(r.label, style = T.bold, color = if (locked && !chosen) C.text3 else C.text)
                    if (r.meta.isNotBlank()) Text(r.meta, style = T.small, color = if (locked && !chosen) C.text3 else C.text2)
                }
                if (chosen) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.green), modifier = Modifier.size(20.dp)); Stencil("Picked", C.text)
                } else if (c.multi && !locked) Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) C.accent else C.edge), modifier = Modifier.size(22.dp))
            }
            if (i < c.rows.lastIndex) Rule()
        }
        if (c.multi && !locked && marks.isNotEmpty()) PrimaryButton("Send ${marks.size}", enabled = enabled) { onPick(marks.sorted()) }
    }
}

@Composable
private fun CodeBody(c: UiShow.Code) {
    val clip = LocalClipboardManager.current
    var all by remember { mutableStateOf(false) }
    val lines = remember(c.text) { c.text.lines() }
    val body = if (all || lines.size <= CODE_LINES) c.text else lines.take(CODE_LINES).joinToString("\n")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val head = listOf(c.lang).filter { it.isNotBlank() }.joinToString()
        if (head.isNotBlank()) Text(head, style = T.mono, color = C.text3, modifier = Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        if (c.exit != null) { StateLamp(c.lamp); Stencil(if (c.lamp == CardLamp.None) "Reported exit ${c.exit}" else "Exit ${c.exit}", C.text) }
    }
    SelectionContainer {
        Box(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(C.surface2).horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(body, style = T.mono.copy(fontSize = 12.5.sp), color = C.text, softWrap = false)
        }
    }
    Row {
        TextAction("Copy") {
            app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, app.caboose.agent.TempResidue.state.value.temporaryActive)
            clip.setText(AnnotatedString(c.text))
        }
        if (lines.size > CODE_LINES && !all) TextAction("Show all ${lines.size} lines") { all = true }
    }
}

@Composable
private fun ReceiptBody(c: UiShow.Receipt) {
    val word = when (c.lamp) { CardLamp.Green -> "DONE"; CardLamp.Red -> "FAILED"; CardLamp.Amber -> "PENDING"; CardLamp.None -> "REPORTED" }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        StateLamp(c.lamp)
        Column(Modifier.weight(1f)) {
            Text(c.title, style = T.bold, color = C.text)
            if (c.detail.isNotBlank()) Text(c.detail, style = T.small, color = C.text2)
        }
        Stencil(word, C.text)
    }
    c.link?.let { LinkLine(it) }
}

/** A link is shown, never followed on sight. Tapping asks first and shows the whole address. */
@Composable
private fun LinkLine(l: UiShow.Link) {
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).clickable(role = Role.Button) { ask = true }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (l.warn) Text("!", style = T.monoB, color = C.amberText)
        Text(l.label, style = T.bold.copy(fontSize = 14.sp), color = C.accentText)
        Text(l.shown, style = T.mono.copy(fontSize = 12.sp), color = C.text3, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
    }
    if (ask) OpenLink(l.url) { ask = false }
}

/** Bold, italic and code only. Every other markdown stays as the characters it was sent in. */
internal fun inlineLimited(src: String, code: Color): AnnotatedString = buildAnnotatedString {
    val re = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|`(.+?)`")
    var at = 0
    for (m in re.findAll(src)) {
        append(src.substring(at, m.range.first))
        when {
            m.groups[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1]) }
            m.groups[2] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(m.groupValues[2]) }
            else -> withStyle(SpanStyle(fontFamily = Mono, color = code)) { append(m.groupValues[3]) }
        }
        at = m.range.last + 1
    }
    append(src.substring(at))
}

@Composable
private fun NoteView(c: UiShow.Note, picked: List<Int>?, enabled: Boolean, onPick: (List<Int>) -> Unit) {
    val locked = picked != null
    CardFrame(c, picked.orEmpty()) {
        if (c.text.isNotBlank()) Text(inlineLimited(c.text, C.text), style = T.body, color = C.text)
        c.facts.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(k, style = T.small, color = C.text3, modifier = Modifier.weight(0.4f))
                Text(v, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text, modifier = Modifier.weight(0.6f))
            }
        }
        if (c.actions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            c.actions.forEachIndexed { i, a ->
                val chosen = picked?.contains(i) == true
                OutlineButton(if (chosen) a.label + ", picked" else a.label, enabled = enabled && !locked) { onPick(listOf(i)) }
            }
        }
        c.link?.let { LinkLine(it) }
    }
}

// ---- research --------------------------------------------------------------------------------------

/** Questions, plan, progress and result of one research run, in one card that updates in place. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResearchCard(
    m: Message,
    onAnswer: (String) -> Unit,
    onEdit: (List<String>) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    historyMinutes: List<Int> = emptyList(),
    canPickResearchModel: Boolean = false,
    onDepth: (ResearchDepth) -> Unit = {},
    onStopLine: (String) -> Unit = {},
    onOpenReport: (Long) -> Unit = {},
    onRunDeeper: (ResearchRun, ResearchDepth) -> Unit = { _, _ -> },
    onChooseModel: () -> Unit = {},
    needsNotices: Boolean = false,
    noticeLine: String = "",
    onAllowNotices: () -> Unit = {},
    onSettings: () -> Unit = {},
) {
    val raw = remember(m.content) { ResearchJob.decode(m.content) } ?: return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(raw.status) { while (raw.active || raw.preparing) { delay(RESEARCH_TICK_MS); now = System.currentTimeMillis() } }
    val j = ResearchJob.effective(raw, now)
    val lamp = when { j.keyRefused -> C.accent; j.active || j.preparing -> C.amber; j.status == ResearchRun.DONE -> if (j.light || j.gaps) C.amber else C.green; j.status == ResearchRun.FAILED -> C.accent; j.status == ResearchRun.CLARIFY -> C.amber; else -> C.text3 }
    val large = bigText()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AnswerMark(shown = false)
        Column(Modifier.weight(1f).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Lamp(lamp, pulse = !j.keyRefused && (j.active || j.preparing))
                Stencil(when (j.status) { ResearchRun.CLARIFY -> "Research, a few questions"; else -> "Research" }, C.text)
                Spacer(Modifier.weight(1f))
                Stencil(ResearchJob.label(j), C.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Text(j.question, style = T.bold, color = C.text)
            when {
                j.status == ResearchRun.PREP -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(j.stage.ifBlank { "Checking the question" } + ". Nothing is searched yet.", style = T.small, color = C.text2, modifier = Modifier.weight(1f)); OutlineButton("Cancel", onClick = onCancel)
                }
                j.status == ResearchRun.CLARIFY -> {
                    var text by remember { mutableStateOf("") }
                    Text("Answer what you can. These change what is searched.", style = T.small, color = C.text2)
                    j.questions.forEachIndexed { i, q -> Text("${i + 1}. $q", style = T.small, color = C.text) }
                    Box(Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).padding(12.dp).heightIn(min = 48.dp)) {
                        if (text.isEmpty()) Text("Your answers", style = T.body, color = C.text3)
                        androidx.compose.foundation.text.BasicTextField(text, { text = it.take(500) }, textStyle = T.body.copy(color = C.text), cursorBrush = androidx.compose.ui.graphics.SolidColor(C.accent), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Your answers" })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PrimaryButton("Continue", onClick = { onAnswer(text) }); OutlineButton("Skip", onClick = { onAnswer("") }); OutlineButton("Cancel", onClick = onCancel) }
                }
                j.status == ResearchRun.PLAN -> {
                    var changing by rememberSaveable(m.id) { mutableStateOf(false) }
                    var adding by remember { mutableStateOf("") }
                    val depth = j.parsedDepth
                    val lines = j.lines.ifEmpty { j.subs.mapIndexed { i, s -> ResearchLineState("L${i + 1}", s) } }
                    fun add() { onEdit(j.subs + adding); adding = "" }
                    if (j.forYou.isNotBlank()) Text("For you: ${j.forYou}", style = T.small, color = C.text2)
                    lines.forEachIndexed { i, line ->
                        if (i > 0) Rule()
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${i + 1}", style = T.mono, color = C.text2)
                            Column(Modifier.weight(1f)) {
                                Text(line.question, style = T.bold, color = C.text)
                                val sub = line.avenues.map { it.label.ifBlank { ResearchPrep.avenueLabel(it.kind) } }.distinct().joinToString(", ")
                                if (sub.isNotBlank()) Text(sub, style = T.small, color = C.text2)
                            }
                            if (changing && lines.size > 1) IconBtn(Ic.Close, "Remove line ${i + 1}", C.text3) { onEdit(j.subs.filterIndexed { k, _ -> k != i }) }
                        }
                    }
                    if (changing) {
                        if (j.subs.size < depth.maxLines) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f).clip(CardShape).background(C.surface2).padding(12.dp).heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
                                if (adding.isEmpty()) Text("Add a line", style = T.small, color = C.text3)
                                androidx.compose.foundation.text.BasicTextField(adding, { adding = it.take(200) }, textStyle = T.small.copy(color = C.text), cursorBrush = androidx.compose.ui.graphics.SolidColor(C.accent), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Add a line" })
                            }
                            if (adding.trim().length >= 3) TextAction("Add") { add() }
                        }
                        if (j.perspectives.isNotEmpty()) { Stencil("Perspectives"); Text(j.perspectives.joinToString(", "), style = T.small, color = C.text) }
                        if (j.expected.isNotBlank()) { Stencil("The report"); Text(j.expected, style = T.small, color = C.text) }
                    }
                    Stencil("How deep", C.text2)
                    DepthSelector(depth, large, onDepth)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ResearchJob.estimate(depth, historyMinutes).first + " It goes on if you leave the app.", style = T.small, color = C.text2)
                        if (j.priceNote.isNotBlank()) Text(j.priceNote, style = T.mono, color = C.text2)
                        if (j.paidBy == app.caboose.agent.SearchKind.Kagi.label) {
                            val est = (lines.size.coerceAtLeast(1) * depth.avenuesPerLine) + 1
                            Text(app.caboose.net.KagiPrice.planLine(est), style = T.small, color = C.text2)
                        } else if (j.paidBy.isNotBlank()) {
                            Text("Searches with ${j.paidBy}, on your key. ${lines.size} lines.", style = T.small, color = C.text2)
                        }
                    }
                    if (needsNotices && noticeLine.isNotBlank()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(noticeLine, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
                        TextAction("Allow", C.text, onAllowNotices)
                    }
                    ButtonPair(even = false) {
                        OutlineButton(if (changing) "Done" else "Change") { if (changing && adding.trim().length >= 3) add(); changing = !changing }
                        PrimaryButton("Start research", onClick = onStart)
                    }
                    TextAction("Cancel", C.text2, onCancel)
                }
                j.active -> {
                    // Only the time at work counts, so no clock runs meanwhile.
                    val waits = j.status == ResearchRun.QUEUED
                    if (j.deepModel) {
                        if (!j.keyRefused) Text(if (waits) "${j.stage}." else "Researching on the server  " + ResearchJob.elapsed(j, now), style = T.mono, color = C.text2)
                    } else if (j.lines.isNotEmpty()) {
                        val done = j.lines.count { it.ended }
                        Panel {
                            val headTitle = @Composable { Text("${j.lines.size} lines", style = T.bold, color = C.text) }
                            val headCount = @Composable { Text(if (waits) "$done done" else "$done done, ${ResearchJob.elapsed(j, now)}", style = T.small, color = C.text2) }
                            if (large) Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { headTitle(); headCount() }
                            else Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { headTitle(); headCount() }
                            Rule()
                            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Lamp(C.green, 9.dp)
                                    Text("${j.checkedClaims} checked ${if (j.checkedClaims == 1) "claim" else "claims"}", style = T.small, color = C.text)
                                }
                                if (j.disagreements > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Lamp(C.amber, 9.dp)
                                    Text("${j.disagreements} disagreement${if (j.disagreements == 1) "" else "s"}", style = T.small, color = C.text)
                                }
                            }
                            j.lines.forEach { line ->
                                Rule()
                                ResearchLineRow(line, large) { onStopLine(line.stopKey) }
                            }
                            Rule()
                            val writeState = if (j.status == ResearchRun.WRITING) Part.WORKING else Part.WAITING
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                                Mark(Part("Check and write", writeState), running = true)
                                Column(Modifier.weight(1f)) {
                                    Text("Check and write", style = T.bold, color = C.text)
                                    Text(if (j.status == ResearchRun.WRITING) j.stage.ifBlank { "Writing the report" } else "After the lines", style = T.small, color = C.text2)
                                }
                            }
                        }
                        if (!j.keyRefused) Text((if (waits && j.stage.isNotBlank()) "${j.stage}. " else "") + "You can leave the app. Caboose tells you when the report is ready.", style = T.small, color = C.text2)
                    } else if (!j.keyRefused) {
                        Text(j.stage.ifBlank { "Waiting for a connection" } + if (waits) "" else "  " + ResearchJob.elapsed(j, now), style = T.mono, color = C.text2)
                    }
                    if (j.keyRefused) {
                        Text(j.stage, style = T.small, color = C.text)
                        ButtonPair(even = false) { OutlineButton("Cancel", onClick = onCancel); PrimaryButton("Settings", onClick = onSettings) }
                    } else OutlineButton("Cancel", onClick = onCancel)
                }
                j.status == ResearchRun.DONE -> {
                    Text("Report ready. ${j.found} source${if (j.found == 1) "" else "s"}, ${ResearchJob.elapsed(j, now)}." + if (j.gaps) " Some areas stayed open." else "", style = T.small, color = C.text2)
                    if (j.docId > 0) TextAction("Open report") { onOpenReport(j.docId) }
                    if (j.light) {
                        Column(Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Stencil("Light report", C.text)
                            val why = j.lightReasons.joinToString(", ").replaceFirstChar { it.uppercase() }
                            if (why.isNotBlank()) Text("$why.", style = T.small, color = C.text)
                            ResearchDepth.next(j.parsedDepth)?.let { next ->
                                OutlineButton("Run deeper", Modifier.fillMaxWidth()) { onRunDeeper(j, next) }
                            }
                            if (canPickResearchModel) OutlineButton("Choose a research model", Modifier.fillMaxWidth(), onClick = onChooseModel)
                        }
                    }
                }
                else -> {
                    Text(j.reason.ifBlank { if (j.status == ResearchRun.STOPPED) "Stopped." else "Research stopped." }, style = T.small, color = C.text2)
                    OutlineButton("Run again", onClick = onStart)
                }
            }
        }
    }
}

@Composable
private fun DepthSelector(current: ResearchDepth, large: Boolean, onDepth: (ResearchDepth) -> Unit) {
    val shape = if (large) CardShape else PillShape
    if (large) {
        Column(Modifier.fillMaxWidth().clip(shape).border(2.dp, C.edge, shape).selectableGroup()) {
            ResearchDepth.entries.forEachIndexed { i, d ->
                if (i > 0) Rule(thick = true, color = C.edge)
                val on = d == current
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(if (on) C.inv else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onDepth(d) }.padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(d.label, style = T.bold, color = if (on) C.onInv else C.text)
                }
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().clip(shape).border(2.dp, C.edge, shape).selectableGroup().height(IntrinsicSize.Min)) {
            ResearchDepth.entries.forEachIndexed { i, d ->
                if (i > 0) Box(Modifier.width(2.dp).fillMaxHeight().background(C.edge))
                val on = d == current
                Box(Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) C.inv else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onDepth(d) }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    Text(d.label, style = T.bold, color = if (on) C.onInv else C.text, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ResearchLineRow(line: ResearchLineState, large: Boolean, onStop: () -> Unit) {
    val partState = when (line.status) {
        ResearchLineState.WAITING -> Part.WAITING
        ResearchLineState.WORKING -> Part.WORKING
        ResearchLineState.DONE -> Part.DONE
        else -> Part.STOPPED
    }
    val canStop = !line.ended && line.stopKey.isNotEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Mark(Part(line.question, partState), running = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(line.question, style = T.bold, color = C.text)
            if (line.detail.isNotBlank()) Text(line.detail, style = T.small, color = C.text2)
            if (canStop && large) {
                Spacer(Modifier.height(6.dp))
                OutlineButton("Stop this line", Modifier.fillMaxWidth(), onClick = onStop)
            }
        }
        if (canStop && !large) StopPart(line.question, onStop)
    }
}

// ---- audio -----------------------------------------------------------------------------------------

private fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/** A clip, or the sound of a page, a file or an answer: what it says, and a player. */
@Composable
fun AudioRow(m: Message, making: Boolean, chat: String?, files: () -> File? = { null }, onRemake: () -> Unit) = if (m.role == "user") AudioClip(m, making, chat, files, onRemake) else
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { ArchMark(30.dp); Box(Modifier.weight(1f)) { AudioClip(m, making, chat, files, onRemake) } }

@Composable
private fun AudioClip(m: Message, making: Boolean, chat: String?, files: () -> File?, onRemake: () -> Unit) {
    val path = m.mediaPath.orEmpty()
    val read = remember(m.made) { app.caboose.agent.ReadOut.of(m) != null }
    if (path == app.caboose.data.ChatFiles.DELETED) { Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.role == "user") Alignment.End else Alignment.Start) { DeletedLine(if (read) "Audio deleted" else "Clip deleted"); Text(m.content, style = T.small, color = C.text2) }; return }
    val made by Listen.making.collectAsStateWithLifecycle()
    val failedOnes by Listen.failed.collectAsStateWithLifecycle()
    // A reading that was cut off before its first sound, by a fault or by the end of the app, has an empty file.
    val empty = remember(path, made[path]) { path.startsWith("/") && AudioStore.sound(path).let { it.exists() && it.path.endsWith(".wav") && it.length() <= GrowingWav.HEADER } }
    val failed = path == AudioStore.FAILED || (path == AudioStore.MAKING && !making) || path in failedOnes || (read && empty && path !in made)
    val own = m.role == "user"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (own) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // A clip that Caboose made: its words are in the answer or come from it, so a few of them are enough to know it by.
        if (!own && !read) Text(m.content, style = T.small, color = C.text2, maxLines = upTo(3), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (own) Box(Modifier.widthIn(max = 320.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) { Text(m.content, style = T.body, color = C.onInv) }
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (read) Text(m.content, style = T.bold, color = C.text, maxLines = upTo(3), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (read) remember(m.made) { app.caboose.agent.ReadOut.cardLine(m) }.takeIf { it.isNotBlank() }?.let { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Image), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text2), modifier = Modifier.padding(top = 2.dp).size(iconSize(16)))
                    Text(line, style = T.small, color = C.text2)
                }
            }
            when {
                (path == AudioStore.MAKING && making) || (read && empty && path in made) -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber, pulse = true); Stencil("Making audio", C.text); LinearProgressIndicator(Modifier.weight(1f), color = C.accent) }
                failed -> AudioGone(C.accent, failedOnes[path] ?: "Could not make audio.", C.text, "Try again", onRemake)
                !AudioStore.sound(path).exists() -> AudioGone(C.text3, "Audio no longer stored.", C.text2, "Make it again", onRemake)
                else -> AudioPlayer(path, m.content.lineSequence().first().take(60).ifBlank { "Clip" }, chat, files)
            }
        }
    }
}

/** A missing or failed sound: the reason, and the action to make it again, stacked at the largest text. */
@Composable
private fun AudioGone(lamp: Color, reason: String, ink: Color, action: String, onRemake: () -> Unit) {
    if (bigText()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(lamp); Text(reason, style = T.small, color = ink) }
            TextAction(action, onClick = onRemake)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(lamp); Text(reason, style = T.small, color = ink, modifier = Modifier.weight(1f)); TextAction(action, onClick = onRemake) }
    }
}

/**
 * The player of a kept sound. It plays through [Listen], so it goes on with the screen off and stops what played before. A file that
 * is still being made plays as far as it is made and goes on as it grows. [files] is where a shared copy goes: the folder of a
 * temporary chat, or null for the usual one.
 */
@Composable
internal fun AudioPlayer(path: String, title: String, chat: String?, files: () -> File? = { null }) {
    val ctx = LocalContext.current
    val sheet = rememberOneSheet()
    val now by Listen.now.collectAsStateWithLifecycle()
    val made by Listen.making.collectAsStateWithLifecycle()
    val speed by Listen.speed.collectAsStateWithLifecycle()
    val mine = now?.takeIf { it.path == path }
    val making = path in made
    val info = remember(path, made[path] ?: -1L, making) { AudioStore.info(path) }
    val length = mine?.length ?: made[path]?.let { GrowingWav.ms(it, info.first) } ?: info.second
    val playing = mine?.playing == true
    val at = mine?.at ?: 0L
    val speeds = listOf(1f, 1.25f, 1.5f, 2f)
    var said by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (playing) C.accent else C.surface2).clickable(role = Role.Button) { if (mine == null) Listen.play(ctx, path, title, chat) else Listen.toggle(ctx) }
                .semantics { contentDescription = if (playing) "Pause" else "Play" }, contentAlignment = Alignment.Center) {
                Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (playing) Ic.Pause else Ic.Play), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (playing) C.onAccent else C.text), modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                val ink = SliderDefaults.colors(thumbColor = C.text, activeTrackColor = C.text, inactiveTrackColor = C.edge)
                val place = remember(length) { SliderState(trackRange = 0f..maxOf(length, 1).toFloat()) }
                place.value = at.coerceIn(0, maxOf(length, 1)).toFloat()
                Slider(place, onValueChange = { to -> if (mine != null) Listen.seek(to.toLong()) else Listen.play(ctx, path, title, chat, to.toLong()) },
                    // Red is for the main action and for faults, so the place in the clip is ink, like the switch.
                    thumb = { Box(Modifier.size(16.dp).background(C.text, CircleShape)) },
                    track = { SliderDefaults.Track(it, Modifier.height(4.dp), colors = ink, drawStopIndicator = null, thumbTrackGapSize = 0.dp) }, modifier = Modifier.semantics { contentDescription = "Position" })
                Text(if (making) "Making audio · ${clock(length)} so far" else clock(at) + " / " + clock(length), style = T.mono.copy(fontSize = 12.sp), color = C.text2)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextAction("${speed.toString().removeSuffix(".0")}x", C.text, "Speed ${speed.toString().removeSuffix(".0")} times") { Listen.setSpeed(speeds[(speeds.indexOf(speed).coerceAtLeast(0) + 1) % speeds.size]) }
            if (!making) TextAction("Share", C.text) { sheet.open { shareAudio(ctx, path, title, files()).let { why -> said = why.orEmpty(); why == null } } }
        }
        if (said.isNotEmpty()) Text(said, style = T.small, color = C.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** Sends a copy named after its title, such as "The Old Bridge.m4a", so the other side does not get the name it is kept under. Gives what to say when it did not go, or null. */
internal suspend fun shareAudio(ctx: android.content.Context, path: String, title: String, dir: File?): String? {
    val f = AudioStore.sound(path)
    if (dir != null) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
    val sent = ShareFiles.hand(ctx, make = { ShareFiles.copy(ctx, ShareFiles.folder(ctx, dir), AudioStore.shareName(title, f), AudioStore.mime(f.path), f) })
    return when (sent) {
        ShareFiles.Sent.DONE -> null
        ShareFiles.Sent.NO_APP -> ShareFiles.Sent.NO_APP.why
        else -> "Could not share the recording."
    }
}
