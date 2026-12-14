package app.caboose.folders

import app.caboose.mail.MailText
import app.caboose.messages.Gate
import app.caboose.messages.Quiet
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The follow-up mail that the server wrote. [about] is the silence it is for, and [facts] a mark of the entries it was written from. [mail] is the [FolderMail] it answers. */
@Serializable
data class FolderDraft(val about: String, val facts: Int, val mail: Long, val to: String, val subject: String, val body: String)

/** What a folder knows about its reminders. Days are as 2027-01-04. It is kept with the folder, so a restore does not say everything once more. */
@Serializable
data class FolderTold(
    /** The person switched the reminders of this folder off. */
    val off: Boolean = false,
    /** The day of the last notice. There is one a day. */
    val day: String = "",
    /** What was said, or seen on the page, and on which day. */
    val said: Map<String, String> = emptyMap(),
    /** What the person moved with Later, and to which day. */
    val moved: Map<String, String> = emptyMap(),
    /** What the notice says that is out now. */
    val out: List<String> = emptyList(),
    val draft: FolderDraft? = null,
) {
    fun say(keys: Collection<String>, day: LocalDate) = copy(said = (said - keys.toSet() + keys.map { it to (said[it] ?: "$day") }).entries.toList().takeLast(MOST).associate { it.key to it.value })
    fun move(about: String, to: LocalDate) = copy(moved = (moved - about + (about to "$to")).entries.toList().takeLast(MOST).associate { it.key to it.value }, out = emptyList())

    companion object {
        private const val MOST = 40
        private val json = Json { ignoreUnknownKeys = true }
        fun of(f: Folder): FolderTold = if (f.told.isEmpty()) FolderTold() else runCatching { json.decodeFromString(serializer(), f.told) }.getOrDefault(FolderTold())
        fun write(t: FolderTold): String = json.encodeToString(serializer(), t)
    }
}

/**
 * One thing that is worth a notice from [at] on, until [end]. [about] is what it is about, which is also what Later moves, and [key] is this one
 * notice of it.
 */
data class Nudge(val kind: Kind, val about: String, val key: String, val at: ZonedDateTime, val end: ZonedDateTime?, val entry: FolderEntry?, val told: Boolean) {
    /** In the order in which a notice leads with them. */
    enum class Kind { Turn, Silence, Appointment, Change }
    fun due(now: ZonedDateTime) = at <= now && (end == null || now < end)
}

/** When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. */
class FolderRemind(private val s: FolderState, private val told: FolderTold, private val seenAt: Long, private val now: ZonedDateTime, /** Days that the card of a letter takes care of, as [day] writes them. */ private val cards: Set<String> = emptySet()) {
    private val today = now.toLocalDate(); private val zone: ZoneId = now.zone
    private fun at(d: LocalDate, t: LocalTime = MORNING) = d.atTime(t).atZone(zone)

    /** The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too. */
    private val spoken = s.timeline.filter { it.said }
    private val theirs: LocalDate? = (s.inside.filter { !it.own }.map { it.at } + spoken.filter { it.label != FolderEntry.DONE }.map { it.at }).maxOrNull()?.let(s::day)
    private val last: LocalDate? = (s.inside.map { it.at } + spoken.map { it.at }).maxOrNull()?.let(s::day)

    /** Everything that is or will be worth a notice, also what was said already. */
    val all: List<Nudge> = if (told.off) emptyList() else (turn() + silence() + appointments() + changes()).sortedWith(compareBy({ it.kind }, { it.at }))

    /** What has to be said now. */
    val due: List<Nudge> = all.filter { !it.told && it.due(now) }

    /** What a notice of now says: what is due, with what would come later today, since there is only one a day. A silence is never said ahead, because the answer can still come. */
    val notice: List<Nudge> = if (due.isEmpty()) emptyList() else all.filter { it in due || !it.told && it.kind != Nudge.Kind.Silence && it.at > now && it.at.toLocalDate() == today }.distinctBy { it.about }

    /** What stands open on the page, said or not. */
    fun open(kind: Nudge.Kind): Nudge? = all.filter { it.kind == kind && it.due(now) && told.moved[it.about].let { d -> d == null || d <= "$today" } }.maxByOrNull { it.at }

    /** When to look again, or null when nothing is ahead. */
    val next: ZonedDateTime? = all.filter { !it.told && (it.end == null || now < it.end) }.mapNotNull { n ->
        var t = maxOf(n.at, now)
        if (told.day == "${t.toLocalDate()}") t = at(t.toLocalDate().plusDays(1), QUIET_END)
        // What is due now waits for a look at the mailbox or for the permission, and no clock helps with that.
        t = awake(t); t.takeIf { it > now && (n.end == null || it < n.end) }
    }.minOrNull()

    private class Stage(val name: String, val at: ZonedDateTime, val end: ZonedDateTime?)

    /** [stages] as reminders. One that was moved comes on that day, and what lay before it is over. */
    private fun nudges(kind: Nudge.Kind, about: String, e: FolderEntry?, stages: List<Stage>, then: (LocalDate) -> Stage = { Stage("$it", at(it), null) }): List<Nudge> {
        val d = told.moved[about]?.let { LocalDate.parse(it) }
        val l = if (d == null) stages else listOf(then(d)) + stages.filter { it.at.toLocalDate() > d }
        return l.map { x -> "$about:${x.name}".let { k -> Nudge(kind, about, k, x.at, x.end, e, k in told.said) } }
    }

    private fun turn(): List<Nudge> {
        val n = s.next?.takeIf { it.yours } ?: return emptyList(); val e = n.entry ?: return emptyList(); val by = n.by ?: return emptyList(); if (day("step", "$by") in cards) return emptyList()
        val about = "turn:${e.id}:$by"
        // A day that has passed is said only when the person moved it there.
        return nudges(Nudge.Kind.Turn, about, e, listOf(Stage("before", at(by.minusDays(1)), at(by, LocalTime.MIN)), Stage("last", at(by), at(by.plusDays(1), LocalTime.MIN))))
    }

    /** True when the day that the others promised has passed without a word from them. */
    val late: Boolean get() = s.promised?.let { FolderCheck.date(it.value) }?.let { p -> p < today && last?.let { p > it } == true } == true

    private fun silence(): List<Nudge> {
        val n = s.next; if (n?.yours == true) return emptyList()
        val promise = n?.by ?: s.promised?.let { FolderCheck.date(it.value) }; val since = last ?: return emptyList()
        if (n == null && promise == null) return emptyList()
        // It may be the answer. The page shows it, and nobody can say that there is none.
        val known = FolderKey.of(s.mails).senders
        if (s.waiting.any { !it.failed && FolderFit.sender(it.sender) in known && s.day(it.at) > since }) return emptyList()
        val first = if (promise != null && promise > since) promise.plusDays(1) else since.plusDays(WEEK)
        val about = "silence:$since:${promise?.takeIf { it > since } ?: ""}"
        val said = told.said.filterKeys { it.startsWith("$about:") }.values.minOrNull()?.let { LocalDate.parse(it) }
        return nudges(Nudge.Kind.Silence, about, null, listOfNotNull(Stage("1", at(first), null), said?.let { Stage("2", at(it.plusDays(WEEK)), null) }))
    }

    private fun appointments(): List<Nudge> = s.timeline.filter { it.current && it.kind == "appointment" && day(it.kind, it.value) !in cards }.flatMap { e ->
        val d = FolderCheck.date(e.value) ?: return@flatMap emptyList(); val t = FolderCheck.time(e.value); val end = t?.let { at(d, it) } ?: at(d.plusDays(1), LocalTime.MIN)
        nudges(Nudge.Kind.Appointment, "appointment:${e.id}:${e.value}", e, listOf(Stage("before", at(d.minusDays(1), EVENING), end))) { x -> Stage("$x", maxOf(at(x, QUIET_END), minOf(at(x), end.minusHours(AHEAD))), end) }
    }

    /** What a later mail changed and the person has not seen on the page. The next thing the others do is not one of them. */
    private fun changes(): List<Nudge> {
        val came = s.inside.filter { it.foundAt > 0 && !it.own && it.readAt > seenAt }.associateBy { it.id }; val step = s.next?.takeIf { it.yours }?.entry
        return s.timeline.filter { it.current && it.source == FolderEntry.MAIL && it.sourceId in came }.mapNotNull { e ->
            val end = when (e.kind) {
                "step" -> if (e.id != step?.id) return@mapNotNull null else FolderCheck.date(e.due)?.let { at(it.plusDays(1), LocalTime.MIN) }
                // Said once more is no change.
                "deadline", "appointment" -> FolderCheck.date(e.value)?.takeIf { s.timeline.firstOrNull { it.kind == e.kind && it.sure && it.at < e.at }?.value != e.value }?.let { at(it.plusDays(1), LocalTime.MIN) } ?: return@mapNotNull null
                "money" -> if (s.timeline.any { it.kind == "money" && it.at < e.at && FolderCheck.amount(it.value) == FolderCheck.amount(e.value) }) return@mapNotNull null else null
                else -> return@mapNotNull null
            }
            nudges(Nudge.Kind.Change, "change:${e.id}", e, listOf(Stage("", awake(java.time.Instant.ofEpochMilli(came.getValue(e.sourceId).readAt).atZone(zone)), end)))
        }.flatten()
    }

    /** True when Later can still move [n] to tomorrow. */
    fun canMove(n: Nudge): Boolean = n.kind != Nudge.Kind.Appointment || n.end!!.minusHours(AHEAD) >= at(today.plusDays(1), QUIET_END)

    /** True when the mail that ends the silence [n] is written. */
    fun ready(n: Nudge): Boolean = told.draft?.about == n.about

    /** What a notice says about [l], one line for each thing. A step, a day and its change are one thing. */
    fun lines(l: List<Nudge>): List<String> = l.distinctBy { it.entry?.id ?: it.about }.map(::words)

    fun words(n: Nudge): String {
        val e = n.entry; val what = e?.words.orEmpty().let(MailText::header)
        return when (n.kind) {
            Nudge.Kind.Turn -> when (val by = FolderCheck.date(e!!.due)!!) { today -> "Today is the last day: $what"; today.plusDays(1) -> "$what, by tomorrow"; else -> if (by < today) "$what. It was due by ${FolderState.on(by)}" else "$what, by ${FolderState.on(by)}" }
            Nudge.Kind.Silence -> quiet() + (if (ready(n)) " A mail is ready" else "")
            Nudge.Kind.Appointment -> "${what.ifBlank { "An appointment" }} ${day(FolderCheck.date(e!!.value)!!)}" + (FolderCheck.time(e.value)?.let { " at $it" } ?: "")
            Nudge.Kind.Change -> when (e!!.kind) {
                "step" -> "Your turn: $what" + (FolderCheck.date(e.due)?.let { ", by ${FolderState.on(it)}" } ?: "")
                "money" -> "New amount: ${e.value}" + (if (what.isBlank()) "" else ", $what")
                else -> "New date: ${FolderState.shown(e)}" + (if (what.isBlank()) "" else ", $what")
            }
        }
    }

    /** How long nothing has come, or only that when no mail of theirs is in the folder. */
    fun quiet(): String = theirs?.let { "No news since ${it.format(if (it.year == today.year || it > today.minusMonths(6)) short else long)}." } ?: "No answer yet."

    private fun day(d: LocalDate) = when (d) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> "on ${FolderState.on(d)}" }

    companion object {
        fun day(kind: String, value: String) = "$kind:$value"
        private const val WEEK = 7L
        /** An alarm may come up to an hour late, and the person needs time after that. */
        private const val AHEAD = 2L
        private val MORNING: LocalTime = LocalTime.of(9, 0)
        private val EVENING: LocalTime = LocalTime.of(18, 0)
        /** The quiet hours that auto-replies have. */
        private val quiet = Quiet()
        private val QUIET_END: LocalTime = LocalTime.of(quiet.toHour, 0)
        private val short = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
        private val long = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

        fun asleep(t: ZonedDateTime) = Gate.inQuiet(quiet, t.hour)
        /** [t], or the end of the quiet hours that it falls in. */
        fun awake(t: ZonedDateTime): ZonedDateTime = if (!asleep(t)) t else (if (t.hour < quiet.toHour) t.toLocalDate() else t.toLocalDate().plusDays(1)).atTime(QUIET_END).atZone(t.zone)
    }
}
