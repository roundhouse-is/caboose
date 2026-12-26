package app.caboose.folders

import android.content.Context
import app.caboose.agent.AboutDesk
import app.caboose.agent.AboutMe
import app.caboose.agent.Builtins
import app.caboose.agent.Insights
import app.caboose.agent.SearchRefused
import app.caboose.agent.WebSearch
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.net.Told
import app.caboose.place.Spot as Point
import app.caboose.weather.Met
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** The phone's side of the plan of a day: what is known of the day, the look-ups for [DayFinder], and what is kept in the folder. See docs/design/day-plan.md. */
object DayDesk {
    /** A day of a trip as the page shows it. */
    class Held(val folder: Folder, val plan: TripStops.DayPlan, val town: String, val known: Leave.Known, val stops: List<PlannedStop>, val notes: List<String>, /** What is booked on the day, for [DayFinder]. */ val booked: List<PlaceAlike.Booking>) {
        fun spot(s: PlannedStop) = known.spots[TripStops.where(s, town)]
        /** The stops of a plan that Caboose made, and is in use. */
        val made get() = stops.filter { it.mark.made }
    }

    internal var web: (Context, FolderWork, suspend (String) -> Unit) -> DayFinder.Web = { ctx, w, says -> Phone(ctx, w, says) }
    private class Phone(private val ctx: Context, w: FolderWork, private val says: suspend (String) -> Unit) : DayFinder.Web, RentalBranch.Web by RentalDesk.web(ctx, w) {
        private val decide = app.caboose.net.Decide.of(Prefs.get(ctx).value)
        // Wikipedia alone knows no opening hours and few places, and would look like an answer of the web search.
        override suspend fun search(q: String) = answered(WebSearch.hits(q))
        override suspend fun sure(question: String, state: kotlinx.serialization.json.JsonObject) = (decide.score(question, state, FolderDesk.WAIT_MS, "background") as? app.caboose.net.Scored.Of)?.p()
        override suspend fun listings(q: String) = named(q, app.caboose.place.Position.listings(ctx, q))
        override suspend fun progress(line: String) = says(line)
    }

    /** The hits of the web search. Throws where it was refused and only Wikipedia answered. */
    internal fun answered(l: List<Builtins.Hit>): List<RentalBranch.Hit> = if (l.isNotEmpty() && l.all { it.wikipediaOnly }) throw SearchRefused() else l.map { RentalBranch.Hit(it.url, it.title) }

    private val house = Regex("\\d+\\s*\\p{L}?([-/ ].*)?")
    /**
     * The phone answers "Marienkirche, Kornmark" with the house at which the church stands, and calls it by its number. It answers with the town
     * where it knows no such place. So a house to a question without a number is the place that was asked for.
     */
    internal fun named(q: String, l: List<RentalBranch.Listing>) = l.mapIndexed { i, x -> if (i == 0 && house.matches(x.name) && q.none(Char::isDigit)) RentalBranch.Listing(q.substringBeforeLast(","), x.address, x.lat, x.lon) else x }

    /** The days of the trip in the folder [id]. */
    suspend fun days(w: FolderWork, id: Long): List<LocalDate> {
        val f = w.dao.one(id) ?: return emptyList(); val state = w.whole(id)?.state ?: return emptyList(); val data = TripData.of(f.trip)
        val frame = state.frame(data, f.shown, LocalDate.now()) ; val plan = frame?.let { TripPlan.of(it, state.dayTrip?.booked().orEmpty(), data.hidden).takeIf { p -> p.sections.isNotEmpty() } ?: TripPlan.bare(it) }
        return (plan?.sections.orEmpty().flatMap { s -> s.days.map { it.day } } + state.dayTrip?.days.orEmpty().map { it.day }).distinct().sorted()
    }
    /** The day that [arg] of a call means: "2027-04-13", or the name of a weekday, which is the next one of the trip. */
    fun day(arg: String, days: List<LocalDate>, today: LocalDate): LocalDate? = FolderCheck.date(arg.trim())?.takeIf { it in days }
        ?: arg.lowercase().split(Regex("[^\\p{L}]+")).firstNotNullOfOrNull { w -> if (w.length < 4) null else if (w == "today") today else if (w == "tomorrow") today.plusDays(1) else OpenHours.weekday(w)?.let { n -> days.firstOrNull { it >= today && it.dayOfWeek.value == n } } }?.takeIf { it in days }

    /** The day [day] of the folder [id], with the places of its addresses. Null when the folder is gone. */
    suspend fun read(ctx: Context, w: FolderWork, id: Long, day: LocalDate): Held? {
        val f = w.dao.one(id) ?: return null; val all = w.dao.entriesOnce(id); val whole = w.whole(id) ?: return null; val state = whole.state; val trip = state.dayTrip
        val today = app.caboose.agent.TripBuild.now().atZone(ZoneId.systemDefault()).toLocalDate(); val data = TripData.of(f.trip)
        val frame = state.frame(data, f.shown, today); val plan = frame?.let { TripPlan.of(it, trip?.booked().orEmpty(), data.hidden).takeIf { p -> p.sections.isNotEmpty() } ?: TripPlan.bare(it) }
        val town = plan?.section(day)?.stop?.place.orEmpty(); val rows = trip?.days?.firstOrNull { it.day == day }?.rows.orEmpty(); val stops = TripStops.of(all)
        var known = LeaveDesk.known(ctx); LeaveDesk.locate(ctx, TripStops.addresses(day, rows, stops, trip, town), HashSet()) { known = it }
        val booked = rows.map { TripStops.booking(it.stop.leg, it.stop.entry.words, known) }
        return Held(f, TripStops.day(day, rows, stops, trip, known, town), town, known, stops.filter { s -> s.day == day && rows.none { TripStops.same(s, it.stop.leg, it.stop.entry.words, known, town) } }, said(all), booked)
    }

    private fun said(all: List<FolderEntry>) = all.filter { it.said && it.current && it.kind != "step" }.sortedByDescending { it.at }.take(4).map { it.words }
    /** What the person said for the trip in the folder [id], for the sheet. */
    suspend fun notes(ctx: Context, id: Long): List<String> = said(FolderDesk.dao(ctx).entriesOnce(id))

    /** Lines of About me that a day of a trip can go by: what counts always, and of the rest what is about travel and food. Never what the person turned down. The person's own words come first, and of what Caboose counted only when they take their trains. */
    fun goesBy(all: List<Memory>): List<Memory> = all.filter { !it.never && !AboutMe.packs(it) && (it.source != Insights.FOUND || Insights.kind(it.key) == Insights.TIME) && (it.pinned || AboutMe.topic(it.topic) in setOf("travel", "food")) }.sortedWith(compareBy<Memory> { it.source == Insights.FOUND }.thenByDescending { it.pinned }.thenByDescending { it.createdAt }).take(20)
    suspend fun lines(ctx: Context): List<Memory> = if (Prefs.get(ctx).value.aboutOff) emptyList() else goesBy(AppDb.get(ctx).dao().memoriesOnce())
    fun words(m: Memory): String = AboutMe.atEnd(AboutMe.words(m))
    private suspend fun about(ctx: Context) = lines(ctx).map { AboutMe.topic(it.topic) to words(it) }
    /** Keeps [text] in About me for every trip, in place of [old]. */
    suspend fun always(ctx: Context, old: Memory?, text: String) {
        val desk = AboutDesk(ctx); if (old != null) { desk.change(old, text, old.topic); return }
        val dao = AppDb.get(ctx).dao(); desk.add(text); dao.memoriesOnce().firstOrNull { !it.never && AboutMe.flat(it.text) == AboutMe.flat(text) && it.topic.isEmpty() }?.let { desk.change(it, it.text, "travel") }
    }

    /**
     * What counts for a kitchen: food in About me, and the diagnoses of Your health, also while it is locked. They go to the model that picks
     * among the places of a page and nowhere else: not on the screen, not in a search, not into the chat.
     */
    private suspend fun food(ctx: Context, about: List<Pair<String, String>>): List<String> {
        val ill = DoctorTool.healthFolders(ctx).flatMap { f -> FolderDesk.dao(ctx).entriesOnce(f.id).filter { it.kind == "diagnosis" && !it.gone && it.replacedBy == null }.map { it.words.ifBlank { it.value } } }
        return about.filter { it.first == "food" }.map { it.second } + ill.distinct().take(12)
    }

    private fun here(): ZonedDateTime = app.caboose.agent.TripBuild.now().atZone(ZoneId.systemDefault())
    /** The minutes of the day [d] at [now], or null for another day. */
    fun clock(d: TripStops.DayPlan, now: ZonedDateTime): Int? = now.withZoneSameInstant(Zones.of(d.zone) ?: now.zone).let { n -> if (n.toLocalDate() == d.day) n.hour * 60 + n.minute else null }

    /** The hours of rain on [day] where it is spent. Empty when nobody can say: too far off, no connection. Only for a page or a plan that the person looks at. */
    suspend fun wet(ctx: Context, p: Point, clocks: String, day: LocalDate, now: ZonedDateTime = here()): Set<Int> {
        val zone = Zones.of(clocks) ?: now.zone; if (ChronoUnit.DAYS.between(now.withZoneSameInstant(zone).toLocalDate(), day) !in 0..2) return emptySet()
        return try { Met.wet(WeatherTool.raw(ctx, p.lat, p.lon), day, zone) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptySet() }
    }

    /**
     * Makes a plan of [day] from the [words] of the person, or changes the one that is there: the [open] card of the chat, or the plan in use.
     * A plan that does not pass [DayMaker.faults] is not shown.
     */
    suspend fun make(ctx: Context, w: FolderWork, id: Long, day: LocalDate, words: String, open: DayCard?, /** What the person asked for in this chat for a plan of this day that is gone. */ before: String = "", says: suspend (String) -> Unit = {}): DayCard? {
        says("Looking at the day"); val h = read(ctx, w, id, day) ?: return null; val about = about(ctx); val now = here()
        val today = now.toLocalDate(); val used = open == null && h.made.isNotEmpty()
        val car = h.plan.driven.any { it }
        val d = DayFinder.Day(day, h.town, h.known.spots[h.town] ?: h.plan.begin, if (car) 80_000.0 else 25_000.0, about.map { it.second } + h.notes, food(ctx, about), today, h.booked)
        val had = if (open != null) open.stops.map { open.pool[it.place] }.filterNot { d.has(it.name, it.address, it.spot) } else DayCard.places(h.stops) { h.spot(it) }
        val rest = open?.pool.orEmpty().filter { p -> had.none { it.name == p.name } && !d.has(p.name, p.address, p.spot) }
        val plan = open?.let { DayCard.lines(it) } ?: if (used) h.made.map { "about ${it.mark.about} ${it.name}" } else emptyList()
        val web = web(ctx, w, says)
        val ask = if (plan.isNotEmpty() && words.isBlank()) DayFinder.Ask() else { says("Reading what you want"); (if (plan.isEmpty()) before else "").let { b ->
            suspend fun read() = DayFinder.ask(web.ask(DayFinder.reading(d, plan), DayFinder.wish(words, d, plan, b)), "$words $b".trim(), d, plan, b.isNotEmpty())
            // Nothing in an answer about a change is most often an answer that went wrong.
            DayFinder.named(read().let { if (it == DayFinder.Ask()) read() else it }, d, web)
        } }
        var found = if (ask.search.isEmpty() && ask.places.none { n -> (had + rest).none { DayFinder.one(it.name, n) } }) DayFinder.Found(emptyList(), emptyList())
            else if (!DoctorTool.searchOn(ctx)) null else try { DayFinder.find(ask, d, web, had + rest.filter { p -> ask.places.none { DayFinder.one(it, p.name) } }) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (e is SearchRefused || e is Told || e is java.io.IOException) null else throw e }
        val base = DayCard(id, h.folder.createdAt, "$day")
        if (found == null && plan.isEmpty()) return base.copy(missing = DayCard.SEARCH, wish = DayWish(words)).let { it.copy(says = DayCard.told(it, ask, words, null, emptyList(), false)) }
        says("Putting the day together")
        val wet = (h.known.spots[h.town] ?: h.plan.begin)?.let { wet(ctx, it, h.plan.zone, day, now) }.orEmpty(); val clock = clock(h.plan, now); var ways = h.known.ways
        val from = open?.from ?: DayMaker.begun(h.plan); var next = DayCard.next(ask, words, open?.wish ?: DayWish(), had, rest, found?.pool.orEmpty(), from)
        fun frame() = DayMaker.frame(h.plan, next.wish, clock, wet, ways)
        var f = frame(); var made = DayMaker.make(f, next.pool, next.most, next.was, next.core)
        if (made.stops.isEmpty() && found != null && ask.search.isNotEmpty() && next.pool.all { it.open(day).away }) {
            found = try { DayFinder.find(DayFinder.again(d), d, web, next.pool, if (next.pool.isEmpty()) words else DayFinder.open(d)).let { DayFinder.Found(it.pool + found!!.pool, found!!.lost, found!!.none, found!!.silent) } } catch (e: CancellationException) { throw e } catch (_: Exception) { found }
            next = DayCard.next(ask, words, open?.wish ?: DayWish(), had, rest, found!!.pool, from); f = frame(); made = DayMaker.make(f, next.pool, next.most, next.was, next.core)
        }
        // Buses go when they go, so the plan asks for them, a few at most. By car and on foot the estimate does until the plan is used.
        val bus = DayMaker.steps(f, made, next.pool).filter { it.to.by == Leave.By.TRANSIT && it.to.metres > 0 && it.to.said == null }.take(4)
        if (bus.isNotEmpty() && made.stops.isNotEmpty()) {
            says("Looking for connections"); ways = LeaveDesk.ways(ctx, bus.map { s -> LeaveDesk.Ask(s.from!!, s.into!!, s.to.by, due(h.plan, day, if (s.stop >= 0) made.stops[s.stop].about else f.fixed[s.fixed].at)) })
            f = frame(); made = DayMaker.make(f, next.pool, next.most, made.stops.map { it.place }.ifEmpty { next.was }, next.core)
        }
        val card = DayCard.of(h.folder, f, next.wish, next.pool, made, found?.lost.orEmpty()).let { if (found == null) it.copy(notes = it.notes + DayCard.SILENT) else if (it.missing.isEmpty()) it.copy(notes = it.notes + found!!.none.map { n -> "Nothing was found for \"$n\"." } + found!!.silent.map { n -> "The web search did not answer for \"$n\"." } + DayCard.unmet(it).filter { n -> plan.isEmpty() || found!!.pool.any { p -> "\"${p.wish}\"" in n } }) else it }
        check(DayMaker.faults(f, DayMaker.stands(made, next.pool), true).isEmpty()) { "The plan has a clash." }
        fun said(c: DayCard) = c.copy(says = DayCard.told(c, ask.copy(search = ask.search.map { it.removeSuffix(d.town).trim() }), words, had.takeIf { plan.isNotEmpty() }, f.fixed, found == null))
        if (plan.isEmpty() || card.missing.isNotEmpty()) return said(card)
        // Before and after stand on the card. The person's word changes a plan in use at once, with Undo.
        val was = open?.stops?.map { open.pool[it.place].name to it.about } ?: h.stops.filter { it.mark.made }.map { it.name to it.mark.about }
        val new = card.copy(changes = DayCard.changes(was, card.stops.map { card.pool[it.place].name to it.about }).ifEmpty { listOf(DayCard.SAME) })
        return said(if (used) use(ctx, w, new) else new)
    }
    private fun due(d: TripStops.DayPlan, day: LocalDate, minute: Int) = day.atStartOfDay().plusMinutes(minute.toLong()).atZone(Zones.of(d.zone) ?: ZoneId.systemDefault()).toInstant()

    /** Puts [card] on the day, in place of an earlier plan. What the person put there stays. Then each way is asked for once, see [LeaveDesk.ways]. */
    suspend fun use(ctx: Context, w: FolderWork, card: DayCard): DayCard {
        card.stops.forEach { s -> card.pool[s.place].let { p -> LeaveDesk.learn(ctx, p.address, p.spot) } }
        val was = w.usePlan(card.folder, card.day, DayCard.entries(card, System.currentTimeMillis()), DayCard.times(card))
        app.caboose.agent.ContextEngine.scope.launch { runCatching { asked(ctx, card) } }
        return card.copy(state = DayCard.USED, added = was.added, old = was.entries)
    }
    /** Takes [card] back. Where another plan took its place there is nothing left to take back, and the card says so. */
    suspend fun back(w: FolderWork, card: DayCard): DayCard {
        if (card.replaced(w.dao.entriesOnce(card.folder))) return card.copy(state = DayCard.NEWER, added = emptyList(), old = emptyList())
        w.undoWas(card.folder, FolderWork.Was(card.old, card.added)); return card.copy(state = DayCard.BACK, added = emptyList(), old = emptyList())
    }

    /** Each way of the day once, as far as the ten requests of a day allow. */
    private suspend fun asked(ctx: Context, card: DayCard) {
        val h = read(ctx, FolderDesk.work(ctx), card.folder, card.on) ?: return; val p = h.plan
        LeaveDesk.ways(ctx, p.items.indices.mapNotNull { i ->
            val way = p.items[i].way?.takeIf { !it.said } ?: return@mapNotNull null; val from = (0 until i).lastOrNull { p.items[it].holds }?.let { p.places[it].second } ?: p.begin
            LeaveDesk.Ask(from ?: return@mapNotNull null, p.places[i].first ?: return@mapNotNull null, way.by, due(p, card.on, p.items[i].at / 60))
        })
    }
}
