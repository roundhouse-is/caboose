package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.AboutDesk
import app.caboose.calendar.MomentCard
import app.caboose.data.Memory
import app.caboose.folders.*
import app.caboose.place.MapLinks
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** What a day of the trip page does with a plan. See docs/design/day-plan.md. */
class DayActs(/** Makes a plan of the day in the sheet of the message box, from the words of the person. Null where no model can. */ val make: ((LocalDate, String) -> Unit)?, val clear: (LocalDate) -> Unit, val folder: Long)

private fun minutes(d: TripStops.DayPlan, now: Instant): Int? = DayDesk.clock(d, now.atZone(ZoneId.systemDefault()))
private fun view(ctx: Context, u: String) = ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(u)), false)

private fun over(d: TripStops.DayPlan, now: Instant) = d.day < now.atZone(Zones.of(d.zone) ?: ZoneId.systemDefault()).toLocalDate()

/** What stands over the lines of a planned day: what no longer fits, or rain at a stop outside. */
@Composable
internal fun DayPlanNews(d: TripStops.DayPlan, now: Instant, acts: TripActs) {
    val day = acts.day; if (day == null || over(d, now)) return
    val at = minutes(d, now); val week = FolderTrip.on(d.day).substringBefore(' '); val held = remember(d) { DayMaker.held(d) }
    if (held.isNotEmpty()) {
        val broken = remember(d) { DayMaker.broken(d) }
        if (broken.isNotEmpty()) Panel(border = C.amber) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("The plan does not fit any more", style = T.bold, color = C.text)
            broken.forEach { (s, why) -> Text("${s.name}: ${why.replaceFirstChar(Char::lowercase)}", style = T.body, color = C.text) }
            if (day.make != null) OutlineButton("Plan it again", Modifier.fillMaxWidth(), spoken = "Plan $week again") { day.make.invoke(d.day, "") }
        } } else RainPart(d, at, acts, held.any { it.second.outside })
    }
}

/** What stands under the lines of a day: a long drive, and the way to a plan or out of one. */
@Composable
internal fun DayPlanPart(d: TripStops.DayPlan, now: Instant, acts: TripActs, town: String, stops: List<Stop>) {
    if (over(d, now)) return
    val ctx = LocalContext.current; val day = acts.day; val at = minutes(d, now); val week = FolderTrip.on(d.day).substringBefore(' '); val held = remember(d) { DayMaker.held(d) }
    val long = remember(d) { DayMaker.drives(d) }
    long.forEach { (to, n) -> Text("The drive to $to is about $n km, with no stop planned on it.", style = T.small, color = C.text2) }
    // Nothing is known of a range or of a free point, so the line only opens the maps app.
    if (long.isNotEmpty() && remember(d, stops) { DayMaker.electric(d, stops) }) TextAction("Charging points on the map", C.text, "Charging points on the map, in the maps app") { view(ctx, MapLinks.geo("EV charging station" + if (town.isEmpty()) "" else " $town")) }
    if (day == null) return
    if (held.isNotEmpty()) { TextAction("Clear the plan of $week", C.text2) { day.clear(d.day) }; return }
    if (day.make == null) return
    val gap = remember(d, at) { DayMaker.gap(DayMaker.frame(d, DayWish(), at), d.items.any { it.row != null }) }; if (gap.isEmpty()) return
    var asking by rememberSaveable("${d.day}") { mutableStateOf(false) }
    if (d.items.isNotEmpty()) Text(gap, style = T.small, color = C.text2)
    OutlineButton("Plan this day", Modifier.fillMaxWidth(), spoken = "Plan ${FolderTrip.on(d.day)}") { asking = true }
    if (asking) WishSheet(day.folder, d, { asking = false }) { w -> asking = false; day.make.invoke(d.day, w) }
}

@Composable
private fun RainPart(d: TripStops.DayPlan, at: Int?, acts: TripActs, outside: Boolean) {
    val ctx = LocalContext.current; var left by rememberSaveable("${d.day}") { mutableStateOf("") }; val spot = d.places.firstNotNullOfOrNull { it.first } ?: d.begin
    if (!outside || spot == null) return
    val wet by produceState<Pair<Set<Int>, String>?>(null, d.day, spot, at?.div(60)) { value = withContext(Dispatchers.IO) { DayDesk.wet(ctx, spot, d.zone, d.day) } to app.caboose.agent.TripBuild.now().atZone(ZoneId.systemDefault()).let { TripStops.clock(it.hour * 60 + it.minute) } }
    val r = remember(d, wet, at) { wet?.let { DayMaker.rain(d, it.first, at) } } ?: return; val key = "${r.stop.entry.id} ${r.hour}"; if (left == key) return
    Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Rain from ${TripStops.clock(r.hour * 60)} at ${r.stop.name}", style = T.bold, color = C.text)
        Text(if (r.times.isEmpty()) "No other time of the day keeps that stop dry." else "This way it stays dry: " + r.times.entries.sortedBy { it.value }.joinToString(", ") { (id, t) -> "${d.items.first { it.stop?.entry?.id == id }.name} about $t" } + ".", style = T.body, color = C.text)
        Text("As of ${wet!!.second}, data from MET Norway", style = T.small, color = C.text2)
        ButtonPair {
            OutlineButton("Leave it", spoken = "Leave the plan as it is") { left = key }
            if (r.times.isNotEmpty() && acts.plan != null) OutlineButton("Change the plan") { acts.plan.invoke("The plan is changed", r.times.mapNotNull { (id, t) -> d.items.firstNotNullOfOrNull { it.stop?.takeIf { s -> s.entry.id == id } }?.let { id to it.mark.copy(about = t) } }.toMap()) }
        }
    } }
}

/** What a plan goes by, one line each with where it comes from. */
private class Goes(val words: String, val from: String, val memory: Memory? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WishSheet(folder: Long, d: TripStops.DayPlan, onClose: () -> Unit, onMake: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val name = FolderTrip.on(d.day)
    var wish by rememberSaveable { mutableStateOf("") }; var today by rememberSaveable { mutableStateOf(listOf<String>()) }
    // The line that is changed, "+" for a new one.
    var changing by rememberSaveable { mutableStateOf<String?>(null) }; var words by rememberSaveable { mutableStateOf("") }; var again by remember { mutableIntStateOf(0) }
    var known by remember { mutableStateOf<List<Goes>?>(null) }
    LaunchedEffect(again, d.day) {
        val l = withContext(Dispatchers.IO) {
            val by = if (d.driven.any { it }) Goes("By car", "From your booking") else d.last?.let { Goes(it.label, "As you went last") } ?: Goes("On foot, and further by public transport", "Unless you say otherwise")
            listOf(by) + DayDesk.lines(ctx).map { Goes(DayDesk.words(it), "From About me", it) } + DayDesk.notes(ctx, folder).map { Goes(it, "Said for this trip") }
        }
        withContext(Dispatchers.Main) { known = l }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display("Plan ${name.substringBefore(' ')}", 28)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("What would you like to do?", style = T.bold, color = C.text); Text("You can leave this empty.", style = T.small, color = C.text2) }
            Field(wish, "Coast, a short walk, lunch somewhere nice", singleLine = false, label = "What would you like to do?") { wish = it }
            PrimaryButton("Make a plan", Modifier.fillMaxWidth()) { onMake((listOf(wish.trim()) + today).filter { it.isNotEmpty() }.joinToString(". ")) }
            Text("Caboose plans with this", style = T.bold, color = C.text, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
            Panel {
                val l = known.orEmpty() + today.map { Goes(it, "Only for this day") }
                l.forEachIndexed { i, g ->
                    if (i > 0) Rule()
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(g.words, style = T.body, color = C.text); Text(g.from, style = T.small, color = C.text2) }
                        TextAction("Change", C.accentText, "Change ${g.words}") { changing = g.words; words = if (i == 0) "" else g.words }
                    }
                }
            }
            val from = changing
            if (from == null) TextAction("Add something", C.accentText, "Add something that a plan goes by") { changing = "+"; words = "" }
            else Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (from == "+") "What should a plan go by?" else "Instead of \"$from\"", style = T.bold, color = C.text)
                Field(words, "No walks over 1 km", singleLine = false, label = "What a plan goes by") { words = it.replace("\n", " ") }
                val ready = words.isNotBlank(); val old = known.orEmpty().firstOrNull { it.words == from }?.memory
                fun done() { changing = null; words = "" }
                OutlineButton("Only for this day", Modifier.fillMaxWidth(), enabled = ready) { today = today - from + words.trim(); done() }
                OutlineButton("For this trip", Modifier.fillMaxWidth(), enabled = ready) { val t = words.trim(); today = today - from; done(); scope.launch { withContext(Dispatchers.IO) { FolderDesk.work(ctx).goesBy(folder, t, from) }; again++ } }
                OutlineButton("For every trip", Modifier.fillMaxWidth(), enabled = ready) { val t = words.trim(); today = today - from; done(); scope.launch { withContext(Dispatchers.IO) { DayDesk.always(ctx, old, t) }; again++ } }
                Text("For every trip, it is kept in About me.", style = T.small, color = C.text2)
                TextAction("Cancel", C.text2) { done() }
            } }
            OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

/** The plan of a day in a chat: a proposal with its sources, a plan that is used, or why there is none. */
@Composable
internal fun DayPlanCard(c: DayCard, live: Boolean, onTap: (String) -> Unit) {
    val ctx = LocalContext.current
    Panel(border = if (c.state == DayCard.OPEN && live && c.missing.isEmpty()) C.edge else C.line) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })
            if (c.missing.isNotEmpty()) {
                Text(c.why, style = T.body, color = C.text)
                if (c.missing == DayCard.SEARCH) OutlineButton("Web search", Modifier.fillMaxWidth(), spoken = "Open the settings of the web search") { Links.wanted.value = Place.Connections("search") }
                return@Column
            }
            if (c.changes.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { c.changes.forEach { Text(it, style = T.body, color = C.text) } }
            val small = c.state != DayCard.OPEN
            if (c.state == DayCard.NEWER) { Text("A newer plan took its place.", style = T.small, color = C.text2); return@Column }
            c.lines.forEach { x ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (x.way.isNotEmpty()) Text(x.way, style = T.small, color = C.text2)
                    Text("${x.time}  ${x.name}".trim() + if (x.booked) ", booked" else "", style = if (x.booked) T.body else T.bold, color = C.text)
                    if (!small) x.said.forEach { Text(parts(it), style = T.small, color = C.text) }
                    if (!small && x.url.isNotEmpty()) TextAction("Open its page", C.accentText, "Open the page of ${x.name}") { view(ctx, x.url) }
                }
            }
            if (c.sum.isNotEmpty()) Text(c.sum, style = T.body, color = C.text)
            c.notes.forEach { Text(it, style = T.small, color = C.text) }
            if (!small && c.left.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Left out", style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                c.left.forEach { Text("${it.name}: ${it.why.replaceFirstChar(Char::lowercase)}", style = T.small, color = C.text) }
            }
            when (c.state) {
                DayCard.USED -> { Text("On the day. Nothing is booked, and nothing rings.", style = T.small, color = C.text2); if (live) OutlineButton("Undo", spoken = "Undo, take the plan of ${c.named} back") { onTap(DayCard.BACK) } }
                DayCard.LEFT -> Text("Not used.", style = T.small, color = C.text2)
                DayCard.BACK -> Text("Taken back. The day is as it was before.", style = T.small, color = C.text2)
                DayCard.OPEN -> if (live) {
                    ButtonPair { OutlineButton("Not this", spoken = "Do not use this plan") { onTap(DayCard.LEFT) }; PrimaryButton("Use this plan") { onTap(DayCard.USED) } }
                    Text("Want it different? Write it below, for example \"start later\".", style = T.small, color = C.text2)
                }
            }
        }
    }
}

/** The first card while something planned comes before the next booking. [booked] opens the card of that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlannedNext(d: TripStops.DayPlan, x: TripStops.Item, town: String, acts: TripActs, booked: MomentCard.Card?, bookedCard: @Composable () -> Unit) {
    val ctx = LocalContext.current; val s = x.stop!!; var open by rememberSaveable { mutableStateOf(false) }
    Panel(border = C.edge) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Stencil("Next, planned", color = C.text)
        Text("about ${s.mark.about}", style = T.bold.copy(fontSize = if (bigText()) 30.sp else 34.sp, lineHeight = if (bigText()) 36.sp else 40.sp), color = C.text)
        Text(s.name, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
        x.way?.let { w -> Text("Leave about ${TripStops.clock((x.at / 60 - w.minutes).coerceAtLeast(0))}. ${w.words}.", style = T.body, color = C.text) }
        if (s.address.isNotEmpty()) Text(s.address, style = T.body, color = C.text)
        StopSource(s, d.day)
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Directions", evenButton(), spoken = "Directions to ${s.name}") { directions(ctx, TripStops.where(s, town), x.way?.by) }
            acts.takeOut?.let { out -> OutlineButton("Skip it", evenButton(), spoken = "Skip ${s.name}") { out(s.entry) } }
        }
    }
        if (booked != null) { Rule(); Column(Modifier.fillMaxWidth().opens("open the booking") { open = true }) {
            Text("Booked next", style = T.small, color = C.text2)
            Text(listOf(booked.time.orEmpty(), booked.title).filter { it.isNotBlank() }.joinToString("  "), style = T.bold, color = C.text)
        } }
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) { bookedCard() }
    }
}

/** The name of a site goes to the next line at a dot, not inside a word. */
private fun parts(s: String) = s.replace(Regex("(?<=\\p{L})\\.(?=\\p{L})"), ".\u200B")

/** When a planned place is open and who says so. Nothing for a stop that the person put there. */
@Composable
internal fun StopSource(s: PlannedStop, day: LocalDate) {
    if (!s.mark.made) return
    Text(parts(DayCard.hours(s.mark.hours, s.mark.site, day, s.mark.holiday)), style = T.small, color = C.text)
    if (s.mark.meal) Text(DayCard.MEAL, style = T.small, color = C.text2)
}
