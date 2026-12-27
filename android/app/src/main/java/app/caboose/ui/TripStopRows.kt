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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import app.caboose.place.MapLinks
import app.caboose.share.ShareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The planned stops of a folder, with what the phone knows of the places of its days. */
internal class DayStops(val stops: List<PlannedStop> = emptyList(), private val trip: FolderTrip? = null, private val towns: Map<LocalDate, String> = emptyMap(), private val known: Leave.Known = Leave.Known()) {
    val days: Set<LocalDate> = stops.mapTo(HashSet()) { it.day }
    val booked: List<Stop> = trip?.stops.orEmpty()
    fun town(day: LocalDate) = towns[day].orEmpty()
    /** The days that a stop of [day] can move to: those of the trip and its own. */
    fun span(day: LocalDate): ClosedRange<LocalDate> = (towns.keys + trip?.days.orEmpty().map { it.day } + day).let { it.min()..it.max() }
    fun day(day: LocalDate, rows: List<TripRow>) = TripStops.day(day, rows, stops, trip, known, town(day))
}

/** Looks the places of the planned days up on the phone, and the town of each other day, which is enough for its sunset. */
@Composable
internal fun rememberDayStops(entries: List<FolderEntry>, trip: FolderTrip?, plan: TripPlan?, today: LocalDate): DayStops {
    val ctx = LocalContext.current; val stops = remember(entries) { TripStops.of(entries) }
    val towns = remember(plan) { plan?.sections.orEmpty().flatMap { s -> s.days.map { it.day to s.stop.place } }.toMap() }
    val asked = remember(stops, trip, towns) {
        // A day with the car is looked up too: only then a long drive is seen.
        val days = (stops.map { it.day } + trip?.days.orEmpty().filter { d -> d.day >= today && trip!!.stops.any { it.leg.type == Leg.CAR && !it.leg.cancelled && d.day >= it.day && d.day <= (it.endDay ?: it.day) } }.map { it.day }).distinct().sortedBy { it < today }
        (days.flatMap { d -> TripStops.addresses(d, trip?.days?.firstOrNull { it.day == d }?.rows.orEmpty(), stops, trip, towns[d].orEmpty()) } + towns.filterKeys { it >= today }.values).filter { it.isNotBlank() }.distinct()
    }
    val news by LeaveDesk.news.collectAsState()
    val tried = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<String>() }
    val known by produceState(Leave.Known(), asked, news) {
        // What the phone keeps no more is still known to this page.
        withContext(Dispatchers.IO) { LeaveDesk.locate(ctx, asked, tried) { k -> value = k.copy(spots = value.spots + k.spots, zones = value.zones + k.zones) } }
    }
    return remember(stops, trip, towns, known) { DayStops(stops, trip, towns, known) }
}

/** A day of the trip: its bookings, and among them what the person plans, with the ways between and what goes to the maps app. */
@Composable
internal fun TripDayPart(d: TripStops.DayPlan, now: Instant, acts: TripActs, planned: DayStops, booked: @Composable (TripRow) -> Unit) {
    val ctx = LocalContext.current; val phone = ZoneId.systemDefault()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val over = now > d.day.plusDays(1).atStartOfDay(Zones.of(d.zone) ?: phone).toInstant()
        TripDayHead(d.day, acts, if (over) "" else d.sunset()?.let { TripStops.clock(it.toSecondOfDay() / 60) }.orEmpty())
        DayPlanNews(d, now, acts)
        Panel {
            if (d.items.isEmpty()) Text("Nothing planned", style = T.body, color = C.text, modifier = Modifier.padding(14.dp))
            d.items.forEachIndexed { i, x ->
                if (i > 0) Rule()
                x.way?.let { Text(it.words, style = T.small, color = C.text, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) }
                val s = x.stop
                if (d.planned) Text(if (s == null) "Booked" else "Planned", style = T.small, color = C.text2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp))
                if (s == null) booked(x.row!!) else PlannedRow(d, s, d.past(x, now, phone), acts, planned)
            }
        }
        DayPlanPart(d, now, acts, planned.town(d.day), planned.booked)
        val app = remember { Intent(Intent.ACTION_VIEW, Uri.parse(MapLinks.geo("a"))).setPackage(MapLinks.GOOGLE).resolveActivity(ctx.packageManager) != null }
        val routes = if (over) emptyList() else d.routes(now, phone, MapLinks.most(app), planned.town(d.day))
        routes.forEach { r -> OutlineButton(r.label(routes.size == 1), Modifier.fillMaxWidth(), spoken = "${r.label(routes.size == 1)}, ${FolderTrip.on(d.day)}") { route(ctx, r) } }
    }
}

@Composable
private fun PlannedRow(d: TripStops.DayPlan, s: PlannedStop, past: Boolean, acts: TripActs, planned: DayStops) {
    val ctx = LocalContext.current; val id = s.entry.id; var changing by rememberSaveable(id) { mutableStateOf(false) }
    val ink = if (past) C.text2 else C.text
    val edits = acts.open && acts.change != null
    Column(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = if (past && !edits) 14.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (s.about != null) Text("about ${s.mark.about}", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = ink)
                Text(s.name, style = T.bold, color = ink)
                if (s.address.isNotEmpty()) Text(s.address, style = T.body, color = ink)
                if (!past) StopSource(s, d.day)
            }
            if (!past || edits) FlowRow(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!past) TextAction("Directions", C.accentText, "Directions to ${s.name}") { directions(ctx, TripStops.where(s, planned.town(d.day)), null) }
                if (edits) TextAction("Edit", C.text, "Edit ${s.name}") { changing = true }
            }
    }
    // Its place among the others and Take it out, each done at once and with Undo.
    val more = if (!changing) emptyList() else buildList {
        val plan = acts.plan
        if (plan != null) for (later in listOf(false, true)) d.step(id, later).takeIf { it.isNotEmpty() }?.let { to ->
            val low = to.replaceFirstChar(Char::lowercase); add("${if (later) "Later" else "Earlier"}: $low" to { plan("${s.name}: $low", d.moved(id, later)) })
        }
        acts.takeOut?.let { out -> add("Take it out" to { out(s.entry) }) }
    }
    if (changing) StopSheet(s, planned.span(s.day), more, { changing = false }) { name, address, day, about ->
        changing = false
        val new = TripStops.changed(s, name, address, day, about, d.items.first { it.stop?.entry?.id == id }.at)
        TripStops.said(s, new).takeIf { it.isNotEmpty() }?.let { acts.change?.invoke(it, new) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopSheet(s: PlannedStop, days: ClosedRange<LocalDate>, more: List<Pair<String, () -> Unit>>, onClose: () -> Unit, onSave: (String, String, LocalDate, String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display("Change the place", 28)
            StopForm(s, s.day, days, onSave = onSave)
            more.forEach { (word, run) -> OutlineButton(word, Modifier.fillMaxWidth()) { onClose(); run() } }
            OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

/** Opens the maps app with the stops of [r], or copies its places where there is none. */
private fun route(ctx: Context, r: TripStops.Route) {
    if (!ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(MapLinks.route(r.places, r.from, r.by))), false)) copyText(ctx, r.places.joinToString("\n"))
}
