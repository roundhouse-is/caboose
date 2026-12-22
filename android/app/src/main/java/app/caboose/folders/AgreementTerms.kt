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
    data class SourceRef(val id: Long, val name: String, val date: String, val fullDate: String, val at: Long, val failed: String = "")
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
    )

    private data class Validity(val start: String = "", val end: String = "")
    private data class Route(val from: String, val to: String)
    private data class Journey(val routes: Set<Route> = emptySet(), val texts: Set<String> = emptySet()) {
        val isEmpty get() = routes.isEmpty() && texts.isEmpty()
    }
    private data class Sig(val validity: Validity = Validity(), val journey: Journey = Journey(), val direction: String = "", val startDay: String = "")
    private enum class Match { SAME, DIFFERENT, UNKNOWN }
    private val tickets = setOf("flight", "train", "bus", "boat")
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
    )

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
        link: (TermFact, List<String>) -> Boolean? = { _, _ -> null },
    ): Result {
        val mailById = mails.associateBy { it.id }
        fun sourceFor(e: FolderEntry): SourceRef = mailById[e.sourceId]?.let { m ->
            SourceRef(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.at, m.termsWhy)
        } ?: SourceRef(e.sourceId, "Paper", SourceLabel.date(e.at, zone), SourceLabel.date(e.at, zone, year = true), e.at)

        val lines = entries.filter { it.kind == TermFact.KIND }.mapNotNull { e -> TermFact.of(e)?.let { TermLine(e, it, sourceFor(e)) } }
            .sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
        val legs = entries.filter { it.kind == Leg.KIND }

        // Link each term line to an agreement key. A ticket under one order number is its own agreement when its validity or its journey differs.
        val sourceReplaces = lines.filter { it.fact.effect == TermFact.REPLACES }.map { it.entry.sourceId }.toSet()
        val legsBySource = legs.groupBy { it.sourceId }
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
        fun addGroup(base: String, id: String, line: TermLine) {
            val sig = sigBySource[line.entry.sourceId] ?: Sig()
            val kind = line.fact.agreement_kind.ifEmpty { "other" }
            val prior = sourceGroup[line.entry.sourceId]?.get(base)
            if (prior != null) {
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
            if (hit != null) groupSig[hit] = merged(groupSig[hit] ?: Sig(), sig, replaces)
            sourceGroup.getOrPut(line.entry.sourceId) { HashMap() }[base] = key
            groups.getOrPut(key) { ArrayList() }.add(line)
            if (line.fact.parties.isNotBlank()) groupParties.putIfAbsent(key, line.fact.parties)
        }
        fun legMatch(line: TermLine): FolderEntry? {
            val f = line.fact
            if (f.leg.isBlank()) return null
            val want = Leg.plain(f.leg)
            val day0 = day(f.detail["start"].orEmpty()) ?: mailById[line.entry.sourceId]?.let { FolderCheck.date(java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toString()) } ?: line.entry.at.let { FolderCheck.date(java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString()) }
            return legs.mapNotNull { e -> Leg.of(e)?.takeIf { Leg.plain(it.number) == want }?.let { l -> e to l } }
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
            bookingsByKey[k] = legs.mapNotNull { e -> Leg.of(e)?.let { e to it } }.filter { it.first.sourceId in srcs }
        }
        val cancelSources = groups.values.flatten().filter { l ->
            val f = l.fact
            f.effect == TermFact.CANCELS && (f.topic == "agreement" || f.topic == "notice_cancel.cancel") &&
                l.entry.fix != FolderEntry.GONE && l.entry.fix != FolderEntry.MINE
        }.map { it.entry.sourceId }.toSet()
        fun cardsOf(base: String) = groups.keys.filter { (groupBase[it] ?: it) == base }.sorted()
        fun meant(base: String, days: Set<String>, leg: Set<String>): Set<String> {
            val cards = cardsOf(base)
            if (cards.isEmpty()) return emptySet()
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
            val fits = when {
                wantedDays.isNotEmpty() && numbers.isNotEmpty() && both.isNotEmpty() -> both
                else -> dayFits + legFits
            }
            return if (fits.isNotEmpty() && fits.size < cards.size) fits else cards.toSet()
        }
        val cancelFits = HashMap<Long, Set<String>>()
        val moves = ArrayList<Triple<String, String, TermLine>>()
        val decided = HashSet<Pair<Long, String>>()
        for ((key, rawLines) in groups.entries.toList()) {
            for (line in rawLines.toList()) {
                val f = line.fact
                if (f.effect != TermFact.CANCELS || !(f.topic == "agreement" || f.topic == "notice_cancel.cancel")) continue
                if (line.entry.fix == FolderEntry.GONE || line.entry.fix == FolderEntry.MINE) continue
                val s = sigBySource[line.entry.sourceId] ?: Sig()
                if (s.validity.start.isNotEmpty() || s.validity.end.isNotEmpty() || !s.journey.isEmpty || s.direction.isNotEmpty()) continue
                decided += line.entry.sourceId to (groupBase[key] ?: key)
                var days = cancelDays(f.detail)
                var legNumbers = if (f.leg.isNotBlank()) setOf(f.leg) else emptySet()
                if (days.isEmpty() && legNumbers.isEmpty()) {
                    val own = legs.filter { it.sourceId == line.entry.sourceId }
                        .mapNotNull { e -> Leg.of(e)?.takeIf { it.cancelled }?.let { e to it } }
                    days = own.mapNotNull { (e, _) -> FolderCheck.date(e.value)?.toString() }.toSet()
                    legNumbers = own.mapNotNull { (_, l) -> l.number.takeIf { it.isNotBlank() } }.toSet()
                }
                if (days.isEmpty() && legNumbers.isEmpty()) continue
                val base = groupBase[key] ?: key
                val cards = cardsOf(base)
                val fits = meant(base, days, legNumbers)
                if (fits.isNotEmpty() && fits.size < cards.size) {
                    cancelFits[line.entry.id] = fits
                    val first = cards.first { it in fits }
                    if (first != key) moves += Triple(key, first, line)
                }
            }
        }
        for ((from, to, line) in moves) {
            groups[from]?.removeAll { it.entry.id == line.entry.id && it.entry.sourceId == line.entry.sourceId }
            groups.getOrPut(to) { ArrayList() }.add(line)
        }
        for (k in groups.filterValues { it.isEmpty() }.keys) groups.remove(k)
        val bookingCancelledKeys = HashSet<String>()
        for (base in groups.keys.map { groupBase[it] ?: it }.distinct()) {
            val cards = cardsOf(base)
            val cardIds = cards.mapNotNull { groupId[it] }.toSet()
            for (e in legs) {
                val l = Leg.of(e) ?: continue
                if (!l.cancelled || (e.sourceId to base) in decided) continue
                val idBelongs = (l.booking.isNotBlank() && l.booking in cardIds) ||
                    (l.number.isNotBlank() && cardIds.any { Leg.plain(l.number) == Leg.plain(it) })
                if (!idBelongs) continue
                val day = FolderCheck.date(e.value)?.toString().orEmpty()
                val days = if (day.isNotEmpty()) setOf(day) else emptySet()
                val numbers = if (l.number.isNotBlank()) setOf(l.number) else emptySet()
                bookingCancelledKeys += meant(base, days, numbers)
            }
        }

        val checkedSources = mails.filter { it.place == FolderMail.IN }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            SourceRef(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.at, m.termsWhy)
        }
        val failedReads = mails.filter { it.place == FolderMail.IN && it.termsWhy.isNotBlank() }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            FailedRead(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.termsWhy)
        }

        val wholeCancels = ArrayList<Triple<String, Long, Long>>()
        val ruleCancelled = HashSet<String>()
        val built = groups.entries.sortedBy { it.key }.map { (key, rawLines) ->
            val kind = groupKind[key] ?: "other"
            val id = groupId[key] ?: key.substringAfter(':')
            val sorted = rawLines.sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
            val personalKeys = sorted.filter { it.fact.effect != TermFact.WEB }.map { groupKey(it.fact) }.toSet()
            val states = LinkedHashMap<GroupKey, State>()
            var cancelled = false
            val sig = groupSig[key] ?: Sig()
            fun state(k: GroupKey) = states.getOrPut(k) { State() }
            for (line in sorted) {
                val f = line.fact
                val k = groupKey(f)
                val st = state(k)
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
                        if (f.topic == "agreement" || f.topic == "notice_cancel.cancel") {
                            cancelled = true; st.removed += line
                            val fits = cancelFits[line.entry.id]
                            if (fits != null) {
                                ruleCancelled += fits
                            } else {
                                val s = sigBySource[line.entry.sourceId] ?: Sig()
                                if (s.validity.start.isEmpty() && s.validity.end.isEmpty() && s.journey.isEmpty && s.direction.isEmpty()) {
                                    wholeCancels += Triple(groupBase[key] ?: key, line.entry.at, line.entry.id)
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
            Aggregate(key, kind, id, parties, effective, history, conflicts, asks, removed, cancelled || key in bookingCancelledKeys, termsLink, lineSources,
                groupBase[key] ?: key, sig.direction, sig.startDay)
        }
        val wholeCancelled = HashSet<String>()
        for ((base, cancelAt, cancelId) in wholeCancels) {
            for (a in built) {
                if (a.base != base) continue
                val older = groups[a.key].orEmpty().any { l ->
                    l.entry.at < cancelAt || (l.entry.at == cancelAt && l.entry.id <= cancelId)
                }
                if (older) wholeCancelled += a.key
            }
        }
        val ticketKinds = setOf("flight", "train", "bus", "boat")
        val nameOf = HashMap<String, String>()
        val shortDay = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)
        for ((_, list) in built.filter { it.kind in ticketKinds && it.id.isNotEmpty() }.groupBy { "${it.kind}:${it.base}" }) {
            for (a in list) {
                val word = when (a.direction) { "out" -> "Way out"; "back" -> "Way back"; else -> "" }
                if (word.isEmpty()) continue
                val day = FolderCheck.date(a.startDay)?.format(shortDay).orEmpty()
                nameOf[a.key] = listOf(word, day).filter { it.isNotEmpty() }.joinToString(", ")
            }
        }
        val agreements = built.map { a ->
            val single = built.size == 1
            val sources = if (single) checkedSources.ifEmpty { a.sources } else a.sources.ifEmpty { checkedSources }
            val fails = if (single) failedReads else failedReads.filter { f -> a.sources.any { it.id == f.id } }
            Agreement(a.key, a.kind, a.id, a.parties, a.effective, a.history, a.conflicts, a.asks, a.removed,
                a.cancelled || a.key in wholeCancelled || a.key in ruleCancelled, a.termsLink, sources, fails, nameOf[a.key].orEmpty())
        }
        return Result(agreements, unlinked.sortedWith(compareBy({ it.entry.at }, { it.entry.id })), failedReads, checkedSources)
    }

    private class Aggregate(
        val key: String, val kind: String, val id: String, val parties: String,
        val effective: List<TermLine>, val history: List<TermLine>, val conflicts: List<TermConflict>,
        val asks: List<TermLine>, val removed: List<TermLine>, val cancelled: Boolean,
        val termsLink: String, val sources: List<SourceRef>,
        val base: String = key, val direction: String = "", val startDay: String = "",
    )
}
