package app.caboose.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.TripData
import app.caboose.folders.TripFrame
import app.caboose.folders.TripPhase
import app.caboose.folders.TripStated
import app.caboose.folders.TripTown
import java.time.LocalDate

/** "Wed 23 to Sat 26 Dec", or what is missing. */
private fun days(a: LocalDate?, b: LocalDate?): String = if (a == null) "No days yet" else TripFrame.span(a, b ?: a, LocalDate.now())

/**
 * The frame on top of a trip: where, when and who, each with where it comes from. [onChange] opens What is right?, [onAnswer] takes the
 * person's yes or no to a booking outside the days they set. [missed] says which calendars were not read. See "Each part of the frame" in docs/design/trip-folder.md.
 */
@Composable
internal fun TripFrameLine(frame: TripFrame, phase: TripPhase, open: Boolean, receipts: List<Pair<String, String>>, missed: List<String> = emptyList(), onUndo: (String) -> Unit, onChange: () -> Unit, onAnswer: (app.caboose.folders.TripAsk, Boolean) -> Unit) {
    val towns = frame.towns; val soon = listOf(phase.line, phase.where).filter { it.isNotEmpty() }.joinToString(". ")
    val heard = listOfNotNull("Trip to ${frame.places.ifEmpty { "a place not known yet" }}", frame.heard.ifEmpty { null }, soon.ifEmpty { null }?.replaceFirstChar(Char::lowercase)).joinToString(", ") + "." + frame.days.takeIf { it.isNotEmpty() }?.let { " $it." }.orEmpty()
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.clearAndSetSemantics { contentDescription = heard }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Stencil("Your trip", color = C.text2)
                // At the largest text each stop has a line of its own, so no name is broken.
                if (towns.size > 1 && bigText()) towns.forEach { Text(it, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text) }
                else Text(frame.places.ifEmpty { "Where to is not known yet" }, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                frame.stops.filter { it.cancelled }.forEach { TripCancelledStop(it) }
                if (frame.spoken.isNotEmpty()) {
                    if (bigText() && frame.first != frame.last && !frame.month) { Text(frame.first?.let(TripFrame::short).orEmpty() + " to", style = T.body, color = C.text); Text(frame.last?.let(TripFrame::short).orEmpty(), style = T.body, color = C.text) }
                    else Text(frame.spoken, style = T.body, color = C.text)
                } else Text("The days are not known yet", style = T.body, color = C.text)
                if (phase.line.isNotEmpty()) Text(phase.line, style = T.bold, color = C.text)
                if (phase.where.isNotEmpty()) Text(phase.where, style = T.body, color = C.text)
                if (frame.days.isNotEmpty() && !bookingSource(frame.days)) Text(nbsp(frame.days), style = T.small, color = C.text)
            }
            if (frame.who.isNotEmpty()) Text(frame.whoLine, style = T.body, color = C.text)
            if (open && receipts.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                receipts.forEach { (key, words) ->
                    // The note says what came in and from where once; the button names the stop it takes back.
                    val place = frame.stops.firstOrNull { it.key == key }?.place.orEmpty()
                    val label = if (place.isEmpty()) "Undo" else "Undo $place"
                    if (bigText()) {
                        Text(nbsp(words), style = T.body, color = C.text)
                        OutlineButton(label, Modifier.fillMaxWidth(), spoken = "Undo: $words") { onUndo(key) }
                    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(nbsp(words), style = T.body, color = C.text, modifier = Modifier.weight(1f))
                        OutlineButton(label, spoken = "Undo: $words") { onUndo(key) }
                    }
                }
            }
            frame.compare.forEach { c -> Text("Compare. ${c.words}", style = T.body, color = C.amberText, modifier = Modifier.padding(top = 4.dp)) }
            missed.forEach { Text(it, style = T.body, color = C.amberText, modifier = Modifier.padding(top = 4.dp)) }
            if (open) frame.asks.forEach { a ->
                Text(a.words, style = T.body, color = C.text, modifier = Modifier.padding(top = 4.dp))
                ButtonPair {
                    OutlineButton("No") { onAnswer(a, false) }
                    PrimaryButton("Yes") { onAnswer(a, true) }
                }
            }
            if (open) OutlineButton("Change the trip", Modifier.fillMaxWidth().padding(top = 8.dp)) { onChange() }
        }
    }
}

/** One stop as the sheet edits it. [key] is the stop of the bookings it was, blank for one of the person or the line. */
private data class Edit(val place: String, val from: String, val to: String, val source: String, val key: String = "", val touched: Boolean = false, val fault: String = "")

/** "Starts in 3 days" or "Starts tomorrow"; "Day 2 of 8" as it is. */

/** A day and its month stay on one line: "mail of 4 Dec" never breaks before "Dec". */
internal fun nbsp(s: String): String = s.replace(Regex("(\\d) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)"), "$1\u00A0$2")

/** True when the source of the frame's days is a booking whose own row already names it. */
private fun bookingSource(s: String) = s.contains(" mail of ") || s == "You added this"

/** "Arrive Wed 23 Dec", or [unset] while the day is not set. */
internal fun dayWords(word: String, unset: String, iso: String): String = app.caboose.folders.FolderCheck.date(iso)?.let { "$word ${TripFrame.short(it)}" } ?: unset

/** The leave day picked for an existing stop. One before arrive is refused and keeps [currentTo]. */
internal fun stopLeave(from: String, day: String, currentTo: String): Pair<String, String> =
    app.caboose.folders.TripKind.stopFault(from, day)?.let { currentTo to it } ?: (day to "")

/** Change the trip: the stops with their days, the days of the trip and who travels. What the person sets here stays. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripFrameSheet(frame: TripFrame, data: TripData, today: LocalDate, onClose: () -> Unit, onSave: (TripData) -> Unit) {
    val ctx = LocalContext.current
    val edits = remember { mutableStateListOf<Edit>().apply { addAll(frame.stops.filter { !it.cancelled }.map(::edit)) } }
    val dropped = remember { mutableStateListOf<String>().apply { addAll(data.dropped) } }
    var first by remember { mutableStateOf(data.from) }; var last by remember { mutableStateOf(data.to) }
    var who by remember { mutableStateOf(frame.who.joinToString(", ")) }
    var removing by remember { mutableStateOf(-1) }; var fault by remember { mutableStateOf("") }
    /** Why the last day was not taken: it lies before the first. */
    var daysFault by remember { mutableStateOf("") }
    var town by remember { mutableStateOf("") }; var townFrom by remember { mutableStateOf("") }; var townTo by remember { mutableStateOf("") }
    fun pick(now: String, fallback: LocalDate?, set: (String) -> Unit) {
        val d = app.caboose.folders.FolderCheck.date(now) ?: fallback ?: today
        DatePickerDialog(ctx, { _, y, m, x -> set(LocalDate.of(y, m + 1, x).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }
    /** The last day that the person picked. One before the first day is not taken: the field says so. */
    fun setLast(day: String) {
        val start = first.ifEmpty { frame.first?.takeIf { !frame.month }?.toString().orEmpty() }
        val problem = app.caboose.folders.TripKind.daysFault(start, day)
        if (problem != null) { daysFault = problem; return }
        daysFault = ""; last = day
        if (first.isEmpty()) first = frame.first?.toString()?.let { minOf(it, day) } ?: day
    }
    fun save() {
        val named = edits.filter { it.key.isEmpty() || it.touched }.map {
            val to = if (app.caboose.folders.TripKind.stopFault(it.from, it.to) != null) it.from else it.to
            TripStated(it.place, it.from, to, if (it.source == TripStated.LINE && !it.touched) TripStated.LINE else TripStated.MINE)
        }
        val names = who.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val keepWho = if (names == frame.who && data.who.isEmpty()) emptyList() else names
        onSave(data.copy(stops = named, from = first, to = if (first.isEmpty()) "" else last.ifEmpty { first }.let { if (it < first) first else it }, who = keepWho, dropped = (dropped + edits.filter { it.touched && it.key.isNotEmpty() }.map { it.key }).distinct()))
    }
    val big = bigText()
    if (removing in edits.indices) AlertDialog(onDismissRequest = { removing = -1 }, containerColor = C.surface, title = { Text("Remove ${edits[removing].place}?", style = T.bold, color = C.text) },
        text = { Text("The stop goes out of the trip when you save. Cancel keeps all of it as it was.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Remove", C.accentText) { val e = edits.removeAt(removing); removing = -1; if (e.key.isNotEmpty()) dropped += e.key } },
        dismissButton = { TextAction("Keep it", C.text2) { removing = -1 } })
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        // Save and Cancel stay at the bottom, so at the largest text they are on screen while the stops scroll.
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Change the trip", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Section("Stops")
            if (edits.isEmpty()) Text("No stop yet. Add the towns where you stay.", style = T.body, color = C.text)
            edits.forEachIndexed { i, e ->
                Panel(fill = C.bg) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(e.place, style = T.bold, color = C.text)
                    Text(days(app.caboose.folders.FolderCheck.date(e.from), app.caboose.folders.FolderCheck.date(e.to)), style = T.body, color = C.text)
                    Text(nbsp(if (e.touched) TripFrame.SET else e.source.let { if (it == TripStated.LINE) TripFrame.LINE else if (it == TripStated.MINE) TripFrame.SET else it }), style = T.small, color = C.text)
                    ButtonPair(keepOrder = true) {
                        OutlineButton(dayWords("Arrive", "Set arrival", e.from), spoken = "Day you arrive in ${e.place}") { pick(e.from, frame.first) { d -> edits[i].let { cur -> edits[i] = cur.copy(from = d, to = cur.to.takeIf { it > d }.orEmpty(), touched = true, fault = "") } } }
                        OutlineButton(dayWords("Leave", "Set leave", e.to), spoken = "Day you leave ${e.place}") { pick(e.to, app.caboose.folders.FolderCheck.date(e.from)?.plusDays(1)) { d ->
                            val cur = edits[i]
                            val (to, problem) = stopLeave(cur.from, d, cur.to)
                            edits[i] = cur.copy(to = to, touched = cur.touched || problem.isEmpty(), fault = problem)
                        } }
                    }
                    if (e.fault.isNotEmpty()) Text(e.fault, style = T.body, color = C.accentText, modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
                    TextAction("Remove", C.accentText, "Remove ${e.place}") { removing = i }
                } }
            }
            Section("Add a stop")
            Field(town, "Town", label = "Town of the new stop") { town = it.replace("\n", " ") }
            val leaveAt = app.caboose.folders.FolderCheck.date(townFrom) ?: frame.first
            val arrive = { pick(townFrom, frame.first) { d -> townFrom = d; fault = ""; if (townTo.isNotEmpty() && townTo < d) townTo = "" } }
            val leave = { pick(townTo, leaveAt) { d -> townTo = d; fault = "" } }
            ButtonPair(keepOrder = true) {
                OutlineButton(dayWords("Arrive", "Set arrival", townFrom), spoken = "Day you arrive at the new stop") { arrive() }
                OutlineButton(dayWords("Leave", "Set leave", townTo), spoken = "Day you leave the new stop") { leave() }
            }
            if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.accentText, modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
            OutlineButton("Add", Modifier.fillMaxWidth(), enabled = town.isNotBlank(), spoken = "Add the stop") {
                val problem = app.caboose.folders.TripKind.stopFault(townFrom.ifEmpty { frame.first?.toString().orEmpty() }, townTo)
                if (problem != null) fault = problem else {
                    edits += Edit(town.trim(), townFrom, townTo.takeIf { it > townFrom }.orEmpty(), TripStated.MINE)
                    town = ""; townFrom = ""; townTo = ""; fault = ""
                }
            }
            Section("Days of the trip")
            // The days the frame already knows show on their buttons; a month alone is not a day.
            val shownFirst = first.ifEmpty { frame.first?.takeIf { !frame.month }?.toString().orEmpty() }
            val shownLast = last.ifEmpty { frame.last?.takeIf { !frame.month }?.toString().orEmpty() }
            Text(nbsp(if (first.isEmpty()) "${frame.spoken.ifEmpty { "Not known yet" }}. ${frame.days}".trim() else "${days(app.caboose.folders.FolderCheck.date(first), app.caboose.folders.FolderCheck.date(last))}. ${TripFrame.SET}"), style = T.body, color = C.text)
            ButtonPair(keepOrder = true) {
                OutlineButton(dayWords("First day", "Set the first day", shownFirst), spoken = "First day of the trip") { pick(first, frame.first) { first = it; daysFault = ""; if (last < it) last = it } }
                OutlineButton(dayWords("Last day", "Set the last day", shownLast), spoken = "Last day of the trip") { pick(last, frame.last) { setLast(it) } }
            }
            if (daysFault.isNotEmpty()) Text(daysFault, style = T.body, color = C.accentText, modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
            if (first.isNotEmpty()) TextAction("Take the days from the bookings", C.accentText) { first = ""; last = ""; daysFault = "" }
            Section("Who travels")
            Field(who, "Names, with a comma between them", singleLine = false, label = "Who travels") { who = it.replace("\n", " ") }
            }
            Rule()
            Box(Modifier.padding(16.dp)) {
                if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Save", Modifier.fillMaxWidth()) { save() }
                    OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                } else ButtonPair {
                    OutlineButton("Cancel", onClick = onClose)
                    PrimaryButton("Save") { save() }
                }
            }
        }
    }
}

private fun edit(t: TripTown) = Edit(t.place, t.from?.toString().orEmpty(), t.to?.toString().orEmpty(),
    if (t.stated >= 0) (if (t.source == TripFrame.LINE) TripStated.LINE else TripStated.MINE) else t.source, if (t.stated >= 0) "" else t.key)

/** A struck line for a stop whose bookings are all cancelled. */
@Composable
internal fun TripCancelledStop(t: TripTown) = Text("${t.place}. All bookings here are cancelled", style = T.body, color = C.text2, textDecoration = TextDecoration.LineThrough)

/**
 * The card on top of a trip after the first look, only for a part still open: When? with the days and Not sure yet, or once after Not
 * sure yet the days a booking gave, with Keep these and Change. See "The steps" in docs/design/trip-folder.md.
 */
@Composable
internal fun TripSetupCard(card: app.caboose.folders.TripSetup.Card, frame: TripFrame?, today: LocalDate, onDays: (String, String) -> Unit, onUnsure: () -> Unit, onKeep: () -> Unit, onChange: () -> Unit) {
    val ctx = LocalContext.current
    // A day range: the first day, then the last one from the day after it.
    fun range() {
        val start = frame?.first ?: today
        DatePickerDialog(ctx, { _, y, m, d ->
            val a = LocalDate.of(y, m + 1, d)
            DatePickerDialog(ctx, { _, y2, m2, d2 -> onDays(a.toString(), maxOf(a, LocalDate.of(y2, m2 + 1, d2)).toString()) }, a.year, a.monthValue - 1, a.dayOfMonth)
                .apply { datePicker.minDate = a.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(); setTitle("Last day") }.show()
        }, start.year, start.monthValue - 1, start.dayOfMonth).apply { setTitle("First day") }.show()
    }
    Panel(border = C.amber) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (card) {
                app.caboose.folders.TripSetup.Card.When -> {
                    Text("When?", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                    Text(if (frame?.month == true) "${frame.spoken}. Which days?" else "No booking gives the days yet.", style = T.body, color = C.text)
                    PrimaryButton("Pick the days", Modifier.fillMaxWidth()) { range() }
                    OutlineButton("Not sure yet", Modifier.fillMaxWidth()) { onUnsure() }
                }
                is app.caboose.folders.TripSetup.Card.Known -> {
                    Text(nbsp(card.words), style = T.body, color = C.text)
                    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Keep these", Modifier.fillMaxWidth()) { onKeep() }
                        OutlineButton("Change", Modifier.fillMaxWidth(), spoken = "Change the days") { onChange() }
                    } else ButtonPair {
                        OutlineButton("Change", spoken = "Change the days") { onChange() }
                        PrimaryButton("Keep these") { onKeep() }
                    }
                }
            }
        }
    }
}
