package app.caboose.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventCard
import app.caboose.calendar.EventChange
import app.caboose.calendar.EventGroup
import app.caboose.calendar.EventResults
import app.caboose.calendar.KeptEvent
import app.caboose.calendar.Looked
import app.caboose.calendar.Occurrence
import app.caboose.calendar.Seen
import app.caboose.calendar.Written
import app.caboose.share.ShareFiles
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.ZoneId

/** The words of the result card. */
internal object EventResultWords {
    /** The strip on top: how it stands, and the lamp that goes with it. */
    enum class Lit { Good, Look, Off }
    fun top(g: EventGroup, n: EventCardNow, now: Long, here: ZoneId): Pair<String, Lit> {
        val l = g.events.map { n.looked[it.key] }; val out = g.events.count { it.gone }; val gone = l.count { it == Looked.Gone }; val left = g.events.size - gone
        return when {
            n.held != null -> "Not saved yet" to Lit.Look
            l.any { it == Looked.Blind } -> "Caboose cannot see your calendar" to Lit.Look
            l.any { it == Looked.Away } -> "Your calendar cannot be read now" to Lit.Look
            left == 0 -> (if (out == g.events.size) "Taken out of your calendar" else "Not in your calendar any more") to Lit.Off
            l.any { it == null } && now - g.rows.last().createdAt > NEW_MS -> "Looking in your calendar" to Lit.Off
            g.events.indices.all { l[it] == Looked.Gone || over(g.events[it], l[it], now) } -> "Over" to Lit.Off
            g.events.size == 1 -> "In your calendar" to Lit.Good
            gone == 0 -> "$left events in your calendar" to Lit.Good
            else -> "$left of ${g.events.size} events in your calendar" to Lit.Good
        }
    }
    fun over(e: KeptEvent, l: Looked?, now: Long): Boolean = ((l as? Looked.There)?.o?.end ?: e.last.seen?.end ?: Long.MAX_VALUE).let { if ((l as? Looked.There)?.o?.allDay ?: e.last.seen?.allDay == true) it + 12 * 3_600_000L <= now else it <= now } && e.last.seen?.series != true
    /** What differs from what Caboose wrote last. */
    fun changed(w: Written?, l: Looked.There, now: Long, here: ZoneId): String? {
        val s = w?.seen ?: return null; val was = EventResults.was(s.copy(title = l.o.title, place = s.place.trim()), l.seen.copy(place = l.o.place.trim()), now, here)
        val name = if (s.title != l.o.title) "\"${CalendarAdd.flat(s.title, 60)}\"" else ""
        return listOf(name, was).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }?.let { "Changed in your calendar since. It was $it." }
    }
    /** An event with other people is not saved yet. [was]: see [EventResults.was]. */
    fun until(was: String, guests: Int) = (when { was.isEmpty() -> "The reminder is not saved yet."; was[0].isDigit() -> "It is at $was until you save."; was[0] == '"' -> "It is called $was until you save."
        was.startsWith("at ") || was.startsWith("without") || was.startsWith("all day") -> "It is $was until you save."; else -> "It is on $was until you save." }) + " Your calendar may then write to ${if (guests == 1) "the other person" else if (guests == 2) "both" else "all $guests"}."
    fun reminder(remind: Int?, allDay: Boolean) = if (remind == null) "" else if (remind == EventCard.NONE) ", no reminder" else ", reminder ${EventCard.before(remind, allDay).replaceFirstChar(Char::lowercase)}"
    fun people(l: List<String>) = "With " + if (l.size < 2) l.joinToString() else if (l.size > 4) l.take(3).joinToString(", ") + " and ${l.size - 3} more" else l.dropLast(1).joinToString(", ") + " and " + l.last()
    const val WRITTEN = "This is how it was added. It may be different by now."
    /** A card of this age says that it is there before the calendar was read again: it was just written. */
    private const val NEW_MS = 60_000L
}

/** What a [EventGroup] can do. [auto]: nobody was asked. [folder]: "Also add to Trip", or empty. */
internal class EventCardDoes(val desk: EventDesk, val auto: Boolean, val undoes: Boolean, val written: Map<String, Written>, val folder: String = "", val onFolder: () -> Unit = {}, /** Live says what became of it. */ val onUndo: ((EventGroup) -> Unit)? = null, /** The turn still runs, and the model can still change it: it is only read. */ val live: Boolean = false)

/** The card of the event itself, as the result of an answer: how it stands now, each part changed with a tap, and one Undo. */
@Composable
internal fun EventResultCard(g: EventGroup, does: EventCardDoes, modifier: Modifier = Modifier) {
    val all by does.desk.now.collectAsStateWithLifecycle(); val n = all[g.id] ?: EventCardNow()
    val here = remember { ZoneId.systemDefault() }; var now by remember { mutableLongStateOf(System.currentTimeMillis()) }; var looks by remember { mutableIntStateOf(0) }
    // It never shows an old time as if it were true: it is read again each time it comes back to the screen, and when a later answer changed it.
    LifecycleResumeEffect(g.id) { now = System.currentTimeMillis(); looks++; onPauseOrDispose { } }
    LaunchedEffect(g.rows.map { it.id }, g.events.map { does.written[it.last.key] }, looks) { does.desk.look(g) }
    var part by remember(g.id) { mutableStateOf("") }; val open: (String) -> Unit = { part = if (part == it) "" else it }
    val (top, lit) = EventResultWords.top(g, n, now, here); val held = n.held != null
    val lamp = when (lit) { EventResultWords.Lit.Good -> C.green; EventResultWords.Lit.Look -> C.amber; EventResultWords.Lit.Off -> C.text2 }
    Column(modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, if (held) C.amber else C.line, CardShape)) {
        Row(Modifier.fillMaxWidth().background(if (held) C.amberBg else C.surface2).padding(horizontal = 14.dp, vertical = 6.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lit == EventResultWords.Lit.Off) Box(Modifier.size(9.dp).border(2.dp, lamp, CircleShape)) else Lamp(lamp)
            Text(top, style = T.small.copy(fontWeight = T.bold.fontWeight), color = C.text)
        }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val s = EventScope(g, n, does, now, here, part, open)
            if (g.events.size == 1) s.One(g.events[0], alone = true) else s.Several()
            s.Foot()
        }
    }
}

private class EventScope(val g: EventGroup, val n: EventCardNow, val does: EventCardDoes, val now: Long, val here: ZoneId, val part: String, val open: (String) -> Unit) {
    val desk get() = does.desk
    fun looked(e: KeptEvent) = n.looked[e.key]
    fun there(e: KeptEvent) = looked(e) as? Looked.There
    fun over(e: KeptEvent) = EventResultWords.over(e, looked(e), now)
    /** As the calendar has it, or as Caboose wrote it. */
    fun shown(e: KeptEvent): Seen? = n.held?.takeIf { it.key == e.key }?.let { Seen.of(it.now, it.remind ?: it.was.remind) } ?: there(e)?.seen ?: e.last.seen
    /** Whether a tap can change it. A series is moved in words, where it is asked which days are meant. */
    fun tappable(e: KeptEvent) = !does.live && there(e)?.facts?.host?.isEmpty() == true && e.last.seen?.series != true && !over(e)
    fun change(e: KeptEvent, c: EventChange) = desk.change(g, listOf(e.key), c)

    @Composable
    fun Several() {
        val seen = g.events.map(::shown); var all by remember(g.id) { mutableStateOf(false) }
        val alike = remember(seen) { seen.filterNotNull().takeIf { it.size == seen.size }?.let { EventResults.alike(it, now, here) } }
        if (alike != null) { Text(seen[0]!!.title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 23.sp), color = C.text); Text(alike, style = T.small, color = C.text2) }
        val rows = if (all || g.events.size < 7 && alike == null) g.events else g.events.filterIndexed { i, e -> i < (if (alike != null) 2 else 4) || there(e)?.clash != null || n.fault?.key == e.key || n.held?.key == e.key || looked(e) == Looked.Gone || part.startsWith(e.key) }
        rows.forEach { e -> key(e.key) {
            if (alike != null || e !== rows.first()) Rule()
            val s = shown(e); val mine = part.startsWith(e.key); val gone = looked(e) == Looked.Gone; val first = s?.let { EventResults.first(it, here) }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(PartShape).clickable(onClickLabel = if (mine) "Close" else "Open", role = Role.Button) { open(if (mine) part else e.key + "|") }.semantics { stateDescription = if (mine) "Open" else "Closed" }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    val day = first?.let { EventCard.name(it, now, here) }.orEmpty()
                    Text(if (alike != null) day else listOfNotNull(day.ifEmpty { null }, s?.let { EventResults.span(it, now, here).replaceFirstChar(Char::lowercase) }).joinToString(", "), style = T.bold, color = if (gone) C.text2 else C.text)
                    val under = listOfNotNull(e.last.title.takeIf { alike == null }?.let { s?.title ?: it }, if (e.gone) "Taken out" else if (gone) "Not in your calendar any more" else null).joinToString(". ")
                    if (under.isNotEmpty()) Text(under, style = T.small, color = C.text2)
                    if (!mine) there(e)?.clash?.let { Text(it, style = T.small, color = C.text2) }
                }
                Turn(mine)
            }
            if (mine) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { One(e, alone = false) } else if (n.fault?.key == e.key) Fault(e)
        } }
        if (rows.size < g.events.size) { Rule(); Box(Modifier.offset(x = (-8).dp)) { TextAction("Show all ${g.events.size}", C.text) { all = true } } }
        val live = g.events.filter { tappable(it) }
        if (live.size > 1 && n.held == null) {
            Rule(); val s = shown(live[0])!!; val alikes = live.map { shown(it)!!.remind }.distinct().size == 1; val into = live.map { shown(it)!!.calendar }.distinct().singleOrNull()
            PartRow((into?.ifEmpty { null } ?: "Your calendar") + if (alikes) EventResultWords.reminder(s.remind, s.allDay) else ", different reminders", "For all ${live.size}", part == "more", "Change the reminder") { open("more") }
            if (part == "more") Part { Reminders(s) { desk.change(g, live.map { it.key }, it) } }
        }
    }

    @Composable
    fun One(e: KeptEvent, alone: Boolean) {
        val ctx = LocalContext.current; val s = shown(e); val l = looked(e); val yes = tappable(e); val quiet = l == Looked.Gone || over(e)
        fun of(p: String) = e.key + "|" + p
        if (s == null) { Text(g.rows.first().content.lines().drop(1).firstOrNull { it.startsWith(e.last.title) } ?: e.last.title, style = T.bold, color = C.text); return }
        val ev = remember(s) { CalendarAdd.event(s.event(), here) }; val first = EventResults.first(s, here); val span = EventResults.span(s, now, here)
        val leaf: @Composable (Modifier) -> Unit = { m -> Leaf(first, now, here, m, quiet, if (yes) ({ pickDay(ctx, first) { change(e, EventChange(day = it)) } }) else null) }
        val words: @Composable (Modifier) -> Unit = { m -> Column(m, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val name = T.bold.copy(fontSize = 18.sp, lineHeight = 23.sp)
            if (yes) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(PartShape).clickable(role = Role.Button) { open(of("title")) }.semantics(mergeDescendants = true) { contentDescription = "Title, ${s.title}. Change" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.title, style = name, color = C.text, modifier = Modifier.weight(1f)); androidx.compose.material3.Icon(Ic.Edit, null, Modifier.size(iconSize(18)), tint = C.text2)
            } else Text(s.title.ifEmpty { "(no title)" }, style = name, color = if (quiet) C.text2 else C.text, modifier = Modifier.padding(top = 6.dp))
            if (yes) ValueButton(span, "$span. Change the time", part == of("time")) { open(of("time")) } else Text(span, style = T.bold, color = if (quiet) C.text2 else C.text)
            if (e.last.seen?.series == true) Text("Every day of the series", style = T.small, color = C.text2)
        } }
        if (bigText()) { leaf(Modifier.fillMaxWidth()); words(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { leaf(Modifier); words(Modifier.weight(1f)) }
        if (part == of("title")) Edit(s.title, "Title") { t -> open(of("title")); if (t.isNotBlank() && t != s.title) change(e, EventChange(title = t)) }
        if (part == of("time")) TimePart(ctx, 0, ev) { c -> change(e, c.copy(event = null)) }
        Notes(e, s)
        if (s.place.isNotEmpty() || yes) {
            Rule(); val way = s.place.isNotEmpty() && !quiet; val link = s.place.startsWith("http")
            val place: @Composable (Modifier) -> Unit = { m -> if (yes) Box(m.heightIn(min = 48.dp).focusRing(PartShape).clickable(role = Role.Button, onClickLabel = if (s.place.isEmpty()) null else "Change the place") { open(of("place")) }, contentAlignment = Alignment.CenterStart) { Text(s.place.ifEmpty { "Add a place" }, style = T.small.copy(fontWeight = T.bold.fontWeight), color = C.text) }
                else Box(m.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) { Text(s.place, style = T.small.copy(fontWeight = T.bold.fontWeight), color = if (quiet) C.text2 else C.text) } }
            val go: @Composable () -> Unit = { if (way) Box(Modifier.offset(x = 8.dp)) { TextAction(if (link) "Open link" else "Directions", C.accentText, if (link) "Open the link of the event" else "Directions to ${s.place}, opens your maps") { if (link) ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(s.place)), false) else directions(ctx, s.place) } } }
            if (bigText()) Column { place(Modifier.fillMaxWidth()); Box(Modifier.offset(x = (-16).dp)) { go() } } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { place(Modifier.weight(1f)); go() }
            if (part == of("place")) Edit(s.place, "Place") { t -> open(of("place")); if (t.trim() != s.place) change(e, EventChange(place = t)) }
        }
        val people = there(e)?.facts?.people.orEmpty()
        if (people.isNotEmpty()) { Rule(); Text(EventResultWords.people(people), style = T.small.copy(fontWeight = T.bold.fontWeight), color = C.text, modifier = Modifier.padding(vertical = 8.dp)) }
        if (n.held?.key == e.key) { Held(e, people.size); return }
        if (yes) {
            Rule()
            PartRow(s.calendar.ifEmpty { "Your calendar" } + EventResultWords.reminder(s.remind, s.allDay), "", part == of("more"), "Reminder and more") { open(of("more")) }
            if (part == of("more")) Part {
                Reminders(s) { change(e, it) }
                val before = EventResults.open(e); val private = s.title == EventCard.APPOINTMENT && s.notes.isEmpty()
                if (!private || before != null) SwitchRow("Private", private, if (private) "The kind and the reason stay out of your calendar" else "Calls it \"${EventCard.APPOINTMENT}\" in your calendar, without a note") { change(e, EventChange(private = it)) }
                if (s.notes.isNotEmpty()) Text(s.notes, style = T.small, color = C.text)
                Row(Modifier.offset(x = (-8).dp)) { TextAction("Open in calendar", C.text) { openInCalendar(ctx, e, there(e)?.o) } }
                if (!alone || !EventResults.fresh(g.rows.last(), now, here) || e.first.how.isNotEmpty()) Row(Modifier.offset(x = (-8).dp)) { TextAction("Take it out", C.accentText, "Take ${s.title} out of your calendar") { open(of("more")); desk.takeOut(g, e.key) } }
            }
        } else if (l == Looked.Gone && s.end > now && e.last.seen != null && !does.live && !(e.gone && undo())) OutlineButton("Add it again", Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = !n.saving) { desk.again(g, e) }
        else if (l is Looked.There && !does.live) { Rule(); Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Box(Modifier.offset(x = 8.dp)) { TextAction("Open in calendar") { openInCalendar(ctx, e, l.o) } } } }
        if (l == Looked.Blind && alone && !does.live) OutlineButton("Allow calendar", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { CalendarAccess.show(ctx, write = true) }
    }

    /** What to look at, each with an amber edge. */
    @Composable
    private fun Notes(e: KeptEvent, s: Seen) {
        val l = looked(e)
        Fault(e)
        if (l == Looked.Blind || l == Looked.Away) Look(EventResultWords.WRITTEN)
        if (l !is Looked.There) return
        val h = n.held?.takeIf { it.key == e.key }
        if (h != null) { val was = EventResults.was(h.was.seen, s, now, here); val of = h.was.facts?.guests ?: 0
            Look(EventResultWords.until(was, of)); return }
        val f = l.facts
        if (f != null && f.host.isNotEmpty()) Look("${CalendarAdd.flat(f.host, 60)} invited you. Only they can change it.")
        if (over(e)) return
        val moved = EventResultWords.changed(does.written[e.last.key] ?: e.last, l, now, here)
        if (moved != null) Look(moved)
        else e.says(does.written[e.last.key])?.let { w ->
            // The model stayed with its own time, and the person decides with one tap.
            Look(w.says)
            val to = w.better.mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() }
            if (to.isNotEmpty() && tappable(e)) Box(Modifier.offset(x = (-8).dp)) { TextAction("Make it ${to[0]}") { change(e, EventChange(start = to[0], end = to.getOrNull(1))) } }
        }
        l.clash?.let { Look(it) }
    }
    @Composable private fun Fault(e: KeptEvent) { n.fault?.takeIf { it.key == e.key }?.let { Look(it.said, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } }

    @Composable
    private fun Held(e: KeptEvent, people: Int) = Column(Modifier.padding(bottom = 8.dp)) { ButtonPair {
        OutlineButton("Leave it") { desk.leave(g) }
        PrimaryButton(if (people == 0) "Save" else "Save and tell $people", enabled = !n.saving) { desk.send(g) }
    } }

    @Composable
    private fun Edit(start: String, label: String, onDone: (String) -> Unit) { var t by remember { mutableStateOf(start) }; Write(start, label, label, { t = it }, saves = true) { onDone(t) } }

    @Composable
    private fun Reminders(s: Seen, set: (EventChange) -> Unit) {
        val ev = remember(s) { CalendarAdd.event(s.event(), here) }; Small("Reminder")
        val choices = if (s.allDay) listOf(EventCard.NONE, EventCard.EVENING) else listOf(EventCard.NONE, 15, 60, EventCard.EVENING)
        fun same(r: Int) = EventCard.minutes(r, ev) == s.remind
        Chips {
            if (s.remind != null && choices.none(::same)) Chip(EventCard.remind(s.remind, s.allDay), true) {}
            choices.forEach { r -> Chip(EventCard.remind(r, s.allDay), same(r)) { if (!same(r)) set(EventChange(reminder = r)) } }
        }
    }

    /** Whether Undo stands on the card: on the day of the act, while the calendar still has what Caboose wrote. */
    private fun undo(): Boolean = !does.live && does.undoes && EventResults.fresh(g.rows.last(), now, here) && g.events.none { e -> over(e) && !e.gone } && g.events.none { e -> !e.gone && looked(e) == Looked.Gone && g.events.size == 1 } &&
        g.events.none { e -> g.events.size == 1 && there(e)?.let { EventResultWords.changed(does.written[e.last.key] ?: e.last, it, now, here) } != null } && g.events.none { looked(it) == Looked.Blind }

    @Composable
    fun Foot() {
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(n.saving) { slow = false; if (n.saving) { delay(SLOW_MS); slow = true } }
        if (n.held != null) return
        if (does.folder.isNotEmpty() && !does.live) { Rule(); Box(Modifier.offset(x = (-8).dp)) { TextAction(does.folder, C.text, onClick = does.onFolder) } }
        val again = n.fault?.again; val undo = undo()
        if (!undo && again == null && !slow && !n.undoing && !does.live) { Spacer(Modifier.height(4.dp)); return }
        Rule()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (slow && !n.undoing) "Saving" else if (again != null) "" else EventResults.did(g, does.auto, now, here), style = T.small, color = C.text2, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            Box(Modifier.offset(x = 8.dp)) { when {
                n.undoing -> Box(Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Undoing"; disabled() }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    Text("Undoing", style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp), color = C.text3)
                }
                n.saving -> Spacer(Modifier.height(48.dp))
                again != null -> TextAction("Try again") { again() }
                !undo -> {}
                else -> { val many = !g.tapped && g.events.size > 1; TextAction(if (many) "Undo all" else "Undo", C.accentText, if (g.tapped) "Undo the last change" else if (many) "Undo all, take back what was done to your calendar" else "Undo, take back what was done to your calendar") { does.onUndo?.invoke(g) ?: desk.undo(g) } }
            } }
        }
    }

    private companion object { const val SLOW_MS = 1_000L }
}

private fun openInCalendar(ctx: Context, e: KeptEvent, o: Occurrence?) {
    val at = o?.begin ?: e.last.begin
    val i = if (o != null && o.event != 0L) Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, o.event)).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, o.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, o.end)
        else Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build(), at))
    ShareFiles.start(ctx, i, false)
}
