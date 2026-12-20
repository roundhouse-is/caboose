package app.caboose.folders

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

        // Link each term line to an agreement key.
        val groups = LinkedHashMap<String, MutableList<TermLine>>()
        val groupKind = HashMap<String, String>()
        val groupId = HashMap<String, String>()
        val groupParties = HashMap<String, String>()
        val pending = ArrayList<TermLine>()
        fun addGroup(key: String, id: String, line: TermLine) {
            groups.getOrPut(key) { ArrayList() }.add(line)
            groupKind[key] = line.fact.agreement_kind.ifEmpty { "other" }
            groupId[key] = id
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

        val checkedSources = mails.filter { it.place == FolderMail.IN }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            SourceRef(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.at, m.termsWhy)
        }
        val failedReads = mails.filter { it.place == FolderMail.IN && it.termsWhy.isNotBlank() }.sortedWith(compareBy({ it.at }, { it.id })).map { m ->
            FailedRead(m.id, SourceLabel.name(m), SourceLabel.date(m.at, zone), SourceLabel.date(m.at, zone, year = true), m.termsWhy)
        }

        val built = groups.entries.sortedBy { it.key }.map { (key, rawLines) ->
            val kind = groupKind[key] ?: "other"
            val id = groupId[key] ?: key.substringAfter(':')
            val sorted = rawLines.sortedWith(compareBy({ it.entry.at }, { it.entry.id }))
            val personalKeys = sorted.filter { it.fact.effect != TermFact.WEB }.map { groupKey(it.fact) }.toSet()
            val states = LinkedHashMap<GroupKey, State>()
            var cancelled = false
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
            val legCancelled = legs.any { e -> Leg.of(e)?.let { it.cancelled && (it.booking == id || Leg.plain(it.number) == Leg.plain(id)) } == true }
            Aggregate(key, kind, id, parties, effective, history, conflicts, asks, removed, cancelled || legCancelled, termsLink, lineSources)
        }
        val agreements = built.map { a ->
            val single = built.size == 1
            val sources = if (single) checkedSources.ifEmpty { a.sources } else a.sources.ifEmpty { checkedSources }
            val fails = if (single) failedReads else failedReads.filter { f -> a.sources.any { it.id == f.id } }
            Agreement(a.key, a.kind, a.id, a.parties, a.effective, a.history, a.conflicts, a.asks, a.removed, a.cancelled, a.termsLink, sources, fails)
        }
        return Result(agreements, unlinked.sortedWith(compareBy({ it.entry.at }, { it.entry.id })), failedReads, checkedSources)
    }

    private class Aggregate(
        val key: String, val kind: String, val id: String, val parties: String,
        val effective: List<TermLine>, val history: List<TermLine>, val conflicts: List<TermConflict>,
        val asks: List<TermLine>, val removed: List<TermLine>, val cancelled: Boolean,
        val termsLink: String, val sources: List<SourceRef>,
    )
}
