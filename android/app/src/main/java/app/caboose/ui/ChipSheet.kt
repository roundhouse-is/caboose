package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.view.View
import android.view.textclassifier.TextClassification
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The tag of the words of a chip in an answer, whose item is the exact text a tap copies. */
internal const val CHIP = "chip"
/** Stands at both ends of a chip inside its box, so the box does not touch a comma. It does not break a line. */
internal const val CHIP_PAD = ' '

/** Sends "Search the web for this" with a chip as the part. Given only where the chat has a working web search. */
internal val LocalWebSearch = staticCompositionLocalOf<((String) -> Unit)?> { null }
internal val LocalChips = staticCompositionLocalOf<ChipState?> { null }

/** The answer the chips stand in: its words and the pages found for it, for the Not for me row, and the places not for the person. */
internal class AnswerPlaces(val answer: String, val sources: List<app.caboose.notforme.NotForMeChip.Source>, val notForMe: List<app.caboose.notforme.NotForMe.Place>)
internal val LocalAnswerPlaces = staticCompositionLocalOf<AnswerPlaces?> { null }

/** The chips of one answer: which was copied a moment ago, and which is held with its sheet open. A [key] is null for a screen reader's action. */
@Stable
internal class ChipState(private val ctx: Context, private val view: View, private val haptic: HapticFeedback, private val scope: CoroutineScope) {
    class Held(val text: String, val key: Any?)
    var copied by mutableStateOf<Any?>(null); private set
    var held by mutableStateOf<Held?>(null)
    private var stamp by mutableIntStateOf(0)

    fun copy(text: String, key: Any?) {
        app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, app.caboose.agent.TempResidue.state.value.temporaryActive)
        ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", text))
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        // Android 13 and later show their own note of what was copied.
        if (Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(ctx, Chips.copied(text), android.widget.Toast.LENGTH_SHORT).show()
        copied = key ?: Unit
        val mine = ++stamp
        scope.launch { delay(SETTLED_MS); view.announceForAccessibility(Chips.copied(text)) }
        scope.launch { delay(COPIED_MS); if (stamp == mine) copied = null }
    }

    fun hold(text: String, key: Any?) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); held = Held(text, key) }

    /** What a screen reader finds among the actions of a part, for each of its chips. */
    fun actions(chips: List<String>): List<CustomAccessibilityAction> = chips.flatMap { c ->
        listOf(CustomAccessibilityAction(Chips.copy(c)) { copy(c, null); true }, CustomAccessibilityAction(Chips.more(c)) { hold(c, null); true })
    }

    companion object { const val COPIED_MS = 1_500L }
}

@Composable
internal fun rememberChips(): ChipState {
    val ctx = LocalContext.current; val view = LocalView.current; val haptic = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    return remember(ctx, view, haptic, scope) { ChipState(ctx, view, haptic, scope) }
}

/** The places of the words [start] to [end] on each line they take, a full line high: what a finger may touch. */
internal fun chipLines(l: TextLayoutResult, start: Int, end: Int): List<Rect> {
    if (end <= start) return emptyList()
    val first = l.getLineForOffset(start); val last = l.getLineForOffset(end - 1)
    return (first..last).map { n ->
        val a = if (n == first) l.getHorizontalPosition(start, true) else l.getLineLeft(n)
        val b = if (n == last) l.getHorizontalPosition(end, true) else l.getLineRight(n)
        Rect(minOf(a, b), l.getLineTop(n), maxOf(a, b), l.getLineBottom(n))
    }.filter { it.width > 0f }
}

/**
 * Words of an answer that may hold chips. A tap on a chip copies it; holding one opens its sheet, before the selection of the answer starts,
 * which then does not start. Holding anywhere else selects words as before.
 */
@Composable
internal fun Words(text: AnnotatedString, style: TextStyle, color: Color, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    val state = LocalChips.current
    val chips = remember(text) { text.getStringAnnotations(CHIP, 0, text.length) }
    if (state == null || chips.isEmpty()) { Text(text, style = style, color = color, modifier = modifier, textAlign = textAlign); return }
    val me = remember { Any() }
    // A chip is no red link: its box says it can be tapped.
    val plainLink = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.None))
    val linked = remember(text, state, plainLink) {
        buildAnnotatedString { append(text); chips.forEach { r -> addLink(LinkAnnotation.Clickable(CHIP, plainLink) { state.copy(r.item, me to r.start) }, r.start, r.end) } }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var holding by remember { mutableStateOf(false) }
    val c = C
    val size = style.fontSize
    val draw = Modifier.drawBehind {
        val l = layout ?: return@drawBehind
        val half = size.toPx() * 0.62f; val w = 1.dp.toPx(); val corner = CornerRadius(6.dp.toPx()); val pad = 3.dp.toPx()
        for (r in chips) {
            val key = me to r.start
            val (fill, edge) = when { state.held?.key == key -> c.redBg to c.accent; state.copied == key -> c.greenBg to c.green; else -> c.surface2 to c.edge }
            val pieces = chipLines(l, r.start, r.end)
            pieces.forEachIndexed { i, box ->
                // A piece that a line break made gets the room that the pads give the ends of the chip.
                val before = if (i > 0) pad else 0f; val after = if (i < pieces.lastIndex) pad else 0f
                val mid = box.center.y
                val top = Offset(box.left - before, mid - half); val area = Size(box.width + before + after, half * 2)
                drawRoundRect(fill, top, area, corner)
                drawRoundRect(edge, top + Offset(w / 2, w / 2), Size(area.width - w, area.height - w), corner, style = Stroke(w))
            }
        }
    }
    val hold = Modifier.pointerInput(chips, state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val l = layout ?: return@awaitEachGesture
            val chip = chips.firstOrNull { r -> chipLines(l, r.start, r.end).any { it.contains(down.position) } } ?: return@awaitEachGesture
            // Before the selection's own wait ends, so that the words under the finger are not selected as well.
            val gone = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis * 3 / 4) {
                while (true) {
                    val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (gone != null) return@awaitEachGesture
            holding = true
            state.hold(chip.item, me to chip.start)
            try {
                do { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
            } finally { holding = false }
        }
    }
    Box(modifier.then(draw).then(hold)) {
        @Composable fun words() = Text(linked, style = style, color = color, textAlign = textAlign, onTextLayout = { layout = it })
        // Without selection the words are no longer the selection's to take; its wait for a hold ends with them.
        if (holding) DisableSelection { words() } else words()
    }
}

/**
 * The sheet of a held chip: its exact text, then what can be done with it, see [Chips.rows]. [kind] names what it is above the text, and
 * [more] are the rows of the place it stands in, such as those of a folder, under a rule.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChipSheet(held: ChipState.Held, state: ChipState, kind: String = "", more: List<MsgAction> = emptyList(), look: (Context, String) -> ChipKinds.Found = ChipKinds::find, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val ask = LocalAskPart.current; val search = LocalWebSearch.current
    val text = held.text
    var found by remember(text) { mutableStateOf<ChipKinds.Found?>(null) }
    LaunchedEffect(text) { found = withContext(Dispatchers.Default) { look(ctx, text) } }
    val words = remember(text) { TextFieldState(text) }
    var fault by remember(text) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val rows = Chips.rows(found?.kind, found?.intent != null, search != null, ask != null)
    val places = LocalAnswerPlaces.current
    var source by remember(text) { mutableStateOf<app.caboose.notforme.NotForMeChip.Source?>(null) }
    LaunchedEffect(text, places) { source = places?.let { p -> runCatching { app.caboose.notforme.NotForMeChip.find(ctx, text, p.answer, p.sources) }.getOrNull() } }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            if (kind.isNotEmpty()) Stencil(kind, C.text2, Modifier.padding(start = 6.dp, bottom = 4.dp))
            BasicTextField(words, readOnly = true, textStyle = T.mono.copy(fontSize = 20.sp, lineHeight = 28.sp, color = C.text), cursorBrush = SolidColor(C.accent),
                lineLimits = TextFieldLineLimits.MultiLine(), modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).focusRequester(focus).semantics { heading() })
            found?.kind?.let { Text(it.label, style = T.small, color = C.text2, modifier = Modifier.padding(start = 6.dp, top = 2.dp)) }
            Spacer(Modifier.height(10.dp))
            rows.forEach { r ->
                Rule()
                ChipRow(r) {
                    fault = ""
                    when (r) {
                        Chips.Row.Copy -> { onClose(); state.copy(text, held.key) }
                        Chips.Row.Call, Chips.Row.Map, Chips.Row.Mail, Chips.Row.Calendar ->
                            // The sheet stays, so that the person reads why nothing happened where they tapped.
                            found?.intent?.let { if (ShareFiles.startOrSay(ctx, it, false) { m -> fault = m }) onClose() }
                        Chips.Row.Search -> { onClose(); search?.invoke(text) }
                        Chips.Row.Ask -> { onClose(); ask?.ask?.invoke(text) }
                        Chips.Row.Select -> { words.edit { selectAll() }; focus.requestFocus() }
                    }
                }
            }
            if (fault.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lamp(C.accent); Text(fault, style = T.small, color = C.text)
            }
            source?.let { src ->
                val place = src.place(text, found?.kind == Chips.Kind.Address, found?.kind == Chips.Kind.Phone)
                Rule()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) {
                    onClose()
                    app.caboose.agent.ContextEngine.scope.launch {
                        val undo = app.caboose.notforme.NotSuggestedStore.add(ctx, place)
                        app.caboose.notforme.NotSuggestedStore.notes.emit(app.caboose.notforme.NotForMe.note(place.name) to undo)
                    }
                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Image(rememberVectorPainter(Ic.Close), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize(20)))
                    Column(Modifier.weight(1f)) {
                        Text(app.caboose.notforme.NotForMe.NOT_FOR_ME, style = T.body, color = C.text)
                        Text(app.caboose.notforme.NotForMe.sheetLine(place.name), style = T.small, color = C.text2)
                    }
                }
            }
            more.forEachIndexed { i, a ->
                Rule(thick = i == 0, color = if (i == 0) C.edge else C.line)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onClose(); a.run() }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(a.label, style = T.body, color = if (a.danger) C.accentText else C.text, modifier = Modifier.weight(1f).padding(start = 34.dp))
                }
            }
        }
    }
}

private val Chips.Row.icon: ImageVector get() = when (this) {
    Chips.Row.Copy -> Ic.Copy; Chips.Row.Call -> Ic.Phone; Chips.Row.Map -> Ic.Place; Chips.Row.Mail -> Ic.Mail; Chips.Row.Calendar -> Ic.Calendar
    Chips.Row.Search -> Ic.Search; Chips.Row.Ask -> Ic.Chat; Chips.Row.Select -> Ic.SelectText
}

@Composable
private fun ChipRow(r: Chips.Row, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(rememberVectorPainter(r.icon), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize(20)))
        Text(r.label, style = T.body, color = C.text, modifier = Modifier.weight(1f))
    }

/** What the phone's own detector makes of the few words of a held chip. Never run over a whole answer. */
internal object ChipKinds {
    /** [intent] does the row of [kind], and is set only when an app on the phone takes it. */
    class Found(val kind: Chips.Kind?, val intent: Intent?)

    fun find(ctx: Context, text: String): Found {
        val tc = ctx.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return Found(null, null)
        val c = runCatching { tc.classifyText(TextClassification.Request.Builder(text, 0, text.length).setDefaultLocales(LocaleList.getDefault()).build()) }.getOrNull() ?: return Found(null, null)
        val type = (0 until c.entityCount).map { c.getEntity(it) }.maxByOrNull { c.getConfidenceScore(it) } ?: return Found(null, null)
        val kind = kindOf(type) ?: return Found(null, null)
        val i = when (kind) {
            Chips.Kind.Phone -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", text, null))
            Chips.Kind.Address -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(text)))
            Chips.Kind.Email -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", text, null))
            // Android's own action is richer here: it carries the time it read, which no public call hands over.
            Chips.Kind.Date -> own(c).firstOrNull { it.action == Intent.ACTION_INSERT }
            Chips.Kind.Flight -> null
        }
        return Found(kind, i?.takeIf { it.resolveActivity(ctx.packageManager) != null }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The intents of the actions Android offers for the words, which its classifier also lists in the extras of the result. */
    @Suppress("DEPRECATION")
    private fun own(c: TextClassification): List<Intent> = runCatching { c.extras.getParcelableArrayList<Intent>("actions-intents") }.getOrNull().orEmpty()

    fun kindOf(type: String): Chips.Kind? = when (type) {
        TextClassifier.TYPE_PHONE -> Chips.Kind.Phone
        TextClassifier.TYPE_ADDRESS -> Chips.Kind.Address
        TextClassifier.TYPE_EMAIL -> Chips.Kind.Email
        TextClassifier.TYPE_DATE, TextClassifier.TYPE_DATE_TIME -> Chips.Kind.Date
        TextClassifier.TYPE_FLIGHT_NUMBER -> Chips.Kind.Flight
        else -> null
    }
}
