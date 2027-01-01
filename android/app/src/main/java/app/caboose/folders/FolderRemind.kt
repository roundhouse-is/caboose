package app.caboose.folders

import app.caboose.actions.MorningNotice
import app.caboose.actions.MorningWords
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
    /** Answers whether two appointment or deadline entries are the same one moved, and what the person said about two payments, by their ids as "a:b". */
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
    /** The birthdays of the calendar that the person left out, see [PeopleTake.Found.key], so that they are not offered again. */
    val leftOut: List<String> = emptyList(),
    /** ISO day (`YYYY-MM-DD`) the person chose as the start of Your bills mail reading. Blank uses 12 months back. */
    val billsSince: String = "",
    /** The mails that the person put into Your bills last. The page says what came of them until that is closed. */
    val added: List<Long> = emptyList(),
    /** Pairs of folders that the person kept apart, as "a:b" with the smaller number first. */
    val apart: List<String> = emptyList(),
    /** A folder that the person left whole until a new number comes, as the numbers sorted with a comma. */
    val splitSkip: String = "",
    /** What a folder was when the person left Close unproposed, until the next mail or step. */
    val closeSkip: String = "",
    /** How long each picture file rests after its server refused the look, by the file name. */
    val pictureRests: Map<String, app.caboose.scan.PictureRest> = emptyMap(),
    /** Which ticket a mail cancels, as the decision model or the person said, so it is asked once and no later mail undoes it. */
    val cancels: List<CancelTold> = emptyList(),
    /** The mails and papers whose numbers an earlier version read and [FolderWork.numbersAgain] went through, so each is asked about once. */
    val numbersRead: List<Long> = emptyList(),
    /** Pairs of "stepId:mailId" that the decision model already said do not answer the step, so they are not asked again. */
    val answeredRead: List<String> = emptyList(),
    /** The shop of this order was read by the shop that the mail names, see [app.caboose.shop.ShopSellers]. */
    val sellerRead: Boolean = false,
    /** How often that reading gave nothing. */
    val sellerTries: Int = 0,
    /** How often the server failed at it, so that it goes behind the others the next time. */
    val sellerFails: Int = 0,
    /** The mails of Your bills that an earlier version found no bill in were put back for one more reading, see [FolderWork.read]. */
    val billsAgain: Boolean = false,
    /** How often the newest bills without a kind were asked for it, see [FolderWork.kindsAgain]. At [FolderWork.KINDS] that is done. */
    val kinds: Int = 0,
    /** The person saw that the first look through the mailboxes of Your bills is done. */
    val billsDone: Boolean = false,
    /** The newest mail with which the folder was looked through for what a booking lacks, by the entry of the booking, see [FolderWork.lookAhead]. */
    val looked: Map<Long, Long> = emptyMap(),
    /** How often the mails of any age with the numbers of the folder were looked for. At [FolderWork.BACK_TRIES] that is done. */
    val backTries: Int = 0,
    /** The day of the last such try. Blank for a folder whose first search did it. */
    val backOn: String = "",
    /** There were more of them than one look takes, so only the newest are in. The page says so. */
    val backMore: Boolean = false,
    /** What stopped the last look, until one goes through. Null when all is well. */
    val stop: LookStop? = null,
    /** Whether the others still owe something, as asked with the newest mail, see [FolderOwed]. */
    val owed: Owed? = null,
    /** The person needs no news of what came up to this time. 0 when they never said so. */
    val unneeded: Long = 0,
    /** Bill entry ids split out of recurring series by the owner. */
    val splitFromSeries: List<Long> = emptyList(),
    /** Normalized merchant keys marked not recurring by the owner. */
    val notRecurring: List<String> = emptyList(),
    /** Normalized merchant keys marked as auto-pay by the owner. */
    val autoPayMerchants: List<String> = emptyList(),
    /** Single bill entry ids marked as auto-pay by the owner. */
    val autoPayBills: List<Long> = emptyList(),
    /** Normalized merchant keys explicitly marked not auto-pay by the owner (overrides DEBIT paper default). */
    val autoPayOffMerchants: List<String> = emptyList(),
    /** Single bill entry ids explicitly marked not auto-pay by the owner (overrides DEBIT paper or merchant default). */
    val autoPayOffBills: List<Long> = emptyList(),
    /** Owner-assigned plain category key per normalized merchant key. */
    val categoryOverrides: Map<String, String> = emptyMap(),
    /** Cached merchant category lookup results per normalized merchant key. */
    val merchantCategories: Map<String, BillCategories.CachedCategory> = emptyMap(),
    /** Source paper ids for care episodes the person archived. */
    val archivedEpisodes: List<Long> = emptyList(),
    /** Source paper ids for care episodes the person chose to keep active after completion. */
    val keptActiveEpisodes: List<Long> = emptyList(),
    /** Safety-net entry ids hidden from the Overview / Episode summary. Still shown on the episode and paper. */
    val hiddenSafetyNets: List<Long> = emptyList(),
) {
    fun say(keys: Collection<String>, day: LocalDate) = copy(said = (said - keys.toSet() + keys.map { it to (said[it] ?: "$day") }).entries.toList().takeLast(MOST).associate { it.key to it.value })
    fun move(about: String, to: LocalDate) = copy(moved = (moved - about - "$about$EVENING" + (about to "$to")).entries.toList().takeLast(MOST).associate { it.key to it.value }, out = emptyList())
    /** Moves it to the evening of [today]. It stands beside [moved] in a form that an earlier version passes over, and that goes with a step to another folder. */
    fun evening(about: String, today: LocalDate) = copy(moved = (moved - "$about$EVENING" + ("$about$EVENING" to "$today")).entries.toList().takeLast(MOST).associate { it.key to it.value }, out = emptyList())
    /** What **Later** does at the time [now] with a thing that [ends] on a day, see [MorningNotice.later]. */
    fun later(about: String, ends: LocalDate?, now: java.time.LocalDateTime): FolderTold =
        MorningNotice.later(ends, now).toLocalDate().let { if (it == now.toLocalDate()) evening(about, it) else move(about, it) }
    fun inEvening(about: String, today: LocalDate): Boolean = moved["$about$EVENING"] == "$today"
    /** The day until which Later hides [about]. What comes back this evening counts as tomorrow until then. */
    fun hidden(about: String, now: java.time.LocalDateTime): LocalDate? {
        val today = now.toLocalDate()
        if (inEvening(about, today) && now.toLocalTime() < MorningNotice.EVENING) return today.plusDays(1)
        return moved[about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }

    companion object {
        private const val MOST = 40
        private const val EVENING = ":evening"
        private val json = Json { ignoreUnknownKeys = true }
        fun of(f: Folder): FolderTold = if (f.told.isEmpty()) FolderTold() else runCatching { json.decodeFromString(serializer(), f.told) }.getOrDefault(FolderTold())
        fun write(t: FolderTold): String = json.encodeToString(serializer(), t)
    }
}

/**
 * One thing that is worth a notice from [at] on, until [end]. [about] is what it is about, which is also what Later moves, and [key] is this one
 * notice of it.
 */
data class Nudge(val kind: Kind, val about: String, val key: String, val at: ZonedDateTime, val end: ZonedDateTime?, val entry: FolderEntry?, val told: Boolean, /** It asks whether a bill is paid, see [FolderState.askedBills]. */ val question: Boolean = false) {
    /** In the order in which a notice leads with them. */
    enum class Kind { Moved, Turn, Silence, Change, Medicine, Trip }
    fun due(now: ZonedDateTime) = at <= now && (end == null || now < end)
    /** A change of a booking in the last day before it does not wait for tomorrow. */
    fun urgent(now: ZonedDateTime) = kind == Kind.Moved && now >= end!!.minusDays(1)
    /** The person moved it to this evening, so it does not wait for tomorrow either. */
    val evening get() = key.endsWith(EVENING)
    /** False for what costs nothing when it waits: an answer that did not come, a bill before its day, and a medicine before the day to order it. It stands under Your turn. */
    val rings get() = !(kind == Kind.Silence || kind == Kind.Medicine && key.endsWith(":$EARLY") || kind == Kind.Turn && key.endsWith(":$BEFORE") && entry?.let(FolderBill::of) != null)
    companion object { const val EVENING = "T18"; const val BEFORE = "before"; const val EARLY = "early" }
}

/** When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. */
class FolderRemind(private val s: FolderState, private val told: FolderTold, private val seenAt: Long, private val now: ZonedDateTime, /** Days that the card of a letter takes care of, as [day] writes them. */ private val cards: Set<String> = emptySet(), /** The phone's region, to say Redeem or Collect and the order line. */ private val region: String = Locale.getDefault().country, /** The trip of a trip folder, which adds its own notices. */ private val journey: Journey? = null, /** Those to come, which can move the order day of a medicine. */ private val trips: List<HealthOrders.Away> = emptyList()) {
    private val today = now.toLocalDate(); private val zone: ZoneId = now.zone
    private val closedRanges get() = HealthOrders.closed(s.health)
    private fun at(d: LocalDate, t: LocalTime = MORNING) = d.atTime(t).atZone(zone)

    /** The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too. */
    private val spoken = s.timeline.filter { it.said || it.label == FolderEntry.DONE }
    /** An advert of theirs is no news while something is owed, so it does not start the wait anew. */
    private val heardMails = told.owed?.takeIf { it.yes == true && it.since > 0 && it.mail == FolderOwed.mails(s).lastOrNull()?.id }?.let { o -> s.inside.filter { it.at <= o.since } } ?: s.inside
    private val theirs: LocalDate? = (heardMails.filter { !it.own }.map { it.at } + spoken.filter { it.label != FolderEntry.DONE }.map { it.at }).maxOrNull()?.let(s::day)
    private val last: LocalDate? = (heardMails.map { it.at } + spoken.map { it.at }).maxOrNull()?.let(s::day)

    /** The words about bookings, by what they are about. */
    private val said = HashMap<String, String>()

    /** The title of the follow-up ask, with the other side of the folder when it is known. */
    val ask: String get() = askTitle(s.other)
    /** The wait under the ask, with the folder that is waiting. */
    fun newsLine(folder: String): String = newsLine(quiet(), folder)

    /** Everything that is or will be worth a notice, also what was said already. */
    val all: List<Nudge> = if (told.off) emptyList() else (turn() + silence() + bookings() + changes() + medicines() + journeys()).sortedWith(compareBy({ it.kind }, { it.at }))

    /** What has to be said now. */
    val due: List<Nudge> = all.filter { !it.told && it.rings && it.due(now) }
    /** What is there now and can wait, said or not. */
    val waiting: List<Nudge> = all.filter { !it.rings && it.due(now) }.distinctBy { it.about }

    /** What a notice of now says: what is due, with what would come later today, since there is only one a day. What the person moved to the evening comes then. */
    val notice: List<Nudge> = if (due.isEmpty()) emptyList() else all.filter { it in due || !it.told && it.rings && !it.evening && it.at > now && it.at.toLocalDate() == today }.distinctBy { it.about }

    /** What stands open on the page, said or not. */
    fun open(kind: Nudge.Kind): Nudge? = all.filter { it.kind == kind && it.due(now) && told.hidden(it.about, now.toLocalDateTime()).let { d -> d == null || d <= today } }.maxByOrNull { it.at }
    /** The turn reminder of one step. */
    fun openTurn(entry: Long): Nudge? = all.filter { it.kind == Nudge.Kind.Turn && it.entry?.id == entry && it.due(now) && told.hidden(it.about, now.toLocalDateTime()).let { d -> d == null || d <= today } }.maxByOrNull { it.at }

    /** A booking is ahead, or changed, so a change of it may speak up once more. */
    val booked get() = coming.any { it.card.legType != Closing.APPOINTMENT } || all.any { it.kind == Nudge.Kind.Moved && now < it.end!! }

    /** The bookings and appointments of the folder, which have the two notices of [Ahead]. None when its reminders are off. */
    val ahead: List<Ahead.One> by lazy { if (told.off) emptyList() else Ahead.of(s, zone, cards) }
    /** Those of [ahead] that are still to come. */
    val coming get() = ahead.filter { !it.covered && !it.card.closed && it.card.at > now.toInstant() }

    /** When to look again, or null when nothing is ahead. */
    val next: ZonedDateTime? = all.filter { !it.told && it.rings && (it.end == null || now < it.end) }.mapNotNull { n ->
        var t = maxOf(n.at, now)
        if (told.day == "${t.toLocalDate()}" && !n.evening) {
            val soon = if (n.kind == Nudge.Kind.Moved && told.more != told.day) maxOf(t, n.end!!.minusDays(1)) else null
            t = soon?.takeIf { it.toLocalDate() == t.toLocalDate() } ?: at(t.toLocalDate().plusDays(1), QUIET_END)
        }
        // What is due now waits for a look at the mailbox or for the permission, and no clock helps with that.
        t = awake(t); t.takeIf { it > now && (n.end == null || it < n.end) }
    }.minOrNull()

    private class Stage(val name: String, val at: ZonedDateTime, val end: ZonedDateTime?)

    /** [stages] as reminders. One that was moved comes on that day, and what lay before it is over. */
    private fun nudges(kind: Nudge.Kind, about: String, e: FolderEntry?, stages: List<Stage>, then: (LocalDate) -> Stage = { Stage("$it", at(it), null) }): List<Nudge> {
        val d = told.moved[about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val l = if (told.inEvening(about, today)) listOf(Stage("$today${Nudge.EVENING}", at(today, MorningNotice.EVENING), at(today.plusDays(1), LocalTime.MIN))) + stages.filter { it.at.toLocalDate() > today }
            else if (d == null) stages else listOf(then(d)) + stages.filter { it.at.toLocalDate() > d }
        return l.map { x -> "$about:${x.name}".let { k -> Nudge(kind, about, k, x.at, x.end, e, k in told.said, question = e != null && s.askedBills.any { it.id == e.id }) } }
    }

    private fun turn(): List<Nudge> = (s.openSteps + s.askedBills).flatMap { e ->
        val by = FolderCheck.date(e.due) ?: return@flatMap emptyList(); if (day("step", "$by") in cards) return@flatMap emptyList()
        val about = "turn:${e.id}:$by"
        // A day that has passed is said only when the person moved it there.
        // A bill is said 3 days ahead, on its day and once on the day after, and nothing more until a paper or the person changes it.
        if (FolderBill.of(e) != null) return@flatMap nudges(Nudge.Kind.Turn, about, e, listOf(Stage(Nudge.BEFORE, at(by.minusDays(3)), at(by, LocalTime.MIN)), Stage("last", at(by), at(by.plusDays(1), LocalTime.MIN)), Stage("late", at(by.plusDays(1)), at(by.plusDays(2), LocalTime.MIN)))).filter { it.at.toLocalDate() <= by || e.id !in s.collectedBills }
        nudges(Nudge.Kind.Turn, about, e, listOf(Stage(Nudge.BEFORE, at(by.minusDays(1)), at(by, LocalTime.MIN)), Stage("last", at(by), at(by.plusDays(1), LocalTime.MIN))))
    }

    /** True when a day that the others promised has passed without a word from them. */
    val late: Boolean get() = s.promisedAll.any { e -> FolderCheck.date(e.value)?.let { p -> p < today && last?.let { p > it } == true } == true }

    private fun silence(): List<Nudge> {
        if (s.next?.yours == true) return emptyList()
        val since = last ?: return emptyList()
        val newest = FolderOwed.mails(s).lastOrNull(); val owed = told.owed?.takeIf { it.mail == newest?.id }
        // After "Not needed" only what came later is waited for. A wait that no entry tells of then needs the word of the decision model.
        val n = s.next?.takeIf { n -> told.unneeded == 0L || (n.entry?.at ?: newest?.at?.takeIf { owed?.yes == true } ?: 0) > told.unneeded }
        val promises = s.promisedAll.filter { it.at > told.unneeded }
        // The mails do not tell what the person heard on the phone or put right.
        val word = (promises + listOfNotNull(n?.entry)).any(FolderOwed::word)
        if (owed?.yes == false && !word) return emptyList()
        val open = owed?.yes == true && owed.from.isNotEmpty() && newest!!.at > told.unneeded
        if (n == null && promises.isEmpty() && !open) return emptyList()
        val promised = promises.mapNotNull { FolderCheck.date(it.value) }
        // It may be the answer. The page shows it, and nobody can say that there is none.
        val known = FolderKey.of(s.mails).senders
        if (s.waiting.any { !it.failed && FolderFit.sender(it.sender) in known && s.day(it.at) > since }) return emptyList()
        val dates = (promised + listOfNotNull(n?.by)).filter { it > since }.distinct()
        fun one(promise: LocalDate?, first: LocalDate): List<Nudge> {
            val about = "silence:$since:${promise?.takeIf { it > since } ?: ""}"
            val said = told.said.filterKeys { it.startsWith("$about:") }.values.minOrNull()?.let { LocalDate.parse(it) }
            return nudges(Nudge.Kind.Silence, about, null, listOfNotNull(Stage("1", at(first), null), said?.let { Stage("2", at(it.plusDays(WEEK)), null) }))
        }
        return if (dates.isEmpty()) one(null, maxOf(since.plusDays(WEEK), if (n == null && promises.isEmpty()) LocalDate.parse(owed!!.from) else since)) else dates.flatMap { one(it, it.plusDays(1)) }
    }

    /** What a later mail did to a booking. The booking itself, and an appointment, speak up through [Ahead]. */
    private fun bookings(): List<Nudge> {
        val t = trip ?: return emptyList()
        val came = s.came(seenAt)
        val old = if (t.stops.any { it.entry.sourceId in came }) FolderTrip.of(s.without(came.keys), zone, 1, doubts = false) else null
        fun before(x: Stop): Stop? = s.chain(x.entry).map { it.id }.let { ids -> old?.stops?.firstOrNull { it.entry.id in ids } }
        fun end(x: Stop) = t.begins(x).atZone(zone).let { if (x.time == null) at(it.toLocalDate().plusDays(1), LocalTime.MIN) else it }
        fun late(end: ZonedDateTime): (LocalDate) -> Stage = { x -> Stage("$x", maxOf(at(x, QUIET_END), minOf(at(x), end.minusHours(AHEAD))), end) }
        fun moved(about: String, e: FolderEntry, end: ZonedDateTime, words: String): List<Nudge> =
            nudges(Nudge.Kind.Moved, about, e, listOf(Stage("", awake(java.time.Instant.ofEpochMilli(came.getValue(e.sourceId).readAt).atZone(zone)), end)), late(end)).onEach { said[it.about] = words }
        val changed = t.stops.filter { it.entry.sourceId in came }.flatMap { x -> before(x)?.let { o -> change(o, x) }?.let { moved("moved:${x.entry.id}", x.entry, end(x), it) }.orEmpty() }
        val short = t.tight(now.toInstant()).flatMap { g ->
            val e = listOf(g.leaves, g.arrives).map { it.entry }.filter { it.sourceId in came }.maxByOrNull { it.at } ?: return@flatMap emptyList()
            val was = old?.tight(now.toInstant())?.firstOrNull { o -> o.arrives.entry.id == before(g.arrives)?.entry?.id && o.leaves.entry.id == before(g.leaves)?.entry?.id }
            if (was?.gap == g.gap) emptyList() else moved("tight:${e.id}", e, end(g.leaves), g.words)
        }
        return changed + short
    }

    /** The notices of a trip folder: a week before when something is open, and the receipts after. */
    private fun journeys(): List<Nudge> {
        val j = journey ?: return emptyList(); val f = j.frame; val a = f.first ?: return emptyList(); val b = f.last ?: a
        if (f.month) return emptyList(); val name = j.name
        val open = openWords()
        val week = if (open.isEmpty()) emptyList() else { val about = "trip:week:$a"; said[about] = "$name trip in a week. Still open: ${open.joinToString("; ")}."
            nudges(Nudge.Kind.Trip, about, null, listOf(Stage("week", at(a.minusDays(7), MORNING), at(a, LocalTime.MIN)))) }
        val after = if (j.receipts == 0) emptyList() else { val about = "trip:after:$b"; said[about] = "${if (j.receipts == 1) "1 receipt" else "${j.receipts} receipts"} from your $name trip to look at"
            nudges(Nudge.Kind.Trip, about, null, listOf(Stage("after", at(b.plusDays(1), MORNING), null))) }
        return week + after
    }

    /** What is still open before the trip: the steps that are the person's and what the others promised. */
    private fun openWords(): List<String> = s.openSteps.map { e -> MailText.header(e.words) + (FolderCheck.date(e.due)?.let { ", by ${TripFrame.short(it)}" } ?: "") } +
        s.promisedAll.mapNotNull { e -> MailText.header(e.words).ifBlank { null }?.let { w -> w + (FolderCheck.date(e.value)?.let { ", by ${TripFrame.short(it)}" } ?: "") } }

    /** With one booking it is no trip, and a change of it is said all the same. */
    private val trip get() = FolderTrip.of(s, zone, 1, doubts = false)

    /** Says whose clock it is when the phone shows another one. */
    private fun clock(x: Stop): String { val z = x.leg.from.zone; val rules = Zones.of(z); val t = x.day.atTime(x.time ?: LocalTime.NOON); return if (rules != null && rules.rules.getOffset(t) == zone.rules.getOffset(t)) "" else ", ${Zones.shown(z)}" }
    /** A flight with its number is known without where it goes. */
    private fun name(x: Stop): String = x.leg.let { l -> if (l.moves && l.number.isNotEmpty()) l.copy(to = Spot()).title() else if (l.type == Leg.STAY) "Check in at ${l.name.ifEmpty { "your hotel" }}" else l.title(x.entry.words) }
    private fun gate(l: Leg) = FolderTrip.clock(l.closes)?.let { "gate closes $it" }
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
        val o = HealthOrders.order(e.value, info, region, closedRanges, trips = trips)
        if (info.stage == "collect") return@flatMap emptyList()
        val by = o.orderBy ?: return@flatMap emptyList()
        val early = o.early ?: return@flatMap emptyList()
        val about = "med:${e.id}:$by"
        val stages = listOf(
            Stage(Nudge.EARLY, at(early), at(by, LocalTime.MIN)),
            Stage("day", at(by), null),
        )
        nudges(Nudge.Kind.Medicine, about, e, stages)
    }

    private fun changes(): List<Nudge> {
        val came = s.came(seenAt); val step = s.next?.takeIf { it.yours }?.entry
        // A bill in question is never the next step. One that a paper asks for again is said all the same, and else the soonest when nothing else is to do.
        val asked = s.askedBills.filter { e -> FolderBill.of(e)?.kind?.isNotEmpty() == true }.ifEmpty { if (step == null) s.askedBills.take(1) else emptyList() }.map { it.id }
        return s.timeline.filter { it.current && it.source == FolderEntry.MAIL && it.sourceId in came }.mapNotNull { e ->
            val end = when (e.kind) {
                // A bill without a day from a mail of long ago is on the page. It is no news.
                "step" -> if (e.id != step?.id && e.id !in asked || FolderBill.of(e) != null && e.due.isEmpty() && s.day(e.at) < today.minusDays(OLD_BILL)) return@mapNotNull null else FolderCheck.date(e.due)?.let { at(it.plusDays(1), LocalTime.MIN) }
                // Said once more is no change.
                "deadline", "appointment" -> FolderCheck.date(e.value)?.takeIf { s.timeline.firstOrNull { it.kind == e.kind && it.sure && it.at < e.at }?.value != e.value }?.let { at(it.plusDays(1), LocalTime.MIN) } ?: return@mapNotNull null
                "money" -> if (s.timeline.any { it.kind == "money" && it.at < e.at && FolderCheck.amount(it.value) == FolderCheck.amount(e.value) }) return@mapNotNull null else null
                else -> return@mapNotNull null
            }
            nudges(Nudge.Kind.Change, "change:${e.id}", e, listOf(Stage("", awake(java.time.Instant.ofEpochMilli(came.getValue(e.sourceId).readAt).atZone(zone)), end)))
        }.flatten()
    }

    /** The time up to which nothing is waited for any more once the person needs no news, see [FolderTold.unneeded]. */
    val heard: Long get() = maxOf(s.inside.maxOfOrNull { it.at } ?: 0, spoken.filter { it.label != FolderEntry.DONE }.maxOfOrNull { it.at } ?: 0)

    /** True when Later can still move [n] to tomorrow. */
    fun canMove(n: Nudge): Boolean = n.kind != Nudge.Kind.Moved || n.end!!.minusHours(AHEAD) >= at(today.plusDays(1), QUIET_END)

    /** True when the mail that ends the silence [n] is written. */
    fun ready(n: Nudge): Boolean = told.draft?.about == n.about

    /** What a notice says about [l], one line for each thing. A step, a day and its change are one thing. The question about a medical bill names none, so two of them with one day are asked about once. */
    fun lines(l: List<Nudge>): List<String> = l.sortedBy { n -> if (n.kind == Nudge.Kind.Change && n.entry?.let(FolderBill::of)?.kind?.isNotEmpty() == true) 0 else 1 }.distinctBy { if (it.about.startsWith("tight:")) it.about else it.entry?.id ?: it.about }.distinctBy { if (it.question) words(it) else it.key }.map(::words)

    /** The keys that say the same as [keys]: a change of a step goes with its turn unless it says something of its own, as a fee reminder does. */
    fun together(keys: Collection<String>): Set<String> {
        val out = keys.toMutableSet()
        val steps = all.filter { it.key in out && it.kind == Nudge.Kind.Turn && it.entry != null }.mapNotNull { it.entry?.id }.toSet()
        if (steps.isEmpty()) return out
        for (n in all) if (n.kind == Nudge.Kind.Change && n.entry?.id in steps && n.entry?.let { FolderBill.of(it)?.let(::paperCame) } == null) out += n.key
        return out
    }

    /** The day that [n] ends, or null when it has none. */
    fun ends(n: Nudge): LocalDate? = when (n.kind) {
        Nudge.Kind.Turn -> FolderCheck.date(n.entry!!.due)
        Nudge.Kind.Medicine -> order(n.entry!!).orderBy
        else -> null
    }
    private fun order(e: FolderEntry) = HealthOrders.order(e.value.ifBlank { e.words }, HealthOrders.parseInfo(e), region, closedRanges, s.patient, trips)

    /** The cases of the folder, read lazily only when a notice is about a bill. */
    private val cases: List<BillCase> by lazy { BillCases.of(s, zone, today) }
    /** The steps of medical bills, which no notice names. */
    private val medical: Set<Long> by lazy { cases.filter { it.medical }.flatMapTo(HashSet()) { c -> c.papers.map { it.step } + c.id } }
    private fun effectiveInfo(e: FolderEntry, i: FolderBill.Info): FolderBill.Info =
        cases.firstOrNull { c -> c.id == e.id || c.papers.any { it.step == e.id } }?.info ?: i
    private fun unnamed(e: FolderEntry, i: FolderBill.Info) = i.section == BillSections.MEDICAL || i.lock || e.id in medical
    /** "Water works, 84.20 EUR, due today", or the question whether it is paid. */
    private fun bill(e: FolderEntry, i: FolderBill.Info, asks: Boolean): String = effectiveInfo(e, i).let { eff ->
        (if (asks) MorningWords::paid else MorningWords::bill)(MailText.header(eff.from), FolderBill.sum(eff).orEmpty(), FolderCheck.date(e.due), today, unnamed(e, eff))
    }

    fun words(n: Nudge): String {
        if (n.kind == Nudge.Kind.Medicine) {
            val e = n.entry ?: return ""
            val action = HealthWords.orderAction(e.value.ifBlank { e.words }, s.patient)
            val by = order(e).orderBy
            return if (by == today) "$action today" else if (by != null) "$action by ${by.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))}" else action
        }
        val e = n.entry; val what = e?.words.orEmpty().let(MailText::header); val i = e?.let(FolderBill::of)
        if (n.question && (n.kind == Nudge.Kind.Turn || i?.let(::paperCame) == null)) return bill(e!!, i ?: FolderBill.Info(), asks = true)
        return when (n.kind) {
            Nudge.Kind.Turn -> if (i != null) bill(e!!, i, asks = false) else MorningWords.step(what, FolderCheck.date(e!!.due)!!, today)
            Nudge.Kind.Silence -> quiet() + (if (ready(n)) " A mail is ready" else "")
            Nudge.Kind.Moved, Nudge.Kind.Trip -> said.getValue(n.about)
            Nudge.Kind.Medicine -> ""
            Nudge.Kind.Change -> when (e!!.kind) {
                "step" -> if (i == null) "Your turn: $what" + (FolderCheck.date(e.due)?.let { ", by ${FolderState.on(it)}" } ?: "")
                    else paperCame(i)?.let { came -> if (unnamed(e, i)) came else "${bill(e, i, asks = false)}. $came" } ?: bill(e, i, asks = false).let { if (it.startsWith("A bill")) "A new" + it.drop(1) else "New bill: $it" }
                "money" -> "New amount: ${e.value}" + (if (what.isBlank()) "" else ", $what")
                else -> "New ${if (s.before(e)?.let { FolderState.timed(it, e) } == true) "time" else "date"}: ${FolderState.shown(e)}" + (if (what.isBlank()) "" else ", $what")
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
    fun quiet(): String = since?.let { "No news since $it." } ?: "No answer yet."
    private val since: String? get() = theirs?.let { it.format(if (it.year == today.year || it > today.minusMonths(6)) short else long) }

    private fun day(d: LocalDate) = when (d) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> "on ${FolderState.on(d)}" }

    companion object {
        /** Ends the ask for good, see [FolderCare.notNeeded]. */
        const val NOT_NEEDED = "Not needed"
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
        private const val WEEK = 7L
        private const val OLD_BILL = 30L
        /** An alarm may come up to an hour late, and the person needs time after that. */
        private const val AHEAD = 2L
        private val MORNING: LocalTime = LocalTime.of(9, 0)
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
