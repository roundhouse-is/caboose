package app.caboose.folders

import android.content.Context
import app.caboose.agent.AboutMe
import app.caboose.agent.TripBuild
import app.caboose.calendar.BringLines
import app.caboose.calendar.CalendarRead
import app.caboose.calendar.MomentCard
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The phone's side of the packing list: what [Packing] works from, read out of the trip, Your health, About me and what [PackSky] keeps. See docs/design/packing-list.md. */
object PackDesk {
    /** The packing list of a trip. [frame] is null while nothing is known of when and where. */
    class View(val folder: Folder, val data: PackData, val at: Packing.At, val sheet: Packing.Sheet, val frame: TripFrame?, private val terms: Map<Long, Long>, /** The ticket to show, see [TicketDesk]. */ val ticket: String?,
        /** Your health, or 0. */ val health: Long, internal val towns: List<PackSky.Town>, internal val near: List<PackSky.Town>, internal val asks: List<Pair<String, String>>) {
        val closed get() = folder.state != Folder.KEPT
        /** The mail that a line comes from, or null. */
        fun mail(l: Packing.Line): Long? = l.of.toLongOrNull()?.takeIf { l.key.startsWith(Packing.BRING) }?.let(terms::get)
    }

    private fun now(): Instant = TripBuild.now()

    /** The list of the trip [id], from what the phone has. Asks nobody. Null when it is gone or no trip. */
    suspend fun view(ctx: Context, id: Long, net: Packing.Net = Packing.Net.FINE, now: Instant = now()): View? = withContext(Dispatchers.Default) {
        val dao = FolderDesk.dao(ctx); val zone = ZoneId.systemDefault(); val today = now.atZone(zone).toLocalDate()
        val f = dao.one(id)?.takeIf { it.kind == Folder.TRIP && it.state in setOf(Folder.KEPT, Folder.CLOSED) } ?: return@withContext null
        val mails = dao.mailsOnce(id); val state = FolderState(mails, FolderPapers.counted(mails, dao.entriesOnce(id)), zone, cancels = FolderTold.of(f).cancels); val data = TripData.of(f.trip)
        val frame = frame(ctx, state, data, f.shown, today, zone)
        val terms = AgreementTerms.of(state.given, mails, zone, FolderTold.of(f).cancels); val trip = state.dayTrip
        val cards = trip?.let { MomentCard.all(it, terms) }.orEmpty().filter { !it.cancelled }
        val first = frame?.first?.takeIf { !frame.month }; val last = if (first == null) null else frame.last ?: first
        val dead = f.state != Folder.KEPT || dead(frame)

        val lines = terms.agreements.filter { !it.cancelled }.flatMap { a -> a.effective.filter { it.fact.topic == "bring" } + a.conflicts.filter { it.topic == "bring" }.flatMap { listOf(it.first, it.second) } }.distinctBy { it.entry.id }
        val known = PackSky.kept(ctx); val open = ArrayList<Pair<String, String>>()
        val brings = cards.filter { it.role != "end" && it.bring.isNotEmpty() }.flatMap { c -> one(c.bring, known.same, open).mapNotNull { text ->
            val l = lines.filter { it.fact.summary.trim() == text }.maxByOrNull { it.entry.at } ?: return@mapNotNull null
            Packing.Bring(l.entry.id, c.entryId, text, about(c), c.day, l.source.name.takeIf { it.isNotBlank() && !l.mine }?.let { if (l.source.paper) it else "${FolderTrip.whose(it)} mail" }.orEmpty())
        } }
        val tickets = trip?.let { TicketDesk.of(state, TicketKept.codes(ctx, id, state), it, frame, terms, now, today) } ?: TicketDesk.NONE
        val ways = cards.filter { it.legType in Leg.ways && it.day >= today && !it.closed }

        val towns = frame?.stops.orEmpty().filter { !it.cancelled }.map { s -> PackSky.Town(s.place, s.bookings.firstNotNullOfOrNull { b -> state.planEntries.firstOrNull { it.id == b }?.let { Leg.of(it) }?.takeIf { it.type == Leg.STAY }?.from?.address?.takeIf(String::isNotBlank) }.orEmpty()) }.distinctBy { it.name }
        val spots = towns.associateWith { PackSky.where(known, it) }; val days = frame?.let(Packing::days).orEmpty()
        val skies = spots.entries.associate { (t, w) -> t.name to (if (w == null) Packing.Sky(null) else PackSky.of(ctx, w).let { k -> Packing.Sky(w.lat != null, k?.at?.let(Instant::ofEpochMilli), k?.days.orEmpty().entries.associate { LocalDate.parse(it.key) to it.value }) }) }

        val health = dao.keptOnce().filter { it.kind == Folder.HEALTH }.firstNotNullOfOrNull { h -> FolderState(dao.mailsOnce(h.id), dao.entriesOnce(h.id), zone).takeIf { it.patient.isEmpty() }?.let { h.id to it } }
        val meds = health?.second?.health.orEmpty().filter { it.kind == "medicine" && it.sure && !it.gone }.map { Packing.Med(it.id, it.value.ifBlank { it.words }, if (it.value.isBlank()) "" else it.words, HealthOrders.parseInfo(it)) }
        val sheet = Packing.of(Packing.Input(today, first, last, data.pack, HealthOrders.region(),
            spots.values.mapNotNull { w -> w?.takeIf { it.code.isNotEmpty() }?.let { Packing.Land(it.code, it.land.ifEmpty { it.code }) } }, cards.any { it.legType == Leg.FLIGHT },
            cards.filter { it.legType == Leg.CAR && it.role == "start" }.map { Packing.Car(it.entryId, it.day) }, brings,
            ways.map { Packing.Way(it.way.ifEmpty { it.title }, it.legType == Leg.FLIGHT, tickets.on(it).isNotEmpty()) }, meds, HealthOrders.closed(health?.second?.health.orEmpty()), AppLock.shut(ctx),
            days, skies, net, WeatherTool.units(), zone, things(ctx)))
        View(f, data.pack, Packing.at(data.pack, first, last, today, dead), sheet, frame, lines.associate { it.entry.id to it.source.id }, ways.firstNotNullOfOrNull { tickets.on(it).firstOrNull()?.id },
            health?.first ?: 0, towns, towns.filter { Packing.near(days, it.name, today) }, open)
    }

    private suspend fun frame(ctx: Context, state: FolderState, data: TripData, line: String, today: LocalDate, zone: ZoneId): TripFrame? {
        val bare = state.frame(data, line, today); val a = bare?.first
        val events = if (data.calendar && a != null) CalendarRead.trip(ctx, a, bare.last ?: a, zone).events else emptyList()
        return if (events.isEmpty()) bare else state.frame(data, line, today, events)
    }
    private fun dead(f: TripFrame?) = f != null && f.stops.isNotEmpty() && f.stops.all { it.cancelled }
    private fun about(c: MomentCard.Card) = if (c.legType == Leg.CAR) "the car" else c.way.ifEmpty { c.company }.ifEmpty { c.title }
    private suspend fun things(ctx: Context): List<Packing.Thing> = if (Prefs.get(ctx).value.aboutOff) emptyList()
        else AppDb.get(ctx).dao().memoriesOnce().filter { AboutMe.packs(it) && !it.never }.sortedBy { it.id }.map { Packing.Thing("${it.id}", it.text, it.pinned) }

    /** [lines] once each. Two that nobody could compare both stay, unlike on a card with little room: a paper that is missing costs the trip. Those go to [open]. */
    private fun one(lines: List<String>, same: Map<String, Boolean>, open: MutableList<Pair<String, String>>): List<String> {
        val kept = ArrayList<String>()
        for (l in lines) {
            val said = kept.map { k -> same[BringLines.key(k, l)].also { if (it == null) open += k to l } }
            if (true !in said) kept += l
        }
        return kept
    }

    /** Finds out where the towns of [v] are, by the phone's own lookup, and which of its lines mean the same. True when the list has to be worked out again. */
    suspend fun find(ctx: Context, v: View): Boolean {
        val new = PackSky.places(ctx, v.towns, now())
        val said = v.asks.mapNotNull { (a, b) -> try { FolderDesk.sameBring(ctx, a, b) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }?.let { BringLines.key(a, b) to it } }.toMap()
        if (said.isNotEmpty()) PackSky.same(ctx, said)
        return new || said.isNotEmpty()
    }
    /** Asks for the forecast of the towns of [v] that it reaches. Only while the list is open. */
    suspend fun ask(ctx: Context, v: View): Packing.Net { val k = PackSky.kept(ctx); return PackSky.ask(ctx, v.near.mapNotNull { PackSky.where(k, it) }, now()) }

    /** The trips that are still to come, for the order day of a medicine. */
    suspend fun away(ctx: Context, today: LocalDate = now().atZone(ZoneId.systemDefault()).toLocalDate()): List<HealthOrders.Away> = away(FolderDesk.dao(ctx), today, ZoneId.systemDefault())
    suspend fun away(dao: FolderDao, today: LocalDate, zone: ZoneId): List<HealthOrders.Away> = withContext(Dispatchers.Default) {
        dao.keptOnce().filter { it.kind == Folder.TRIP }.mapNotNull { f -> away(f, FolderState(dao.mailsOnce(f.id), dao.entriesOnce(f.id), zone), today) }
    }
    fun away(f: Folder, s: FolderState, today: LocalDate): HealthOrders.Away? {
        if (f.kind != Folder.TRIP || f.state != Folder.KEPT) return null
        val t = s.frame(TripData.of(f.trip), f.shown, today)?.takeIf { !it.month && !dead(it) } ?: return null; val a = t.first ?: return null
        return if (a > today) HealthOrders.Away(a, t.last ?: a) else null
    }

    /** The trip that starts on [day] and the line for the notice of the evening before, or null when nothing is open or its list is not there. */
    suspend fun still(ctx: Context, day: LocalDate, now: Instant): Pair<Long, String>? = FolderDesk.dao(ctx).keptOnce().filter { it.kind == Folder.TRIP }.firstNotNullOfOrNull { f ->
        view(ctx, f.id, now = now)?.takeIf { v -> v.at == Packing.At.ABOVE && v.frame?.first == day }?.sheet?.still?.takeIf { it.isNotEmpty() }?.let { f.id to it }
    }
}
