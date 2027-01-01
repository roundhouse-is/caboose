package app.caboose.folders

import app.caboose.mail.MailText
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
class FolderState(val mails: List<FolderMail>, read: List<FolderEntry>, val zone: ZoneId = ZoneId.systemDefault(),
    /** The day it is, for what stands now: an absence whose day has passed is over. */
    private val today: LocalDate = Instant.now().atZone(zone).toLocalDate(),
    /** What was said about cancelled tickets, see [FolderTold.cancels]. Null where nobody looked: then no booking goes with its ticket, since the person may have said that it stands. */
    private val cancels: List<CancelTold>? = null,
    /** Whether the others owe something, see [FolderTold.owed]. Null where nobody looked: then every step says whose turn it is. */
    private val owed: Owed? = null) {
    private val all = BoardingCode.known(mails, read, zone)
    private val told = FolderPapers.counted(mails, live(all, mails)).let { l -> val gone = l.filter { it.gone }.map { it.id }.toSet(); val kept = l.filter { it.id !in gone && it.replacedBy !in gone }; val ids = kept.filterNot(::quiet).map { it.id }.toSet(); kept.map { if (it.replacedBy != null && it.replacedBy !in ids) it.copy(replacedBy = null) else it } }.let { RentalEnd.of(RentalSame.of(it, mails, zone), mails, zone) }
    private val entries = told.entries
    /** What may be the return of a rental or the start of another car, for the page to ask, see [RentalEnd]. */
    val rentalAsks: List<RentalEnd.Ask> get() = told.asks
    /** The returns that another mail tells, for the notices, see [Ahead]. */
    val rentalEnds: List<RentalEnd.End> get() = told.ends
    /** The entries the folder shows, after the person's corrections and take-outs. */
    val given: List<FolderEntry> get() = entries
    /** The bills that are none because the person said that there is nothing to pay, see [BillVendor.nothing]. */
    val nothing: Map<Long, FolderEntry> by lazy { BillVendor.nothing(mails, all) }
    private val ordered = entries.sortedWith(compareByDescending<FolderEntry> { it.at }.thenByDescending { it.id })
    /** Only a folder with a journey has the pages for every traveller that [BringSame.task] knows. What the person wrote or confirmed stays. */
    private val travels = all.any { Leg.of(it)?.moves == true }
    private fun boilerplate(e: FolderEntry) = travels && e.kind == "step" && e.source == FolderEntry.MAIL && e.fix.isEmpty() && !e.confirmed && e.words.isNotBlank() && BringSame.task(e.words).isEmpty()
    private val newest = ordered.filter { !health(it) && it.kind !in People.KINDS && it.kind != TermFact.KIND && it.kind != Closing.KIND && !quiet(it) && !boilerplate(it) }
    private val now = newest.filter { it.current }
    private val byId = entries.filterNot(::quiet).associateBy { it.id }
    /** Term facts, oldest first, including person edits. */
    val terms: List<FolderEntry> = ordered.filter { it.kind == TermFact.KIND && !it.gone }
    /** What the person closed of the bookings, see [Closing]. Only [FolderTrip] and [Ahead] read it. */
    val closings: List<Closing.Kept> = ordered.mapNotNull { e -> val c = Closing.of(e) ?: return@mapNotNull null; val d = FolderCheck.date(e.value) ?: return@mapNotNull null; Closing.Kept(c, e.words, d, FolderCheck.time(e.value)?.toString(), day(e.at),
        entries.filter { it.id in c.entries }.let { own -> entries.filter { o -> own.any { BookingTerms.apart(it, o) } } }.map { it.id }.toSet() - c.entries.toSet()) }
    /** Medicines, diagnoses, notices, candidate cards, the practice and the patient stay out of the ordinary page; only the health parts read them. */
    val health: List<FolderEntry> = ordered.filter { health(it) && !it.gone }
    /** The folder's people, the practice and patient included; the People part reads this list. */
    val people: List<FolderEntry> = ordered.filter { it.kind == "person" && !it.gone }
    /** The patient's name when this health folder is for someone else, or blank for the user's own folder. */
    val patient: String = health.firstOrNull { it.kind == "person" && it.label == "patient" && !it.gone }?.value?.trim().orEmpty()
    fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun mail(e: FolderEntry): FolderMail? = mails.firstOrNull { e.source == FolderEntry.MAIL && it.id == e.sourceId }
    /** True for a step or a promise that only says that somebody is away, which is no step at all. The page leaves it out. */
    fun quiet(e: FolderEntry): Boolean = absent(e, mail(e), all)
    /** What [e] came from, in a word: paper, letter or mail. */
    fun from(e: FolderEntry) = if (e.source == FolderEntry.LETTER) "letter" else if (mail(e)?.isPaper == true) "paper" else "mail"
    /**
     * True when the sentence of a doubtful [e] stands in its paper, but the reading went across the columns of the paper, so the check could
     * not find it whole. The page says so once for the paper, see [scrambled], and the row asks nothing.
     */
    fun unchecked(e: FolderEntry) = e.doubt == FolderEntry.COMPARE && !e.sure && mail(e)?.let { m ->
        val p = FolderPapers.speaker(m, mails)
        p.isPaper && FolderPapers.columns(p) && FolderCheck.scattered(p.text, e.quote)
    } == true
    /** The papers that have such entries, with those entries. */
    val scrambled: List<Pair<FolderMail, List<FolderEntry>>> by lazy { entries.filter { !it.gone && unchecked(it) }.let { l -> mails.mapNotNull { m -> l.filter { it.sourceId == m.id }.takeIf { it.isNotEmpty() }?.let { m to it } } } }
    /** True for a booking whose day stands nowhere in the paper or mail it came from. */
    fun dayless(e: FolderEntry) = e.kind == Leg.KIND && mail(e)?.let { !PlanCheck.dayIn(e.value, FolderPapers.speaker(it, mails).text) } == true

    val promised: FolderEntry? = now.firstOrNull { it.kind == "deadline" }
    /** Every current promise of the others, newest first. */
    val promisedAll: List<FolderEntry> = now.filter { it.kind == "deadline" }
    /** The day they promised, when it is no earlier than [since], the day the turn began. One before it was of an earlier round. */
    private fun promise(since: LocalDate) = promised?.let { FolderCheck.date(it.value) }?.takeIf { it >= since }
    /** Newest first. Numbers and people have a part of their own. */
    val timeline: List<FolderEntry> = newest.filter { it.kind != "number" && it.kind != "person" && it.kind != BillSubs.KIND && it.doubt != FolderEntry.ASKS }
    /** What speaks against a word of the person and waits for their answer. */
    val asks: List<FolderEntry> = newest.filter { it.doubt == FolderEntry.ASKS && !it.sure }
    /** The bills read from papers, oldest first, with what each said. See [FolderBill]. */
    val bills: List<Pair<FolderEntry, FolderBill.Info>> = entries.filter { !it.gone }.sortedWith(compareBy({ it.at }, { it.id })).mapNotNull { e -> FolderBill.of(e)?.let { e to it } }
    /** The cases that [bills] make. */
    val groups: List<BillJoin.Group> = BillJoin.groups(bills)
    /**
     * What says that a bill is paid, by the step of that bill. An entry names its bill. One of version 0.18.1 has only its words, which the bill
     * of every month shares: it is about the nearest earlier bill with these words and about no other. What the person wrote in words of their
     * own is about a bill when the folder held only that one.
     */
    private val payments: Map<Long, List<FolderEntry>> by lazy {
        val done = now.filter { it.kind == "event" && it.label == FolderEntry.DONE }.sortedWith(compareBy({ it.at }, { it.id }))
        // Two entries of 0.18.1 are about two bills, so each takes one that no other has.
        val taken = done.mapNotNull { BillMail.paidOf(it)?.step?.takeIf { s -> s != 0L } }.toHashSet()
        done.mapNotNull { d ->
            val said = BillMail.paidOf(d)
            if (said != null && said.step != 0L) return@mapNotNull said.step to d
            val before = bills.map { it.first }.filter { it.who == "person" && maxOf(it.at, if (it.mine) it.fixedAt else 0) <= d.at }
            val same = before.filter { plain(d.words) == plain(FolderState.did(it.words)) }
            ((same.filter { it.id !in taken }.ifEmpty { same }).maxWithOrNull(compareBy({ it.at }, { it.id }))?.also { taken += it.id } ?: before.singleOrNull()?.takeIf { d.said && said == null && d.quote != "Done" })?.let { it.id to d }
        }.groupBy({ it.first }, { it.second })
    }
    /** The words that settle the bill of step [e]: those about it, and for the newest paper of a case those about its copies, see [BillJoin.Group.told]. */
    fun paidWords(e: FolderEntry): List<FolderEntry> = cases[e.id]?.let { g -> g.all.flatMap { x -> payments[x.id].orEmpty().filter { g.told(x, it.at) } } } ?: payments[e.id].orEmpty()
    /** The words that a paper of the case of [e] is paid which do not settle it, the newest of each paper: another paper asked again after them. */
    fun paidBefore(e: FolderEntry): List<FolderEntry> = cases[e.id]?.let { g -> g.all.mapNotNull { x -> payments[x.id].orEmpty().filterNot { g.told(x, it.at) }.maxByOrNull { it.at } } }.orEmpty()
    private val cases: Map<Long, BillJoin.Group> by lazy { groups.associateBy { it.newest.id } }
    /** The word that the bill of step [e] is paid, the newest, or null. */
    fun paidBy(e: FolderEntry): FolderEntry? = paidWords(e).maxByOrNull { it.at }
    private val words: List<Pair<FolderEntry, BillMail.PaidProof>> by lazy { now.filter { it.kind == "event" && it.label == FolderEntry.DONE }.mapNotNull { e -> BillMail.paidOf(e)?.let { e to it } } }
    /** The word that the bill of a mail is paid, for the steps of the bills of its papers of which nobody knows whether they are the one. */
    val asked: Map<Long, FolderEntry> by lazy { words.sortedBy { it.first.at }.flatMap { (e, p) -> p.asks.map { it to e } }.toMap() }
    /** The word about the bill of a mail that the bills [steps] of its papers have now, the newest, or null. */
    fun paidOver(steps: Set<Long>): FolderEntry? = words.filter { (_, p) -> p.of != null && (p.step in steps || p.asks.any { it in steps }) }.maxByOrNull { it.first.at }?.first
    /** The papers, and the mails they came with, that are invoices of the person or may be: nothing on them is to pay, see [BillSide]. */
    private val notOwed: Set<Long> by lazy {
        val l = entries.filter { !it.gone && it.source == FolderEntry.MAIL && (BillSide.of(it) != null || FolderBill.of(it)?.let(BillSide::asks) == true) }.map { it.sourceId }.toSet()
        if (l.isEmpty()) l else l + mails.filter { it.id in l && it.part != 0L }.map { it.part }
    }
    /** An account that the person did not choose for the bill of its paper, or has not chosen yet: nothing gives it as the one to pay into. */
    private fun rejected(e: FolderEntry): Boolean {
        fun plain(a: String) = a.filterNot(Char::isWhitespace).uppercase()
        return e.kind == "number" && e.label == FolderBill.ACCOUNT && e.source == FolderEntry.MAIL && e.fix.isEmpty() && (e.sourceId in notOwed ||
            bills.any { (b, i) -> b.source == e.source && b.sourceId == e.sourceId && (i.account.isEmpty() && i.looked || i.account.isNotEmpty() && (plain(i.account) != plain(e.value) || i.check && i.why == FolderBill.ACCOUNT)) })
    }
    val numbers: List<FolderEntry> = newest.filter { (it.kind == "number" || it.kind == "person") && (it.replacedBy == null || !it.sure) && !rejected(it) }.sortedWith(compareBy({ it.at }, { it.id }))

    /** The accounts among [numbers] of the open bills whose page asks which of two accounts is right, see [BillCase.held]. */
    val heldAccounts: Set<Long> by lazy {
        val l = numbers.filter { it.kind == "number" && it.label == FolderBill.ACCOUNT && it.source == FolderEntry.MAIL }
        if (l.isEmpty() || bills.size < 2) return@lazy emptySet()
        val papers = BillCases.of(this, zone, today).filter { it.held != null }.flatMap { c -> c.papers.map { it.mail } }.toSet()
        l.filter { it.sourceId in papers }.map { it.id }.toSet()
    }

    /** The people who wrote by themselves that they are away, with the day they come back, soonest first. One line per person and day. */
    val away: List<Pair<String, LocalDate?>> = mails.filter { it.auto && it.place == FolderMail.IN }.sortedWith(compareBy({ it.at }, { it.id })).mapNotNull { m ->
        val said = absences(m, entries).filter { it.sure }
        // A reply that says it in two languages gives two events of one absence: the earliest by time, then id, is the one shown.
        val e = said.minWithOrNull(compareBy({ it.at }, { it.id })) ?: return@mapNotNull null
        val sent = day(m.at)
        // The day is the one that its own sentence names. Without a year it is the next such day.
        fun named(s: SeenDay): LocalDate? = runCatching { LocalDate.of(s.year ?: sent.year, s.month, s.day) }.getOrNull()?.let { d -> if (s.year == null && d < sent) d.plusYears(1) else d }
        val until = said.flatMap { FolderDates.find(it.quote).mapNotNull(::named) }.maxOrNull()
        // A notice stands until its day has passed, and not after a later mail that is no automatic reply from the same sender.
        val over = until != null && until < today || mails.any { it.id != m.id && it.place == FolderMail.IN && !it.auto && it.sender.equals(m.sender, true) && it.at > m.at }
        if (over) null else MailText.header(e.words) to until
    }.distinctBy { it.first to it.second }.sortedWith(compareBy<Pair<String, LocalDate?>>({ it.second ?: LocalDate.MAX }, { it.first }))
    /** The mails that belong. The papers stand apart, since one says nothing about who wrote last. */
    val inside = mails.filter { it.place == FolderMail.IN && !it.isPaper }
    val papers = mails.filter { it.isPaper && !gone(it, mails) }
    /** The mails and papers that the app found by itself and whose words are news to a person who last looked at [since]. */
    fun came(since: Long): Map<Long, FolderMail> = (inside + papers).filter { it.foundAt > 0 && !it.own && it.readAt > since }.associateBy { it.id }
    val waiting = mails.filter { it.place == FolderMail.WAITS }

    /** What took the place of [e], when it says something else. */
    fun changed(e: FolderEntry): FolderEntry? {
        var x = byId[e.replacedBy] ?: return null
        val seen = HashSet<Long>()
        while (x.replacedBy != null && seen.add(x.id)) x = byId[x.replacedBy] ?: break
        return x.takeIf { it.id != e.id && (it.value != e.value || it.kind == "step") }
    }

    /** The folder as it was before the mails [gone] came. */
    fun without(gone: Set<Long>) = FolderState(mails, settle(all.filter { it.source != FolderEntry.MAIL || it.sourceId !in gone }, mails, zone), zone, cancels = cancels, owed = owed)

    private val lost: Set<Long> by lazy { cancels?.let { TicketCancel.lost(this, it) }.orEmpty() }
    /** The booking that [e] holds, cancelled also when only its ticket is. */
    fun leg(e: FolderEntry): Leg? = Leg.of(e)?.let { if (e.id in lost) it.copy(cancelled = true) else it }

    /** The bookings that hold now, one entry for each. */
    val plans: List<FolderEntry> get() = now.filter { it.kind == Leg.KIND }
    /** Every booking read from a source, including one replaced later, a doubtful one or one the person took out. */
    val bookedEntries: List<FolderEntry> get() = entries.filter { it.kind == Leg.KIND && !it.gone }
    /** Every booking read from a source, including one taken out, for deciding what a ticket term has already been read as. */
    val writtenBookings: List<FolderEntry> get() = live(all, mails).filter { it.kind == Leg.KIND }
    /** The cover steps of uncovered trains, open or done. */
    val coverSteps: List<FolderEntry> get() = newest.filter { it.kind == "step" && it.label == "cover" }
    /** True when the person marked [e] done, by a word, by an answering mail or by the card of a letter. */
    fun stepDone(e: FolderEntry): Boolean = e.kind == "step" && (ended(e) != null || redone(e) != null || maxOf(e.at, if (e.mine) e.fixedAt else 0).let { since -> answeredByMail(e, since) != null || did(e, since) != null })
    /** The bookings of the trip, including a doubtful one that must show as doubtful instead of vanishing. */
    val planEntries: List<FolderEntry> get() = newest.filter { it.kind == Leg.KIND && (it.current || (it.replacedBy == null && it.doubt == FolderEntry.COMPARE)) }
    /** The entries about the booking of [e], oldest first, and [e] itself last. Doubtful ones are not in it. */
    fun chain(e: FolderEntry): List<FolderEntry> = entries.filter { it.replacedBy == e.id && it.sure && it.id != e.id }.sortedWith(compareBy({ it.at }, { it.id })) + e

    /** The parts of the rental of [e] that only [RentalSame] and [RentalEnd] join, [e] itself among them: no link is stored, so what is said of the one has to be said of all. */
    fun parts(e: FolderEntry): Set<Long> {
        if (Leg.of(e)?.type != Leg.CAR) return setOf(e.id)
        val free = all.filter { it.replacedBy == null }.map { it.id }.toSet(); val head = byId[e.id]?.let(::holds) ?: return setOf(e.id)
        return if (e.id !in free) setOf(e.id) else entries.filter { it.id in free && Leg.of(it)?.type == Leg.CAR && holds(it) == head }.map { it.id }.toSet() + e.id
    }

    /** The place that was looked up for the booking [e], also for another part of its rental in the same town: the newest that has an address. */
    fun place(e: FolderEntry): TripPlace? {
        val ids = parts(e); if (ids.size < 2) return TripPlace.of(e.place)
        fun town(x: FolderEntry) = Leg.of(x)?.let(RentalBranch::town).orEmpty()
        val here = town(whole(e))
        val l = chain(e).filter { it.id == e.id || it.id in ids && town(it).let { t -> t.isEmpty() || here.isEmpty() || BookingTerms.near(Spot(t), Spot(here)) } }.mapNotNull { TripPlace.of(it.place) }
        return l.lastOrNull { it.address.isNotEmpty() } ?: l.lastOrNull()
    }

    /**
     * What [e] took the place of, when that said something else. A step is only the same thing told anew when it is of the same side and its
     * mail gave no other step of that side: else the old one was about something else.
     */
    fun before(e: FolderEntry): FolderEntry? = newest.firstOrNull { it.replacedBy == e.id && changed(it) != null &&
        (e.kind != "step" || it.who == e.who && newest.none { o -> o.id != e.id && o.kind == "step" && o.who == e.who && o.source == e.source && o.sourceId == e.sourceId }) }

    /** The entry of the person that [e] speaks against, or null when they took out what it says. */
    fun against(e: FolderEntry, /** What the decision model said of pairs, see [FolderTold.movedSame]. */ same: Map<String, Boolean> = emptyMap()): FolderEntry? = if (e.kind == Leg.KIND) newest.firstOrNull { it.mine && it.current && it.at < e.at && Leg.rank(it, e) > 0 } else newest.filter { it.mine && it.kind == e.kind && it.at < e.at && it.current && (e.kind in single || equal(e.kind, held(e), it.was)) && same[pairKey(it.id, e.id)] != false }.let { l ->
        // A folder can hold several days of the person: it is the one that was found to be the same, or that has the same words, and only then the newest.
        (if (e.kind in dated) l.firstOrNull { same[pairKey(it.id, e.id)] == true } ?: l.firstOrNull { plain(it.words) == plain(e.words) } ?: l.firstOrNull { calledAlike(it, e) } else null) ?: l.firstOrNull()
    }

    /** True when the person sent [m] in answer to the mail of [e]. Without a thread reference any own mail counts. */
    internal fun answers(e: FolderEntry, m: FolderMail): Boolean = answers(mail(e), m)
    /** When an own mail actually answered [e], as recorded by [FolderCare.replySent] or the decision model in [FolderWork.read]. */
    private fun answeredByMail(e: FolderEntry, since: Long): Long? =
        if (e.label == "visit" || FolderBill.of(e) != null) null
        else now.filter { d ->
            d.label == FolderEntry.DONE && d.source == FolderEntry.MAIL && d.quote == FolderEntry.ANSWERED && d.at > since &&
                plain(d.words) == plain(FolderState.did(e.words)) && mail(d)?.let { it.own && answers(e, it) } == true
        }.minOfOrNull { it.at }
    /** True when the person said after [since] that they did [e]. A Done on a card ends only the step with its words, and one of a bill only that bill, see [paidBy]. */
    private fun did(e: FolderEntry, since: Long) = if (FolderBill.of(e) != null) paidWords(e).minOfOrNull { it.at }
        else now.filter { d -> d.label == FolderEntry.DONE && d.said && d.at > since && (d.quote != "Done" || plain(d.words) == plain(FolderState.did(e.words))) }.minOfOrNull { it.at }

    /**
     * When the card of its letter said that the step [e] is done, or null. It is the step of the letter itself or one that asks for the same
     * in its place, unless that came later.
     */
    private fun ended(e: FolderEntry): Long? = now.filter { d -> d.source == FolderEntry.LETTER && d.label == FolderEntry.DONE && d.at >= maxOf(e.at, if (e.mine) e.fixedAt else 0) && newest.any { it.kind == "step" && same(it, d) && (it.id == e.id || holds(it) == e.id && alike(it, e)) } }.minOfOrNull { it.at }
    /**
     * When the person said that they did the step [e], which a later mail asks for again. The model is told what was done, and a step that
     * has to be done once more gets words that say so, so the same words are the same step. Never a bill: next month's has the same words.
     */
    private fun redone(e: FolderEntry): Long? = if (e.who != "person" || FolderBill.of(e) != null) null else now.filter { it.said && it.label == FolderEntry.DONE && it.at < e.at && plain(it.words) == plain(did(e.words)) }.minOfOrNull { it.at }
    private fun holds(e: FolderEntry): Long { var x = e; val seen = HashSet<Long>(); while (x.replacedBy != null && seen.add(x.id)) x = byId[x.replacedBy] ?: break; return x.id }

    /** What the person has not seen yet. [mails] gave no entry, and [waiting] is how many more wait for them. */
    class News(val entries: List<FolderEntry>, val mails: List<FolderMail>, val waiting: Int) { val none get() = entries.isEmpty() && mails.isEmpty() && waiting == 0 }

    /** What came in after [since], the [Folder.seenAt] of the last visit. */
    fun news(since: Long): News {
        val l = fresh(mails, since); val came = l.filter { it.place == FolderMail.IN }; val ids = came.map { it.id }.toSet() + if (since == 0L) emptyList() else papers.filter { !it.own && it.readAt > since && it.foundAt != FolderMail.OLD }.map { it.id }
        val new = newest.filter { it.source == FolderEntry.MAIL && it.sourceId in ids && (it.replacedBy == null || !it.sure) && it !in asks }
        return News(new, came.filter { m -> (new + asks).none { it.sourceId == m.id } && all.none { it.gone && !it.said && it.sourceId == m.id } }, l.size - came.size)
    }

    /** The number of this kind that was known before the doubtful [e]. */
    fun known(e: FolderEntry): FolderEntry? = numbers.firstOrNull { it.sure && it.label == "phone" && it.at < e.at && it.value != e.value }

    /** True when a visit step's day had passed when a newer mail came. Any other late step stays open until it is done or taken out. */
    private fun over(e: FolderEntry) = e.kind == "step" && e.label == "visit" && FolderBill.of(e) == null && FolderCheck.date(e.due)?.let { d ->
        inside.any { !it.failed && day(it.at) > d }
    } == true

    /** The steps of bills that a later paper of their case has taken over, see [BillJoin.superseded]. */
    private val taken: Set<Long> = BillJoin.superseded(groups)
    /** The steps of cases that a receipt, paid invoice or direct debit settles, whatever the order within one mail. */
    private val settledCases: Set<Long> = groups.filter { it.done }.flatMap { g -> g.all.map { it.id } }.toSet()
    /** The start and leg of [x] as the chain of newer readings leaves it, as [FolderTrip.of] reads them. */
    private fun effective(x: FolderEntry): Pair<String, Leg>? {
        var old: Pair<String, Leg>? = null
        for (n in chain(x)) {
            val l = Leg.of(n) ?: continue
            old = if (old == null) n.value to l else held(old.first, n.value).let { it to old.second.with(l, Bookings.sameStart(it, old.first)) }
        }
        return old
    }
    /** [e] with what the other parts of its rental tell, for a reader of one entry. Every other entry is as it is. */
    fun whole(e: FolderEntry): FolderEntry = if (parts(e).size < 2 && !(Leg.of(e)?.type == Leg.CAR && chain(e).size > 1)) e else effective(e)?.let { (start, l) -> e.copy(value = start, plan = l.text) } ?: e
    /** True when a ticket for the part of this uncovered train is in the folder now. */
    private fun covered(e: FolderEntry): Boolean {
        if (e.kind != "step" || e.label != "cover") return false
        val part = CoverPart.of(e.plan) ?: return false
        val day = FolderCheck.date(part.start) ?: return false
        fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && plain(a) == plain(b)
        return plans.any { x ->
            val (start, l) = effective(x) ?: return@any false
            l.moves && !l.cancelled && !l.notCovered && FolderCheck.date(start) == day &&
                same(part.from, l.from.name.ifEmpty { l.from.code }) && same(part.to, l.to.name.ifEmpty { l.to.code })
        }
    }
    private val activeSteps = now.filter { it.kind == "step" && !over(it) && it.id !in taken && it.id !in settledCases && !covered(it) && !(it.label == FolderBill.PAY && it.source == FolderEntry.MAIL && it.sourceId in notOwed && FolderBill.of(it) == null) }
        // What is left to pay of a bill, when a part of it was paid or an insurer share applies across papers in the group.
        .map { e ->
            cases[e.id]?.let { g ->
                val effective = BillCases.withGroupInsurer(g.owed, g)
                when {
                    effective.isSplitShare -> e.copy(words = FolderBill.pay(effective), plan = FolderBill.write(effective))
                    g.rest != null -> e.copy(words = FolderBill.pay(effective))
                    else -> e
                }
            } ?: e
        }
    private val pendingSteps = newest.filter { it.kind == "step" && it.who == "person" && it.doubt == FolderEntry.NEW && !it.sure }
    private val endedSteps = (activeSteps + pendingSteps).mapNotNull { e -> (ended(e) ?: redone(e))?.let { e.id to it } }.toMap()
    /** Every open step of the folder, the person's first and then the others, soonest first. */
    val stepCards: List<FolderEntry> = activeSteps.filter { e ->
        if (e.kind == "safety_net" || e.id in endedSteps || (e.doubt == FolderEntry.NEW && !e.sure)) return@filter false
        if (e.who != "person") return@filter true
        val since = maxOf(e.at, if (e.mine) e.fixedAt else 0)
        answeredByMail(e, since) == null && did(e, since) == null
    }.sortedWith(compareBy({ if (it.who == "person") 0 else 1 }, { it.due.ifEmpty { "9999" } }, { it.id }))
    /** The steps of the bills of which nobody knows whether they are paid, see [BillCases.unknown]. They stay on the page, and nothing calls them open, due or late. */
    val unknownBills: Set<Long> by lazy { unknownCases.flatMap { c -> c.papers.map { it.step } }.toSet() }
    /** Also what may be a second copy of a bill that is listed, what the person may have sent themselves, unstated/mismatched insurer shares, insurer-pays-all bills, refund cases, and closed full-sum insurer reminders (never payment-reminded). */
    private val unknownCases by lazy { if (bills.isEmpty()) emptyList() else BillCases.of(this, zone, today).filter { it.unknown || it.open && (it.compare?.rule == BillJoin.COPY || BillSide.asks(it.info)) || it.info.unstatedShare || it.info.isInsurerPaysAll || it.info.shareCurrencyMismatch || it.info.isRefundCase || it.insurerReminder != null } }
    /** The open bills that are not called late on the day after theirs, because a direct debit may have paid them and the page asks that then. Notices are planned ahead. */
    val collectedBills: Set<Long> by lazy {
        if (bills.none { it.second.paper in BillPaper.settled }) emptySet()
        else BillCases.of(this, zone, today.plusYears(1)).filter { c -> c.unknown && c.compare?.let { maxOf(it.here.info.paid, it.there.info.paid) <= "${c.due?.plusDays(1)}" } == true }.map { it.id }.toSet()
    }
    /** Those of [unknownBills] that wait for the person's answer, see [BillCase.asked]: one step for each bill, soonest first. A notice asks about them, and does not call them open. */
    val askedBills: List<FolderEntry> by lazy { unknownCases.filter { it.asked != null }.map { it.id }.toSet().let { l -> stepCards.filter { it.id in l && it.who == "person" }.sortedWith(compareBy({ it.due.ifEmpty { "9999" } }, { it.id })) } }
    /** Every open step of the person, soonest first. An answer by mail or a word that it is done leaves no row. */
    val openSteps: List<FolderEntry> by lazy { stepCards.filter { it.who == "person" && it.id !in unknownBills } }
    /** How many steps are said to be open. */
    private val openCount by lazy { stepCards.count { it.id !in unknownBills } }

    /** Whose turn it is. Null when nothing is open, also when the others have the turn and owe nothing, see [FolderOwed.none]. */
    val next: NextStep? by lazy { turn?.takeUnless { FolderOwed.none(this, owed, it, today) } }
    private val turn: NextStep? by lazy { activeSteps.let next@{ all ->
        val order = compareBy<FolderEntry>({ it.due.ifEmpty { "9999" } }, { it.id })
        val l = all.filter { it.id !in endedSteps && it.id !in unknownBills }
        val people = l.filter { it.who == "person" }
        fun answeredAt(e: FolderEntry): Long? = maxOf(e.at, if (e.mine) e.fixedAt else 0).let { since -> answeredByMail(e, since) ?: did(e, since) }
        val mineOpen = people.filter { answeredAt(it) == null }
        // Once the person did their part, what the others then said they would do is what is waited for, with its day.
        val theirs = if (mineOpen.isEmpty()) people.mapNotNull(::answeredAt).maxOrNull()?.let { at -> l.filter { it.who != "person" && it.at > at }.minWithOrNull(order) } else null
        val doneOrder = compareBy<FolderEntry>({ answeredAt(it) ?: Long.MIN_VALUE }, { it.due.ifEmpty { "9999" } }, { it.id })
        val e = mineOpen.minWithOrNull(order) ?: theirs ?: people.maxWithOrNull(doneOrder) ?: l.minWithOrNull(order)
        if (e == null) {
            // Only doubtful ones are left, and what they ask for is not repeated here.
            pendingSteps.firstOrNull { it.id !in endedSteps }?.let { return@next NextStep(true, "Look at what is marked New", null, day(it.at), it) }
            return@next endedSteps.values.maxOrNull()?.let { at -> NextStep(false, "You did your part. Wait for $they", promise(day(at)), day(at), null) }
        }
        // Who says after their answer that it is still their turn knows better than the order of the mails.
        val since = maxOf(e.at, if (e.mine) e.fixedAt else 0)
        val answered = answeredByMail(e, since); val did = did(e, since)
        when {
            e.who != "person" -> NextStep(false, e.words, FolderCheck.date(e.due) ?: promise(day(e.at)), day(e.at), e)
            e.label != "visit" && answered != null -> NextStep(false, "You answered. Wait for $they", promise(day(answered)), day(answered), null)
            did != null -> NextStep(false, "You did your part. Wait for $they", promise(day(did)), day(did), null)
            else -> NextStep(true, e.words, FolderCheck.date(e.due), day(e.at), e)
        }
    } }

    /** The other side, by the name most of the mails have, or null when none of theirs is in the folder. */
    val other: String? get() = inside.filter { !it.own }.groupingBy { it.senderName.ifBlank { Mime.domain(it.sender) } }.eachCount().maxByOrNull { it.value }?.key?.ifBlank { null }
    /** The other side, by the name most of the mails have. */
    val they: String get() = other ?: "an answer"

    /** The journey, when the bookings make one. */
    val trip: FolderTrip? by lazy { FolderTrip.of(this, zone, doubts = true) }
    /** The journey that the page of [f] shows. A folder that is a trip, or that the person said is none, stays as it is; another one needs more than appointments of the person. */
    fun journey(f: Folder): FolderTrip? = if (f.kind == Folder.TRIP) dayTrip else trip?.takeUnless { it.ownDays && !TripData.of(f.trip).not }
    /** The day view of a trip folder, which one booking is enough for. */
    val dayTrip: FolderTrip? by lazy { FolderTrip.of(this, zone, least = 1, doubts = true) }

    /** Where and when the trip is, from what the person set, the bookings and the [line]. Null while nothing gives a place or a day. */
    fun frame(data: TripData, line: String, today: LocalDate, calendar: List<TripEvent> = emptyList()): TripFrame? =
        TripFrame.of(data, FolderTrip.of(this, zone, least = 1, doubts = false)?.booked().orEmpty(), line, calendar, today).takeIf { !it.empty }

    /** Where it stands in the app's own words. They say less than a model would, and nothing that is not in an entry. */
    fun own(at: Instant = Instant.now(), hasMail: Boolean = true): String {
        trip?.let { t -> return t.said(at) }
        val n = next; val last = timeline.firstOrNull { it.current && it.kind == "event" }; val now = at.atZone(zone).toLocalDate()
        val coming = timeline.filter { it.current && it.kind == "appointment" && lastDay(it).let { d -> d != null && d >= now } }.minByOrNull { it.value }
        val count = if (openCount > 1) "$openCount open steps. " else ""
        val first = when {
            n != null -> if (n.yours) count + "Your turn: ${n.words}" + (n.by?.let { ", by ${on(it)}." } ?: ".")
                else count + "Waiting for $they since ${on(n.since)}."
            // The day of a mail is only that: what the mail tells of has a day of its own, or none.
            coming != null -> "${coming.words}: ${shown(coming)}."
            last != null -> (if (mail(last)?.isPaper == false) "Mail of " else "") + "${on(day(last.at))}: ${last.words}."
            inside.isNotEmpty() -> "The last mail came on ${on(day(inside.first().at))}."
            dayTrip != null -> dayTrip!!.let { dt -> dt.next(at).firstOrNull()?.let { "Next: ${it.words}, on ${on(it.day)}." } ?: dt.stops.firstOrNull()?.let { "${on(it.day)}: ${it.leg.title(it.entry.words)}." } } ?: "1 paper."
            else -> {
                val appt = timeline.firstOrNull { it.current && it.kind == "appointment" && FolderCheck.date(it.value) != null }
                when {
                    appt != null -> "${on(FolderCheck.date(appt.value)!!)}: ${appt.words}."
                    papers.isNotEmpty() -> if (papers.size == 1) "1 paper." else "${papers.size} papers."
                    hasMail -> "No mail yet."
                    else -> "No papers yet."
                }
            }
        }
        val then = promised?.let { p -> (if (n == null) FolderCheck.date(p.value) else promise(n.since))?.let { "${p.words.ifBlank { "Promised for" }}: ${on(it)}." } }
        // What a calendar mail says stands there also while somebody has a turn.
        val meet = coming?.takeIf { n != null && it.label == Invites.LABEL && n.by != FolderCheck.date(it.value) }?.let { "${it.words}: ${shown(it)}." }
        return listOfNotNull(first, then, meet, awayLine()).joinToString(" ")
    }

    /** What is known about an absence, as information: "HR is away until 4 January." Empty when nobody is away. */
    fun awayLine(): String? = away.firstOrNull()?.let { (words, until) -> if (until == null || FolderDates.namesDay(words)) "$words." else "$words, until ${on(until)}." }

    /** The sentences on top, with the count line in front once when several steps are open. */
    fun summary(said: String, hasMail: Boolean = true): String {
        val text = said.trim().ifBlank { own(hasMail = hasMail) }
        if (openCount <= 1) return text
        val line = "$openCount open steps."
        return if (text.startsWith(line) || STEPS.containsMatchIn(text)) text else "$line $text"
    }

    /**
     * What the model gets to write the sentences from. Only what holds now is in it. [today] stands in it, and every day before it is marked
     * as over, so that a day that has passed is never told as one to come.
     */
    fun facts(name: String, today: LocalDate): String = buildString {
        fun over(d: LocalDate?) = if (d != null && d < today) " (over)" else ""
        append("Today: ").append(on(today)).append("\nThe matter: ").append(name).append("\nThe other side: ").append(they).append('\n')
        next?.takeIf { it.entry?.sure != false }?.let { n ->
            append("Next, ").append(if (n.yours) "the person has to do this" else "the others have to act").append(", since ").append(on(n.since))
            // Without an entry the words are the page's own, which say nothing of what was done.
            if (n.entry != null) append(": ").append(n.words)
            n.by?.let { append(", by ").append(on(it)).append(over(it)) }; append('\n')
        }
        for (e in timeline.filter { it.current && it.kind != "step" }.take(FACTS)) {
            append(e.kind)
            // Beside its own day, the one on which the mail came was taken for it.
            if (e.said || e.kind !in dated && !calendar(e)) append(if (e.said) " (the person said it on " else " (told in a mail of ").append(on(day(e.at))).append(")")
            append(": ").append(e.words)
            if (e.value.isNotEmpty()) append(": ").append(shown(e)).append(if (e.kind in dated) over(lastDay(e)) else "")
            append('\n')
        }
    }

    /** True when a day of an entry that holds now went by after [from] and up to [to]. The sentences may tell it as one to come. */
    fun passed(from: LocalDate, to: LocalDate): Boolean = now.flatMap { listOf(it.value.takeIf { _ -> it.kind in dated }, it.due) }.mapNotNull { it?.let(FolderCheck::date) }.any { it >= from && it < to }

    /** True when every day, amount and number in [text] stands in an entry that holds now. */
    fun holds(text: String): Boolean {
        // The count line is the page's own, and it is true when it counts the open steps.
        val count = if (openCount > 1) "$openCount open steps. " else ""
        val plain = if (count.isNotEmpty() && text.startsWith(count)) text.drop(count.length) else text
        // The day on which a mail came is that of what it tells only when that has no other day.
        val told = now.filter { it.said || !calendar(it) && (it.kind !in dated || FolderCheck.date(it.value) == null) }.map { day(it.at) }
        val days = (now.flatMap { listOf(it.value.takeIf { _ -> it.kind in dated }, it.due, Leg.of(it)?.end) }.mapNotNull { it?.let(FolderCheck::date) } + told + away.mapNotNull { it.second } + listOfNotNull(next?.takeIf { it.entry?.let(::calendar) != true }?.since)).toSet()
        val seen = FolderDates.find(plain)
        if (mistaken(plain, seen)) return false
        if (seen.any { s -> s.unsure || days.none { s.names(it) && (s.weekday == null || s.weekday == it.dayOfWeek) } }) return false
        if (FolderDates.weekdays(plain).any { w -> days.none { it.dayOfWeek == w } }) return false
        val rest = seen.foldRight(plain) { s, t -> t.replaceRange(s.at, " ") }
        val amounts = now.filter { it.kind == "money" }.mapNotNull { FolderCheck.amount(it.value) }
        val known = now.flatMap { tokens(it.words + " " + (if (it.kind == "number" || it.kind == "person") it.value else if (it.kind == Leg.KIND) shown(it) else "")) + listOfNotNull(FolderCheck.time(it.value)?.toString()) }.toSet()
        return tokens(rest).all { t -> t in known || FolderCheck.amounts(t).singleOrNull()?.let { a -> amounts.any { it.compareTo(a) == 0 } } == true && t.none(Char::isLetter) }
    }

    /** The mails that a calendar wrote. The day on which one came says nothing of its event. */
    private val calendars by lazy { entries.filter { it.label == Invites.LABEL }.map { it.sourceId }.toSet() }
    private fun calendar(e: FolderEntry) = e.source == FolderEntry.MAIL && e.sourceId in calendars

    /**
     * True when a sentence gives a thing a day that is not its own: another entry has that day, or it is only that on which a mail came, while the
     * entry that the sentence speaks of has another. A sentence with several days is held only against the days of all entries.
     */
    private fun mistaken(text: String, seen: List<SeenDay>): Boolean {
        fun words(s: String) = word.findAll(s.lowercase()).map { it.value.take(5) }.toSet()
        val mine = now.filter { it.kind in dated && FolderCheck.date(it.value) != null }; if (mine.isEmpty()) return false
        fun days(e: FolderEntry) = listOfNotNull(FolderCheck.date(e.value), FolderCheck.date(e.due), Leg.of(e)?.end?.let(FolderCheck::date))
        val ends = sentence.findAll(text).map { it.range.last }.filter { p -> seen.none { p in it.at } }.toList()
        return seen.groupBy { s -> ends.count { it < s.at.first } }.any { (n, l) ->
            val s = l.singleOrNull() ?: return@any false
            val from = if (n == 0) 0 else ends[n - 1] + 1; val told = words(text.substring(from, s.at.first) + " " + text.substring(s.at.last + 1, ends.getOrNull(n)?.plus(1) ?: text.length))
            fun score(e: FolderEntry) = (words(e.words) intersect told).size
            val best = mine.filter { e -> days(e).none(s::names) }.maxOfOrNull(::score) ?: 0
            val right = mine.filter { e -> days(e).any(s::names) }.maxOfOrNull(::score) ?: -1
            val other = now.filter { e -> e !in mine && (s.names(day(e.at)) || FolderCheck.date(e.due)?.let(s::names) == true) }.maxOfOrNull(::score) ?: 0
            best > 0 && best > right && best >= other
        }
    }

    /** [text] when it is short, whole and [holds], else null. */
    fun taken(text: String): String? = text.trim().replace(Regex("\\s+"), " ").takeIf { it.length in 10..400 && '{' !in it && holds(it) }

    companion object {
        /** True when the person sent [m] in answer to [src]. Without a source mail or thread reference any own mail counts. */
        internal fun answers(src: FolderMail?, m: FolderMail): Boolean {
            if (src == null || m.refs.isBlank()) return true
            val ids = (listOf(src.messageId) + src.refs.split(' ')).filter { it.isNotBlank() }.toSet()
            return m.refs.split(' ').any { it in ids }
        }
        /** True when [e] says of [old] only at what time of the same day it is. */
        fun timed(old: FolderEntry, e: FolderEntry): Boolean = old.kind == e.kind && old.value.length == 10 && FolderCheck.date(old.value) != null && FolderCheck.time(e.value) != null &&
            e.value.startsWith(old.value) && Leg.of(old)?.cancelled == Leg.of(e)?.cancelled
        /** A mail that names only the day leaves the time of before. */
        internal fun held(old: String, new: String) = if (new.length == 10 && old.startsWith(new)) old else new
        private const val FACTS = 12
        private val word = Regex("[\\p{L}\\p{N}]{3,}")
        private val sentence = Regex("[.!?;]+(?=\\s|$)")
        private val token = Regex("[\\p{L}\\p{N}]+(?:[-/.,:][\\p{L}\\p{N}]+)*")
        private val STEPS = Regex("""\b(\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\s+(open\s+)?steps?\b""", RegexOption.IGNORE_CASE)
        private fun tokens(s: String) = token.findAll(s).map { it.value }.filter { t -> t.any(Char::isDigit) }.toList()
        private val full = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        fun on(d: LocalDate): String = d.format(full)

        /** The value of [e] for a person. */
        fun shown(e: FolderEntry): String = if (e.kind !in dated) e.value else if (e.kind == Leg.KIND) Leg.of(e)?.line(e.value) ?: e.value else day(e.value) + (if (e.kind == "appointment") FolderCheck.date(e.due)?.takeIf { it > (FolderCheck.date(e.value) ?: it) }?.let { " to ${on(it)}" }.orEmpty() else "")
        /** A day, with its time when it has one. */
        fun day(value: String): String = FolderCheck.date(value)?.let { d -> on(d) + (FolderCheck.time(value)?.let { " at $it" } ?: "") } ?: value

        private val dated = setOf("deadline", "appointment", Leg.KIND, "expect", "act")
        /** The last day of [e]: of a visit over several days that is not its first. */
        fun lastDay(e: FolderEntry): LocalDate? {
            val start = FolderCheck.date(e.value)
            val end = if (e.kind == "appointment") FolderCheck.date(e.due) else null
            return if (end != null && (start == null || end >= start)) end else start
        }
        fun pairKey(a: Long, b: Long): String = if (a <= b) "$a:$b" else "$b:$a"
        private val asked = setOf("appointment", "deadline", "step")
        /** Whether two entries are one, as the decision model said before. Null when it was not asked. [kept] is [FolderTold.movedSame]. */
        fun answered(kept: Map<String, Boolean>): (FolderEntry, FolderEntry) -> Boolean? = { a, b -> if (a.kind == b.kind && a.kind in asked) kept[pairKey(a.id, b.id)] else null }
        /** True when an appointment or deadline has the same kind, day, time and words: the same one, settled in code. */
        fun equalMoved(a: FolderEntry, b: FolderEntry): Boolean = a.kind == b.kind &&
            FolderCheck.date(a.value) == FolderCheck.date(b.value) && FolderCheck.time(a.value) == FolderCheck.time(b.value) && plain(a.words) == plain(b.words)

        private fun base(host: String) = host.lowercase().split('.').takeLast(2).joinToString(".")

        internal fun health(e: FolderEntry): Boolean =
            e.kind == "medicine" || e.kind == "diagnosis" || e.kind == "finding" || e.kind == "care_step" || e.kind == "safety_net" ||
                e.kind == "notice" || e.kind == "candidate" || (e.kind == "person" && (e.label == "practice" || e.label == "patient"))

        /** The mails of others that gave the page something after [since]. None before the first look. */
        fun fresh(mails: List<FolderMail>, since: Long): List<FolderMail> = if (since == 0L) emptyList() else mails.filter { !it.own && !it.isPaper && it.news > since }

        /** True when [done] is the word of the card of a letter that its step [e] is done. The words are those that the letter gave, also after the person wrote others. */
        fun same(e: FolderEntry, done: FolderEntry) = e.source == FolderEntry.LETTER && e.sourceId == done.sourceId && e.quote == done.quote && done.words == did(if (e.mine) e.was.ifEmpty { e.words } else e.words)
        /**
         * The step of an earlier mail that each new step of [found] would take the place of, paired with it, when their words differ. A mail
         * with two steps of one side asks for two things, and what the person wrote or said stays theirs.
         */
        fun again(found: List<FolderEntry>, known: List<FolderEntry>): List<Pair<FolderEntry, FolderEntry>> =
            found.filter { it.kind == "step" }.groupBy { it.sourceId to it.who }.values.mapNotNull { it.singleOrNull() }.mapNotNull { e ->
                known.filter { it.kind == "step" && it.current && it.who == e.who && it.at < e.at && it.fix.isEmpty() && !it.said }.maxWithOrNull(compareBy({ it.at }, { it.id }))
                    ?.takeIf { plain(it.words) != plain(e.words) }?.let { e to it }
            }
        /** The last step of a chain can be about something else. */
        private fun alike(a: FolderEntry, b: FolderEntry) = plain(a.words) == plain(b.words) || a.due.isNotEmpty() && a.due == b.due && a.label == b.label
        fun did(words: String) = "Done: $words"

        /** A paper goes with the mail that it came with. */
        private fun gone(m: FolderMail, all: List<FolderMail>) = m.place != FolderMail.IN || m.part != 0L && all.none { it.id == m.part && it.place == FolderMail.IN }

        /** The entries whose mail is in the folder. Those of a mail that was taken out stay, in case it comes back. */
        private fun live(entries: List<FolderEntry>, mails: List<FolderMail>): List<FolderEntry> {
            val out = mails.filter { gone(it, mails) }.map { it.id }.toSet()
            return entries.filter { it.source != FolderEntry.MAIL || it.sourceId !in out }
        }

        /** Kinds where a later mail of the same kind speaks against the person's earlier word, so they have to decide. */
        private val single = setOf("deadline", "appointment", "step")
        internal fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
        private fun held(e: FolderEntry) = e.value.ifEmpty { e.words }
        private fun equal(kind: String, a: String, b: String) = if (kind != "money") plain(a) == plain(b) else FolderCheck.amount(a)?.let { x -> FolderCheck.amount(b)?.compareTo(x) == 0 } ?: (plain(a) == plain(b))
        /** True when [e] says what the person changed or took out with [d]. */
        private fun repeats(e: FolderEntry, d: FolderEntry): Boolean {
            // A bill of another mail is the same one by its number, or by its sender, sum and day together. Two bills may have one day, and a reminder asks again.
            // Which one a bill that the person called none hides was decided when it came, see [BillVendor.follow].
            val i = FolderBill.of(e); if (d.gone && i != null && e.sourceId != d.sourceId) return FolderBill.of(d)?.let { it.kind == i.kind && !BillVendor.called(it) && BillJoin.listed(i, it) } == true
            return e.kind == d.kind && (d.gone && equal(e.kind, held(e), held(d)) || d.was.isNotEmpty() && !equal(e.kind, held(d), d.was) && equal(e.kind, held(e), d.was) ||
                d.gone && e.kind == "step" && e.due.isNotEmpty() && e.due == d.due && e.label == d.label)
        }
        /** The words of two entries share a word of some length, or one is in the other. */
        private fun calledAlike(a: FolderEntry, b: FolderEntry): Boolean {
            fun words(e: FolderEntry) = e.words.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 }.toSet()
            val x = plain(a.words); val y = plain(b.words)
            return x.isNotEmpty() && y.isNotEmpty() && (x in y || y in x || words(a).any { it in words(b) })
        }
        /**
         * Nobody could say whether [e] is the day [h] of the person moved, so they are asked where it may be: it is called alike and names
         * another day that is still to come. Anything else stands beside theirs with its own reminder.
         */
        private fun mayMove(e: FolderEntry, h: FolderEntry, sent: LocalDate): Boolean {
            val to = FolderCheck.date(e.value) ?: return false
            return to >= sent && to != FolderCheck.date(h.value) && calledAlike(e, h)
        }
        private fun agrees(e: FolderEntry, d: FolderEntry) = equal(e.kind, held(e), held(d)) && e.due == d.due
        /** What the reading of [m] says about an absence. */
        private fun absences(m: FolderMail, all: List<FolderEntry>) = all.filter { it.kind == "event" && it.label == FolderEntry.AWAY && it.source == FolderEntry.MAIL && it.sourceId == m.id }
        /**
         * True for a step or a promise of an automatic answer that only says that somebody is away. That a program sent a mail is not enough,
         * since notices, tickets and bills are sent the same way: the reading has to say that the mail is about an absence. In doubt the entry
         * stays, so a step of the person with a day, a bill, and what the person corrected or confirmed are never left out.
         */
        fun absent(e: FolderEntry, m: FolderMail?, all: List<FolderEntry>): Boolean {
            if (e.kind != "step" && e.kind != "deadline" || m?.answer != true || e.fix.isNotEmpty() || e.confirmed || FolderBill.of(e) != null) return false
            val away = absences(m, all).ifEmpty { return false }
            val day = FolderCheck.date(if (e.kind == "step") e.due else e.value) ?: return e.kind == "step"
            // The day somebody is back is no promise. Any other day is one.
            return e.who != "person" && away.any { a -> FolderDates.find(a.quote).any { it.names(day) } }
        }
        /** True when a program sent [m] and the reading says that it is about an absence. */
        fun away(m: FolderMail, all: List<FolderEntry>) = m.auto && absences(m, all).isNotEmpty()

        /**
         * The steps of [entries] whose link rests on an old rule, each with the link that holds now: they gave way to a step of the other
         * side, or to one that only says that somebody is away. Every other link stays, since those of an earlier version can rest on an
         * answer of the decision model that is kept nowhere else, as when two folders were put together.
         */
        fun misplaced(entries: List<FolderEntry>, mails: List<FolderMail>, zone: ZoneId, sameTask: (FolderEntry, FolderEntry) -> Boolean? = { _, _ -> null }): List<FolderEntry> {
            val byId = entries.associateBy { it.id }
            fun wrong(e: FolderEntry): Boolean {
                val n = byId[e.replacedBy]
                return e.kind == "step" && n?.kind == "step" && (n.who != e.who || absent(n, mails.firstOrNull { n.source == FolderEntry.MAIL && it.id == n.sourceId }, entries))
            }
            val ids = entries.filter(::wrong).map { it.id }.toSet().ifEmpty { return emptyList() }
            return settle(entries, mails, zone, sameTask).filter { it.id in ids && it.replacedBy != byId.getValue(it.id).replacedBy }.map { byId.getValue(it.id).copy(replacedBy = it.replacedBy) }
        }

        /**
         * Marks what a stranger could have asked for and says which entry took the place of which. Only the time of the mail counts, so
         * the order in which the mails were read changes nothing.
         *
         * What the person wrote or took out stands above that. A mail that they did not know of when they decided and that says otherwise
         * only asks, see [FolderEntry.ASKS].
         */
        fun settle(entries: List<FolderEntry>, mails: List<FolderMail>, zone: ZoneId = ZoneId.systemDefault(), sameTask: (FolderEntry, FolderEntry) -> Boolean? = { _, _ -> null }): List<FolderEntry> {
            val counted = FolderPapers.counted(mails, entries)
            val hidden = counted.toSet().let { c -> entries.filterNot(c::contains) }
            val l = live(counted, mails).sortedWith(compareBy({ it.at }, { it.id }))
            val byId = mails.associateBy { it.id }
            fun mail(e: FolderEntry) = if (e.source == FolderEntry.MAIL) byId[e.sourceId] else null
            fun together(a: FolderEntry, b: FolderEntry) = a.source == b.source && a.sourceId == b.sourceId
            fun sameValue(a: FolderEntry, b: FolderEntry) = a.value.filter(Char::isLetterOrDigit).equals(b.value.filter(Char::isLetterOrDigit), true)
            fun foreign(m: FolderMail) = m.hosts.split(' ').filter { it.isNotBlank() }.map(::base).toSet() - base(Mime.domain(m.sender))
            /** The other sites that [m] links to and no mail before it did. The first mail of a folder has nothing to be held against. */
            fun strange(m: FolderMail): Set<String> {
                val older = mails.filter { it.place == FolderMail.IN && !it.failed && it.at < m.at }.ifEmpty { return emptySet() }
                return foreign(m) - older.flatMap(::foreign).toSet()
            }
            val travel = l.filter { it.kind == Leg.KIND }.mapNotNull { mail(it)?.sender }.toSet()
            val flaggedKinds = setOf("step", "deadline", "appointment", "event")
            /** Oldest first, so that a number is known only when the one before it was not doubtful. */
            fun asked(e: FolderEntry, before: List<FolderEntry>): Boolean {
                val m = mail(e); val money = l.filter { it.kind == "money" && together(it, e) }
                return when (e.kind) {
                    "money" -> e.label == "asked"
                    // A booking that says where to go and whom to call, other than before, or that comes from who may be forged.
                    Leg.KIND -> m?.failed == true || Leg.of(e)?.let { n -> before.lastOrNull { it.sure && it.at < e.at && Leg.rank(it, e) > 0 }?.let(Leg::of)?.let { o ->
                        listOf(o.from.phone to n.from.phone, o.from.address to n.from.address, o.to.phone to n.to.phone, o.to.address to n.to.address).any { (a, b) -> a.isNotEmpty() && b.isNotEmpty() && plain(a) != plain(b) } } } == true
                    "number" -> !(m?.added == true && e.label == "account" && l.any { together(it, e) && FolderBill.of(it) != null }) && e.label in setOf("phone", "account", "address") && before.filter { it.sure && it.kind == "number" && it.label == e.label && it.at < e.at }
                        // The airline, the hotel and the others of a trip each have a number of their own.
                        .filter { o -> m == null || m.sender !in travel || mail(o)?.sender == m.sender }
                        .let { old -> old.none { sameValue(it, e) } && (old.isNotEmpty() || e.label == "account" || m?.failed == true) }
                    // Who may be forged can write what they like as the label, so the link and the amount count as well.
                    // A bill that the person put in was read by rule; its account is checked where it is paid.
                    "step" -> !(FolderBill.of(e) != null && m?.failed != true) && e.who == "person" && (e.label == "pay" || m?.failed == true || money.any { it.label == "asked" } || m != null &&
                        (foreign(m).any { e.quote.contains(it, true) } || strange(m).isNotEmpty() && FolderCheck.amounts(e.quote).any { a -> money.any { FolderCheck.amount(it.value)?.compareTo(a) == 0 } }))
                    else -> false
                }
            }
            fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            fun later(e: FolderEntry, d: FolderEntry) = e.at > d.at && !together(e, d) && (mail(e)?.readAt ?: Long.MAX_VALUE) > d.fixedAt
            /** What the person wrote and what still counts when [e] comes. A day that has passed and a step that was answered are history. */
            fun holders(e: FolderEntry, before: List<FolderEntry>): List<FolderEntry> = l.filter { h ->
                if (!h.mine || h.kind != e.kind || h.at >= e.at) return@filter false
                // That the others would do something next is no word against what they then ask for.
                if (h.said && h.was.isEmpty() && h.kind == "step" && h.who != "person") return@filter false
                val last = FolderCheck.date(if (h.kind == "step") h.due else h.value)
                // Of several appointments or promises only the same one says anything about [h].
                fun about(o: FolderEntry) = o.kind == h.kind && (h.kind == "step" || equalMoved(o, h) || sameTask(o, h) == true)
                l.none { about(it) && it.confirmed && !it.gone && it.at > h.at } && before.none { about(it) && it.sure && it.at > h.at && !later(it, h) } &&
                    (last == null || last >= day(e.at)) && (h.kind != "step" || l.none { it.label == FolderEntry.DONE && !it.gone && it.at > maxOf(h.at, h.fixedAt) && it.at < e.at && (it.said || it.source == FolderEntry.MAIL && it.quote == FolderEntry.ANSWERED && plain(it.words) == plain(did(h.words)) && mail(it)?.let { m -> m.own && answers(mail(h), m) } == true) })
            }
            val marked = ArrayList<FolderEntry>(); val follows = HashMap<Long, Long>()
            for (e in l) {
                if (health(e) || e.kind == TermFact.KIND) { marked += e; continue }
                // What only says that somebody is away is no step: it asks nothing and takes nothing. It stays marked as it is.
                if (absent(e, mail(e), l)) { marked += e.copy(replacedBy = null, doubt = if (e.doubt == FolderEntry.COMPARE) e.doubt else ""); continue }
                val named = e.kind == "number" || e.kind == "person"; val free = e.fix.isEmpty() && !e.confirmed; var asks = false
                if (free && e.kind == Leg.KIND) {
                    // What the person said about this very booking, unless they took the word of a later mail since.
                    val d = l.lastOrNull { it.fix.isNotEmpty() && it.id != e.id && !together(it, e) && Leg.rank(it, e) > 0 }?.takeIf { d -> l.none { it.confirmed && it.at > d.at && Leg.rank(it, d) > 0 } }
                        // Who only filled in a missing time said nothing about whether it takes place, so a cancellation needs no answer.
                        ?.takeUnless { d -> MissingTime.wrote(d) && (marked.filter { it.sure } + e).any { it.at > d.at && Leg.of(it)?.cancelled == true && Leg.rank(it, d) > 0 } }
                    if (d != null) {
                        val agrees = d.mine && Bookings.sameStart(d.value, e.value) && Leg.of(d)?.cancelled == Leg.of(e)?.cancelled
                        if (later(e, d)) { if (agrees) follows[e.id] = d.id else asks = true } else if (d.gone && d.at > e.at) follows[e.id] = d.id
                    }
                } else if (free) {
                    val holds = if (e.kind in single) holders(e, marked).filter { later(e, it) } else emptyList()
                    val h = holds.lastOrNull()
                    val known = if (e.kind == "appointment" || e.kind == "deadline") holds.lastOrNull { agrees(e, it) } else h?.takeIf { agrees(e, it) }
                    // A mail whose word the person took after that has settled it.
                    val d = l.lastOrNull { d -> d.fix.isNotEmpty() && repeats(e, d) && (d.gone || named || e.kind !in single && later(e, d)) && l.none { it.confirmed && !it.gone && it.at > d.at && it.kind == e.kind && equal(e.kind, held(e), held(it)) } }
                    when {
                        known != null -> follows[e.id] = known.id
                        // It was history before that decision, and stays so.
                        d != null && e.kind in single && l.any { it.mine && it.kind == e.kind && it.at > e.at && it.at < d.at } -> {}
                        d != null -> if (named || !later(e, d)) follows[e.id] = d.id else asks = true
                        // The next thing the others do is no word against what the person wrote. An unrelated appointment or deadline stands beside theirs.
                        holds.isNotEmpty() -> {
                            val any = if (e.kind == "appointment" || e.kind == "deadline") holds.any { sameTask(e, it) ?: mayMove(e, it, day(e.at)) } else h?.let { sameTask(e, it) == true } ?: false
                            asks = if (e.kind == "step") e.who == "person" else any
                        }
                    }
                }
                val keepDoubt = e.doubt == FolderEntry.COMPARE || (e.doubt == FolderEntry.NEW && e.kind in flaggedKinds)
                marked += e.copy(doubt = if (keepDoubt) e.doubt else if (asked(e, marked)) FolderEntry.NEW else if (asks) FolderEntry.ASKS else "", replacedBy = null)
            }
            // What the person wrote comes first where two say the same.
            val sure = marked.filter { it.sure && !health(it) && it.id !in follows && !absent(it, mail(it), l) }.sortedByDescending { it.mine }
            fun after(e: FolderEntry) = sure.filter { it.kind == e.kind && it.at > e.at }.sortedWith(compareBy({ it.at }, { it.id }))
            val legs = marked.filter { it.kind == Leg.KIND }; val ahead = Leg.follow(legs.filter { !it.gone }) { it.sure && it.id !in follows }
            val byMarked = marked.associateBy { it.id }
            val prior = l.associate { it.id to it.replacedBy }
            val stored = counted.map { it.id }.toSet(); val liveIds = l.map { it.id }.toSet()
            /** Two calendar mails say themselves whether they are about one event. */
            fun invited(e: FolderEntry, n: FolderEntry): Boolean? { return if (e.label == Invites.LABEL && n.label == Invites.LABEL) Invites.same(mail(e) ?: return null, mail(n) ?: return null, zone) else null }
            fun same(e: FolderEntry, n: FolderEntry): Boolean = invited(e, n) ?: (equalMoved(e, n) || sameTask(e, n) == true)
            val calledOff = sure.filter { it.kind == "event" && it.label == Invites.LABEL }.sortedWith(compareBy({ it.at }, { it.id }))
            return marked.map { e ->
                if (e.gone || health(e)) return@map e
                val to = follows[e.id]?.let(byMarked::get) ?: when (e.kind) {
                    // A newer deadline takes the place of an older one only when it is the same promise moved.
                    "deadline" -> after(e).firstOrNull { same(e, it) }
                    // A newer step of the person takes the place of an older one of theirs only when it is the same task.
                    // A bill is its own case: paying one, or a newer bill, never closes another.
                    "step" -> if (FolderBill.of(e) != null) null else {
                        val doneAfter = l.any { it.said && it.label == FolderEntry.DONE && it.at > e.at }
                        // A step of the other side takes the place of this one only when the decision model says that it is the same task,
                        // or when the person said Done since. Never only because it is newer.
                        fun replaces(n: FolderEntry) = FolderBill.of(n) == null &&
                            (if (e.who != n.who) sameTask(e, n) == true || doneAfter && e.who == "person"
                            else e.who != "person" || n.said || doneAfter || plain(held(n)) == plain(held(e)) || sameTask(e, n) == true)
                        after(e).filter(::replaces).maxOfOrNull { it.at }?.let { t -> after(e).filter(::replaces).first { it.at == t } }
                            // Two readings of one mail, as when two folders were put together: the first one stays.
                            ?: sure.filter { it.kind == "step" && it.who == e.who && it.at == e.at && it.id < e.id && FolderBill.of(it) == null && sameTask(e, it) == true }.minByOrNull { it.id }
                    }
                    // One that was over when the newer mail came has taken place, and only a moved appointment takes its place.
                    "appointment" -> after(e).firstOrNull { n -> (lastDay(e)?.let { it >= day(n.at) } ?: true) && same(e, n) } ?: calledOff.firstOrNull { it.at > e.at && invited(e, it) == true }
                    Leg.KIND -> return@map e.copy(replacedBy = follows[e.id] ?: ahead[e.id])
                    "number", "person" -> sure.firstOrNull { it.kind == e.kind && sameValue(it, e) }?.takeIf { it.id != e.id }
                    else -> null
                }
                // A number or name that is known for sure, or that the person put right, is no doubt where it comes again, whatever it is called there.
                val known = e.fix.isEmpty() && (e.kind == "number" || e.kind == "person") && to != null && to.sure && !to.gone
                // A link to an entry whose mail is out stays, so that putting the mail back restores it; the page shows the old entry as current meanwhile.
                val kept = to?.id ?: prior[e.id]?.takeIf { (e.kind == "appointment" || e.kind == "deadline") && it in stored && it !in liveIds }
                e.copy(replacedBy = kept, doubt = if (known) "" else e.doubt)
            } + hidden
        }
    }
}
