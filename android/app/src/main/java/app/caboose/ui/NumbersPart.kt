package app.caboose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.FolderEntry
import app.caboose.folders.NumberGroup
import app.caboose.folders.NumberLine
import app.caboose.folders.NumberLook
import app.caboose.folders.Stop

/**
 * What the rows of Numbers do beyond copying and calling. [rows] are those of the folder for a held number, under the rule of its sheet;
 * [heading] those of the menu of a group's booking; [show] opens where a doubtful one comes from; [doubt] says what is wrong with it.
 */
internal class NumberActs(val rows: (NumberLine) -> List<MsgAction>, val heading: (Stop) -> List<MsgAction>, val show: (FolderEntry) -> Unit, val doubt: @Composable (FolderEntry) -> Unit)

/** "Booking, Rental car, Kestrel Cars": what a held number is, over its text in the sheet and to a screen reader. */
internal fun NumberLine.kind(g: NumberGroup) = if (g.stop == null) label else "$label, ${g.title}"

/** The tap to copy chip of an answer, as one value in a row: green for a moment once copied, outlined while its sheet is open. */
@Composable
internal fun CopyChip(text: String, key: Any, chips: ChipState, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    val (fill, edge) = when { chips.held?.key == key -> C.redBg to C.accent; chips.copied == key -> C.greenBg to C.green; else -> C.surface2 to C.edge }
    Text(text, style = T.mono.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold), color = C.text,
        modifier = modifier.clip(shape).background(fill).border(1.dp, edge, shape).padding(horizontal = 6.dp, vertical = 1.dp))
}

/**
 * The numbers of a folder: on a trip a group per booking, the ones needed now first and the rest behind More, then what is over behind one
 * row, then what joins no booking; elsewhere one group with no heading. A tap copies a chip or calls a phone; a hold opens the sheet of the chip with the folder's rows.
 */
@Composable
internal fun NumbersPart(title: String, groups: List<NumberGroup>, over: List<NumberGroup>, loose: NumberGroup?, chips: ChipState, acts: NumberActs, onHold: (NumberLine, NumberGroup) -> Unit) {
    Part(title) {
        groups.forEachIndexed { i, g -> if (i > 0) Rule(thick = true, color = C.line); NumberGroupRows(g, chips, acts, onHold) }
        if (over.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            Rule(thick = true, color = C.line)
            FoldRow(if (open) "Fewer" else if (over.size == 1) "1 booking that is over" else "${over.size} bookings that are over", "", open) { open = !open }
            if (open) over.forEach { g -> Rule(thick = true, color = C.line); NumberGroupRows(g, chips, acts, onHold) }
        }
        // Last of all: beside a booking it would read as the numbers of that one.
        if (loose != null) { if (groups.isNotEmpty() || over.isNotEmpty()) Rule(thick = true, color = C.line); NumberGroupRows(loose, chips, acts, onHold) }
    }
}

@Composable
private fun NumberGroupRows(g: NumberGroup, chips: ChipState, acts: NumberActs, onHold: (NumberLine, NumberGroup) -> Unit) {
    var open by rememberSaveable(g.title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        if (g.title.isNotEmpty()) {
            val head: @Composable (Modifier) -> Unit = { m ->
                Column(m.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(g.title, style = T.bold.copy(fontSize = 17.sp, lineHeight = 23.sp), color = C.text)
                    if (g.line.isNotEmpty()) Text(g.line, style = T.small, color = C.text2)
                }
            }
            val menu = g.stop?.let(acts.heading).orEmpty()
            if (menu.isEmpty()) head(Modifier) else WithMenu(menu, "More for ${g.title}") { head(it) }
        }
        (if (open) g.shown + g.rest else g.shown).forEach { r -> if (g.title.isNotEmpty() || r !== g.shown.firstOrNull()) Rule(); NumberRow(r, g, chips, acts, onHold) }
        if (g.rest.isNotEmpty()) {
            Rule()
            FoldRow(if (open) "Fewer" else g.more.substringBefore(" more ") + " more", if (open) "" else g.more.substringAfter(" more "), open) { open = !open }
        }
    }
}

/** A row that opens or folds what is under it. [lead] in bold, [rest] after it. */
@Composable
private fun FoldRow(lead: String, rest: String, open: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (open) "fold" else "show them", onClick = onClick)
        .semantics(mergeDescendants = true) { stateDescription = if (open) "Shown" else "Folded" }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(lead) }; if (rest.isNotEmpty()) append(" $rest") }, style = T.body, color = C.text, modifier = Modifier.weight(1f))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize(20)).rotate(if (open) -90f else 90f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberRow(r: NumberLine, g: NumberGroup, chips: ChipState, acts: NumberActs, onHold: (NumberLine, NumberGroup) -> Unit) {
    val ctx = LocalContext.current
    val key = remember(r.entry.id, r.label, r.value) { "number:${r.entry.id}:${r.label}:${r.value}" }
    val big = bigText()
    val spoken = r.kind(g) + ", " + r.value + if (r.names.isNotEmpty()) ", ${r.names}" else ""
    val hold = { onHold(r, g); chips.hold(r.value, key) }
    val tap: (() -> Unit)? = when (r.look) { NumberLook.COPY -> ({ chips.copy(r.value, key) }); NumberLook.CALL -> ({ dial(ctx, r.value) }); NumberLook.CHECK -> ({ acts.show(r.entry) }); NumberLook.SEE -> null }
    val said = Modifier.semantics(mergeDescendants = true) {
        contentDescription = spoken + when (r.look) { NumberLook.COPY -> ", copies"; NumberLook.CALL -> ", calls"; else -> "" }
        customActions = listOfNotNull(CustomAccessibilityAction(app.caboose.ui.Chips.copy(r.value)) { chips.copy(r.value, key); true }, CustomAccessibilityAction(app.caboose.ui.Chips.more(r.value)) { hold(); true })
    }
    val touch = if (tap != null) Modifier.combinedClickable(role = Role.Button, onLongClick = hold, onClick = tap) else Modifier.pointerInput(key) { detectTapGestures(onLongPress = { hold() }) }
    val value: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when (r.look) {
                NumberLook.COPY -> CopyChip(r.value, key, chips)
                else -> Text(r.value, style = T.bold, color = C.text)
            }
            if (r.names.isNotEmpty()) Text(r.names, style = T.small, color = C.text2)
            if (r.look == NumberLook.CHECK) acts.doubt(r.entry)
        }
    }
    val call: @Composable (Modifier) -> Unit = { m -> if (r.look == NumberLook.CALL) OutlineButton("Call", m, spoken = "Call ${r.value}") { dial(ctx, r.value) } }
    if (big) Column(Modifier.fillMaxWidth().then(touch).then(said).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(r.label, style = T.small, color = C.text2)
        value()
        call(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth().then(touch).then(said).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        // A value with lines under it keeps its kind beside its first line.
        verticalAlignment = if (r.names.isEmpty() && r.look != NumberLook.CHECK) Alignment.CenterVertically else Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(r.label, style = T.small, color = C.text2, modifier = Modifier.weight(0.34f).padding(top = if (r.names.isEmpty() && r.look != NumberLook.CHECK) 0.dp else 2.dp))
        Box(Modifier.weight(0.66f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { value() }
                call(Modifier)
            }
        }
    }
}
