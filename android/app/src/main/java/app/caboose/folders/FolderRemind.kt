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

/** The reply mail to a step. [step] is the [FolderEntry] it answers, [choice] the chosen option and the person's words, [mail] the mail it answers. */
@Serializable
data class ReplyDraft(val step: Long, val choice: String, val mail: Long, val to: String, val subject: String, val body: String)

/** A candidate receipt mail found in trip dates, offered with one tap and never added silently. */
@Serializable
data class ReceiptOffer(
    val account: String,
    val box: String,
    val uid: Long,
    val messageId: String,
    val subject: String,
    val sender: String,
    val senderName: String,
    val at: Long,
    val amount: String = "",
    /** True when the model judged it a trip receipt; false leaves it unticked by default in the picker. */
    val ticked: Boolean = true,
) {
    /** The key that "Not these" keeps, also when the mail has no Message-ID. */
    val key: String get() = messageId.ifBlank { "$account:$uid" }
}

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
    /** Answers whether two appointment or deadline entries are the same one moved, by their ids as "a:b". */
    val movedSame: Map<String, Boolean> = emptyMap(),
    /** What the notice says that is out now. */
    val out: List<String> = emptyList(),
    val draft: FolderDraft? = null,
    /** The replies that the server wrote for steps, kept until the step or the choice changes. */
    val replies: List<ReplyDraft> = emptyList(),
    /** The day of a second notice, for a booking that changed shortly before it. */
    val more: String = "",
    /** Trip-day receipt mails found in the mailbox, offered for one-tap add. */
    val receipts: List<ReceiptOffer> = emptyList(),
    /** Message keys dismissed with "Not these", so they are not offered again. */
    val notReceipts: List<String> = emptyList(),
    /** Ids of the papers already read for medicines and diagnoses, so none is read twice. */
    val health: List<Long> = emptyList(),
    /** Ids of health papers that had a Data Matrix code covered before leaving the phone. */
    val covered: List<Long> = emptyList(),
    /** Day the folder was closed (YYYY-MM-DD), cleared when reopened. */
    val closedOn: String = "",
    /** Term keys whose cancel row the person kept, so it does not come again for that term. */
    val kept: List<String> = emptyList(),
    /** ISO day (`YYYY-MM-DD`) the person chose as the start of Your bills mail reading. Blank uses 12 months back. */
    val billsSince: String = "",
    /** Pairs of folders that the person kept apart, as "a:b" with the smaller number first. */
    val apart: List<String> = emptyList(),
    /** A folder that the person left whole until a new number comes, as the numbers sorted with a comma. */
    val splitSkip: String = "",
    /** What a folder was when the person left Close unproposed, until the next mail or step. */
    val closeSkip: String = "",
    /** How long each picture file rests after its server refused the look, by the file name. */
    val pictureRests: Map<String, app.caboose.scan.PictureRest> = emptyMap(),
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
    enum class Kind { Moved, Turn, Silence, Appointment, Booking, Change, Medicine, Trip }
    fun due(now: ZonedDateTime) = at <= now && (end == null || now < end)
    /** A change of a booking in the last day before it does not wait for tomorrow. */
    fun urgent(now: ZonedDateTime) = kind == Kind.Moved && now >= end!!.minusDays(1)
}

/** When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. */
class FolderRemind(private val s: FolderState, private val told: FolderTold, private val seenAt: Long, private val now: ZonedDateTime, /** Days that the card of a letter takes care of, as [day] writes them. */ private val cards: Set<String> = emptySet(), /** The phone's region, to say Redeem or Collect and the order line. */ private val region: String = Locale.getDefault().country, /** The trip of a trip folder, which adds its own notices. */ private val journey: Journey? = null) {
    private val today = now.toLocalDate(); private val zone: ZoneId = now.zone
    private val closedRanges get() = HealthOrders.closed(s.health)
    private fun at(d: LocalDate, t: LocalTime = MORNING) = d.atTime(t).atZone(zone)

    /** The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too. */
    private val spoken = s.timeline.filter { it.said || it.label == FolderEntry.DONE }
    private val theirs: LocalDate? = (s.inside.filter { !it.own }.map { it.at } + spoken.filter { it.label != FolderEntry.DONE }.map { it.at }).maxOrNull()?.let(s::day)
    private val last: LocalDate? = (s.inside.map { it.at } + spoken.map { it.at }).maxOrNull()?.let(s::day)

    /** The words about bookings, by what they are about. */
    private val said = HashMap<String, String>()

    /** The title of the follow-up ask, with the other side of the folder when it is known. */
    val ask: String get() = askTitle(s.other)
    /** The wait under the ask, with the folder that is waiting. */
    fun newsLine(folder: String): String = newsLine(quiet(), folder)

    /** Everything that is or will be worth a notice, also what was said already. */
    val all: List<Nudge> = if (told.off) emptyList() else (turn() + silence() + appointments() + bookings() + changes() + medicines() + journeys()).sortedWith(compareBy({ it.kind }, { it.at }))

    /** What has to be said now. */
    val due: List<Nudge> = all.filter { !it.told && it.due(now) }

    /** What a notice of now says: what is due, with what would come later today, since there is only one a day. A silence is never said ahead, because the answer can still come. */
    val notice: List<Nudge> = if (due.isEmpty()) emptyList() else all.filter { it in due || !it.told && it.kind != Nudge.Kind.Silence && it.at > now && it.at.toLocalDate() == today }.distinctBy { it.about }

    /** What stands open on the page, said or not. */
    fun open(kind: Nudge.Kind): Nudge? = all.filter { it.kind == kind && it.due(now) && told.moved[it.about].let { d -> d == null || d <= "$today" } }.maxByOrNull { it.at }
    /** The turn reminder of one step. */
    fun openTurn(entry: Long): Nudge? = all.filter { it.kind == Nudge.Kind.Turn && it.entry?.id == entry && it.due(now) && told.moved[it.about].let { d -> d == null || d <= "$today" } }.maxByOrNull { it.at }

    /** A booking is ahead, or changed, so a change of it may speak up once more. */
    val booked get() = all.any { (it.kind == Nudge.Kind.Booking || it.kind == Nudge.Kind.Moved) && now < it.end!! }

    /** When to look again, or null when nothing is ahead. */
    val next: ZonedDateTime? = all.filter { !it.told && (it.end == null || now < it.end) }.mapNotNull { n ->
        var t = maxOf(n.at, now)
        if (told.day == "${t.toLocalDate()}") {
            val soon = if (n.kind == Nudge.Kind.Moved && told.more != told.day) maxOf(t, n.end!!.minusDays(1)) else null
            t = soon?.takeIf { it.toLocalDate() == t.toLocalDate() } ?: at(t.toLocalDate().plusDays(1), QUIET_END)
        }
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

    private fun turn(): List<Nudge> = s.openSteps.flatMap { e ->
        val by = FolderCheck.date(e.due) ?: return@flatMap emptyList(); if (day("step", "$by") in cards) return@flatMap emptyList()
        val about = "turn:${e.id}:$by"
        // A day that has passed is said only when the person moved it there.
        // A bill is said 3 days ahead, on its day and once on the day after, and nothing more until a paper or the person changes it.
        if (FolderBill.of(e) != null) return@flatMap nudges(Nudge.Kind.Turn, about, e, listOf(Stage("before", at(by.minusDays(3)), at(by, LocalTime.MIN)), Stage("last", at(by), at(by.plusDays(1), LocalTime.MIN)), Stage("late", at(by.plusDays(1)), at(by.plusDays(2), LocalTime.MIN))))
        nudges(Nudge.Kind.Turn, about, e, listOf(Stage("before", at(by.minusDays(1)), at(by, LocalTime.MIN)), Stage("last", at(by), at(by.plusDays(1), LocalTime.MIN))))
    }

    /** True when a day that the others promised has passed without a word from them. */
    val late: Boolean get() = s.promisedAll.any { e -> FolderCheck.date(e.value)?.let { p -> p < today && last?.let { p > it } == true } == true }

    private fun silence(): List<Nudge> {
        val n = s.next; if (n?.yours == true) return emptyList()
        val since = last ?: return emptyList()
        val promised = s.promisedAll.mapNotNull { FolderCheck.date(it.value) }
        if (n == null && promised.isEmpty()) return emptyList()
        // It may be the answer. The page shows it, and nobody can say that there is none.
        val known = FolderKey.of(s.mails).senders
        if (s.waiting.any { !it.failed && FolderFit.sender(it.sender) in known && s.day(it.at) > since }) return emptyList()
        val dates = (promised + listOfNotNull(n?.by)).filter { it > since }.distinct()
        fun one(promise: LocalDate?, first: LocalDate): List<Nudge> {
            val about = "silence:$since:${promise?.takeIf { it > since } ?: ""}"
            val said = told.said.filterKeys { it.startsWith("$about:") }.values.minOrNull()?.let { LocalDate.parse(it) }
            return nudges(Nudge.Kind.Silence, about, null, listOfNotNull(Stage("1", at(first), null), said?.let { Stage("2", at(it.plusDays(WEEK)), null) }))
        }
        return if (dates.isEmpty()) one(null, since.plusDays(WEEK)) else dates.flatMap { one(it, it.plusDays(1)) }
    }

    private fun appointments(): List<Nudge> = s.timeline.filter { it.current && it.kind == "appointment" && day(it.kind, it.value) !in cards }.flatMap { e ->
        val d = FolderCheck.date(e.value) ?: return@flatMap emptyList(); val t = FolderCheck.time(e.value); val end = t?.let { at(d, it) } ?: at(d.plusDays(1), LocalTime.MIN)
        nudges(Nudge.Kind.Appointment, "appointment:${e.id}:${e.value}", e, listOf(Stage("before", at(d.minusDays(1), EVENING), end))) { x -> Stage("$x", maxOf(at(x, QUIET_END), minOf(at(x), end.minusHours(AHEAD))), end) }
    }

    /**
     * The evening before each booking, and what a later mail did to one. The evening is that of the phone, since it tells where the person is,
     * and it is counted from the moment itself, whatever day the place has then.
     */
    private fun bookings(): List<Nudge> {
        val t = trip ?: return emptyList()
        val came = s.came(seenAt)
        val old = if (t.stops.any { it.entry.sourceId in came }) FolderTrip.of(s.without(came.keys), zone, 1, doubts = false) else null
        fun before(x: Stop): Stop? = s.chain(x.entry).map { it.id }.let { ids -> old?.stops?.firstOrNull { it.entry.id in ids } }
        fun end(x: Stop) = t.begins(x).atZone(zone).let { if (x.time == null) at(it.toLocalDate().plusDays(1), LocalTime.MIN) else it }
        fun late(end: ZonedDateTime): (LocalDate) -> Stage = { x -> Stage("$x", maxOf(at(x, QUIET_END), minOf(at(x), end.minusHours(AHEAD))), end) }
        fun moved(about: String, e: FolderEntry, end: ZonedDateTime, words: String): List<Nudge> =
            nudges(Nudge.Kind.Moved, about, e, listOf(Stage("", awake(java.time.Instant.ofEpochMilli(came.getValue(e.sourceId).readAt).atZone(zone)), end)), late(end)).onEach { said[it.about] = words }
        val ahead = t.stops.filter { !it.leg.cancelled && t.begins(it).atZone(zone).toLocalDate() !in travel() }.flatMap { x ->
            // The booking is the same when a later mail only says it once more.
            val about = "booking:${s.chain(x.entry).first().id}:${x.start}"; said[about] = ahead(x); val end = end(x)
            nudges(Nudge.Kind.Booking, about, x.entry, listOf(Stage("before", at(t.begins(x).atZone(zone).toLocalDate().minusDays(1), EVENING), end)), late(end))
        }
        val changed = t.stops.filter { it.entry.sourceId in came }.flatMap { x -> before(x)?.let { o -> change(o, x) }?.let { moved("moved:${x.entry.id}", x.entry, end(x), it) }.orEmpty() }
        val short = t.tight(now.toInstant()).flatMap { g ->
            val e = listOf(g.leaves, g.arrives).map { it.entry }.filter { it.sourceId in came }.maxByOrNull { it.at } ?: return@flatMap emptyList()
            val was = old?.tight(now.toInstant())?.firstOrNull { o -> o.arrives.entry.id == before(g.arrives)?.entry?.id && o.leaves.entry.id == before(g.leaves)?.entry?.id }
            if (was?.gap == g.gap) emptyList() else moved("tight:${e.id}", e, end(g.leaves), g.words)
        }
        return ahead + changed + short
    }
    private var days: List<LocalDate>? = null
    /** The days a trip notice is for, so the booking notices of their evenings are left out. */
    private fun travel(): List<LocalDate> = days ?: (journey?.let { j -> plan(j)?.second }.orEmpty()).also { days = it }
    private fun plan(j: Journey): Pair<TripPlan, List<LocalDate>>? {
        val f = j.frame; val a = f.first ?: return null; if (f.month) return null
        val p = TripPlan.of(f, trip?.booked().orEmpty(), j.hidden)
        return p to (listOf(a) + p.sections.drop(1).mapNotNull { it.stop.from } + listOfNotNull(f.last)).distinct().sorted()
    }

    /** The notices of a trip folder: the evening before each travel day, a week before when something is open, and the receipts after. */
    private fun journeys(): List<Nudge> {
        val j = journey ?: return emptyList(); val f = j.frame; val a = f.first ?: return emptyList(); val b = f.last ?: a
        val (p, travel) = plan(j) ?: return emptyList(); val t = trip; val name = j.name
        val eves = travel.flatMap { d ->
            val about = "$EVE$d"; said[about] = eve(j, p, t, d, a, b)
            nudges(Nudge.Kind.Trip, about, null, listOf(Stage("before", at(d.minusDays(1), EVENING), at(d, LocalTime.MIN))))
        }
        val open = openWords()
        val week = if (open.isEmpty()) emptyList() else { val about = "trip:week:$a"; said[about] = "$name trip in a week. Still open: ${open.joinToString("; ")}."
            nudges(Nudge.Kind.Trip, about, null, listOf(Stage("week", at(a.minusDays(7), MORNING), at(a, LocalTime.MIN)))) }
        val after = if (j.receipts == 0) emptyList() else { val about = "trip:after:$b"; said[about] = "${if (j.receipts == 1) "1 receipt" else "${j.receipts} receipts"} from your $name trip to look at"
            nudges(Nudge.Kind.Trip, about, null, listOf(Stage("after", at(b.plusDays(1), MORNING), null))) }
        return eves + week + after
    }

    /** What is still open before the trip: the steps that are the person's and what the others promised. */
    private fun openWords(): List<String> = s.openSteps.map { e -> MailText.header(e.words) + (FolderCheck.date(e.due)?.let { ", by ${TripFrame.short(it)}" } ?: "") } +
        s.promisedAll.mapNotNull { e -> MailText.header(e.words).ifBlank { null }?.let { w -> w + (FolderCheck.date(e.value)?.let { ", by ${TripFrame.short(it)}" } ?: "") } }

    private fun eve(j: Journey, p: TripPlan, t: FolderTrip?, d: LocalDate, a: LocalDate, b: LocalDate): String {
        fun stopOf(id: Long?) = id?.let { i -> t?.stops?.firstOrNull { it.entry.id == i } }
        if (d == a) return "${j.name} trip tomorrow." + (t?.beginning(d)?.firstOrNull()?.let { " First: ${doing(it)}." } ?: "")
        if (d == b) {
            val way = t?.stops?.filter { !it.leg.cancelled && it.leg.moves && it.day == d }?.minByOrNull { it.time ?: LocalTime.MAX }
            val back = t?.stops?.firstOrNull { !it.leg.cancelled && it.returns && it.endDay == d && way == null }
            return "Home tomorrow." + (way?.let { " ${viaWay(it)}." } ?: back?.let { " ${giveBack(it)}." }.orEmpty())
        }
        val i = p.sections.indexOfFirst { it.stop.from == d }; val from = p.sections.getOrNull(i - 1)?.stop?.place.orEmpty(); val to = p.sections.getOrNull(i)?.stop?.place.orEmpty()
        val day = p.sections[i].days.first(); val way = stopOf(day.hop)
        return when { way != null -> "Tomorrow $from to $to. ${viaWay(way)}."; day.gaps.any { it.kind == TripGap.HOP } -> "Tomorrow you go from $from to $to. No way in the folder yet."; else -> "Tomorrow $from to $to." }
    }
    private fun viaWay(x: Stop) = "${x.leg.type.replaceFirstChar(Char::uppercase)}${x.time?.let { " $it" }.orEmpty()} from ${TripFrame.town(x.leg.from)}"
    private fun place(x: Stop) = x.leg.from.name.removePrefix(x.leg.name).trim().ifEmpty { x.leg.from.name }.let { if (it.isEmpty()) "" else ", $it" }
    private fun doing(x: Stop): String = when {
        x.leg.moves -> viaWay(x)
        x.leg.type == Leg.CAR -> "pick up the rental car" + (x.time?.let { " at $it" } ?: "") + place(x)
        x.leg.type == Leg.STAY -> "check in at ${x.leg.name.ifEmpty { "your hotel" }}" + (x.time?.let { " from $it" } ?: "")
        else -> x.leg.title(x.entry.words).replaceFirstChar(Char::lowercase) + (x.time?.let { " at $it" } ?: "")
    }
    private fun giveBack(x: Stop): String = (if (x.leg.type == Leg.CAR) "Return the rental car" else "Check out of ${x.leg.name.ifEmpty { "your hotel" }}") + (x.endTime?.let { " by $it" } ?: "") + (if (x.leg.type == Leg.CAR) place(x) else "")

    /** With one booking it is no trip, and it has its evening before all the same. */
    private val trip get() = FolderTrip.of(s, zone, 1, doubts = false)

    /** Says whose clock it is when the phone shows another one. */
    private fun clock(x: Stop): String { val z = x.leg.from.zone; val rules = Zones.of(z); val t = x.day.atTime(x.time ?: LocalTime.NOON); return if (rules != null && rules.rules.getOffset(t) == zone.rules.getOffset(t)) "" else ", ${Zones.shown(z)}" }
    /** A flight with its number is known without where it goes. */
    private fun name(x: Stop): String = x.leg.let { l -> if (l.moves && l.number.isNotEmpty()) l.copy(to = Spot()).title() else if (l.type == Leg.STAY) "Check in at ${l.name.ifEmpty { "your hotel" }}" else l.title(x.entry.words) }
    private fun gate(l: Leg) = FolderTrip.clock(l.closes)?.let { "gate closes $it" }
    private fun ahead(x: Stop): String {
        val l = x.leg; val on = day(x.day)
        return name(x) + " " + on + when { l.moves -> (gate(l) ?: x.time?.let { "leaves $it" })?.let { ", $it${clock(x)}" }.orEmpty(); x.time == null -> ""; else -> (if (l.type == Leg.STAY) " from " else " at ") + x.time + clock(x) }
    }
    private fun change(o: Stop, x: Stop): String? {
        val name = if (x.leg.type == Leg.STAY) x.leg.title(x.entry.words) else name(x)
        if (x.leg.cancelled) return if (o.leg.cancelled) null else "$name ${day(o.day)} is cancelled"
        if (Bookings.sameStart(o.start, x.start)) return null
        val to = x.time?.toString().orEmpty(); val more = gate(x.leg)?.let { ", $it" }.orEmpty() + (if (to.isEmpty()) "" else clock(x))
        return if (o.day == x.day) "$name ${day(x.day)} moved from ${o.time} to $to$more" else "$name moved from ${FolderTrip.on(o.day)} to ${FolderTrip.on(x.day)}" + (if (to.isEmpty()) "" else " at $to") + more
    }

    /** What a later mail changed and the person has not seen on the page. The next thing the others do is not one of them. */
    /** The two reminders of a medicine in stage order: the early working day and the order day, both at 09:00. */
    private fun medicines(): List<Nudge> = s.health.filter { it.kind == "medicine" && it.sure && !it.gone }.flatMap { e ->
        val info = HealthOrders.parseInfo(e)
        val o = HealthOrders.order(e.value, info, region, closedRanges)
        if (info.stage == "collect") return@flatMap emptyList()
        val by = o.orderBy ?: return@flatMap emptyList()
        val early = o.early ?: return@flatMap emptyList()
        val about = "med:${e.id}:$by"
        val stages = listOf(
            Stage("early", at(early), at(by, LocalTime.MIN)),
            Stage("day", at(by), null),
        )
        nudges(Nudge.Kind.Medicine, about, e, stages)
    }

    private fun changes(): List<Nudge> {
        val came = s.came(seenAt); val step = s.next?.takeIf { it.yours }?.entry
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
    fun canMove(n: Nudge): Boolean = !(n.kind == Nudge.Kind.Trip && n.about.startsWith(EVE)) && (n.kind !in dated || n.end!!.minusHours(AHEAD) >= at(today.plusDays(1), QUIET_END))

    /** True when the mail that ends the silence [n] is written. */
    fun ready(n: Nudge): Boolean = told.draft?.about == n.about

    /** What a notice says about [l], one line for each thing. A step, a day and its change are one thing. */
    fun lines(l: List<Nudge>): List<String> = l.sortedBy { n -> if (n.kind == Nudge.Kind.Change && n.entry?.let(FolderBill::of)?.kind?.isNotEmpty() == true) 0 else 1 }.distinctBy { if (it.about.startsWith("tight:")) it.about else it.entry?.id ?: it.about }.map(::words)

    /** The keys that say the same as [keys]: a change of a step goes with its turn unless it says something of its own, as a fee reminder does. */
    fun together(keys: Collection<String>): Set<String> {
        val out = keys.toMutableSet()
        val steps = all.filter { it.key in out && it.kind == Nudge.Kind.Turn && it.entry != null }.mapNotNull { it.entry?.id }.toSet()
        if (steps.isEmpty()) return out
        for (n in all) if (n.kind == Nudge.Kind.Change && n.entry?.id in steps && n.entry?.let { FolderBill.of(it)?.let(::paperCame) } == null) out += n.key
        return out
    }

    fun words(n: Nudge): String {
        if (n.kind == Nudge.Kind.Medicine) {
            val e = n.entry ?: return ""
            val name = e.value.ifBlank { e.words }
            val action = HealthWords.orderAction(name, s.patient)
            val o = HealthOrders.order(name, HealthOrders.parseInfo(e), region, closedRanges, s.patient)
            val by = o.orderBy
            return if (by == today) "$action today" else if (by != null) "$action by ${by.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))}" else action
        }
        val e = n.entry; val what = e?.words.orEmpty().let(MailText::header)
        return when (n.kind) {
            Nudge.Kind.Turn -> if (FolderBill.of(e!!) != null) FolderCheck.date(e.due)!!.let { by -> if (by < today) "A bill is late" else if (by == today) "A bill is due today" else "A bill is due on ${by.format(DateTimeFormatter.ofPattern(if (by.year == today.year) "d MMMM" else "d MMMM yyyy", Locale.ENGLISH))}" }
                else when (val by = FolderCheck.date(e.due)!!) { today -> "Today is the last day: $what"; today.plusDays(1) -> "$what, by tomorrow"; else -> if (by < today) "$what. It was due by ${FolderState.on(by)}" else "$what, by ${FolderState.on(by)}" }
            Nudge.Kind.Silence -> quiet() + (if (ready(n)) " A mail is ready" else "")
            Nudge.Kind.Appointment -> "${what.ifBlank { "An appointment" }} ${day(FolderCheck.date(e!!.value)!!)}" + (FolderCheck.time(e.value)?.let { " at $it" } ?: "")
            Nudge.Kind.Booking, Nudge.Kind.Moved, Nudge.Kind.Trip -> said.getValue(n.about)
            Nudge.Kind.Medicine -> ""
            Nudge.Kind.Change -> when (e!!.kind) {
                "step" -> FolderBill.of(e)?.let(::paperCame) ?: "Your turn: $what" + (FolderCheck.date(e.due)?.let { ", by ${FolderState.on(it)}" } ?: "")
                "money" -> "New amount: ${e.value}" + (if (what.isBlank()) "" else ", $what")
                else -> "New date: ${FolderState.shown(e)}" + (if (what.isBlank()) "" else ", $what")
            }
        }
    }

    /** "A reminder came with a fee of 2.50 EUR": what a paper of a bill that asks again says, or null for an invoice. */
    internal fun paperCame(i: FolderBill.Info): String? {
        val fee = i.lines.filter { it.label != "claim" }.sumOf { BillTotals.cents(it.amount.filter { c -> c.isDigit() || c == '.' || c == ',' }) ?: 0L }
        val with = if (fee > 0) " with a fee of ${BillJoin.plain(fee)}" + i.currency.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty() else ""
        return when (i.kind) { BillJoin.REMINDER -> "A reminder came$with"; BillJoin.FINAL -> "A final notice came$with"; BillJoin.COLLECTOR -> "A letter from a collector came$with"; else -> null }
    }

    /** How long nothing has come, or only that when no mail of theirs is in the folder. */
    fun quiet(): String = theirs?.let { "No news since ${it.format(if (it.year == today.year || it > today.minusMonths(6)) short else long)}." } ?: "No answer yet."

    private fun day(d: LocalDate) = when (d) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> "on ${FolderState.on(d)}" }

    companion object {
        fun askTitle(who: String?): String = who?.trim()?.takeIf { it.isNotEmpty() }?.let { "Ask $it for news" } ?: "Ask for news"
        fun newsLine(quiet: String, folder: String): String = quiet.trimEnd('.').trimEnd() + (if (folder.isBlank()) "" else " · $folder")
        fun mailButton(ready: Boolean): String = if (ready) "Check the mail" else "Write the mail"
        /** A mail reminder's title today, as the ask that follows it. */
        fun mailAskTitle(title: String, titleToday: Boolean = true): String {
            val t = title.trim()
            if (!titleToday || t.isEmpty()) return askTitle(null)
            val who = when {
                t.startsWith("No reply from ", ignoreCase = true) -> t.drop("No reply from ".length).removeSuffix(" yet")
                t.startsWith("Could not check for a reply from ", ignoreCase = true) -> t.drop("Could not check for a reply from ".length)
                else -> t
            }.trim()
            return askTitle(who.ifEmpty { null })
        }
        fun day(kind: String, value: String) = "$kind:$value"
        private const val EVE = "trip:eve:"
        private const val WEEK = 7L
        /** An alarm may come up to an hour late, and the person needs time after that. */
        private const val AHEAD = 2L
        private val MORNING: LocalTime = LocalTime.of(9, 0)
        private val EVENING: LocalTime = LocalTime.of(18, 0)
        /** What has an hour of its own, after which nothing can be done. */
        private val dated = setOf(Nudge.Kind.Appointment, Nudge.Kind.Booking, Nudge.Kind.Moved)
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
