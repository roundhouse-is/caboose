package app.caboose.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.TripData
import app.caboose.folders.TripFrame
import app.caboose.folders.TripStated
import app.caboose.folders.TripTown
import java.time.LocalDate

/** "Wed 23 to Sat 26 Dec", or what is missing. */
private fun days(a: LocalDate?, b: LocalDate?): String = if (a == null) "No days yet" else TripFrame.span(a, b ?: a, LocalDate.now())

/**
 * The frame on top of a trip: where, when and who, each with where it comes from. [onChange] opens What is right?, [onAnswer] takes the
 * person's yes or no to a booking outside the days they set. See "Each part of the frame" in docs/design/trip-folder.md.
 */
@Composable
internal fun TripFrameLine(frame: TripFrame, today: LocalDate, open: Boolean, receipts: List<Pair<String, String>>, onUndo: (String) -> Unit, onChange: () -> Unit, onAnswer: (app.caboose.folders.TripAsk, Boolean) -> Unit) {
    val held = frame.stops.filter { !it.cancelled }; val soon = frame.soon(today)
    val heard = listOfNotNull("Trip to ${frame.places.ifEmpty { "a place not known yet" }}", frame.heard.ifEmpty { null }, soon.ifEmpty { null }).joinToString(", ") + "." + frame.days.takeIf { it.isNotEmpty() }?.let { " $it." }.orEmpty()
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.clearAndSetSemantics { contentDescription = heard }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Stencil("Your trip", color = C.text2)
                // At the largest text each stop has a line of its own, so no name is broken.
                if (held.size > 1 && bigText()) held.forEach { Text(it.place, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text) }
                else Text(frame.places.ifEmpty { "Where to is not known yet" }, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                frame.stops.filter { it.cancelled }.forEach { TripCancelledStop(it) }
                if (frame.spoken.isNotEmpty()) {
                    if (bigText() && frame.first != frame.last && !frame.month) { Text(frame.first?.let(TripFrame::short).orEmpty() + " to", style = T.body, color = C.text); Text(frame.last?.let(TripFrame::short).orEmpty(), style = T.body, color = C.text) }
                    else Text(frame.spoken, style = T.body, color = C.text)
                } else Text("The days are not known yet", style = T.body, color = C.text)
                if (soon.isNotEmpty()) Text(soon.replaceFirstChar(Char::uppercase), style = T.body, color = C.text)
                if (frame.days.isNotEmpty()) Text(frame.days, style = T.small, color = C.text2)
            }
            if (frame.who.isNotEmpty()) Text(frame.whoLine, style = T.body, color = C.text)
            if (open) receipts.forEach { (key, words) ->
                Text(words, style = T.body, color = C.text, modifier = Told.padding(top = 4.dp))
                TextAction("Undo", C.accentText, "Undo: $words") { onUndo(key) }
            }
            frame.compare.forEach { c -> Text("Compare. ${c.words}", style = T.body, color = C.amberText, modifier = Modifier.padding(top = 4.dp)) }
            if (open) frame.asks.forEach { a ->
                Text(a.words, style = T.body, color = C.text, modifier = Modifier.padding(top = 4.dp))
                ButtonPair {
                    OutlineButton("No") { onAnswer(a, false) }
                    PrimaryButton("Yes") { onAnswer(a, true) }
                }
            }
            if (open) TextAction("Change", C.accentText, "Change the trip") { onChange() }
        }
    }
}

/** One stop as the sheet edits it. [key] is the stop of the bookings it was, blank for one of the person or the line. */
private data class Edit(val place: String, val from: String, val to: String, val source: String, val key: String = "", val touched: Boolean = false)

/** What is right?: the stops with their days, the days of the trip and who travels. What the person sets here stays. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripFrameSheet(frame: TripFrame, data: TripData, today: LocalDate, onClose: () -> Unit, onSave: (TripData) -> Unit) {
    val ctx = LocalContext.current
    val edits = remember { mutableStateListOf<Edit>().apply { addAll(frame.stops.filter { !it.cancelled }.map(::edit)) } }
    val dropped = remember { mutableStateListOf<String>().apply { addAll(data.dropped) } }
    var first by remember { mutableStateOf(data.from) }; var last by remember { mutableStateOf(data.to) }
    var who by remember { mutableStateOf(frame.who.joinToString(", ")) }
    var town by remember { mutableStateOf("") }; var townFrom by remember { mutableStateOf("") }; var townTo by remember { mutableStateOf("") }
    fun pick(now: String, fallback: LocalDate?, set: (String) -> Unit) {
        val d = app.caboose.folders.FolderCheck.date(now) ?: fallback ?: today
        DatePickerDialog(ctx, { _, y, m, x -> set(LocalDate.of(y, m + 1, x).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }
    fun save() {
        val named = edits.filter { it.key.isEmpty() || it.touched }.map { TripStated(it.place, it.from, it.to, if (it.source == TripStated.LINE && !it.touched) TripStated.LINE else TripStated.MINE) }
        val names = who.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val keepWho = if (names == frame.who && data.who.isEmpty()) emptyList() else names
        onSave(data.copy(stops = named, from = first, to = if (first.isEmpty()) "" else last.ifEmpty { first }, who = keepWho, dropped = (dropped + edits.filter { it.touched && it.key.isNotEmpty() }.map { it.key }).distinct()))
    }
    val big = bigText()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("What is right?", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Section("Stops")
            if (edits.isEmpty()) Text("No stop yet. Add the towns where you stay.", style = T.body, color = C.text)
            edits.forEachIndexed { i, e ->
                Panel(fill = C.bg) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(e.place, style = T.bold, color = C.text)
                    Text(days(app.caboose.folders.FolderCheck.date(e.from), app.caboose.folders.FolderCheck.date(e.to)), style = T.body, color = C.text)
                    Text(if (e.touched) TripFrame.SET else e.source.let { if (it == TripStated.LINE) TripFrame.LINE else if (it == TripStated.MINE) TripFrame.SET else it }, style = T.small, color = C.text2)
                    ButtonPair {
                        OutlineButton("First night", spoken = "First night in ${e.place}") { pick(e.from, frame.first) { d -> edits[i] = e.copy(from = d, to = e.to.takeIf { it > d }.orEmpty(), touched = true) } }
                        OutlineButton("Leaves on", spoken = "Day you leave ${e.place}") { pick(e.to, app.caboose.folders.FolderCheck.date(e.from)?.plusDays(1)) { d -> edits[i] = edits[i].copy(to = d, touched = true) } }
                    }
                    TextAction("Take out", C.accentText, "Take out ${e.place}") { edits.removeAt(i); if (e.key.isNotEmpty()) dropped += e.key }
                } }
            }
            Section("Add a stop")
            Field(town, "Town", label = "Town of the new stop") { town = it.replace("\n", " ") }
            if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(townFrom.ifEmpty { "First night" }.let { app.caboose.folders.FolderCheck.date(it)?.let(TripFrame::short) ?: it }, Modifier.fillMaxWidth(), spoken = "First night of the new stop") { pick(townFrom, frame.first) { townFrom = it } }
                OutlineButton(townTo.ifEmpty { "Leaves on" }.let { app.caboose.folders.FolderCheck.date(it)?.let(TripFrame::short) ?: it }, Modifier.fillMaxWidth(), spoken = "Day you leave the new stop") { pick(townTo, app.caboose.folders.FolderCheck.date(townFrom)?.plusDays(1)) { townTo = it } }
            } else ButtonPair {
                OutlineButton(townFrom.ifEmpty { "First night" }.let { app.caboose.folders.FolderCheck.date(it)?.let(TripFrame::short) ?: it }, spoken = "First night of the new stop") { pick(townFrom, frame.first) { townFrom = it } }
                OutlineButton(townTo.ifEmpty { "Leaves on" }.let { app.caboose.folders.FolderCheck.date(it)?.let(TripFrame::short) ?: it }, spoken = "Day you leave the new stop") { pick(townTo, app.caboose.folders.FolderCheck.date(townFrom)?.plusDays(1)) { townTo = it } }
            }
            OutlineButton("Add the stop", Modifier.fillMaxWidth(), enabled = town.isNotBlank()) {
                edits += Edit(town.trim(), townFrom, townTo.takeIf { it > townFrom }.orEmpty(), TripStated.MINE)
                town = ""; townFrom = ""; townTo = ""
            }
            Section("Days of the trip")
            Text(if (first.isEmpty()) "${frame.spoken.ifEmpty { "Not known yet" }}. ${frame.days}".trim() else "${days(app.caboose.folders.FolderCheck.date(first), app.caboose.folders.FolderCheck.date(last))}. ${TripFrame.SET}", style = T.body, color = C.text)
            if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("First day", Modifier.fillMaxWidth(), spoken = "First day of the trip") { pick(first, frame.first) { first = it; if (last < it) last = it } }
                OutlineButton("Last day", Modifier.fillMaxWidth(), spoken = "Last day of the trip") { pick(last, frame.last) { last = it; if (first.isEmpty()) first = frame.first?.toString() ?: it } }
            } else ButtonPair {
                OutlineButton("First day", spoken = "First day of the trip") { pick(first, frame.first) { first = it; if (last < it) last = it } }
                OutlineButton("Last day", spoken = "Last day of the trip") { pick(last, frame.last) { last = it; if (first.isEmpty()) first = frame.first?.toString() ?: it } }
            }
            if (first.isNotEmpty()) TextAction("Take the days from the bookings", C.accentText) { first = ""; last = "" }
            Section("Who travels")
            Field(who, "Names, with a comma between them", singleLine = false, label = "Who travels") { who = it.replace("\n", " ") }
            if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", Modifier.fillMaxWidth()) { save() }
                OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
            } else ButtonPair {
                PrimaryButton("Save") { save() }
                OutlineButton("Cancel", onClick = onClose)
            }
        }
    }
}

private fun edit(t: TripTown) = Edit(t.place, t.from?.toString().orEmpty(), t.to?.toString().orEmpty(),
    if (t.stated >= 0) (if (t.source == TripFrame.LINE) TripStated.LINE else TripStated.MINE) else t.source, if (t.stated >= 0) "" else t.key)

/** A struck line for a stop whose bookings are all cancelled. */
@Composable
internal fun TripCancelledStop(t: TripTown) = Text("${t.place}. All bookings here are cancelled", style = T.body, color = C.text2, textDecoration = TextDecoration.LineThrough)
