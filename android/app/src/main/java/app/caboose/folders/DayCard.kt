package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** A stop of a plan: the index of its place, when, and how one gets there. */
@Serializable data class DayStop(val place: Int, val about: String, val way: Int, val by: String)
@Serializable data class DayLeft(val name: String, val why: String)
/** A line of the plan as it is shown. [way] is how one gets there, and [said] the lines under the name. */
@Serializable data class DayLine(val time: String, val name: String, val way: String = "", val said: List<String> = emptyList(), val booked: Boolean = false, val url: String = "", val site: String = "")

/**
 * The plan of a day as a card of the chat holds it: open until the person uses it or leaves it. The words are made with it, so the card says
 * later what it said then. [added] and [old] are what **Undo** takes back.
 */
@Serializable data class DayCard(
    val folder: Long, val createdAt: Long, val day: String, val wish: DayWish = DayWish(), val pool: List<DayPlace> = emptyList(), val stops: List<DayStop> = emptyList(), val left: List<DayLeft> = emptyList(),
    val lines: List<DayLine> = emptyList(), val sum: String = "", val notes: List<String> = emptyList(), /** What a change of a plan did, before and after. */ val changes: List<String> = emptyList(),
    val state: String = OPEN, val added: List<Long> = emptyList(), val old: List<FolderEntry> = emptyList(), /** Why there is no plan: [SEARCH], [PLACES], [SHUT] or [ROOM]. */ val missing: String = "", /** The day begins then, for a change that says "later". */ val from: String = "", val call: String = "", /** What the chat says of it. Code writes it, see [told]. */ val says: String = "",
) {
    val on: LocalDate get() = LocalDate.parse(day)
    val named: String get() = FolderTrip.on(on)
    val weekday: String get() = named.substringBefore(' ')
    val text: String get() = PREFIX + json.encodeToString(this)
    /** This card once the plan [new] is on its day. It has nothing to take back any more, the new one has. Null when nothing changes. */
    fun after(new: DayCard): DayCard? = if (state == USED && folder == new.folder && createdAt == new.createdAt && day == new.day) copy(state = NEWER, added = emptyList(), old = emptyList()) else null
    /** Among [l] is a plan of the day that this card did not put there. */
    fun replaced(l: List<FolderEntry>): Boolean = TripStops.of(l).any { it.mark.made && it.mark.on == day && it.entry.id !in added }
    val title: String get() = when { missing.isNotEmpty() -> "No plan for $named"; changes.isNotEmpty() -> "$named, changed"; else -> "A plan for $named" }
    /** What the card says where there is no plan. */
    val why: String get() = when (missing) {
        SEARCH -> "Caboose cannot look for places now, because the web search does not answer. Add the places you know. Caboose works out the order and the times."
        PLACES -> "No place was found that a page names and the map knows. Say it in other words, or add the places you know."
        SHUT -> "What was found is closed on this day. Say in other words what you would like, or add the places you know."
        ROOM -> "Nothing fits between what is booked on this day."
        else -> ""
    }

    companion object {
        private const val PREFIX = "plan:"
        const val OPEN = "open"; const val USED = "used"; const val LEFT = "left"; const val BACK = "back"; /** A newer plan of the chat took its place. */ const val NEWER = "newer"
        const val SEARCH = "search"; const val PLACES = "places"; const val ROOM = "room"; const val SHUT = "closed"
        private val json = Json { ignoreUnknownKeys = true }
        fun of(card: String): DayCard? = if (!card.startsWith(PREFIX)) null else runCatching { json.decodeFromString<DayCard>(card.removePrefix(PREFIX)) }.getOrNull()

        /** The card of [made]. [today] is for the notes. */
        fun of(f: Folder, frame: DayMaker.Frame, wish: DayWish, pool: List<DayPlace>, made: DayMaker.Made, lost: List<String> = emptyList()): DayCard {
            val base = DayCard(f.id, f.createdAt, "${frame.day}", wish, pool, from = TripStops.clock(frame.start), left = made.left.map { DayLeft(pool[it.place].name, it.why) } + lost.map { DayLeft(it, "The map does not know it") })
            if (made.stops.isEmpty()) return base.copy(missing = if (pool.isEmpty()) PLACES else if (pool.all { it.open(frame.day).away }) SHUT else ROOM)
            val steps = DayMaker.steps(frame, made, pool)
            val lines = steps.map { x ->
                if (x.fixed >= 0) frame.fixed[x.fixed].let { DayLine(if (it.timed) TripStops.clock(it.at) else "", it.name, x.to.words, booked = it.booked) }
                else made.stops[x.stop].let { s -> val p = pool[s.place]; DayLine("about ${TripStops.clock(s.about)}", p.name, x.to.words, said(p, frame.day, made.stops.take(x.stop).none { pool[it.place].meal }), url = p.url, site = p.site) }
            }
            return base.copy(stops = made.stops.map { DayStop(it.place, TripStops.clock(it.about), it.way, it.by.name) }, lines = lines, sum = sum(frame, pool, made, steps), notes = frame.notes + holiday(made.stops.map { pool[it.place] }))
        }
        /** Said once, and only where hours were read that say nothing of the holiday. */
        private fun holiday(l: List<DayPlace>): List<String> = l.filter { it.holiday > 0 && it.hours.isNotEmpty() && !(it.holiday == 2 && OpenHours.holidays(it.hours)) }.let { x ->
            if (x.isEmpty()) emptyList() else listOf(if (x.any { it.holiday == 2 }) "This is a holiday there, so opening hours can differ." else "A holiday is near, so opening hours can differ.")
        }
        /** The things that the person wanted, places were found for, and none of them is in the plan [c]. */
        fun unmet(c: DayCard): List<String> = c.pool.map { it.wish }.filter { it.isNotEmpty() }.distinct().filter { w -> c.stops.none { c.pool[it.place].wish == w } }.map { "Nothing for \"$it\" fits on this day, see Left out." }

        /**
         * What the chat says of the card [c] after the person asked for [ask] in their [words]. The model has no say in it: it would tell of
         * changes that nobody made. [had] are the places of the plan before, or null where there was none.
         */
        fun told(c: DayCard, ask: DayFinder.Ask, words: String, had: List<DayPlace>?, fixed: List<DayMaker.Fixed>, silent: Boolean): String {
            val out = ArrayList<String>(); val plan = c.stops.map { c.pool[it.place] }
            if (c.missing.isNotEmpty()) return "No plan for ${c.named}. ${c.why}" + if (had == null) "" else " The plan that was there stays as it is."
            val changed = c.changes.filter { it != SAME }
            out += if (had == null) "A plan for ${c.named} is on the card." else if (changed.isEmpty()) "The plan for ${c.named} is as it was." else "The plan for ${c.named} is changed: ${changed.joinToString("; ")}."
            if (had != null && changed.isEmpty() && words.isNotBlank() && ask == DayFinder.Ask()) out += "It is not clear what should be different. Say a time, a place or a kind of place."
            // What was asked for and did not come about.
            val new = plan.filter { p -> had?.none { it.name == p.name } ?: true }
            out += c.notes.filter { it.startsWith("Nothing was found for") || it.startsWith("Nothing for") }
            if (had != null && !silent) ask.search.forEach { q -> if (new.none { it.wish.isNotEmpty() && q.startsWith(it.wish) } && c.notes.none { n -> n.substringAfter('"', "").substringBefore('"').let { it.isNotEmpty() && q.startsWith(it) } }) out += "Nothing new was found for \"$q\"." }
            if (silent) out += SILENT
            val named = ask.places.filter { n -> plan.none { DayFinder.one(it.name, n) } }
            for (n in named) { val l = c.left.firstOrNull { DayFinder.one(it.name, n) }; out += if (fixed.any { it.booked && DayFinder.one(it.name, n) }) "$n is booked already." else "$n is not in the plan" + (l?.let { ": ${it.why.replaceFirstChar(Char::lowercase)}." } ?: ".") }
            fixed.filter { x -> x.booked && x.hard && x.timed && ask.drop.any { DayFinder.one(it, x.name) || DayFinder.flat(x.name) in DayFinder.flat(it) } }.forEach { out += "${it.name} stays at ${TripStops.clock(it.at)}, because it is booked." }
            if (ask.start.isNotEmpty() || ask.end.isNotEmpty() || ask.later != 0) {
                val last = c.stops.last(); val done = (DayMaker.minutes(last.about) ?: 0) + c.pool[last.place].stay; val end = DayMaker.minutes(ask.end)
                if (ask.start.isNotEmpty() || ask.later != 0) out += "The first stop is ${c.pool[c.stops.first().place].name}, about ${c.stops.first().about}."
                if (ask.end.isNotEmpty()) out += "The last stop is done about ${TripStops.clock(done)}."
                fixed.filter { it.booked && it.hard && it.timed && (end == null || it.until > end || ask.start.isNotEmpty() || ask.later != 0) }.take(3).forEach { out += "${it.name} stays at ${TripStops.clock(it.at)}, because it is booked." }
            }
            if (c.state == OPEN) out += if (had == null) "Write what should be different, or tap Use this plan." else "Tap Use this plan to put it on the day."
            return out.distinct().joinToString(" ")
        }
        const val SAME = "Nothing is changed."; const val SILENT = "The web search does not answer, so no new place was looked for."

        /** The ways of the day up to the first booking after the plan, and when one is done. */
        private fun sum(frame: DayMaker.Frame, pool: List<DayPlace>, made: DayMaker.Made, steps: List<DayMaker.Step>): String {
            val last = made.stops.last(); val done = last.about + pool[last.place].stay; val n = steps.indexOfLast { it.stop >= 0 }; val next = steps.getOrNull(n + 1)
            val on = steps.take(n + if (next == null) 1 else 2).map { it.to }.filter { it.words.isNotEmpty() }; val km = (on.sumOf { it.metres } * 1.4 / 1000 + 0.5).toInt()
            val by = on.map { it.by }.distinct().singleOrNull()?.words ?: "on the way"
            return (if (on.isEmpty()) "All of it is close together" else "About ${Leave.span(on.sumOf { it.minutes })} $by" + if (km > 0) ", $km km" else "") +
                ". Done about ${TripStops.clock(done)}" + (next?.let { x -> frame.fixed[x.fixed].let { ", before ${it.name}" + if (it.hard) " at ${TripStops.clock(it.at)}" else "" } }.orEmpty()) + "."
        }

        /** The lines under a place: how long, and when it is open with who says so. [meal]: no place to eat stands before it. */
        fun said(p: DayPlace, day: LocalDate, meal: Boolean = true): List<String> = listOfNotNull("${Leave.span(p.stay)} there", hours(p.hours, p.site, day, p.holiday), if (p.meal && meal) MEAL else null)
        /** Said once, at the first place to eat. It names nothing of the person, so it can stand there under the lock too. */
        const val MEAL = "Say there what you cannot eat."
        /** The words of the page on three lines at most. The rest is behind **Open its page**. */
        private fun short(words: String) = words.replace(Regex("\\s+"), " ").trim().let { s -> if (s.length <= QUOTE) s.trim('.', ' ') else s.take(QUOTE).substringBeforeLast(' ').trimEnd('.', ',', ';', ':', ' ') + "…" }
        private const val QUOTE = 140
        /** One line: when it is open, and the [site] that says so. */
        fun hours(words: String, site: String, day: LocalDate, holiday: Int = 0): String {
            val o = OpenHours.of(words, day, holiday == 2); val by = if (site.isEmpty()) "" else ", $site"
            return if (words.isEmpty()) "Opening hours not found. Look before you go." else if (!o.known) "Its page says: ${short(words)}$by" else if (o.closed) "Closed on this day$by" else "Open ${o.words}$by"
        }

        /** What the model gets of a plan: its lines in few words. */
        fun lines(c: DayCard) = c.lines.map { "${it.time} ${it.name}".trim() + if (it.booked) " (booked)" else "" }

        // ---- what becomes of it ----

        /** The entries of the stops that Caboose found. Those that the person had put on the day only get their time, see [marks]. */
        fun entries(c: DayCard, now: Long): List<FolderEntry> = c.stops.mapIndexedNotNull { i, s ->
            val p = c.pool[s.place]; if (p.own != 0L) null else TripStops.entry(c.folder, p.name, p.address, c.on, s.about, now + i).copy(plan = StopMark(c.day, s.about, null, true, p.stay, p.hours, p.site, p.seen, p.outside, p.meal, p.holiday).text)
        }
        fun times(c: DayCard): Map<Long, String> = c.stops.filter { c.pool[it.place].own != 0L }.associate { c.pool[it.place].own to it.about }

        /** The places of the stops [all] that stand on a day: those of a plan, and those of the person without a time. [spot] is where the phone's lookup has them. */
        fun places(all: List<PlannedStop>, spot: (PlannedStop) -> app.caboose.place.Spot?): List<DayPlace> = all.filter { it.mark.made || it.about == null }.sortedBy { it.mark.about }.mapNotNull { s ->
            val m = s.mark; val p = spot(s) ?: return@mapNotNull null
            DayPlace(s.name, s.address, p.lat, p.lon, m.stay ?: 60, m.meal, m.outside, m.hours, m.site, "", m.seen, !m.made, if (m.made) 0 else s.entry.id, holiday = m.holiday)
        }

        class Next(val wish: DayWish, val pool: List<DayPlace>, val most: Int, val was: List<Int>, /** So many of the first places are no leftovers, see [DayMaker.make]. */ val core: Int)
        /** What to make a plan of after the person said [ask] about the plan with the places [now], in their order, and [rest], which were left out. [found] are new. [from] is when the plan begins. */
        fun next(ask: DayFinder.Ask, words: String, wish: DayWish, now: List<DayPlace>, rest: List<DayPlace>, found: List<DayPlace>, from: String): Next {
            fun out(p: DayPlace) = ask.drop.any { DayFinder.one(it, p.name) || DayFinder.flat(p.name).contains(DayFinder.flat(it)) }
            val stay = now.filterNot(::out); val wanted = rest.filter { p -> ask.places.any { DayFinder.one(it, p.name) } }.map { it.copy(must = true) }
            val new = found.filter { f -> now.none { DayFinder.one(it.name, f.name) } }
            val core = (new.filter { it.must } + wanted + stay + new.filter { !it.must }).distinctBy { it.name }.take(DayMaker.POOL)
            val pool = (core + rest.filterNot { p -> out(p) }).distinctBy { it.name }.take(DayMaker.POOL)
            val start = ask.start.ifEmpty { if (ask.later == 0) wish.start else (DayMaker.minutes(wish.start.ifEmpty { from })?.let { TripStops.clock((it + ask.later).coerceIn(0, 23 * 60)) }).orEmpty() }
            val more = pool.count { p -> new.any { it.name == p.name } || wanted.any { it.name == p.name } }
            val most = if (ask.most > 0) ask.most else if (now.isEmpty()) DayMaker.MOST else (stay.size + if (more > 0) maxOf(1, now.size - stay.size) else 0).coerceIn(1, 6)
            return Next(DayWish(listOf(wish.words, words).filter { it.isNotBlank() }.joinToString(". ").take(600), start, ask.end.ifEmpty { wish.end }, ask.by.ifEmpty { wish.by }, most), pool, most, pool.indices.filter { i -> stay.any { it.name == pool[i].name } }, core.size)
        }

        /** Before and after, by the name of the place. */
        fun changes(old: List<Pair<String, String>>, new: List<Pair<String, String>>): List<String> =
            old.filter { o -> new.none { it.first == o.first } }.map { "${it.first}: taken out" } + new.mapNotNull { (n, t) -> val o = old.firstOrNull { it.first == n }?.second; if (o == null) "$n: new, about $t" else if (o == t) null else "$n: about $t" + if (o.isEmpty()) ", it had no time" else " instead of $o" }
    }
}
