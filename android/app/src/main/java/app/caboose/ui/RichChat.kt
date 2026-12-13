package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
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
import app.caboose.agent.ResearchRun
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchPlan
import app.caboose.agent.UiShow
import app.caboose.agent.UiShow.Lamp as CardLamp
import app.caboose.audio.AudioStore
import app.caboose.data.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

// Drawing for the cards of docs/architecture/generative-ui.md. Everything here is inert: no fetch, no markup, no run.

private const val CODE_LINES = 12
private const val TABLE_ROWS = 8

@Composable
private fun lampColor(l: CardLamp) = when (l) { CardLamp.Green -> C.green; CardLamp.Red -> C.accent; CardLamp.Amber -> C.amber; CardLamp.None -> Color.Transparent }

/** A lamp that is only an outline when nothing confirmed what it says. Always beside a word. */
@Composable
private fun StateLamp(l: CardLamp) {
    if (l == CardLamp.None) Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, C.text3, CircleShape)) else Lamp(lampColor(l), pulse = l == CardLamp.Amber)
}

/** The card frame: neutral surface, grey rule, a fixed client label so the model cannot style itself as a gate. */
@Composable
private fun Frame(c: UiShow.Card, picked: List<Int>, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(16.dp)
        .semantics { contentDescription = "Card: " + UiShow.summary(c, picked) }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Stencil("From the assistant")
        if (c.title.isNotBlank()) Text(c.title, style = T.bold, color = C.text)
        content()
        if (c.more > 0) Text("+${c.more} more", style = T.small, color = C.text3)
    }
}

/** A card in the thread. [picked] is null while open, and the chosen indexes once the user has answered. */
@Composable
fun UiCardView(m: Message, picked: List<Int>?, enabled: Boolean, onPick: (List<Int>) -> Unit) {
    val loaded = remember(m.content) { UiShow.load(m.content) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.width(30.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (loaded) {
                is UiShow.Loaded.AsText -> {
                    if (loaded.text.isNotBlank()) Markdown(loaded.text)
                    Text("Shown as text.", style = T.small, color = C.text3)
                }
                is UiShow.Loaded.Shown -> when (val c = loaded.card) {
                    is UiShow.Departures -> DeparturesView(c, picked, enabled, onPick)
                    is UiShow.Table -> Frame(c, emptyList()) { TableBody(c.cols, c.rows, c.caption) }
                    is UiShow.Code -> Frame(c, emptyList()) { CodeBody(c) }
                    is UiShow.Chart -> ChartView(c)
                    is UiShow.Note -> NoteView(c, picked, enabled, onPick)
                    is UiShow.Receipt -> Frame(c, emptyList()) { ReceiptBody(c) }
                }
            }
        }
    }
}

@Composable
private fun DeparturesView(c: UiShow.Departures, picked: List<Int>?, enabled: Boolean, onPick: (List<Int>) -> Unit) {
    var marks by remember { mutableStateOf(setOf<Int>()) }
    val locked = picked != null
    Frame(c, picked.orEmpty()) {
        c.rows.forEachIndexed { i, r ->
            val chosen = picked?.contains(i) == true
            val on = !locked && i in marks
            val say = listOf(r.time, r.label, r.meta).filter { it.isNotBlank() }.joinToString(" ") + ". Option ${i + 1} of ${c.rows.size}."
            Row(Modifier.fillMaxWidth().alpha(if (locked && !chosen) 0.5f else 1f).heightIn(min = 48.dp)
                .focusRing(CardShape)
                .clickable(enabled = enabled && !locked, role = Role.Button) { if (c.multi) marks = if (i in marks) marks - i else marks + i else onPick(listOf(i)) }
                .semantics(mergeDescendants = true) { contentDescription = say; if (chosen) stateDescription = "Picked" else if (on) stateDescription = "Selected" }
                .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (r.time.isNotBlank()) Text(r.time, style = T.monoB, color = C.amberText, modifier = Modifier.widthIn(min = 48.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.label, style = T.bold, color = C.text)
                    if (r.meta.isNotBlank()) Text(r.meta, style = T.small, color = C.text2)
                }
                if (chosen) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.green), modifier = Modifier.size(20.dp)); Stencil("Picked", C.text)
                } else if (c.multi && !locked) Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) C.accent else C.line), modifier = Modifier.size(22.dp))
            }
            if (i < c.rows.lastIndex) Rule()
        }
        if (c.multi && !locked && marks.isNotEmpty()) PrimaryButton("Send ${marks.size}", enabled = enabled) { onPick(marks.sorted()) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TableBody(cols: List<String>, rows: List<List<UiShow.Cell>>, caption: String) {
    var all by remember { mutableStateOf(false) }
    val clip = LocalClipboardManager.current
    val shown = if (all) rows else rows.take(TABLE_ROWS)
    // The first column stays put while the rest scroll sideways.
    Row(Modifier.fillMaxWidth()) {
        Column {
            Text(cols[0].uppercase(), style = T.label, color = C.text3, modifier = Modifier.width(104.dp).height(36.dp).padding(end = 8.dp))
            shown.forEach { r -> Cell(r[0], Modifier.width(104.dp), clip) }
        }
        Column(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            Row { cols.drop(1).forEach { Text(it.uppercase(), style = T.label, color = C.text3, textAlign = TextAlign.End, modifier = Modifier.width(88.dp).height(36.dp).padding(end = 8.dp)) } }
            shown.forEach { r -> Row { r.drop(1).forEach { Cell(it, Modifier.width(88.dp), clip) } } }
        }
    }
    if (rows.size > TABLE_ROWS && !all) TextAction("Show all ${rows.size} rows") { all = true }
    if (caption.isNotBlank()) Text(caption, style = T.small, color = C.text2)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cell(c: UiShow.Cell, modifier: Modifier, clip: androidx.compose.ui.platform.ClipboardManager) {
    Box(modifier.height(40.dp).combinedClickable(onClick = {}, onLongClick = { clip.setText(AnnotatedString(c.text)) }).padding(end = 8.dp), contentAlignment = if (c.num) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(c.text, style = if (c.num) T.mono else T.small, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        TextAction("Copy") { clip.setText(AnnotatedString(c.text)) }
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
        Text(l.shown, style = T.mono.copy(fontSize = 12.sp), color = C.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Frame(c, picked.orEmpty()) {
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
                Box(Modifier.alpha(if (locked && !chosen) 0.5f else 1f)) { OutlineButton(if (chosen) a.label + ", picked" else a.label, enabled = enabled && !locked) { onPick(listOf(i)) } }
            }
        }
        c.link?.let { LinkLine(it) }
    }
}

// ---- chart -----------------------------------------------------------------------------------------

@Composable
private fun ChartView(c: UiShow.Chart) {
    var table by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<Int?>(null) }
    Frame(c, emptyList()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.kind.uppercase() + " CHART", style = T.label, color = C.text3, modifier = Modifier.weight(1f))
            TextAction(if (table) "Chart" else "Table", C.text) { table = !table }
        }
        if (table) {
            val cols = listOf("") + c.series.mapIndexed { i, s -> s.name.ifBlank { "Series ${i + 1}" } }
            val rows = c.x.indices.map { i -> listOf(UiShow.Cell(c.x[i], false)) + c.series.map { s -> UiShow.Cell(s.y[i]?.let { d -> if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString() } ?: "", true) } }
            TableBody(cols, rows, "")
        } else {
            val series = c.series
            val all = series.flatMap { it.y.filterNotNull() }
            val lo = minOf(0.0, all.minOrNull() ?: 0.0); val hi = (all.maxOrNull() ?: 1.0).let { if (it <= lo) lo + 1 else it }
            val colors = listOf(C.accent, C.text2, C.text3)
            val axis = C.line
            Canvas(Modifier.fillMaxWidth().height(180.dp).pointerInput(c) { detectTapGestures { p -> sel = (p.x / (size.width.toFloat() / c.x.size)).toInt().coerceIn(0, c.x.lastIndex) } }) {
                val w = size.width; val h = size.height; val n = c.x.size
                fun y(v: Double) = (h - ((v - lo) / (hi - lo) * h)).toFloat()
                drawLine(axis, Offset(0f, y(0.0)), Offset(w, y(0.0)), 2f)
                sel?.let { i -> drawRect(axis.copy(alpha = 0.3f), Offset(i * w / n, 0f), androidx.compose.ui.geometry.Size(w / n, h)) }
                if (c.kind == "line") series.forEachIndexed { si, s ->
                    val dash = when (si) { 1 -> PathEffect.dashPathEffect(floatArrayOf(18f, 10f)); 2 -> PathEffect.dashPathEffect(floatArrayOf(4f, 8f)); else -> null }
                    var prev: Offset? = null
                    s.y.forEachIndexed { i, v ->
                        if (v == null) { prev = null; return@forEachIndexed }
                        val o = Offset((i + 0.5f) * w / n, y(v)); prev?.let { drawLine(colors[si], it, o, 5f, pathEffect = dash) }; drawCircle(colors[si], 6f, o); prev = o
                    }
                } else {
                    val band = w / n / (series.size + 1)
                    series.forEachIndexed { si, s -> s.y.forEachIndexed { i, v ->
                        if (v != null) drawRect(colors[si], Offset(i * w / n + band * (si + 0.5f), minOf(y(v), y(0.0))), androidx.compose.ui.geometry.Size(band, Math.abs(y(v) - y(0.0))))
                    } }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(c.x.first(), style = T.mono.copy(fontSize = 11.sp), color = C.text3, modifier = Modifier.weight(1f))
                Text(c.x.last(), style = T.mono.copy(fontSize = 11.sp), color = C.text3)
            }
            val i = sel
            if (i != null) Text(c.x[i] + ": " + series.mapIndexed { si, s -> (s.name.ifBlank { "Series ${si + 1}" }) + " " + (s.y[i]?.let { d -> if (d == Math.floor(d)) d.toLong().toString() else d.toString() } ?: "no value") + c.unit }.joinToString(", "), style = T.mono, color = C.text)
            else Text("Tap the chart to read a value.", style = T.small, color = C.text3)
        }
    }
}

// ---- research --------------------------------------------------------------------------------------

/** Questions, plan, progress and result of one research run, in one card that updates in place. */
@Composable
fun ResearchCard(m: Message, onAnswer: (String) -> Unit, onEdit: (List<String>) -> Unit, onStart: () -> Unit, onCancel: () -> Unit) {
    val raw = remember(m.content) { ResearchJob.decode(m.content) } ?: return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(raw.status) { while (raw.active || raw.preparing) { delay(1000); now = System.currentTimeMillis() } }
    val j = ResearchJob.effective(raw, now)
    val lamp = when { j.active || j.preparing -> C.amber; j.status == ResearchRun.DONE -> C.green; j.status == ResearchRun.FAILED -> C.accent; j.status == ResearchRun.CLARIFY -> C.amber; else -> C.text3 }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.width(30.dp))
        Column(Modifier.weight(1f).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Lamp(lamp, pulse = j.active || j.preparing)
                Stencil(when (j.status) { ResearchRun.PLAN -> "Research plan"; ResearchRun.CLARIFY -> "Research, a few questions"; else -> "Research" }, C.text)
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
                    var adding by remember { mutableStateOf("") }
                    Stencil("Questions to search")
                    j.subs.forEachIndexed { i, q ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}. $q", style = T.small, color = C.text, modifier = Modifier.weight(1f))
                            if (j.subs.size > 1) IconBtn(Ic.Close, "Remove question ${i + 1}", C.text3) { onEdit(j.subs.filterIndexed { k, _ -> k != i }) }
                        }
                    }
                    if (j.subs.size < ResearchPlan.MAX) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f).clip(CardShape).background(C.surface2).padding(12.dp).heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
                            if (adding.isEmpty()) Text("Add a question", style = T.small, color = C.text3)
                            androidx.compose.foundation.text.BasicTextField(adding, { adding = it.take(200) }, textStyle = T.small.copy(color = C.text), cursorBrush = androidx.compose.ui.graphics.SolidColor(C.accent), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Add a question" })
                        }
                        if (adding.trim().length >= 3) TextAction("Add") { onEdit(j.subs + adding); adding = "" }
                    }
                    if (j.sources.isNotEmpty()) { Stencil("Sources to try"); j.sources.forEach { Text(it, style = T.small, color = C.text) } }
                    Stencil("Expected output"); Text(j.expected, style = T.small, color = C.text)
                    Text(ResearchJob.estimate(), style = T.small, color = C.text2)
                    if (j.paidBy.isNotEmpty()) Text("Searches with ${j.paidBy}, on your key. ${j.subs.size} paid search${if (j.subs.size == 1) "" else "es"}.", style = T.small, color = C.text2)
                    Text("Nothing is searched until you start. It keeps running if you leave the app.", style = T.small, color = C.text3)
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) { PrimaryButton("Start research", onClick = onStart); OutlineButton("Cancel", Modifier.fillMaxHeight(), onClick = onCancel) }
                }
                j.active -> {
                    Text(j.stage.ifBlank { "Waiting for a connection" } + "  " + ResearchJob.elapsed(j, now), style = T.mono, color = C.text2)
                    OutlineButton("Cancel", onClick = onCancel)
                }
                j.status == ResearchRun.DONE -> Text("Report ready. ${j.found} source${if (j.found == 1) "" else "s"}, ${ResearchJob.elapsed(j, now)}." + if (j.gaps) " Some sources could not be read; the report says so." else "", style = T.small, color = C.text2)
                else -> {
                    Text(j.reason.ifBlank { if (j.status == ResearchRun.STOPPED) "Stopped." else "Research stopped." }, style = T.small, color = C.text2)
                    OutlineButton("Run again", onClick = onStart)
                }
            }
        }
    }
}

// ---- audio -----------------------------------------------------------------------------------------

/** Only one clip plays at a time. */
private object Clip { var stop: (() -> Unit)? = null }

private fun clock(ms: Int): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/** An audio message made in Audio mode: the text it was made from, and a player. */
@Composable
fun AudioRow(m: Message, making: Boolean, onRemake: () -> Unit) {
    val path = m.mediaPath.orEmpty()
    val failed = path == AudioStore.FAILED || (path == AudioStore.MAKING && !making)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.widthIn(max = 320.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) { Text(m.content, style = T.body, color = C.onInv) }
        Column(Modifier.widthIn(max = 320.dp).fillMaxWidth().clip(CardShape).border(2.dp, C.line, CardShape).padding(12.dp)) {
            when {
                path == AudioStore.MAKING && making -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber, pulse = true); Stencil("Making audio", C.text); LinearProgressIndicator(Modifier.weight(1f), color = C.accent) }
                failed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Text("Could not make audio.", style = T.small, color = C.text, modifier = Modifier.weight(1f)); TextAction("Try again", onClick = onRemake) }
                !File(path).exists() -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.text3); Text("Audio no longer stored.", style = T.small, color = C.text2, modifier = Modifier.weight(1f)); TextAction("Make it again", onClick = onRemake) }
                else -> AudioPlayer(path)
            }
        }
    }
}

@Composable
private fun AudioPlayer(path: String) {
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var pos by remember(path) { mutableIntStateOf(0) }
    var dur by remember(path) { mutableIntStateOf(0) }
    var speed by remember { mutableIntStateOf(0) }
    val speeds = listOf(1f, 1.25f, 1.5f, 2f)
    LaunchedEffect(path) {
        withContext(Dispatchers.IO) {
            runCatching { MediaPlayer().apply { setDataSource(path); prepare() } }.getOrNull()
        }?.let { p -> p.setOnCompletionListener { playing = false; pos = 0 }; dur = p.duration; player = p }
    }
    DisposableEffect(path) { onDispose { player?.let { runCatching { it.release() } }; if (Clip.stop != null && playing) Clip.stop = null } }
    LaunchedEffect(playing) { while (playing) { pos = player?.currentPosition ?: 0; delay(200) } }
    fun toggle() {
        val p = player ?: return
        if (playing) { p.pause(); playing = false; return }
        Clip.stop?.invoke()
        runCatching { p.playbackParams = p.playbackParams.setSpeed(speeds[speed]) }
        p.start(); playing = true
        Clip.stop = { runCatching { p.pause() }; playing = false }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(if (playing) C.accent else C.surface2).clickable(role = Role.Button) { toggle() }
            .semantics { contentDescription = if (playing) "Pause" else "Play" }, contentAlignment = Alignment.Center) {
            Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (playing) Ic.Stop else Ic.Play), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (playing) C.onAccent else C.text), modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            val ink = SliderDefaults.colors(thumbColor = C.text, activeTrackColor = C.text, inactiveTrackColor = C.line)
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            Slider(value = pos.toFloat(), onValueChange = { pos = it.toInt(); player?.seekTo(it.toInt()) }, valueRange = 0f..maxOf(dur, 1).toFloat(),
                // Red is for the main action and for faults, so the place in the clip is ink, like the switch.
                thumb = { Box(Modifier.size(16.dp).background(C.text, CircleShape)) },
                track = { SliderDefaults.Track(it, Modifier.height(4.dp), colors = ink, drawStopIndicator = null, thumbTrackGapSize = 0.dp) }, modifier = Modifier.semantics { contentDescription = "Position" })
            Text(clock(pos) + " / " + clock(dur), style = T.mono.copy(fontSize = 11.sp), color = C.text3)
        }
        TextAction("${speeds[speed].toString().removeSuffix(".0")}x", C.text) { speed = (speed + 1) % speeds.size; if (playing) runCatching { player?.let { it.playbackParams = it.playbackParams.setSpeed(speeds[speed]) } } }
    }
}
