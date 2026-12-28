package app.caboose.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.calendar.CardEvent
import app.caboose.calendar.EventCard
import app.caboose.calendar.EventCardState
import app.caboose.calendar.EventChange
import app.caboose.calendar.EventChanged
import app.caboose.calendar.NewEvent
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The words of the event card that depend on what is on it. */
object EventCardWords {
    fun title(c: EventCard, s: EventCardState): String {
        val n = s.kept.size.coerceAtLeast(if (s.events.size == 1) 1 else 0)
        return if (c.into == null) (if (n == 1) "Open this in your calendar app?" else "Open $n events in your calendar app?") else if (s.kept.isNotEmpty() && s.kept.all { it.fixed }) (if (n == 1) "Change this in your calendar?" else "Change $n events in your calendar?")
        else if (n == 1) "Add this to your calendar?" else if (n == 0) "Add events to your calendar?" else "Add $n events to your calendar?"
    }
    /** What stands under [brief]: the name of the one event, as the card may show nothing else of it before the answer. */
    fun named(s: EventCardState): String = s.kept.singleOrNull()?.event?.title.orEmpty()
    /** Where only two lines have room: the question names the day and the start of the one new event. The rest follows below. Without [verb] the button says what is done. */
    fun brief(c: EventCard, s: EventCardState, verb: Boolean = true): String {
        val e = s.kept.singleOrNull()?.takeIf { !it.open && !it.fixed }?.event ?: return title(c, s)
        fun day(d: LocalDate) = EventCard.name(d, c.now, c.here)
        val at = Instant.ofEpochMilli(e.begin); val abroad = e.zone.rules.getOffset(at) != c.here.rules.getOffset(at)
        return (if (verb) "${yes(c, s)} " else "") + day(e.first) + (if (!e.allDay) ", ${time(e.begin, e)}" + (if (abroad) " ${e.zone.id.substringAfterLast('/').replace('_', ' ')} time" else "") else if (e.last != e.first) " to ${day(e.last)}" else ", all day") + "?"
    }
    fun yes(c: EventCard, s: EventCardState): String {
        val what = if (c.into == null) "Open" else if (s.kept.isNotEmpty() && s.kept.all { it.fixed }) "Change" else "Add"
        return if (s.kept.size < 2) what else "$what ${s.kept.size} events"
    }
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    fun time(ms: Long, e: NewEvent): String = clock.format(Instant.ofEpochMilli(ms).atZone(e.zone))
    fun span(c: EventCard, e: NewEvent): String = EventCard.span(e, c.now, c.here)
    /** The rows that are shown of a long list: the first ones and each with something to look at. */
    fun rows(c: EventCard, s: EventCardState): List<Int> = if (s.events.size < 7) s.events.indices.toList() else s.events.indices.filter { it < 4 || s.events[it].open || c.clash(it).isNotEmpty() }
    const val EMPTY = "Every event is left out."
    const val ALWAYS = "Always add without asking"
}

internal val PartShape = RoundedCornerShape(10.dp)

/** What a yes is for where the words have little room: the question on one line and the name of the event under it. On a narrow screen both are smaller, and the button alone has the verb. */
@Composable
internal fun EventHead(card: EventCard, s: EventCardState) {
    val ask = EventCardWords.brief(card, s); val name = EventCardWords.named(s)
    val measure = rememberTextMeasurer(); val density = LocalDensity.current
    var room by remember { mutableIntStateOf(0) }
    val narrow = remember(ask, density, room) { name.isNotBlank() && room > 0 && measure.measure(ask, T.bold, softWrap = false, density = density).size.width > room }
    val style = if (narrow) T.bold.copy(fontSize = T.bold.fontSize * 0.8f, lineHeight = T.bold.fontSize * 0.92f) else T.bold
    Column(Modifier.fillMaxWidth().onSizeChanged { room = it.width }) {
        Text(if (narrow) EventCardWords.brief(card, s, verb = false) else ask, style = style, color = C.text, modifier = if (narrow) Modifier.clearAndSetSemantics { text = AnnotatedString(ask) } else Modifier)
        if (name.isNotBlank()) Text(name, style = style, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The inside of the event card: all that is on [card], each part of it changed with a tap. It holds no argument of its own, so a change that
 * was spoken shows here as well. Whoever shows it draws the frame and the buttons, see [GateCard]. [always]: the words of the lasting yes, or null.
 */
@Composable
fun EventCardBody(card: EventCard, always: String? = null, onAlways: () -> Unit = {}) {
    val s by card.state.collectAsState()
    val scope = rememberCoroutineScope()
    // What is open, as the place of the event and the part of it. One at a time, or the card grows out of the screen.
    var part by remember(card) { mutableStateOf("") }
    var told by remember(card) { mutableStateOf<EventChanged?>(null) }
    val change: (EventChange) -> Unit = { c -> told = card.change(c); scope.launch { card.look() } }
    val open: (String) -> Unit = { part = if (part == it) "" else it; told = null }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (card.into == null) {
            Text("Nothing is saved until you tap Save there.", style = T.small, color = C.text)
            // The calendar app takes no reminder from another app.
            s.kept.filter { it.reminder != null }.let { l -> if (l.isNotEmpty()) Text("Set the reminder there too: ${l.map(card::reminder).distinct().joinToString(", ") { it.replaceFirstChar(Char::lowercase) }}.", style = T.small, color = C.text) }
        }
        if (s.events.size == 1) OneEvent(card, 0, s.events[0], part, open, change)
        else {
            var all by remember(card) { mutableStateOf(false) }; val rows = if (all) s.events.indices.toList() else EventCardWords.rows(card, s)
            rows.forEachIndexed { k, i -> if (k > 0) Rule(); EventRow(card, i, s.events[i], part, open, change) }
            if (rows.size < s.events.size) TextAction("Show all ${s.events.size}", C.text) { all = true }
        }
        // It says what a tap could not do. What was done is heard, and seen where it changed.
        when (val t = told) {
            is EventChanged.Refused -> Look(t.why, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            is EventChanged.Taken -> if (t.said.isNotEmpty()) Box(Modifier.size(1.dp).clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = t.said })
            null -> Unit
        }
        if (s.kept.isEmpty()) Look(EventCardWords.EMPTY)
        if (s.open > 0 && s.events.size > 1) Text(EventCard.asks(s.open), style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
        if (card.into != null && s.kept.any { !it.fixed }) {
            val first = s.kept.first { !it.fixed }; val now = first.reminder ?: card.own(first); val own = card.own(first)
            val name = if (now == null) "reminder up to the calendar" else card.reminder(first).replaceFirstChar(Char::lowercase)
            Rule()
            PartRow("${card.into}, $name", if (s.kept.size < 2) "" else if (s.kept.size == 2) "For both" else "For all ${s.kept.size}", part == "more", "Change the reminder") { open("more") }
            if (part == "more") Part {
                Small("Reminder")
                val choices = if (first.full.allDay) listOf(EventCard.NONE, EventCard.EVENING) else listOf(EventCard.NONE, 15, 60, EventCard.EVENING)
                fun same(a: Int?, b: Int?) = EventCard.minutes(a, first.full) == EventCard.minutes(b, first.full)
                Chips {
                    // What the calendar gives stays there to come back to, and so does what was asked for in words.
                    if (choices.none { same(it, own) }) Chip(EventCard.remind(own, first.full.allDay), first.reminder == null) { change(EventChange(reminder = EventCard.OWN)) }
                    if (first.reminder != null && !same(now, own) && choices.none { same(it, now) }) Chip(card.reminder(first), true) {}
                    choices.forEach { r -> Chip(EventCard.remind(r, first.full.allDay), now != null && same(r, now)) { change(EventChange(reminder = r)) } }
                }
                if (always != null) TextAction(if (always == "Always for this tool") EventCardWords.ALWAYS else always, C.text, onClick = onAlways)
            }
        }
    }
}

/** One of several: whether it goes in, what it is, and with a tap all of its parts. */
@Composable
private fun EventRow(card: EventCard, i: Int, e: CardEvent, part: String, open: (String) -> Unit, change: (EventChange) -> Unit) {
    val n = e.event; val mine = part.substringBefore(':') == "$i"
    Row(verticalAlignment = Alignment.CenterVertically) {
        val name = "${n.title}, ${EventCard.spoken(n.first)}"
        Box(Modifier.size(48.dp).focusRing().semantics { contentDescription = name; stateDescription = if (e.out) "Left out" else "Goes in" }.toggleable(!e.out, role = Role.Checkbox) { change(EventChange(i, out = !it)) }, contentAlignment = Alignment.CenterStart) {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(if (e.out) Color.Transparent else C.text).border(2.dp, if (e.out) C.edge else C.text, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                if (!e.out) androidx.compose.material3.Icon(Ic.Check, null, Modifier.size(18.dp), tint = C.bg)
            }
        }
        Row(Modifier.weight(1f).heightIn(min = 48.dp).focusRing(PartShape).clickable(enabled = !e.out, onClickLabel = if (mine) "Close" else "Change", role = Role.Button) { open(if (mine) "" else "$i:") }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${EventCard.name(n.first, card.now, card.here)}, ${EventCardWords.span(card, n)}", style = T.bold, color = if (e.out) C.text2 else C.text)
                Text(n.title + (if (e.out) ". Left out" else if (n.assumed && !e.fixed) ". 1 hour is assumed" else ""), style = T.small, color = C.text2)
                if (!mine && !e.out && n.place.isNotEmpty()) Text(n.place, style = T.small, color = C.text2)
            }
            if (!e.out) Turn(mine)
        }
    }
    if (e.out) return
    if (mine) OneEvent(card, i, e, part, open, change, several = true) else Notes(card, i, e, change)
}

/** The parts of one event. [several]: its row stands over it, and the reminder of all below. */
@Composable
private fun OneEvent(card: EventCard, i: Int, e: CardEvent, part: String, open: (String) -> Unit, change: (EventChange) -> Unit, several: Boolean = false) {
    val ctx = LocalContext.current; val n = e.event
    if (e.fixed) {
        // An event that is there and gets something new: before and after, as for a change by chat.
        CalendarChange.lines(listOfNotNull(e.step), card.here) { emptyList() }.lines().filter { it.isNotBlank() }.forEachIndexed { k, l -> Text(l, style = if (k == 0) T.bold else T.small, color = if (l.startsWith(CalendarAdd.CHECK)) C.amberText else C.text) }
        return
    }
    fun of(p: String) = "$i:$p"
    val at: @Composable (Modifier) -> Unit = { m -> Leaf(n.first, card.now, card.here, m) { pickDay(ctx, n.first) { change(EventChange(i, day = it)) } } }
    val words: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(PartShape).clickable(role = Role.Button) { open(of("title")) }.semantics(mergeDescendants = true) { contentDescription = "Title, ${n.title}. Change"; open(part == of("title")) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(n.title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 23.sp), color = C.text, modifier = Modifier.weight(1f).clearAndSetSemantics {})
                androidx.compose.material3.Icon(Ic.Edit, null, Modifier.size(iconSize(18)), tint = C.text2)
            }
            ValueButton(EventCardWords.span(card, n), "${EventCardWords.span(card, n)}. Change the time", part == of("time")) { open(of("time")) }
            if (n.assumed) Text("1 hour is assumed", style = T.small, color = C.text2)
            // The clock of another place, as the source has it.
            CalendarAdd.time(n, card.here).substringAfter(" time. ", "").takeIf { it.isNotEmpty() }?.let { Text("${n.zone.id.substringAfterLast('/').replace('_', ' ')} time. $it", style = T.small, color = C.text2) }
        }
    }
    if (bigText()) { at(Modifier.fillMaxWidth()); words(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { at(Modifier); words(Modifier.weight(1f)) }
    // An empty field stands for the title from before. Else the last letter that was deleted would be written.
    val was = remember(part, e.private) { n.title }
    if (part == of("title")) Write(n.title, "Title", e.private, { change(EventChange(i, title = it.ifBlank { was })) }) { open(of("title")) }
    Notes(card, i, e, change)
    if (part == of("time")) TimePart(ctx, i, n, change)
    Rule()
    PartRow(n.place.ifEmpty { "Add a place" }, "", part == of("place"), if (n.place.isEmpty()) "" else "Change the place") { open(of("place")) }
    if (part == of("place")) Write(n.place, "Place", i, { change(EventChange(i, place = it)) }) { open(of("place")) }
    if (n.notes.isNotEmpty()) { Rule(); Text(n.notes, style = T.small, color = C.text, modifier = Modifier.padding(vertical = 4.dp)) }
    Rule()
    SwitchRow("Private", e.private, if (e.private) "The kind and the reason stay out of your calendar" else "Calls it \"${EventCard.APPOINTMENT}\" in your calendar, without a note") { change(EventChange(i, private = it)) }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.open(yes: Boolean) { stateDescription = if (yes) "Open" else "Closed" }

/** What to look at before the yes. The first is a question while the day is open, with its days. */
@Composable
private fun Notes(card: EventCard, i: Int, e: CardEvent, change: (EventChange) -> Unit) {
    val n = e.event
    if (e.fixed) return
    if (e.days.isNotEmpty()) {
        if (!e.picked) Look("The source says ${CalendarAdd.flat(e.full.said, 20)}, but the date is a ${e.full.first.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}. Which day is it?")
        Chips { e.days.forEach { d -> Chip(EventCard.name(d, card.now, card.here), e.picked && n.first == d, Modifier.semantics { contentDescription = EventCard.spoken(d) }) { change(EventChange(i, day = d)) } } }
    }
    if (n.moved) Look("The clocks go forward that night, so the time asked for does not exist.")
    if (n.end <= card.now) Look("This is over already.")
    if (card.there(i)) Look("Already in your calendar, so it is not added again.")
    else CalendarAdd.clash(n, e.near.orEmpty(), card.here)?.let { Look(it) }
}

/** The clock of the phone for the start and the end, the quick steps and how long. */
@Composable
internal fun TimePart(ctx: Context, i: Int, e: NewEvent, change: (EventChange) -> Unit) = Part {
    if (e.allDay) { OutlineButton("Set a time") { pickTime(ctx, LocalTime.of(9, 0)) { change(EventChange(i, start = it)) } }; return@Part }
    val start = Instant.ofEpochMilli(e.begin).atZone(e.zone).toLocalTime(); val end = Instant.ofEpochMilli(e.end).atZone(e.zone).toLocalTime()
    Chips(6.dp) {
        for ((name, t, set) in listOf(Triple("Starts", start) { x: LocalTime -> EventChange(i, start = x) }, Triple("Ends", end) { x: LocalTime -> EventChange(i, end = x) }))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Small(name, Modifier.clearAndSetSemantics {}); val now = EventCardWords.time(if (name == "Starts") e.begin else e.end, e)
                ValueButton(now, "$name at $now. Change") { pickTime(ctx, t) { change(set(it)) } }
            }
    }
    val steps = listOf(-30, -15, 15, 30)
    steps.chunked(if (bigText()) 2 else 4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { by ->
                val way = if (by < 0) "earlier" else "later"; val m = kotlin.math.abs(by)
                Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(PartShape).background(C.surface).border(2.dp, C.edge, PartShape).focusRing(PartShape).clickable(role = Role.Button) { change(EventChange(i, by = by)) }
                    .padding(horizontal = 2.dp, vertical = 5.dp).clearAndSetSemantics { contentDescription = "$m minutes $way"; role = Role.Button; onClick { change(EventChange(i, by = by)); true } }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("$m min", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, textAlign = TextAlign.Center); Text(way, style = T.small.copy(fontSize = 13.sp, lineHeight = 16.sp), color = C.text, textAlign = TextAlign.Center)
                }
            }
        }
    }
    Small("How long")
    val long = ((e.end - e.begin) / 60_000).toInt()
    Chips {
        listOf(30 to "30 min", 60 to "1 hour", 90 to "1 h 30", 120 to "2 hours").forEach { (m, w) -> Chip(w, long == m, Modifier.semantics { contentDescription = EventCard.long(m) }) { change(EventChange(i, minutes = m)) } }
        Chip("All day", false) { change(EventChange(i, allDay = true)) }
    }
}

/** The day like a sheet of a calendar. At the largest text it lies on its side. */
@Composable
internal fun Leaf(d: LocalDate, now: Long, here: java.time.ZoneId, modifier: Modifier, /** The event is over or gone. */ quiet: Boolean = false, onClick: (() -> Unit)?) {
    val week = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH); val year = if (d.year == Instant.ofEpochMilli(now).atZone(here).year) "" else "${d.year}"
    val month = d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
    val shape = PartShape; val ink = if (quiet) C.text2 else C.text; val head = if (quiet) C.surface2 else C.text; val onHead = if (quiet) C.text2 else C.bg
    val m = modifier.clip(shape).background(C.surface).border(2.dp, if (quiet) C.edge else C.text, shape).then(if (onClick == null) Modifier.clearAndSetSemantics { contentDescription = EventCard.spoken(d) }
        else Modifier.focusRing(shape).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = "Day, ${EventCard.spoken(d)}. Change"; this.role = Role.Button; onClick { onClick(); true } })
    val strong = T.small.copy(fontWeight = FontWeight.Bold)
    if (bigText()) Row(m.heightIn(min = 48.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxHeight().background(head).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text(week, style = strong, color = onHead) }
        Text("${d.dayOfMonth} $month $year".trim(), style = T.bold, color = ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    } else Column(m.width(62.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(week, style = strong, color = onHead, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().background(head).padding(vertical = 2.dp))
        Text("${d.dayOfMonth}", style = T.bold.copy(fontSize = 24.sp, lineHeight = 28.sp), color = ink)
        Text(month, style = strong, color = ink); if (year.isNotEmpty()) Text(year, style = strong, color = ink)
        Spacer(Modifier.height(4.dp))
    }
}

/** A line of the card that opens. */
@Composable
internal fun PartRow(text: String, detail: String, isOpen: Boolean, does: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(PartShape).clickable(role = Role.Button, onClickLabel = does.ifEmpty { null }, onClick = onClick).semantics { open(isOpen) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) { Text(text, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text); if (detail.isNotEmpty()) Small(detail) }
        Turn(isOpen)
    }

@Composable internal fun Turn(isOpen: Boolean) = androidx.compose.material3.Icon(Ic.Chevron, null, Modifier.size(iconSize(20)).rotate(if (isOpen) 90f else 0f), tint = C.text2)
@Composable internal fun Small(text: String, modifier: Modifier = Modifier) = Text(text, style = T.small, color = C.text2, modifier = modifier)
@Composable internal fun Part(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(PartShape).background(C.surface2).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Chips(gap: androidx.compose.ui.unit.Dp = 0.dp, content: @Composable FlowRowScope.() -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(gap), content = content)

/** Something to look at, with an amber edge. */
@Composable internal fun Look(text: String, modifier: Modifier = Modifier) { val bar = C.amber
    Text(text, style = T.small, color = C.text, modifier = modifier.fillMaxWidth().drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }.padding(start = 12.dp)) }

@Composable internal fun ValueButton(text: String, spoken: String, on: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).clip(PartShape).background(C.surface).border(2.dp, if (on) C.text else C.edge, PartShape).focusRing(PartShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp).semantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
        Text(text, style = T.bold, color = C.text, modifier = Modifier.clearAndSetSemantics {})
    }

/** What is written counts with each letter, so a tap on the yes takes it without a Done before it. */
@Composable
internal fun Write(start: String, label: String, key: Any?, onChange: (String) -> Unit, /** The words go to the calendar at once. */ saves: Boolean = false, onDone: () -> Unit) = Part {
    var t by remember(key) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    BasicTextField(t, { n -> val new = n.text != t.text; t = n; if (new) onChange(n.text) }, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = 4,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PartShape).background(C.surface).border(2.dp, C.edge, PartShape).padding(12.dp).semantics { contentDescription = label })
    // The field comes into sight over the keyboard by itself, its button does not.
    val save = remember { BringIntoViewRequester() }; val keys = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(keys) { if (saves && keys > 0) save.bringIntoView() }
    if (saves) OutlineButton("Save", Modifier.fillMaxWidth().bringIntoViewRequester(save), onClick = onDone) else TextAction("Done", C.text, onClick = onDone)
}

internal fun pickDay(ctx: Context, d: LocalDate, set: (LocalDate) -> Unit) = DatePickerDialog(ctx, { _, y, m, day -> set(LocalDate.of(y, m + 1, day)) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
private fun pickTime(ctx: Context, t: LocalTime, set: (LocalTime) -> Unit) = TimePickerDialog(ctx, { _, h, m -> set(LocalTime.of(h, m)) }, t.hour, t.minute, DateFormat.is24HourFormat(ctx)).show()
