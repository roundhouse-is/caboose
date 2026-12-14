package app.caboose.folders

import app.caboose.mail.Mime
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What has to happen next, and who has to do it. */
data class NextStep(val yours: Boolean, val words: String, /** The last day, or the day that was promised. */ val by: LocalDate?, val since: LocalDate, val entry: FolderEntry?)

/** Everything on the page that follows from the entries. Pure, so the same entries always give the same page. */
class FolderState(val mails: List<FolderMail>, entries: List<FolderEntry>, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val newest = entries.sortedWith(compareByDescending<FolderEntry> { it.at }.thenByDescending { it.id })
    private val now = newest.filter { it.current }
    private val byId = entries.associateBy { it.id }
    fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun mail(e: FolderEntry): FolderMail? = mails.firstOrNull { e.source == FolderEntry.MAIL && it.id == e.sourceId }

    val promised: FolderEntry? = now.firstOrNull { it.kind == "deadline" }
    /** Newest first. Numbers and people have a part of their own. */
    val timeline: List<FolderEntry> = newest.filter { it.kind != "number" && it.kind != "person" }
    val numbers: List<FolderEntry> = newest.filter { (it.kind == "number" || it.kind == "person") && (it.replacedBy == null || !it.sure) }.sortedWith(compareBy({ it.at }, { it.id }))
    val inside = mails.filter { it.place == FolderMail.IN }
    val waiting = mails.filter { it.place == FolderMail.WAITS }

    /** What took the place of [e], when it says something else. */
    fun changed(e: FolderEntry): FolderEntry? = byId[e.replacedBy]?.takeIf { it.value != e.value || it.kind == "step" }

    /** The number of this kind that was known before the doubtful [e]. */
    fun known(e: FolderEntry): FolderEntry? = numbers.firstOrNull { it.sure && it.label == "phone" && it.at < e.at && it.value != e.value }

    /** True when the last day of the step [e] had passed when a newer mail came. */
    private fun over(e: FolderEntry) = FolderCheck.date(e.due)?.let { d -> inside.any { !it.own && !it.failed && it.at > e.at && day(it.at) > d } } == true

    val next: NextStep? = now.filter { it.kind == "step" && !over(it) }.let { l ->
        val e = l.filter { it.who == "person" }.minWithOrNull(compareBy({ it.due.ifEmpty { "9999" } }, { it.id })) ?: l.firstOrNull()
            // Only doubtful ones are left, and what they ask for is not repeated here.
            ?: return@let newest.firstOrNull { it.kind == "step" && it.who == "person" && it.doubt == FolderEntry.NEW }?.let { NextStep(true, "Look at what is marked New", null, day(it.at), it) }
        val answered = inside.filter { it.own && it.at > e.at }.minOfOrNull { it.at }
        val promise = promised?.let { FolderCheck.date(it.value) }
        when {
            e.who != "person" -> NextStep(false, e.words, FolderCheck.date(e.due) ?: promise, day(e.at), e)
            answered != null -> NextStep(false, "You answered. Wait for $they", promise, day(answered), null)
            else -> NextStep(true, e.words, FolderCheck.date(e.due), day(e.at), e)
        }
    }

    /** The other side, by the name most of the mails have. */
    val they: String get() = inside.filter { !it.own }.groupingBy { it.senderName.ifBlank { Mime.domain(it.sender) } }.eachCount().maxByOrNull { it.value }?.key?.ifBlank { null } ?: "an answer"

    /** Where it stands in the app's own words. They say less than a model would, and nothing that is not in an entry. */
    fun own(): String {
        val n = next; val last = timeline.firstOrNull { it.current && it.kind == "event" }
        val first = when {
            n == null -> last?.let { "${on(day(it.at))}: ${it.words}." } ?: inside.firstOrNull()?.let { "The last mail came on ${on(day(it.at))}." } ?: "No mails yet."
            n.yours -> "Your turn: ${n.words}" + (n.by?.let { ", by ${on(it)}." } ?: ".")
            else -> "Waiting for $they since ${on(n.since)}."
        }
        val then = promised?.let { p -> FolderCheck.date(p.value)?.let { "${p.words.ifBlank { "Promised for" }}: ${on(it)}." } }
        return listOfNotNull(first, then).joinToString(" ")
    }

    /** What the model gets to write the sentences from. Only what holds now is in it. */
    fun facts(name: String): String = buildString {
        append("The matter: ").append(name).append("\nThe other side: ").append(they).append('\n')
        next?.takeIf { it.entry?.sure != false }?.let { n -> append("Next, ").append(if (n.yours) "the person has to act" else "the others have to act").append(", since ").append(on(n.since)).append(": ").append(n.words); n.by?.let { append(", by ").append(on(it)) }; append('\n') }
        for (e in timeline.filter { it.current && it.kind != "step" }.take(FACTS)) {
            append(e.kind).append(" (mail of ").append(on(day(e.at))).append("): ").append(e.words)
            if (e.value.isNotEmpty()) append(": ").append(shown(e))
            append('\n')
        }
    }

    /** True when every day, amount and number in [text] stands in an entry that holds now. */
    fun holds(text: String): Boolean {
        val days = (now.flatMap { listOf(it.value.takeIf { _ -> it.kind == "deadline" || it.kind == "appointment" }, it.due) }.mapNotNull { it?.let(FolderCheck::date) } + now.map { day(it.at) } + listOfNotNull(next?.since)).toSet()
        val seen = FolderDates.find(text)
        if (seen.any { s -> s.unsure || days.none { s.names(it) && (s.weekday == null || s.weekday == it.dayOfWeek) } }) return false
        if (FolderDates.weekdays(text).any { w -> days.none { it.dayOfWeek == w } }) return false
        val rest = seen.foldRight(text) { s, t -> t.replaceRange(s.at, " ") }
        val amounts = now.filter { it.kind == "money" }.mapNotNull { FolderCheck.amount(it.value) }
        val known = now.flatMap { tokens(it.words + " " + (if (it.kind == "number" || it.kind == "person") it.value else "")) + listOfNotNull(FolderCheck.time(it.value)?.toString()) }.toSet()
        return tokens(rest).all { t -> t in known || FolderCheck.amounts(t).singleOrNull()?.let { a -> amounts.any { it.compareTo(a) == 0 } } == true && t.none(Char::isLetter) }
    }

    /** [text] when it is short, whole and [holds], else null. */
    fun taken(text: String): String? = text.trim().replace(Regex("\\s+"), " ").takeIf { it.length in 10..400 && '{' !in it && holds(it) }

    companion object {
        private const val FACTS = 12
        private val token = Regex("[\\p{L}\\p{N}]+(?:[-/.,:][\\p{L}\\p{N}]+)*")
        private fun tokens(s: String) = token.findAll(s).map { it.value }.filter { t -> t.any(Char::isDigit) }.toList()
        private val full = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        fun on(d: LocalDate): String = d.format(full)

        /** The value of [e] for a person. */
        fun shown(e: FolderEntry): String = if (e.kind != "deadline" && e.kind != "appointment") e.value else
            FolderCheck.date(e.value)?.let { d -> on(d) + (FolderCheck.time(e.value)?.let { " at $it" } ?: "") } ?: e.value

        private fun base(host: String) = host.lowercase().split('.').takeLast(2).joinToString(".")

        /**
         * Marks what a stranger could have asked for and says which entry took the place of which. Only the time of the mail counts, so
         * the order in which the mails were read changes nothing.
         */
        fun settle(entries: List<FolderEntry>, mails: List<FolderMail>, zone: ZoneId = ZoneId.systemDefault()): List<FolderEntry> {
            val l = entries.sortedWith(compareBy({ it.at }, { it.id }))
            val byId = mails.associateBy { it.id }
            fun same(a: FolderEntry, b: FolderEntry) = a.value.filter(Char::isLetterOrDigit).equals(b.value.filter(Char::isLetterOrDigit), true)
            fun foreign(m: FolderMail) = m.hosts.split(' ').filter { it.isNotBlank() }.map(::base).toSet() - base(Mime.domain(m.sender))
            /** The other sites that [m] links to and no mail before it did. The first mail of a folder has nothing to be held against. */
            fun strange(m: FolderMail): Set<String> {
                val older = mails.filter { it.place == FolderMail.IN && !it.failed && it.at < m.at }.ifEmpty { return emptySet() }
                return foreign(m) - older.flatMap(::foreign).toSet()
            }
            /** Oldest first, so that a number is known only when the one before it was not doubtful. */
            fun asked(e: FolderEntry, before: List<FolderEntry>): Boolean {
                val m = byId[e.sourceId]; val money = l.filter { it.kind == "money" && it.sourceId == e.sourceId }
                return when (e.kind) {
                    "money" -> e.label == "asked"
                    "number" -> e.label in setOf("phone", "account", "address") && before.filter { it.sure && it.kind == "number" && it.label == e.label && it.at < e.at }
                        .let { old -> old.none { same(it, e) } && (old.isNotEmpty() || e.label == "account" || m?.failed == true) }
                    // Who may be forged can write what they like as the label, so the link and the amount count as well.
                    "step" -> e.who == "person" && (e.label == "pay" || m?.failed == true || money.any { it.label == "asked" } || m != null &&
                        (foreign(m).any { e.quote.contains(it, true) } || strange(m).isNotEmpty() && FolderCheck.amounts(e.quote).any { a -> money.any { FolderCheck.amount(it.value)?.compareTo(a) == 0 } }))
                    else -> false
                }
            }
            val marked = ArrayList<FolderEntry>()
            for (e in l) marked += if (e.doubt == FolderEntry.COMPARE) e.copy(replacedBy = null) else e.copy(doubt = if (asked(e, marked)) FolderEntry.NEW else "", replacedBy = null)
            val sure = marked.filter { it.sure }
            fun after(e: FolderEntry) = sure.filter { it.kind == e.kind && it.at > e.at }
            return marked.map { e ->
                e.copy(replacedBy = when (e.kind) {
                    "deadline", "step" -> after(e).maxOfOrNull { it.at }?.let { t -> after(e).first { it.at == t } }
                    // One that was over when the newer mail came has taken place.
                    "appointment" -> after(e).lastOrNull { n -> FolderCheck.date(e.value)?.let { it >= Instant.ofEpochMilli(n.at).atZone(zone).toLocalDate() } ?: true }
                    "number", "person" -> sure.firstOrNull { it.kind == e.kind && same(it, e) }?.takeIf { it.id != e.id }
                    else -> null
                }?.id)
            }
        }
    }
}
