package app.caboose.folders

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.temporal.ChronoUnit

/** Pure display rules for the summary card and All terms: which rows show for a kind, deadlines counted in code, and urgency. */
object TermsView {
    data class Row(val label: String, val value: String, val line: AgreementTerms.TermLine, val conflict: AgreementTerms.TermConflict? = null) {
        val before get() = line.before.joinToString(", ") { it.fact.summary }.ifEmpty { "" }
    }
    data class Deadline(val label: String, val main: String, val date: LocalDate, val days: String, val level: String, val line: AgreementTerms.TermLine)
    data class Card(val title: String, val id: String, val deadline: Deadline?, val rows: List<Row>, val count: Int, val agreement: AgreementTerms.Agreement, val today: LocalDate, val ended: Boolean = false,
        /** Which ticket it is, when the folder has more than one: the way and the day, without what the title says already. */ val trip: String = "")

    private val travel = setOf("flight", "train", "bus", "boat", "stay", "car", "event")
    private val full = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val fullTime = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)
    private val shortTime = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)

    /** A ticket allows; a rental or a room asks the person to bring things and keep rules. */
    fun title(kind: String) = when (kind) {
        "flight", "train", "bus", "boat", "event" -> "What your ticket allows"
        "car" -> "What to bring and the rules"
        "stay" -> "What your booking allows"
        else -> "What this commits you to"
    }

    /** The adaptive key rows for each agreement kind, in the order of docs/design/terms-look.md. */
    fun keyTopics(kind: String): List<String> = when (kind) {
        "flight" -> listOf("allowance.bag_checked", "allowance.bag_cabin", "allowance.bag_underseat", "rights.changes", "plan_tier", "rights.refunds")
        "subscription" -> listOf("notice_cancel.notice", "notice_cancel.cancel_how", "notice_cancel.renewal", "price")
        "car" -> listOf("allowance.fuel", "allowance.mileage", "price.deposit", "bring", "included.excess", "excluded.excess")
        "purchase" -> listOf("dates_term", "included", "excluded", "rights.warranty")
        "insurance" -> listOf("included", "excluded", "included.excess", "excluded.excess", "deadlines.claim")
        "lease", "telecom" -> listOf("dates_term", "notice_cancel.notice", "notice_cancel.renewal", "price")
        "train", "bus", "boat" -> listOf("plan_tier", "dates_term", "rights.changes", "allowance", "allowance.bag_cabin", "allowance.bag_checked", "bring")
        "stay" -> listOf("deadlines.checkin", "deadlines.checkout", "rights.cancel_free", "price", "included")
        "event" -> listOf("deadlines.doors", "bring", "rights.refunds", "item_rules.bags", "item_rules.transfer")
        "other" -> listOf("plan_tier", "price", "included", "notice_cancel")
        else -> listOf("plan_tier", "price", "rights.changes", "rights.refunds", "allowance.bag_checked", "notice_cancel.notice")
    }

    /** The value a row shows: a departure day and time is said as departure, never as a bare time. */
    fun factValue(f: TermFact): String {
        val raw = f.detail["departs"]?.takeIf { it.isNotBlank() } ?: return f.summary
        val t = FolderCheck.time(raw) ?: FolderTrip.clock(raw) ?: return f.summary
        val from = f.detail["leaves_from"].orEmpty().trim()
        return "Leaves ${"%02d:%02d".format(t.hour, t.minute)}" + (if (from.isNotEmpty()) " at $from" else "")
    }

    fun dateOf(f: TermFact): LocalDate? {
        val keys = listOf("until", "end", "start", "window", "date", "cancel_by")
        for (k in keys) f.detail[k]?.let { v -> FolderCheck.date(v)?.let { return it } }
        return null
    }

    fun whenText(f: TermFact, date: LocalDate): String {
        val raw = listOf("until", "end", "start", "window", "date", "cancel_by").firstNotNullOfOrNull { k -> f.detail[k]?.takeIf { FolderCheck.date(it) != null } }.orEmpty()
        val time = FolderCheck.time(raw)
        return if (time != null) date.atTime(time).format(fullTime) else date.format(full)
    }

    fun shortWhen(f: TermFact, date: LocalDate): String {
        val raw = listOf("until", "end", "start", "window", "date", "cancel_by").firstNotNullOfOrNull { k -> f.detail[k]?.takeIf { FolderCheck.date(it) != null } }.orEmpty()
        val time = FolderCheck.time(raw)
        return if (time != null) date.atTime(time).format(shortTime) else date.format(short)
    }
    private val short = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    fun daysText(date: LocalDate, today: LocalDate): String {
        val d = ChronoUnit.DAYS.between(today, date)
        return when {
            d < 0 -> if (d == -1L) "Ended 1 day ago" else "Ended ${-d} days ago"
            d == 0L -> "Today"
            d == 1L -> "1 day left"
            else -> "$d days left"
        }
    }

    fun urgency(kind: String, date: LocalDate, today: LocalDate): String {
        val d = ChronoUnit.DAYS.between(today, date)
        return when {
            d < 0 -> "passed"
            d <= (if (kind in travel) 3 else 14) -> "urgent"
            else -> "later"
        }
    }

    private fun isDeadlineTopic(topic: String) =
        topic.startsWith("deadlines") || topic == "rights.cancel_free" || topic == "rights.withdrawal" || topic == "rights.return" ||
            topic == "notice_cancel.cancel_by" || topic == "notice_cancel.notice"

    fun deadline(a: AgreementTerms.Agreement, kind: String, today: LocalDate): Deadline? {
        val candidates = a.effective.mapNotNull { line ->
            if (!isDeadlineTopic(line.fact.topic)) return@mapNotNull null
            val date = dateOf(line.fact) ?: return@mapNotNull null
            line to date
        }.sortedWith(compareBy({ if (it.second < today) 1 else 0 }, { it.second }, { it.first.entry.at }))
        val pick = candidates.firstOrNull() ?: return null
        val (line, date) = pick
        val main = line.fact.summary.ifBlank { line.fact.plainLabel }
        return Deadline(line.fact.plainLabel, main, date, daysText(date, today), urgency(kind, date, today), line)
    }

    /** True only when the booking this agreement belongs to is found in [trip] and over; without one it still stands. */
    fun ended(a: AgreementTerms.Agreement, today: LocalDate, trip: FolderTrip? = null): Boolean {
        if (trip == null) return false
        val dates = a.effective.mapNotNull { dateOf(it.fact) }
        if (dates.any { !it.isBefore(today) }) return false
        val stops = trip.stops.filter { BookingTerms.matches(a, it, trip) }
        return stops.isNotEmpty() && stops.all { BookingTerms.over(it, today) }
    }

    fun card(a: AgreementTerms.Agreement, kind: String, today: LocalDate, trip: FolderTrip? = null, sameBring: (String, String) -> Boolean? = { _, _ -> null }): Card {
        val dl = deadline(a, kind, today)
        val conflictByTopic = a.conflicts.associateBy { it.second.entry.id }
        val order = keyTopics(kind)
        val rows = ArrayList<Row>()
        for (topic in order) {
            if (rows.size >= 4) break
            val matches = a.effective.filter { it.fact.topic == topic || (topic == "allowance" && it.fact.topic.startsWith("allowance")) }
            val picked: List<AgreementTerms.TermLine>
            val bringTopic = topic == "bring"
            if (bringTopic) {
                val all = ArrayList<AgreementTerms.TermLine>()
                all += matches
                for (c in a.conflicts) if (c.topic == "bring") { all += c.first; all += c.second }
                val newest = all.distinctBy { it.entry.id }.sortedWith(compareByDescending<AgreementTerms.TermLine> { it.entry.at }.thenByDescending { it.entry.id })
                val keep = app.caboose.calendar.BringLines.shown(newest.map { it.fact.summary }, sameBring)
                picked = keep.mapNotNull { s -> newest.firstOrNull { it.fact.summary == s } }
            } else picked = matches
            for (line in picked) {
                if (rows.size >= 4) break
                if (dl != null && line.entry.id == dl.line.entry.id) continue
                rows += Row(line.fact.plainLabel, factValue(line.fact), line, conflictByTopic[line.entry.id]?.takeUnless { bringTopic && sameBring(it.first.fact.summary.trim(), it.second.fact.summary.trim()) != null })
            }
        }
        // Unmatched facts still show in the card if the kind has room, keeping the model's plain labels.
        if (rows.isEmpty() && a.effective.isNotEmpty()) {
            a.effective.filter { dl == null || it.entry.id != dl.line.entry.id }.take(4).forEach { rows += Row(it.fact.plainLabel, factValue(it.fact), it, conflictByTopic[it.entry.id]) }
        }
        return Card(a.name.ifBlank { title(kind) }, a.id, dl, rows, a.effective.size, a, today, ended(a, today, trip), a.trip.filter { it.replace('\u00A0', ' ') !in a.name }.joinToString(", "))
    }

    fun scopeText(fact: TermFact, kind: String): String {
        if (fact.scope == TermFact.LEG && fact.leg.isNotEmpty()) {
            return when (kind) {
                "flight" -> "Flight " + fact.leg
                "train" -> "Train " + fact.leg
                else -> "Leg " + fact.leg
            }
        }
        if (fact.scope == TermFact.ITEM && fact.item.isNotEmpty()) return fact.item
        return ""
    }

    fun rowLine(row: Row, includeSource: Boolean): String =
        row.label + ": " + row.value + (if (row.before.isNotEmpty()) " (Before: ${row.before})" else "") +
            (if (includeSource) " [${row.line.source.name}, ${row.line.source.date.takeUnless { it.isBlank() } ?: row.line.source.date}]" else "")

    fun sourceLine(line: AgreementTerms.TermLine): String = "${line.source.name}, ${line.source.date}"
}
