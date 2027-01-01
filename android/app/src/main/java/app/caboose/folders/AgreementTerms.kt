package app.caboose.folders

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Pure, deterministic merge of term facts per agreement and topic. Newer papers update earlier ones by precedence: person edits win, an
 * agreement that was cancelled keeps its refund and end terms, an explicit replacement keeps a Before line, add-ons stack and survive,
 * explicit contradictions become Compare, web terms fill gaps only, and unlinked facts wait as such. Order comes from source time `at`
 * and `id`, never from read order.
 */
object AgreementTerms {
    data class SourceRef(val id: Long, val name: String, val date: String, val fullDate: String, val at: Long, val failed: String = "",
        /** False for a mail that somebody sent, so the words can say who it is from. */ val paper: Boolean = true)
    data class FailedRead(val id: Long, val name: String, val date: String, val fullDate: String, val reason: String)

    data class TermLine(
        val entry: FolderEntry,
        val fact: TermFact,
        val source: SourceRef,
        val before: List<TermLine> = emptyList(),
    ) {
        val mine get() = entry.fix == FolderEntry.MINE
    }

    data class TermConflict(
        val topic: String, val scope: String, val leg: String, val item: String,
        val first: TermLine, val second: TermLine,
    )

    class Agreement(
        val key: String, val kind: String, val id: String, val parties: String,
        val effective: List<TermLine>, val history: List<TermLine>, val conflicts: List<TermConflict>,
        val asks: List<TermLine>, val removed: List<TermLine>, val cancelled: Boolean,
        val termsLink: String, val sources: List<SourceRef>, val failedReads: List<FailedRead>,
        val name: String = "",
        /** The mail that cancels this ticket, and why it is this one. Null for one that stands. */
        val mark: TicketCancel.Mark? = null,
        /** The way and the day of a ticket, as far as they are known, when the folder has more than one. */
        val trip: List<String> = emptyList(),
        /** "Way out" or "Way back" when a paper says which way the ticket is, else blank. */
        val way: String = "",
        /** The bookings of its papers that do not run because it is cancelled, each with the time until which a booking is meant by that. */
        val lost: Map<Long, Long> = emptyMap(),
    )

    private data class Validity(val start: String = "", val end: String = "")
    private data class Route(val from: String, val to: String)
    private data class Journey(val routes: Set<Route> = emptySet(), val texts: Set<String> = emptySet()) {
        val isEmpty get() = routes.isEmpty() && texts.isEmpty()
    }
    private data class Sig(val validity: Validity = Validity(), val journey: Journey = Journey(), val direction: String = "", val startDay: String = "")
    private enum class Match { SAME, DIFFERENT, UNKNOWN }
    private val tickets = setOf("flight", "train", "bus", "boat")
    /** A line that says that the ticket is cancelled. */
    private fun cancels(l: TermLine) = l.fact.effect == TermFact.CANCELS && (l.fact.topic == "agreement" || l.fact.topic == "notice_cancel.cancel")
    /** A line that a ticket has of its own, so that its paper is the ticket and not a word about it. */
    private fun ofTicket(l: TermLine) = !cancels(l) && l.entry.fix != FolderEntry.GONE
    private fun earlyDay(v: String): String {
        val s = v.trim()
        return if (s.length >= 16 && s.substring(11, 16) == "00:00") s.take(10) else s
    }
    private fun endDay(v: String): String {
        val s = v.trim()
        if (s.length >= 16 && s.substring(11, 16) == "00:00") {
            return runCatching { LocalDate.parse(s.take(10)).minusDays(1).toString() }.getOrDefault(s.take(10))
        }
        return s
    }
    private fun cancelDays(detail: Map<String, String>): Set<String> {
        val days = HashSet<String>()
        for (k in listOf("start", "window", "departs")) detail[k]?.let { v -> FolderCheck.date(earlyDay(v).take(10))?.let { days += it.toString() } }
        for (k in listOf("end", "until")) detail[k]?.let { v -> FolderCheck.date(endDay(v).take(10))?.let { days += it.toString() } }
        return days
    }
    /** The days on which the cancelled trip starts, without the days of a refund. */
    private fun startDays(detail: Map<String, String>): Set<String> = cancelDays(detail.filterKeys { it == "start" || it == "window" || it == "departs" })
    /** Two plain numbers of one train: a mail may write "9001" for "ICE 9001", but "2" is not "9002". */
    private fun sameTrain(a: String, b: String): Boolean {
        val (long, short) = if (a.length >= b.length) a to b else b to a
        return short.isNotEmpty() && long.endsWith(short) && (long.length == short.length || !long[long.length - short.length - 1].isDigit())
    }
    private data class Span(val from: String, val to: String)
    private fun span(v: Validity): Span? {
        if (v.start.isEmpty() && v.end.isEmpty()) return null
        val from = v.start.ifEmpty { v.end.take(10) }
        val to = if (v.end.isEmpty()) v.start else v.end.take(10)
        return Span(from, to)
    }
    private fun sameValidity(a: Validity, b: Validity): Boolean =
        (a.start.isEmpty() || b.start.isEmpty() || a.start == b.start) &&
            (a.end.isEmpty() || b.end.isEmpty() || a.end == b.end)
    private fun overlaps(a: Validity, b: Validity): Boolean {
        val x = span(a) ?: return true
        val y = span(b) ?: return true
        return x.from <= y.to && y.from <= x.to
    }
    private fun routeInText(text: String, route: Route): Boolean {
        if (route.from.isEmpty() || route.to.isEmpty()) return false
        var at = text.indexOf(route.from)
        while (at >= 0) {
            if (text.indexOf(route.to, at + route.from.length) >= 0) return true
            at = text.indexOf(route.from, at + 1)
        }
        return false
    }
    private fun routeOrder(text: String, route: Route): Match {
        if (route.from.isEmpty() || route.to.isEmpty()) return Match.UNKNOWN
        val forward = routeInText(text, route)
        val backward = routeInText(text, Route(route.to, route.from))
        return when {
            forward && backward -> Match.UNKNOWN
            forward -> Match.SAME
            backward -> Match.DIFFERENT
            else -> Match.UNKNOWN
        }
    }
    private fun textsAgainstRoutes(texts: Set<String>, routes: Set<Route>): Match {
        var same = false
        var different = false
        for (text in texts) for (route in routes) when (routeOrder(text, route)) {
            Match.SAME -> same = true
            Match.DIFFERENT -> different = true
            Match.UNKNOWN -> {}
        }
        return when {
            same -> Match.SAME
            different -> Match.DIFFERENT
            else -> Match.UNKNOWN
        }
    }
    private fun swappedPrefixSuffix(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val lim = minOf(a.length, b.length)
        var left = 0
        for (k in 1..lim) if (a.substring(0, k) == b.substring(b.length - k)) left = k
        var right = 0
        for (k in 1..lim) if (a.substring(a.length - k) == b.substring(0, k)) right = k
        if (left == 0 || right == 0 || left + right > lim) return false
        val middleA = a.substring(left, a.length - right)
        val middleB = b.substring(right, b.length - left)
        return middleA.length <= 4 && middleB.length <= 4
    }
    private fun textsMatch(a: String, b: String): Match = when {
        a == b -> Match.SAME
        swappedPrefixSuffix(a, b) -> Match.DIFFERENT
        else -> Match.UNKNOWN
    }
    private fun textsAgainstTexts(a: Set<String>, b: Set<String>): Match {
        var different = false
        for (x in a) for (y in b) when (textsMatch(x, y)) {
            Match.SAME -> return Match.SAME
            Match.DIFFERENT -> different = true
            Match.UNKNOWN -> {}
        }
        return if (different) Match.DIFFERENT else Match.UNKNOWN
    }
    private fun routesAgainstRoutes(a: Set<Route>, b: Set<Route>): Match {
        if (a.isEmpty() || b.isEmpty()) return Match.UNKNOWN
        return if (a.all { it in b } || b.all { it in a }) Match.SAME else Match.DIFFERENT
    }
    private fun sameJourney(a: Journey, b: Journey): Match {
        if (a.isEmpty || b.isEmpty) return Match.UNKNOWN
        val results = listOf(
            textsAgainstTexts(a.texts, b.texts),
            textsAgainstRoutes(a.texts, b.routes),
            textsAgainstRoutes(b.texts, a.routes),
            routesAgainstRoutes(a.routes, b.routes),
        )
        return when {
            results.any { it == Match.SAME } -> Match.SAME
            results.any { it == Match.DIFFERENT } -> Match.DIFFERENT
            else -> Match.UNKNOWN
        }
    }
    private fun fit(a: Sig, b: Sig): Match? {
        if (a.direction.isNotEmpty() && b.direction.isNotEmpty() && a.direction != b.direction) return null
        val m = sameJourney(a.journey, b.journey)
        val ok = when (m) {
            Match.DIFFERENT -> false
            Match.SAME -> overlaps(a.validity, b.validity)
            Match.UNKNOWN -> sameValidity(a.validity, b.validity)
        }
        return if (ok) m else null
    }
    private fun merged(a: Sig, b: Sig, replace: Boolean): Sig = if (replace) Sig(
        validity = if (b.validity.start.isNotEmpty() || b.validity.end.isNotEmpty()) b.validity else a.validity,
        journey = if (!b.journey.isEmpty) b.journey else a.journey,
        direction = b.direction.ifEmpty { a.direction },
        startDay = b.startDay.ifEmpty { a.startDay },
    ) else Sig(
        validity = Validity(
            listOf(a.validity.start, b.validity.start).filter { it.isNotEmpty() }.minOrNull().orEmpty(),
            listOf(a.validity.end, b.validity.end).filter { it.isNotEmpty() }.maxOrNull().orEmpty(),
        ),
        journey = Journey(a.journey.routes + b.journey.routes, a.journey.texts + b.journey.texts),
        direction = a.direction.ifEmpty { b.direction },
        startDay = listOf(a.startDay, b.startDay).filter { it.isNotEmpty() }.minOrNull().orEmpty(),
    )

    class Result(
        val agreements: List<Agreement>,
        val unlinked: List<TermLine>,
        val failedReads: List<FailedRead>,
        val checkedSources: List<SourceRef>,
        /** The mails that cancel a ticket without saying which, for the decision model and then for the person. */
        val cancels: List<TicketCancel.Ask> = emptyList(),
    ) {
        /** Those that the person is asked: the decision model has nothing more to say about them. */
        val questions get() = cancels.filter { !it.fresh }
    }

    private data class GroupKey(val scope: String, val ref: String, val topic: String)
    private fun groupKey(f: TermFact) = GroupKey(f.scope, if (f.scope == TermFact.LEG) f.leg else if (f.scope == TermFact.ITEM) f.item else "", f.topic)
    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
    private fun day(s: String) = FolderCheck.date(s)

    private class State {
        var main: TermLine? = null
        var conflict: TermLine? = null
        var mineGone: FolderEntry? = null
        val before = ArrayList<TermLine>()
        val adds = ArrayList<TermLine>()
        val asks = ArrayList<TermLine>()
        val removed = ArrayList<TermLine>()
        val history = ArrayList<TermLine>()
    }

    fun of(
        entries: List<FolderEntry>,
        mails: List<FolderMail> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
        /** What the decision model or the person said about the mails that cancel, see [FolderTold.cancels]. */
        told: List<CancelTold> = emptyList(),
        link: (TermFact, List<String>) -> Boolean? = { _, _ -> null },
    ): Result {
        val mailById = mails.associateBy { it.id }
        fun sourceFor(e: FolderEntry): SourceRef = mailById[e.sourceId]?.let { m ->
            SourceRef(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.at, m.termsWhy, m.isPaper)
        } ?: SourceRef(e.sourceId, "Paper", SourceLabel.date(e.at, zone), SourceLabel.date(e.at, zone, year = true), e.at)

        val lines = entries.filter { it.kind == TermFact.KIND }.mapNotNull { e -> TermFact.of(e)?.let { TermLine(e, it, sourceFor(e)) } }
            .sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
        val plans = entries.filter { it.kind == Leg.KIND }

        // Link each term line to an agreement key. A ticket under one order number is its own agreement when its validity or its journey differs.
        val sourceReplaces = lines.filter { it.fact.effect == TermFact.REPLACES }.map { it.entry.sourceId }.toSet()
        val legsBySource = plans.groupBy { it.sourceId }
        val sigBySource = lines.groupBy { it.entry.sourceId }.mapValues { (sid, ls) ->
            var vStart = ""; var vEnd = ""
            for (l in ls) {
                val f = l.fact
                if (f.topic == "dates_term" || f.topic.startsWith("dates_term.")) {
                    val s = listOfNotNull(f.detail["start"], f.detail["window"]).filter { it.isNotBlank() }.map { earlyDay(it).take(10) }.filter { it.isNotEmpty() }.minOrNull().orEmpty()
                    val e = listOfNotNull(f.detail["end"], f.detail["until"]).filter { it.isNotBlank() }.map(::endDay).filter { it.isNotEmpty() }.maxOrNull().orEmpty()
                    if (s.isNotEmpty() && (vStart.isEmpty() || s < vStart)) vStart = s
                    if (e.isNotEmpty() && (vEnd.isEmpty() || e > vEnd)) vEnd = e
                }
            }
            if (vStart.isNotEmpty() && vEnd.isNotEmpty() && vEnd < vStart) vEnd = vStart
            val validity = Validity(vStart, vEnd)
            val orderedLegs = legsBySource[sid].orEmpty().mapNotNull { e -> Leg.of(e)?.let { e to it } }
                .sortedWith(compareBy({ FolderCheck.date(it.first.value)?.toString().orEmpty() }, { it.first.id }))
            val routes = LinkedHashSet<Route>()
            for ((_, l) in orderedLegs) {
                val a = Leg.plain(l.from.name.ifEmpty { l.from.code }); val b = Leg.plain(l.to.name.ifEmpty { l.to.code })
                if (a.isNotEmpty() && b.isNotEmpty()) routes += Route(a, b)
            }
            if (orderedLegs.size > 1) {
                val first = orderedLegs.first().second; val last = orderedLegs.last().second
                val a = Leg.plain(first.from.name.ifEmpty { first.from.code }); val b = Leg.plain(last.to.name.ifEmpty { last.to.code })
                if (a.isNotEmpty() && b.isNotEmpty()) routes += Route(a, b)
            }
            val texts = LinkedHashSet<String>()
            for (l in ls) l.fact.detail["journey"]?.takeIf { it.isNotBlank() }?.let { j ->
                val t = Leg.plain(j)
                if (t.isNotEmpty()) texts += t
            }
            val direction = ls.mapNotNull { l -> l.fact.detail["direction"]?.trim()?.lowercase()?.takeIf { it == "out" || it == "back" } }.firstOrNull().orEmpty()
            val firstLeg = legsBySource[sid].orEmpty().mapNotNull { FolderCheck.date(it.value)?.toString() }.minOrNull()
            val startDay = validity.start.ifEmpty { firstLeg.orEmpty() }
            Sig(validity, Journey(routes, texts), direction, startDay)
        }
        val groups = LinkedHashMap<String, MutableList<TermLine>>()
        val groupKind = HashMap<String, String>()
        val groupId = HashMap<String, String>()
        val groupParties = HashMap<String, String>()
        val groupBase = HashMap<String, String>()
        val groupSig = HashMap<String, Sig>()
        val sourceGroup = HashMap<Long, HashMap<String, String>>()
        val pending = ArrayList<TermLine>()
        val cancelling = lines.filter(::cancels).map { it.entry.sourceId }.toSet()
        /** The cards that a mail that cancels fits equally well, by the mail and the order. */
        val joined = HashMap<Pair<Long, String>, Set<String>>()
        /** The tickets that are one paper, as after two folders are put together: they may have been read differently, and are one ticket all the same. */
        val copies = mails.filter { it.isPaper && it.text.isNotBlank() && it.id !in cancelling }.groupBy { Triple(it.part, it.subject, it.text) }.values.filter { it.size > 1 }
            .flatMap { l -> l.map { m -> m.id to l.map { it.id }.filter { it != m.id } } }.toMap()
        fun addGroup(base: String, id: String, line: TermLine) {
            val sig = sigBySource[line.entry.sourceId] ?: Sig()
            val kind = line.fact.agreement_kind.ifEmpty { "other" }
            val prior = sourceGroup[line.entry.sourceId]?.get(base) ?: copies[line.entry.sourceId]?.firstNotNullOfOrNull { sourceGroup[it]?.get(base) }
            if (prior != null) {
                sourceGroup.getOrPut(line.entry.sourceId) { HashMap() }[base] = prior
                groups.getOrPut(prior) { ArrayList() }.add(line)
                if (line.fact.parties.isNotBlank()) groupParties.putIfAbsent(prior, line.fact.parties)
                return
            }
            val keys = groups.keys.filter { (groupBase[it] ?: it) == base }
            val replaces = line.entry.sourceId in sourceReplaces
            val fits = if (kind in tickets && !replaces) keys.mapNotNull { k ->
                fit(groupSig[k] ?: Sig(), sig)?.let { it to k }
            } else emptyList()
            val hit = when {
                kind !in tickets -> keys.firstOrNull()
                replaces -> {
                    val compared = keys.map { it to sameJourney(groupSig[it]?.journey ?: Journey(), sig.journey) }
                    val matched = compared.filter { it.second == Match.SAME }.map { it.first }
                    when {
                        matched.size == 1 -> matched[0]
                        matched.isNotEmpty() -> null
                        compared.any { it.second == Match.DIFFERENT } -> null
                        else -> {
                            val byDir = keys.filter { sig.direction.isNotEmpty() && groupSig[it]?.direction == sig.direction }
                            val only = keys.singleOrNull()
                            val onlyDir = only?.let { groupSig[it]?.direction.orEmpty() }.orEmpty()
                            when {
                                byDir.size == 1 -> byDir[0]
                                only != null && !(sig.direction.isNotEmpty() && onlyDir.isNotEmpty() && onlyDir != sig.direction) -> only
                                else -> null
                            }
                        }
                    }
                }
                else -> (fits.firstOrNull { it.first == Match.SAME } ?: fits.firstOrNull { it.first == Match.UNKNOWN })?.second
            }
            val key = hit ?: (if (keys.isEmpty()) base else "$base#${keys.size + 1}").also {
                groupBase[it] = base; groupSig[it] = sig; groupKind[it] = kind; groupId[it] = id
            }
            if (hit != null && line.entry.sourceId in cancelling && fits.isNotEmpty()) {
                val same = fits.filter { it.first == Match.SAME }
                joined[line.entry.sourceId to base] = same.ifEmpty { fits }.map { it.second }.toSet()
                // What it prints is of the ticket only when it is clear which one it is.
                if (same.isEmpty() && !sig.journey.isEmpty) {
                    sourceGroup.getOrPut(line.entry.sourceId) { HashMap() }[base] = key
                    groups.getOrPut(key) { ArrayList() }.add(line)
                    if (line.fact.parties.isNotBlank()) groupParties.putIfAbsent(key, line.fact.parties)
                    return
                }
            }
            // "Your return trip is cancelled" does not say of a ticket that it is the way back.
            if (hit != null) groupSig[hit] = merged(groupSig[hit] ?: Sig(), if (cancels(line) && groupSig[hit]?.direction.isNullOrEmpty()) sig.copy(direction = "") else sig, replaces)
            sourceGroup.getOrPut(line.entry.sourceId) { HashMap() }[base] = key
            groups.getOrPut(key) { ArrayList() }.add(line)
            if (line.fact.parties.isNotBlank()) groupParties.putIfAbsent(key, line.fact.parties)
        }
        fun legMatch(line: TermLine): FolderEntry? {
            val f = line.fact
            if (f.leg.isBlank()) return null
            val want = Leg.plain(f.leg)
            val day0 = day(f.detail["start"].orEmpty()) ?: mailById[line.entry.sourceId]?.let { FolderCheck.date(java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toString()) } ?: line.entry.at.let { FolderCheck.date(java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString()) }
            return plans.mapNotNull { e -> Leg.of(e)?.takeIf { Leg.plain(it.number) == want }?.let { l -> e to l } }
                .filter { (e, _) -> day0 == null || day(e.value)?.let { abs(ChronoUnit.DAYS.between(day0!!, it)) <= 1 } ?: true }
                .minByOrNull { (e, _) -> day(e.value)?.let { if (day0 == null) 0L else abs(ChronoUnit.DAYS.between(day0, it)) } ?: 99L }
                ?.first
        }
        for (line in lines) {
            val f = line.fact
            val id = f.agreement_id.trim()
            if (id.isNotEmpty()) {
                addGroup("${f.agreement_kind}:$id", id, line)
                continue
            }
            val matching = legMatch(line)
            if (matching != null) {
                val l = Leg.of(matching)!!
                val target = l.booking.ifEmpty { f.leg }
                addGroup("${f.agreement_kind}:$target", target, line)
                continue
            }
            if (f.leg.isNotBlank()) {
                addGroup("${f.agreement_kind}:${f.leg}", f.leg, line)
                continue
            }
            pending += line
        }
        // Rule 3: a single active agreement of the same kind from the same sender, when the decision model agrees.
        val senders = HashMap<String, MutableSet<String>>()
        for ((key, ls) in groups) for (l in ls) mailById[l.entry.sourceId]?.sender?.lowercase()?.takeIf { it.isNotBlank() }?.let { senders.getOrPut(key) { HashSet() }.add(it) }
        val unlinked = ArrayList<TermLine>()
        for (line in pending) {
            val sender = mailById[line.entry.sourceId]?.sender?.lowercase().orEmpty()
            val sameKind = groups.keys.filter { groupKind[it] == line.fact.agreement_kind }
            val candidates = if (sender.isBlank()) emptyList() else sameKind.filter { sender in senders[it].orEmpty() }
            val pick = if (candidates.size == 1 && link(line.fact, listOf(groupId[candidates[0]].orEmpty())) == true) candidates[0] else null
            if (pick != null) { groups.getValue(pick).add(line); line.fact.parties.takeIf { it.isNotBlank() }?.let { groupParties.putIfAbsent(pick, it) } } else unlinked += line
        }

        val bookingsByKey = HashMap<String, List<Pair<FolderEntry, Leg>>>()
        for (k in groups.keys) {
            val srcs = groups[k].orEmpty().map { it.entry.sourceId }.toSet()
            bookingsByKey[k] = plans.mapNotNull { e -> Leg.of(e)?.let { e to it } }.filter { it.first.sourceId in srcs }
        }
        val cancelLines = groups.values.flatten().filter(::cancels)
        val orderOf = groups.flatMap { (k, l) -> l.map { it.entry.id to (groupBase[k] ?: k) } }.toMap()
        /** The person took the line out or corrected it. */
        fun settled(l: TermLine) = l.entry.fix == FolderEntry.GONE || l.entry.fix == FolderEntry.MINE
        val cancelSources = cancelLines.filter { !settled(it) }.map { it.entry.sourceId }.toSet()
        /** The cancelled bookings that go with a line that the person took out or corrected, and those that they took out themselves. */
        fun dropped(e: FolderEntry, l: Leg): Boolean {
            if (!l.cancelled || e.fix == FolderEntry.MINE) return false
            if (e.fix == FolderEntry.GONE) return true
            val (gone, left) = cancelLines.filter { it.entry.sourceId == e.sourceId }.partition(::settled); val day = FolderCheck.date(e.value)?.toString()
            fun names(x: TermLine) = x.fact.leg.isNotBlank() && Leg.plain(x.fact.leg) == Leg.plain(l.number) || day != null && day in cancelDays(x.fact.detail)
            return gone.isNotEmpty() && (left.isEmpty() || gone.any(::names) && left.none(::names))
        }
        val legs = plans.filter { e -> Leg.of(e)?.let { dropped(e, it) } != true }
        /** The cancelled bookings that the person took out of a mail that is no ticket itself. */
        val takenBookings = plans.filter { e -> e.fix == FolderEntry.GONE && Leg.of(e)?.let { it.cancelled && it.type in tickets } == true && lines.none { it.entry.sourceId == e.sourceId && ofTicket(it) } }
        /** True when the booking [l] is one of the order [base]. */
        fun belongs(l: Leg, base: String) = groups.keys.filter { (groupBase[it] ?: it) == base }.mapNotNull { groupId[it] }.any { it == l.booking && l.booking.isNotBlank() || l.number.isNotBlank() && Leg.plain(l.number) == Leg.plain(it) }
        /** The person took out or corrected a cancellation of the order [base] that another mail said before [e], and no later mail undoes that. */
        fun takenBefore(base: String, e: FolderEntry) = (cancelLines.filter { settled(it) && orderOf[it.entry.id] == base }.map { it.entry } + takenBookings.filter { belongs(Leg.of(it)!!, base) })
            .any { o -> o.sourceId != e.sourceId && (o.at < e.at || o.at == e.at && o.id < e.id) }
        fun cardsOf(base: String) = groups.keys.filter { (groupBase[it] ?: it) == base }.sorted()
        /** The cards of [base] that a ticket stands on, not only a mail that cancels. */
        fun ticketsOf(base: String) = cardsOf(base).filter { groups[it].orEmpty().any(::ofTicket) }
        /** True when an earlier unsettled cancellation of [base] precedes a newer ticket or booking of [base] at or before [at]. */
        fun rebooked(base: String, source: Long, at: Long, bookingsAt: List<Pair<FolderEntry, Leg>>): Boolean {
            val earlier = cancelLines.filter { !settled(it) && orderOf[it.entry.id] == base && it.entry.sourceId != source && it.entry.at < at }.map { it.entry.at } +
                legs.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled && e.fix != FolderEntry.GONE && e.sourceId != source && e.at < at && belongs(it, base) }?.let { e.at } }
            val firstCancel = earlier.minOrNull() ?: return false
            return ticketsOf(base).any { k -> groups[k].orEmpty().any { it.entry.sourceId != source && ofTicket(it) && it.entry.at > firstCancel && it.entry.at <= at } } ||
                bookingsAt.any { (e, _) -> e.at > firstCancel && e.at <= at }
        }
        /** Bookings of the ticket [k] that no mail cancels. */
        fun trips(k: String) = bookingsByKey[k].orEmpty().filter { (e, l) -> !l.cancelled && e.sourceId !in cancelSources }
        /** The tickets of one of [days]. */
        fun ofDays(base: String, days: Set<String>) = ticketsOf(base).filter { k ->
            val v = span(groupSig[k]?.validity ?: Validity())
            days.any { d -> v != null && d >= v.from && d <= v.to || trips(k).any { (e, _) -> FolderCheck.date(e.value)?.toString() == d } }
        }
        /** The tickets with a train of [named], which are plain numbers. */
        fun ofTrains(base: String, named: List<String>) = ticketsOf(base).filter { k -> trips(k).any { (_, l) -> Leg.plain(l.number).let { n -> n.isNotEmpty() && named.any { it.endsWith(n) || n.endsWith(it) } } } }
        /** The tickets of a mail whose day is that of one and whose train is that of another, also when nothing more is known of either. */
        fun apart(base: String, days: Set<String>, leg: Set<String>): Set<String> {
            val day = ofDays(base, days).toSet(); val train = ofTrains(base, leg.map(Leg::plain).filter { it.isNotEmpty() }).toSet()
            return if (day.isEmpty() || train.isEmpty() || day.any { it in train }) emptySet() else day + train
        }
        /** The tickets of [days] when their trains are known and the mail names another one, in [leg]. After a rebooking such a ticket is the new one. */
        fun otherTrain(base: String, days: Set<String>, leg: Set<String>): Set<String> {
            val named = leg.map(Leg::plain).filter { it.isNotEmpty() }
            if (days.isEmpty() || named.isEmpty()) return emptySet()
            val there = ofDays(base, days)
            val numbers = there.flatMap { k -> trips(k).map { (_, l) -> Leg.plain(l.number) } }.filter { it.isNotEmpty() }
            // A mail may write "9001" for "ICE 9001".
            return if (numbers.isEmpty() || named.any { n -> numbers.any { it.endsWith(n) || n.endsWith(it) } }) emptySet() else there.toSet()
        }
        /** The tickets with a train of [leg] when their days are known and the mail names another one, in [days]. */
        fun otherDay(base: String, days: Set<String>, leg: Set<String>): Set<String> {
            val named = leg.map(Leg::plain).filter { it.isNotEmpty() }
            if (days.isEmpty() || named.isEmpty()) return emptySet()
            val there = ofTrains(base, named)
            val open = there.any { k ->
                val v = span(groupSig[k]?.validity ?: Validity()); val own = trips(k).mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() }
                v == null && own.isEmpty() || days.any { d -> d in own || v != null && d >= v.from && d <= v.to }
            }
            return if (open) emptySet() else there.toSet()
        }
        /** The tickets that have only the day or only the train that a mail names. [starts] are the [days] without those of a refund. */
        fun halfway(base: String, days: Set<String>, leg: Set<String>, starts: Set<String> = days) = otherTrain(base, days, leg) + otherDay(base, starts, leg) + apart(base, days, leg)
        /** The cards of [base] that have one of [days] and one of the numbers [leg], or as much of it as any card has. Empty when none has any, or when a ticket has only one of the two, see [halfway]. */
        fun fitting(base: String, days: Set<String>, leg: Set<String>, starts: Set<String> = days): Set<String> {
            val cards = cardsOf(base)
            val wantedDays = days.filter { it.isNotBlank() }.toSet()
            val numbers = leg.filter { it.isNotBlank() }.map { Leg.plain(it) }.toSet()
            val evidence = cards.associateWith { k ->
                bookingsByKey[k].orEmpty().filter { (e, l) -> !l.cancelled && e.sourceId !in cancelSources }
            }
            val dayFits = if (wantedDays.isEmpty()) emptySet() else cards.filter { k ->
                val sp = span(groupSig[k]?.validity ?: Validity())
                val inValidity = sp != null && wantedDays.any { d -> d >= sp.from && d <= sp.to }
                val onBooking = wantedDays.any { d -> evidence.getValue(k).any { (e, _) -> FolderCheck.date(e.value)?.toString() == d } }
                inValidity || onBooking
            }.toSet()
            val legFits = if (numbers.isEmpty()) emptySet() else cards.filter { k ->
                evidence.getValue(k).any { (_, l) -> Leg.plain(l.number) in numbers }
            }.toSet()
            val both = dayFits.intersect(legFits)
            return if (both.isNotEmpty()) both else if (halfway(base, wantedDays, numbers, starts).isNotEmpty()) emptySet() else dayFits + legFits
        }
        /** True when the order [base] has one ticket, and that one has another day or another train than the mail names. */
        fun elsewhere(base: String, days: Set<String>, leg: Set<String>): Boolean {
            val k = ticketsOf(base).singleOrNull() ?: return false
            val v = span(groupSig[k]?.validity ?: Validity()); val own = trips(k).mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() }
            val numbers = trips(k).map { (_, l) -> Leg.plain(l.number) }.filter { it.isNotEmpty() }; val named = leg.map(Leg::plain).filter { it.isNotEmpty() }
            val otherDay = days.isNotEmpty() && (v != null || own.isNotEmpty()) && days.none { d -> d in own || v != null && d >= v.from && d <= v.to }
            // A mail may write "9001" for "ICE 9001".
            return otherDay || named.isNotEmpty() && numbers.isNotEmpty() && named.none { n -> numbers.any { it.endsWith(n) || n.endsWith(it) } }
        }
        fun meant(base: String, days: Set<String>, leg: Set<String>): Set<String> = fitting(base, days, leg).ifEmpty { cardsOf(base).toSet() }
        /** The mails that cancel without saying which ticket, with the cards that may be meant. */
        val unclear = HashMap<Long, Set<String>>()
        fun ask(source: Long, cards: Collection<String>) { unclear[source] = unclear[source].orEmpty() + cards }
        /** The cancelling lines that mark nothing by themselves. */
        val silent = HashSet<Long>()
        /** The mails that speak of a cancellation after the person took one out. */
        val personal = HashSet<Long>()
        val cancelFits = HashMap<Long, Set<String>>()
        /** Asks about each booking of [own] that names another train or another day than a ticket, when that ticket is not among [fits]. */
        fun askOthers(source: Long, base: String, own: List<Pair<FolderEntry, Leg>>, fits: Set<String>) {
            if (own.any { (e, l) -> (halfway(base, setOfNotNull(FolderCheck.date(e.value)?.toString()), setOf(l.number)) - fits).isNotEmpty() }) ask(source, ticketsOf(base))
        }
        val moves = ArrayList<Triple<String, String, TermLine>>()
        val decided = HashSet<Pair<Long, String>>()
        for ((key, rawLines) in groups.entries.toList()) {
            for (line in rawLines.toList()) {
                val f = line.fact
                if (!cancels(line) || settled(line)) continue
                val base = groupBase[key] ?: key
                if (f.agreement_kind in tickets && takenBefore(base, line.entry)) {
                    decided += line.entry.sourceId to base; silent += line.entry.id; personal += line.entry.sourceId
                    ticketsOf(base).takeIf { it.isNotEmpty() }?.let { ask(line.entry.sourceId, it) }
                    continue
                }
                val s = sigBySource[line.entry.sourceId] ?: Sig()
                /** The tickets that print the way of the mail, else those that print none. */
                fun byWay(): Pair<Set<String>, Set<String>> {
                    // Only what a ticket itself prints says which way it is.
                    val ways = ticketsOf(base).associateWith { k -> groups[k].orEmpty().filter(::ofTicket).map { sigBySource[it.entry.sourceId]?.direction.orEmpty() }.filter { it.isNotEmpty() }.toSet() }
                    val open = ways.filterValues { it.isEmpty() || s.direction in it }.keys
                    return ways.filterValues { s.direction in it }.keys.ifEmpty { if (open.size == 1 && ways.size > 1) open else emptySet() } to open
                }
                if (s.validity.start.isNotEmpty() || s.validity.end.isNotEmpty() || !s.journey.isEmpty) {
                    val papers = ticketsOf(base); val fair = joined[line.entry.sourceId to base]?.filter { it in papers }?.toSet()
                    if (fair.isNullOrEmpty()) continue
                    decided += line.entry.sourceId to base
                    val own = legs.filter { it.sourceId == line.entry.sourceId }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { e to it } }
                    val ownDays = own.mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() }.toSet(); val ownNumbers = own.map { it.second.number }.filter { it.isNotBlank() }.toSet()
                    val days = cancelDays(f.detail); val numbers = setOf(f.leg).filter { it.isNotBlank() }.toSet()
                    val said = if (days.isEmpty() && numbers.isEmpty()) emptySet() else fitting(base, days, numbers, startDays(f.detail)).filter { it in papers }.toSet()
                    val booked = own.flatMap { (e, l) -> fitting(base, setOfNotNull(FolderCheck.date(e.value)?.toString()), setOf(l.number)) }.filter { it in papers }.toSet()
                    var fits = said.intersect(fair) + booked
                    val named = days + numbers + ownDays + ownNumbers
                    if (fits.isEmpty() && named.isEmpty()) {
                        // It names no day and no train: the way that it prints, or the days that it is valid.
                        fits = fair
                        if (fits.size > 1 && s.validity.start.isNotEmpty()) fitting(base, setOf(s.validity.start), emptySet()).intersect(fits).let { if (it.isNotEmpty()) fits = it }
                        if (fits.size > 1 && s.direction.isNotEmpty()) byWay().first.intersect(fits).let { if (it.isNotEmpty()) fits = it }
                    }
                    val other = elsewhere(base, startDays(f.detail) + ownDays, numbers + ownNumbers)
                    // Nothing says that one ticket has another day, so an order of one ticket is that one.
                    if (fits.isEmpty() && papers.size == 1 && !other) fits = papers.toSet()
                    if (other || fits.isEmpty() || fits.size > 1 && own.size < 2) { silent += line.entry.id; ask(line.entry.sourceId, papers); continue }
                    askOthers(line.entry.sourceId, base, own, fits)
                    cancelFits[line.entry.id] = fits
                    val first = papers.first { it in fits }
                    if (first != key) moves += Triple(key, first, line)
                    continue
                }
                if (s.direction.isNotEmpty() && ticketsOf(base).isEmpty()) continue
                decided += line.entry.sourceId to base
                val cards = cardsOf(base)
                val own = legs.filter { it.sourceId == line.entry.sourceId }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { e to it } }
                var days = cancelDays(f.detail)
                var legNumbers = if (f.leg.isNotBlank()) setOf(f.leg) else emptySet()
                val fromBooking = days.isEmpty() && legNumbers.isEmpty()
                if (fromBooking) {
                    days = own.mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() }.toSet()
                    legNumbers = own.mapNotNull { (_, l) -> l.number.takeIf { it.isNotBlank() } }.toSet()
                }
                val named = days.isNotEmpty() || legNumbers.isNotEmpty(); val starts = if (fromBooking) days else startDays(f.detail)
                var fits = if (named) fitting(base, days, legNumbers, starts) else emptySet()
                if (fits.isEmpty() && halfway(base, days, legNumbers, starts).isNotEmpty()) { silent += line.entry.id; ask(line.entry.sourceId, ticketsOf(base)); continue }
                if (fits.isEmpty() && s.direction.isNotEmpty()) {
                    val (way, open) = byWay()
                    fits = way
                    if (fits.isEmpty()) { silent += line.entry.id; ask(line.entry.sourceId, open); continue }
                }
                if (fits.isEmpty() && ticketsOf(base).size > 1 && (legNumbers.isNotEmpty() || fromBooking && named || f.scope == TermFact.LEG)) {
                    // It names a train or a day that no ticket of the order has, or it speaks of one journey and does not say which.
                    silent += line.entry.id; ask(line.entry.sourceId, ticketsOf(base)); continue
                }
                val codeOnly = f.agreement_kind in tickets && !named && s.direction.isEmpty() && s.validity.start.isEmpty() && s.validity.end.isEmpty() && s.journey.isEmpty() && own.isEmpty() && f.detail["journey"].isNullOrBlank() && f.detail["direction"].isNullOrBlank()
                if (codeOnly && fits.isEmpty()) {
                    val ticketsAt = ticketsOf(base).filter { k -> groups[k].orEmpty().any { it.entry.sourceId != line.entry.sourceId && ofTicket(it) && it.entry.at <= line.entry.at } }
                    val ownPlans = bookingsByKey.filterKeys { (groupBase[it] ?: it) == base }.values.flatten()
                    val bookingsAt = (ownPlans + plans.mapNotNull { e -> Leg.of(e)?.let { e to it } }.filter { (_, l) -> belongs(l, base) })
                        .distinctBy { it.first.id }
                        .filter { (e, l) -> l.type == f.agreement_kind && !l.cancelled && e.fix != FolderEntry.GONE && e.sourceId != line.entry.sourceId && e.at <= line.entry.at }
                    val manyAt = ticketsAt.size > 1 || bookingsAt.distinctBy { FolderCheck.date(it.first.value)?.toString() }.size > 1 ||
                        bookingsAt.distinctBy { it.first.sourceId }.size > 1 && bookingsAt.distinctBy { (e, l) -> listOf(FolderCheck.date(e.value)?.toString(), Leg.plain(l.number), Leg.plain(l.from.name), Leg.plain(l.to.name)) }.size > 1
                    if (manyAt && rebooked(base, line.entry.sourceId, line.entry.at, bookingsAt)) {
                        silent += line.entry.id
                        ticketsOf(base).takeIf { it.isNotEmpty() }?.let { ask(line.entry.sourceId, it) }
                        continue
                    }
                }
                if (elsewhere(base, starts, legNumbers)) { silent += line.entry.id; ask(line.entry.sourceId, ticketsOf(base)); continue }
                // The line names one train, and the mail lists more cancelled ones.
                var more = false
                if (f.leg.isNotBlank() && fits.isNotEmpty()) for ((e, l) in own) {
                    if (l.number.isBlank() || Leg.plain(l.number) == Leg.plain(f.leg)) continue
                    val day = FolderCheck.date(e.value)?.toString()
                    val also = fitting(base, setOfNotNull(day), setOf(l.number))
                    if (also.isNotEmpty()) { fits = fits + also; more = true } else if (day == null) ask(line.entry.sourceId, ticketsOf(base))
                }
                if (fits.isNotEmpty()) askOthers(line.entry.sourceId, base, own, fits)
                if (fits.isEmpty() || fits.size == cards.size && !more) continue
                cancelFits[line.entry.id] = fits
                val first = cards.first { it in fits }
                if (first != key) moves += Triple(key, first, line)
            }
        }
        for ((from, to, line) in moves) {
            groups[from]?.removeAll { it.entry.id == line.entry.id && it.entry.sourceId == line.entry.sourceId }
            groups.getOrPut(to) { ArrayList() }.add(line)
        }
        for (k in groups.filterValues { it.isEmpty() }.keys) groups.remove(k)
        /** The cards that are cancelled, each with the mails that say so. */
        val marks = HashMap<String, LinkedHashSet<Long>>()
        fun mark(key: String, source: Long) { marks.getOrPut(key) { LinkedHashSet() } += source }
        for (base in groups.keys.map { groupBase[it] ?: it }.distinct()) {
            val cards = cardsOf(base)
            val cardIds = cards.mapNotNull { groupId[it] }.toSet()
            for (e in legs) {
                val l = Leg.of(e) ?: continue
                if (!l.cancelled || e.fix == FolderEntry.GONE || (e.sourceId to base) in decided) continue
                val idBelongs = (l.booking.isNotBlank() && l.booking in cardIds) ||
                    (l.number.isNotBlank() && cardIds.any { Leg.plain(l.number) == Leg.plain(it) })
                if (!idBelongs) continue
                // As a line does: after the person took out a cancellation of this order, it only asks.
                if (l.type in tickets && e.fix != FolderEntry.MINE && takenBefore(base, e)) {
                    personal += e.sourceId
                    ticketsOf(base).takeIf { it.isNotEmpty() }?.let { ask(e.sourceId, it) }
                    continue
                }
                val day = FolderCheck.date(e.value)?.toString().orEmpty()
                val days = if (day.isNotEmpty()) setOf(day) else emptySet()
                val numbers = if (l.number.isNotBlank()) setOf(l.number) else emptySet()
                val fits = fitting(base, days, numbers)
                // The booking of a ticket itself was changed to cancelled, and no other ticket has that train on that day.
                val own = if (e.sourceId in cancelSources) emptyList() else cards.filter { k -> groups[k].orEmpty().any { it.entry.sourceId == e.sourceId && ofTicket(it) } }
                val live = own.isNotEmpty() && (cards - own.toSet()).any { k -> bookingsByKey[k].orEmpty().any { (o, x) -> !x.cancelled && (day.isEmpty() || FolderCheck.date(o.value)?.toString() == day) && (l.number.isBlank() || Leg.plain(x.number) == Leg.plain(l.number)) } }
                val named = days.isNotEmpty() || numbers.isNotEmpty()
                when {
                    own.isNotEmpty() && !(live && named) -> own.forEach { mark(it, e.sourceId) }
                    fits.isEmpty() && named && ticketsOf(base).size > 1 || elsewhere(base, days, numbers) -> ask(e.sourceId, ticketsOf(base))
                    else -> meant(base, days, numbers).forEach { mark(it, e.sourceId) }
                }
            }
        }

        val checkedSources = mails.filter { it.place == FolderMail.IN }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            SourceRef(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.at, m.termsWhy, m.isPaper)
        }
        val failedReads = mails.filter { it.place == FolderMail.IN && it.termsWhy.isNotBlank() }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            FailedRead(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.termsWhy)
        }

        val wholeCancels = ArrayList<Pair<String, TermLine>>()
        val built = groups.entries.sortedBy { it.key }.map { (key, rawLines) ->
            val kind = groupKind[key] ?: "other"
            val id = groupId[key] ?: key.substringAfter(':')
            val sorted = rawLines.sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
            val personalKeys = sorted.filter { it.fact.effect != TermFact.WEB }.map { groupKey(it.fact) }.toSet()
            val states = LinkedHashMap<GroupKey, State>()
            val sig = groupSig[key] ?: Sig()
            fun state(k: GroupKey) = states.getOrPut(k) { State() }
            for (line in sorted) {
                val f = line.fact
                val k = groupKey(f)
                val st = state(k)
                if (line.entry.id in silent) { st.removed += line; continue }
                if (line.entry.fix == FolderEntry.GONE) {
                    st.main?.let { st.history += it }; st.main = null; st.conflict = null; st.adds.clear(); st.before.clear(); st.mineGone = line.entry
                    continue
                }
                if (line.entry.fix == FolderEntry.MINE) {
                    st.main?.takeIf { it.fact.summary != f.summary }?.let { st.before += it }
                    st.main = line; st.conflict = null; st.mineGone = null
                    continue
                }
                if (st.mineGone != null) { st.asks += line; continue }
                val cur = st.main
                if (cur != null && cur.mine) {
                    if (plain(cur.fact.summary) != plain(f.summary)) st.asks += line
                    continue
                }
                when (f.effect) {
                    TermFact.ADDS -> st.adds += line
                    TermFact.CANCELS -> {
                        if (cancels(line)) {
                            mark(key, line.entry.sourceId); st.removed += line
                            val fits = cancelFits[line.entry.id]
                            if (fits != null) {
                                fits.forEach { mark(it, line.entry.sourceId) }
                            } else {
                                val s = sigBySource[line.entry.sourceId] ?: Sig()
                                if (s.validity.start.isEmpty() && s.validity.end.isEmpty() && s.journey.isEmpty && s.direction.isEmpty()) {
                                    wholeCancels += (groupBase[key] ?: key) to line
                                }
                            }
                        } else {
                            val hit = st.adds.filter { groupKey(it.fact) == k }
                            st.removed += hit
                            st.adds.removeAll(hit)
                            if (hit.isEmpty()) st.removed += line
                        }
                    }
                    TermFact.WEB -> {
                        if (k in personalKeys) continue
                        if (cur != null && plain(cur.fact.summary) != plain(f.summary)) st.history += cur
                        st.main = line; st.conflict = null
                    }
                    TermFact.REPLACES -> {
                        if (cur != null && plain(cur.fact.summary) != plain(f.summary)) { st.before += cur; st.history += cur }
                        st.main = line; st.conflict = null
                    }
                    else -> {
                        if (cur == null) { st.main = line; st.conflict = null }
                        else if (plain(cur.fact.summary) == plain(f.summary)) {
                            if (cur.fact.effect == TermFact.WEB) { st.main = line }
                            else st.main = line
                        } else if (cur.entry.confirmed && line.entry.confirmed) {
                            st.adds += cur; st.main = line; st.conflict = null
                        } else {
                            st.conflict = cur
                            st.main = line
                        }
                    }
                }
            }
            val effective = ArrayList<TermLine>()
            val asks = ArrayList<TermLine>()
            val removed = ArrayList<TermLine>()
            val conflicts = ArrayList<TermConflict>()
            val history = ArrayList<TermLine>()
            for ((k, st) in states) {
                st.main?.let { m ->
                    val withBefore = if (st.before.isEmpty()) m else m.copy(before = st.before.sortedWith(compareBy({ it.entry.at }, { it.entry.id })))
                    effective += withBefore
                    st.conflict?.let { old -> conflicts += TermConflict(k.topic, k.scope, k.ref.takeIf { k.scope == TermFact.LEG }.orEmpty(), k.ref.takeIf { k.scope == TermFact.ITEM }.orEmpty(), old, m) }
                }
                effective += st.adds.sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
                asks += st.asks
                removed += st.removed
                history += st.history
            }
            val lineSources = (rawLines + asks + removed).map { it.source }.distinctBy { it.id }.sortedWith(compareBy({ it.at }, { it.id }))
            val termsLink = effective.firstOrNull { it.fact.terms_link.isNotBlank() }?.fact?.terms_link.orEmpty()
            val parties = groupParties[key].orEmpty().ifBlank { rawLines.firstNotNullOfOrNull { it.fact.parties.takeIf { p -> p.isNotBlank() } }.orEmpty() }
            Aggregate(key, kind, id, parties, effective, history, conflicts, asks, removed, termsLink, lineSources,
                groupBase[key] ?: key, sig.direction, sig.startDay)
        }
        for ((base, line) in wholeCancels) {
            val cancelAt = line.entry.at; val cancelId = line.entry.id
            for (a in built) {
                if (a.base != base) continue
                val older = groups[a.key].orEmpty().any { l ->
                    l.entry.at < cancelAt || (l.entry.at == cancelAt && l.entry.id <= cancelId)
                }
                if (older) mark(a.key, line.entry.sourceId)
            }
        }
        val ticketKinds = setOf("flight", "train", "bus", "boat")
        val nameOf = HashMap<String, String>(); val wayOf = HashMap<String, String>()
        val shortDay = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)
        for ((_, list) in built.filter { it.kind in ticketKinds && it.id.isNotEmpty() }.groupBy { "${it.kind}:${it.base}" }) {
            for (a in list) {
                val word = when (a.direction) { "out" -> "Way out"; "back" -> "Way back"; else -> "" }
                if (word.isEmpty()) continue
                wayOf[a.key] = word
                val day = FolderCheck.date(a.startDay)?.format(shortDay).orEmpty()
                nameOf[a.key] = listOf(word, day).filter { it.isNotEmpty() }.joinToString(", ")
            }
        }
        val by = HashMap<Pair<String, Long>, String>()
        val sayers = (lines.map { it.entry } + plans).groupBy { it.sourceId }
        fun other(key: String, source: Long) = groups[key].orEmpty().any { it.entry.sourceId != source && ofTicket(it) }
        val taken = cancelLines.filter(::settled).map { it.entry.sourceId }.toSet()
        /** What mail [s] says is cancelled, in any wording. Empty when the person took it out. */
        val sayings = sayers.keys.associateWith { s ->
            if (s in taken && s !in cancelSources) emptySet() else cancelLines.filter { it.entry.sourceId == s && !settled(it) }.map { l ->
                listOf(l.fact.agreement_kind, plain(l.fact.agreement_id), Leg.plain(l.fact.leg), cancelDays(l.fact.detail).sorted().joinToString(" "), l.fact.detail["direction"].orEmpty().trim().lowercase(), Leg.plain(l.fact.detail["journey"].orEmpty())).joinToString("|")
            }.toSet() + legs.filter { it.sourceId == s && it.fix != FolderEntry.GONE }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { l ->
                listOf(l.type, Leg.plain(l.number), e.value, Leg.plain(l.from.name.ifEmpty { l.from.code }), Leg.plain(l.to.name.ifEmpty { l.to.code }), plain(l.booking)).joinToString("|")
            } }
        }
        fun says(s: Long) = sayings[s].orEmpty()
        // A mail that says the same as one with an answer has that answer, the word of the person first.
        val answered = told.filter { it.answers }.map { it.mail }.toSet()
        val carried = sayers.keys.filter { it !in answered && says(it).isNotEmpty() }.mapNotNull { s ->
            told.filter { it.answers && says(it.mail) == says(s) }.let { l -> l.lastOrNull { it.by == CancelTold.YOU } ?: l.lastOrNull() }?.copy(mail = s)
        }
        val settledOnes = carried + told
        /** The tickets of which the person said something, and those that stand by it. */
        val spoken = HashSet<String>(); val stood = LinkedHashSet<String>()
        for (t in settledOnes) {
            val key = sourceGroup[t.ticket]?.get(t.order)
            if (key != null && (t.stands || t.answers && t.by == CancelTold.YOU)) spoken += key
            when {
                t.stands -> if (key != null) { stood += key; if (t.not) marks[key]?.remove(t.mail) }
                !t.answers || says(t.mail).isEmpty() -> Unit
                // None of the tickets that the question named. What the mail marks by itself was not one of them.
                t.ticket == 0L -> Unit
                key != null -> { mark(key, t.mail); by[key to t.mail] = t.by; if (t.by == CancelTold.YOU) stood -= key }
            }
        }
        // The person said of a ticket that it stands, so a later mail only asks, also when the model chose it.
        val reopened = HashSet<Long>()
        for (key in stood) for (s in marks[key].orEmpty().toList()) when (by[key to s]) {
            CancelTold.YOU -> Unit
            CancelTold.MODEL -> { marks[key]?.remove(s); reopened += s }
            else -> { marks[key]?.remove(s); ask(s, listOf(key)) }
        }
        // After a word of the person about a ticket, or about a mail that cancels none of them, no model decides on it.
        var anyTicket = settledOnes.any { it.answers && it.ticket == 0L && it.by == CancelTold.YOU }
        for (l in cancelLines) if (settled(l) && l.fact.agreement_kind in tickets) ticketsOf(orderOf[l.entry.id].orEmpty()).let { if (it.isEmpty()) anyTicket = true else spoken += it }
        for (e in takenBookings) groups.keys.map { groupBase[it] ?: it }.distinct().filter { belongs(Leg.of(e)!!, it) }.flatMap(::ticketsOf).let { if (it.isEmpty()) anyTicket = true else spoken += it }
        val cancelAsks = ArrayList<TicketCancel.Ask>()
        val wantKinds = HashMap<Long, MutableSet<String>>()
        for (l in cancelLines) if (l.entry.sourceId in cancelSources && l.fact.agreement_kind in tickets) wantKinds.getOrPut(l.entry.sourceId) { HashSet() } += l.fact.agreement_kind
        for (e in legs) if (e.fix != FolderEntry.GONE) Leg.of(e)?.takeIf { it.cancelled && it.type in tickets && (it.booking.isNotBlank() || e.sourceId in unclear) }?.let { wantKinds.getOrPut(e.sourceId) { HashSet() } += it.type }
        /** What mail [s] says of the cancelled trip: its days and the numbers of its trains. */
        fun said(s: Long): Triple<Set<String>, Set<String>, Set<String>> {
            val ls = cancelLines.filter { it.entry.sourceId == s }; val own = legs.filter { it.sourceId == s }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { e to it } }
            return Triple((ls.map { it.fact.agreement_id } + own.map { it.second.booking }).filter { it.isNotBlank() }.map(::plain).toSet(), ls.flatMap { cancelDays(it.fact.detail) }.toSet() + own.mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() },
                (ls.map { it.fact.leg } + own.map { it.second.number }).filter { it.isNotBlank() }.map(Leg::plain).toSet())
        }
        fun booking(e: FolderEntry, l: Leg) = listOf(l.type, l.number, e.value, listOf(l.from.name.ifEmpty { l.from.code }, l.to.name.ifEmpty { l.to.code }).filter { it.isNotEmpty() }.joinToString(" to "), l.booking.let { if (it.isEmpty()) "" else "code $it" }, l.people.joinToString(", ") { it.name }.let { if (it.isEmpty()) "" else "for $it" }).filter { it.isNotEmpty() }.joinToString(", ")
        /** [code]: the booking code is in the label, since the tickets to choose from have different ones. */
        fun ticket(a: Aggregate, code: Boolean = true): TicketCancel.Ticket {
            val papers = groups[a.key].orEmpty().filter(::ofTicket).map { it.entry.sourceId }.distinct()
            val trips = legs.filter { it.sourceId in papers && it.fix != FolderEntry.GONE }.mapNotNull { e -> Leg.of(e)?.let { e to it } }.sortedBy { it.first.value }
            val from = trips.firstOrNull()?.second?.from?.let { it.name.ifEmpty { it.code } }.orEmpty(); val to = trips.lastOrNull()?.second?.to?.let { it.name.ifEmpty { it.code } }.orEmpty()
            val journey = groups[a.key].orEmpty().filter(::ofTicket).firstNotNullOfOrNull { it.fact.detail["journey"]?.trim()?.takeIf { j -> j.isNotEmpty() } }.orEmpty()
            // A way that ends where it began says nothing.
            val way = if (from.isNotEmpty() && to.isNotEmpty() && Leg.plain(from) != Leg.plain(to)) "$from to $to" else journey
            val word = when (a.direction) { "out" -> "Way out"; "back" -> "Way back"; else -> "" }
            val day = FolderCheck.date(a.startDay)?.format(shortDay).orEmpty(); val first = papers.minWith(compareBy({ sayers.getValue(it).minOf { e -> e.at } }, { it }))
            val trip = listOf(way.ifEmpty { word }, day.replace(' ', '\u00A0')).filter { it.isNotEmpty() }
            return TicketCancel.Ticket(first, a.base, a.key, (trip + if (code) a.id else "").filter { it.isNotEmpty() }.joinToString(", "),
                (listOf(if (a.id.isEmpty()) "" else "booking code ${a.id}", word, a.parties) + a.effective.take(MOST_FACTS).map { "${it.fact.plainLabel}: ${it.fact.summary}" } + trips.map { (e, l) -> booking(e, l) } +
                    "its mail came on ${sourceFor(sayers.getValue(first).first()).fullDate}").filter { it.isNotEmpty() }, trip)
        }
        for ((s, kinds) in wantKinds) {
            val at = sayers.getValue(s).minOf { it.at }; val open = unclear[s]
            val again = s in reopened
            if (s in taken && open == null || !again && (settledOnes.any { it.mail == s && it.answers } || open == null && told.any { it.mail == s && it.not })) continue
            // A mail that marked a ticket of another paper, or the booking of a ticket itself that was changed, is no question.
            if (open == null && marks.any { (k, l) -> s in l && (other(k, s) || s !in cancelSources) }) continue
            val may = built.filter { a ->
                // A ticket that this mail marks already is settled.
                a.kind in tickets && other(a.key, s) && s !in marks[a.key].orEmpty() &&
                    if (open != null) a.key in open else a.kind in kinds && groups[a.key].orEmpty().any { it.entry.sourceId != s && ofTicket(it) && it.entry.at <= at }
            }.sortedWith(compareBy({ it.startDay }, { it.key }))
            // A ticket that is cancelled already can be the one that is meant, but with no other there is nothing to ask.
            if (may.all { !marks[it.key].isNullOrEmpty() }) continue
            val facts = cancelLines.filter { it.entry.sourceId == s }.map { l -> listOf(l.fact.summary, l.fact.agreement_id, l.fact.leg, l.fact.quote).filter { it.isNotBlank() }.joinToString(", ") } +
                legs.filter { it.sourceId == s }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { "cancelled: " + booking(e, it) } }
            cancelAsks += TicketCancel.Ask(sourceFor(sayers.getValue(s).first()), facts, may.map { a -> ticket(a, code = may.any { it.id != a.id }) },
                fresh = told.none { it.mail == s } && s !in personal && !anyTicket && may.none { it.key in spoken })
        }
        cancelAsks.sortWith(compareBy({ it.mail.at }, { it.mail.id }))
        // Two mails that say the same are one question, and the answer holds for both.
        val asked = HashSet<Set<String>>()
        cancelAsks.retainAll { says(it.mail.id).isEmpty() || asked.add(says(it.mail.id)) }
        fun markOf(a: Aggregate): TicketCancel.Mark? {
            val s = marks[a.key]?.minWithOrNull(compareBy({ if (by[a.key to it] == CancelTold.YOU) 0 else 1 }, { sayers.getValue(it).minOf { e -> e.at } }, { it })) ?: return null
            val t = if (groups[a.key].orEmpty().any(::ofTicket)) ticket(a) else null
            val (codes, days, numbers) = said(s); val trips = bookingsByKey[a.key].orEmpty().filter { it.first.sourceId != s }
            val v = span(groupSig[a.key]?.validity ?: Validity())
            val agrees = listOfNotNull("booking code".takeIf { plain(a.id) in codes }, "day".takeIf { days.any { d -> v != null && d >= v.from && d <= v.to || trips.any { (e, _) -> FolderCheck.date(e.value)?.toString() == d } } },
                (if (a.kind == "flight") "flight number" else "number").takeIf { trips.any { (_, l) -> l.number.isNotBlank() && Leg.plain(l.number) in numbers } })
            return TicketCancel.Mark(sourceFor(sayers.getValue(s).first()), t?.paper ?: 0L, a.base, by[a.key to s] ?: "", agrees,
                marks.getValue(a.key).filter { m -> carried.none { it.mail == m } }.map { it to by[a.key to it].orEmpty() })
        }
        /** The trains among [then] that mail [s] means. Empty when that is not sure. */
        fun meantBy(base: String, s: Long, until: Long, then: List<Pair<FolderEntry, Leg>>): List<Pair<FolderEntry, Leg>> {
            val ls = cancelLines.filter { it.entry.sourceId == s }; val own = legs.filter { it.sourceId == s }.mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { e to it } }
            fun day(e: FolderEntry) = FolderCheck.date(e.value)?.toString()
            val days = ls.flatMap { startDays(it.fact.detail) }.toSet() + own.mapNotNull { day(it.first) }
            val numbers = (ls.map { it.fact.leg } + own.map { it.second.number }).map(Leg::plain).filter { it.any(Char::isDigit) }
            val there = if (days.isEmpty()) then else then.filter { day(it.first) in days }
            // A train that is not in the folder says nothing of the others.
            if (numbers.isNotEmpty() && then.any { it.second.number.isNotBlank() }) return there.filter { (_, l) -> numbers.any { sameTrain(it, Leg.plain(l.number)) } }
            if (there.size < 2) return there
            if (numbers.isNotEmpty() || ls.any { it.fact.scope == TermFact.LEG && it.fact.detail["direction"].isNullOrBlank() }) return emptyList()
            // One way without its train: not when they are of more days, or when the last one ends where the first one began.
            val inOrder = there.sortedBy { it.first.value }; val from = inOrder.first().second.from; val to = inOrder.last().second.to
            val manyDays = there.distinctBy { day(it.first) }.size > 1
            val roundTrip = from.known && to.known && BookingTerms.near(from, to)
            if (ls.none { !it.fact.detail["direction"].isNullOrBlank() }) {
                // A code-only mail after a rebooking must not hide multiple distinct bookings under the same code.
                val many = manyDays || roundTrip || there.distinctBy { it.first.sourceId }.size > 1 &&
                    there.distinctBy { (e, l) -> listOf(day(e), Leg.plain(l.number), Leg.plain(l.from.name), Leg.plain(l.to.name)) }.size > 1
                return if (own.isEmpty() && numbers.isEmpty() && days.isEmpty() && many && rebooked(base, s, until, then)) emptyList() else there
            }
            return if (manyDays || roundTrip) emptyList() else there
        }
        /**
         * The trains that go with a mark, each with the time until which a booking is meant by it. Only what is sure: a mail that names a train or
         * a day means only that one, and where it stays open which of several trains is meant, none goes. A train that is hidden though it runs
         * is worse than one that is still named.
         */
        fun lostOf(a: Aggregate): Map<Long, Long> {
            val trips = bookingsByKey[a.key].orEmpty().filter { (e, l) -> l.type == a.kind && !l.cancelled && e.fix != FolderEntry.GONE }; val out = HashMap<Long, Long>()
            for (s in marks[a.key].orEmpty()) {
                val at = sayers.getValue(s).minOf { it.at }; val chosen = by[a.key to s] == CancelTold.YOU
                // The ticket that the person chose can have come after the mail that cancels. What was booked after both is a new one.
                val until = if (chosen) maxOf(at, settledOnes.filter { it.mail == s && it.answers }.maxOfOrNull { t -> sayers[t.ticket]?.maxOf { it.at } ?: at } ?: at) else at
                val then = trips.filter { (e, _) -> e.sourceId != s && e.at <= until }
                for ((e, _) in meantBy(a.base, s, until, then).ifEmpty { if (chosen && then.size == 1) then else emptyList() }) out[e.id] = maxOf(until, out[e.id] ?: 0)
            }
            return out
        }
        val own = built.filter { a -> a.kind in tickets && groups[a.key].orEmpty().any(::ofTicket) }
        val agreements = built.map { a ->
            val single = built.size == 1
            val sources = if (single) checkedSources.ifEmpty { a.sources } else a.sources.ifEmpty { checkedSources }
            val fails = if (single) failedReads else failedReads.filter { f -> a.sources.any { it.id == f.id } }
            Agreement(a.key, a.kind, a.id, a.parties, a.effective, a.history, a.conflicts, a.asks, a.removed,
                !marks[a.key].isNullOrEmpty(), a.termsLink, sources, fails, nameOf[a.key].orEmpty(), markOf(a), if (own.size > 1 && a in own) ticket(a).trip else emptyList(), wayOf[a.key].orEmpty(), if (a.kind in tickets) lostOf(a) else emptyMap())
        }
        return Result(agreements, unlinked.sortedWith(compareBy({ it.entry.at }, { it.entry.id })), failedReads, checkedSources, cancelAsks)
    }

    /** The most terms of a ticket that the decision model compares. */
    private const val MOST_FACTS = 12

    private class Aggregate(
        val key: String, val kind: String, val id: String, val parties: String,
        val effective: List<TermLine>, val history: List<TermLine>, val conflicts: List<TermConflict>,
        val asks: List<TermLine>, val removed: List<TermLine>,
        val termsLink: String, val sources: List<SourceRef>,
        val base: String = key, val direction: String = "", val startDay: String = "",
    )
}
