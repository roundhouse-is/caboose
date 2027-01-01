package app.caboose.folders

import android.content.Context
import androidx.room.withTransaction
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.bills.BillsKeep
import app.caboose.data.AppDb
import app.caboose.data.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Whether a bill is paid, for every place that shows a card of it, see "Paid in one place" in docs/design/pay-a-bill.md. A bill that is in Your bills
 * and on a card in a chat is paid when Your bills says so: that is looked up whenever it is shown and is never copied onto the card. The cases are in
 * bills-paid.json, which both apps are held to.
 */
object BillPaid {
    /** What Your bills says of the bill of a card: nothing, that it is open, that it is paid, or that the person said it is no bill of theirs. */
    @Suppress("EnumEntryName")
    enum class Say { unknown, open, paid, nothing }
    /** Why there is nothing to pay on a card: the person called it no bill, sent it, said that there is nothing to pay, or took its paper out. */
    @Suppress("EnumEntryName")
    enum class Why { noBill, sent, nothing, out }
    /** The word that takes a bill out of the bills, for its Undo: that on the step [entry], or 0 for one on the paper [mail] itself. */
    data class Gone(val why: Why, val entry: Long = 0, val mail: Long = 0)
    /** [step] is the paper of [bill] that the card is of. [kept]: its folder is open, so that something can be told to it. */
    data class Answer(val say: Say = Say.unknown, val bill: BillCase? = null, val step: Long = 0, val folder: Long = 0, val kept: Boolean = false, /** The person took back a word that it is paid. */ val denied: Boolean = false, /** Set for [Say.nothing] alone. */ val gone: Gone? = null) {
        /** Nobody told Your bills anything of its payment yet, so a card that is paid is news. */
        val untold: Boolean get() = say == Say.open && !denied && bill!!.let { c -> c.earlier == null && c.rest == null && !c.info.owed && c.papers.none { it.info.owed } }
        /** The bill of a card on which the person said so on the day [own], or did not when it is null. */
        fun paid(own: String?): Boolean = say == Say.paid || own != null && (say != Say.open || untold)
        /** The card has nothing to pay. */
        fun closed(own: String?): Boolean = paid(own) || say == Say.nothing
    }

    /** One Your bills: its [cases], the papers and bills that the person said are none, and how to find them. It is made once and asked for each card. */
    class Book(val id: Long, val open: Boolean, val cases: List<BillCase>, private val out: Map<Long, Gone> = emptyMap(), private val none: List<Pair<FolderBill.Info, Gone>> = emptyList(), /** The papers whose word that they are paid was taken back. */ private val denied: Set<Long> = emptySet(), /** The papers that are in the folder. */ private val inside: Set<Long> = emptySet()) {
        private val papers = HashMap<Long, Pair<BillCase, Long>>()
        private val sums = HashMap<Pair<Long, String>, MutableList<Pair<BillCase, CasePaper>>>()
        init {
            for (c in cases) {
                val shareCents = if (c.info.isSplitShare) BillTotals.cents(c.info.payableAmount) else null
                for (p in c.papers) {
                    papers.putIfAbsent(p.mail, c to p.step)
                    val amountCents = BillTotals.cents(p.info.amount)
                    amountCents?.let { sums.getOrPut(it to p.info.due) { ArrayList() } += c to p }
                    if (shareCents != null && shareCents != amountCents) sums.getOrPut(shareCents to p.info.due) { ArrayList() } += c to p
                }
            }
        }

        fun of(card: BillLink.Card): Answer {
            fun said(c: BillCase, step: Long) = Answer(if (c.open) Say.open else Say.paid, c, step, id, open, c.papers.any { it.step in denied })
            fun nothing(g: Gone) = Answer(Say.nothing, folder = id, kept = open, gone = g)
            val own = if (card.paper != 0L && card.folder == id) { papers[card.paper]?.let { (c, step) -> return said(c, step) }; out[card.paper] } else null
            // A word about the paper alone does not close its bill, which another paper may have brought.
            if (own != null && own.why != Why.out) return nothing(own)
            val sum = BillTotals.cents(card.info.amount) ?: return own?.let(::nothing) ?: Answer()
            val found = sums[sum to card.info.due].orEmpty().filter { (c, p) -> same(card.info, p.info, c.info) }.distinctBy { it.first.id }
            if (found.isNotEmpty()) return found.singleOrNull()?.let { (c, p) -> said(c, p.step) } ?: Answer()
            if (own != null) return nothing(own)
            // A card that was taken out of Your bills by itself is still one to pay.
            return if (card.folder != 0L || !card.from) none.firstOrNull { same(card.info, it.first) }?.let { nothing(it.second) } ?: Answer() else Answer()
        }
        /** Whether the paper that [card] notes is in this folder, read or not. */
        fun holds(card: BillLink.Card) = card.folder == id && card.paper in inside
        /** The bill on the paper [mail] as that says it, or null when it gave none. */
        fun on(mail: Long): FolderBill.Info? = papers[mail]?.let { (c, step) -> c.papers.firstOrNull { it.step == step }?.info }
    }

    /** Several Your bills, of which the open one counts first. */
    class Shelf(val books: List<Book>) {
        private val l = books.sortedByDescending { it.open }
        fun of(card: BillLink.Card): Answer = (l.map { it.of(card) }.let { a -> a.firstOrNull { it.say != Say.unknown } } ?: Answer())
            // The person said on the card that it is not paid, and nothing in Your bills could be taken back for it.
            .let { if (card.owed && it.say == Say.paid) Answer() else it }
            // What was said on the card counts while Your bills has no bill of it: one that is there again has the say.
            .let { a -> if (card.none && (a.gone?.why == Why.out || a.say == Say.unknown && books.none { it.holds(card) })) a.copy(say = Say.nothing, gone = Gone(Why.noBill, mail = a.gone?.mail ?: 0)) else a }
        fun of(n: BillNote): Answer = if (n.bill.kind != Bill.PAY || books.isEmpty() && !n.none) Answer() else of(BillLink.card(n))
    }

    /**
     * Whether a card and a paper are surely one bill: from one sender, with the same number, sum and day to pay by, and no other account or currency.
     * The rent has the same number each month, and two phones of one family the same sum on the same day, so each of these has to be there. The number
     * has to be that of the bill: what a transfer names can be the number of the customer, which two contracts share, so it counts only with the
     * number of the bill in it. Without one it only may be the same bill, as for [BillJoin.COPY]. [BillLink] is less strict, as it only locks.
     */
    fun same(card: FolderBill.Info, paper: FolderBill.Info, effective: FolderBill.Info = paper): Boolean {
        fun key(s: String) = BillJoin.key(s).uppercase()
        val number = key(card.reference); val own = key(paper.number); val named = own.isNotEmpty() && (number == own || number == key(paper.reference) && names(card.reference, own))
        fun fits(a: String, b: String) = a.isEmpty() || b.isEmpty() || a == b
        val sum = BillTotals.cents(card.amount) ?: return false
        val matchesPaper = sum == BillTotals.cents(paper.amount)
        val matchesShare = effective.isSplitShare && sum == BillTotals.cents(effective.payableAmount)
        val paperCurrency = if (matchesShare && !matchesPaper) effective.payableCurrency else paper.currency
        return named && card.due.isNotEmpty() && card.due == paper.due && (matchesPaper || matchesShare) && BillJoin.sender(card, paper) &&
            fits(key(card.account), key(paper.account)) && fits(card.currency.uppercase(), paperCurrency.uppercase())
    }

    /** Whether [own], the number of a bill, stands in the words of a transfer. The 12 of a small shop is not in its customer number 4125. */
    private fun names(reference: String, own: String): Boolean =
        Regex("(?<![0-9])" + own.map { Regex.escape("$it") }.joinToString("\\s*") + "(?![0-9])").containsMatchIn(reference.uppercase())

    fun book(id: Long, open: Boolean, state: FolderState, entries: List<FolderEntry>, cases: List<BillCase>): Book {
        val away = state.mails.filter { it.place == FolderMail.OUT && it.byPerson }.associate { it.id to Gone(Why.out, mail = it.id) }
        val sent = entries.filter { BillSide.of(it) != null }.associate { it.sourceId to Gone(Why.sent, it.id) }
        val nothing = state.nothing.mapValues { (_, e) -> Gone(if (FolderBill.of(e)?.let(BillVendor::called) == true) Why.noBill else Why.nothing, e.id) }
        val out = nothing + sent + away; val steps = entries.associateBy { it.id }
        val none = (nothing + sent).values.distinct().mapNotNull { g -> steps[g.entry]?.let { it to g } } + entries.filter { it.source == FolderEntry.MAIL }.mapNotNull { e -> away[e.sourceId]?.let { e to it } }
        return Book(id, open, cases, out, none.distinctBy { it.first.id }.mapNotNull { (e, g) -> (FolderBill.of(e) ?: BillSide.of(e))?.let { it to g } },
            entries.filter { it.gone }.mapNotNull { BillMail.paidOf(it)?.step }.toSet(), state.mails.filter { it.place == FolderMail.IN }.map { it.id }.toSet())
    }
    fun shelf(all: List<BillLink.Bills>, zone: ZoneId, today: LocalDate): Shelf = Shelf(all.map { b -> FolderState(b.mails, FolderPapers.counted(b.mails, b.entries), zone).let { s -> book(b.id, b.open, s, b.entries, BillCases.of(s, zone, today)) } })
    /** Every Your bills on the shelf, without its files. */
    suspend fun shelf(ctx: Context): Shelf = shelf(FolderDesk.dao(ctx))
    private suspend fun shelf(dao: FolderDao, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now()): Shelf =
        shelf(dao.allOnce().filter { it.kind == Folder.BILLS && (it.state == Folder.KEPT || it.state == Folder.CLOSED) }.map { BillLink.Bills(it.id, it.state == Folder.KEPT, dao.mailsOnce(it.id), dao.entriesOnce(it.id), emptyList()) }, zone, today)

    // What the person says on a card

    /**
     * Tells Your bills that the person paid the bill of the card [n] just now, or with [on] that they said so on that day, before its paper came. Less than what is
     * to pay is a part, and the rest stays open. Gives the way back, or null when Your bills has no such open bill.
     */
    suspend fun tell(ctx: Context, n: BillNote, on: LocalDate? = null, shelf: Shelf? = null): (suspend () -> Unit)? {
        val a = (shelf ?: shelf(ctx)).of(n); val c = a.bill?.takeIf { a.say == Say.open && a.kept } ?: return null
        if (c.info.unstatedShare || c.info.shareCurrencyMismatch) return null
        val w = FolderDesk.work(ctx); val f = a.folder
        val sum = BillTotals.cents(n.bill.amount.orEmpty()); val owed = BillTotals.cents(c.info.payableAmount)
        // Nobody can say how much of a sum in another currency that is.
        if (!n.bill.currency.isNullOrEmpty() && c.info.payableCurrency.isNotEmpty() && !n.bill.currency.equals(c.info.payableCurrency, true)) return null
        if (sum != null && owed != null && sum < owed) return w.partBill(f, c.id, n.bill.amount!!)?.let { old -> { FolderDesk.work(ctx).undo(f, entries = listOf(old)) } }
        val ids = if (on != null) listOfNotNull(w.paidOn(f, a.step, on)) else if (c.unknown) w.oldPaid(f, setOf(c.id)) else listOfNotNull(FolderCare(w).done(f, c.id))
        return if (ids.isEmpty()) null else ({ FolderDesk.work(ctx).untell(f, ids) })
    }

    /** "Not paid after all" on the card [n], for its bill in Your bills. What a paper settles by itself stays. True when something changed there. */
    suspend fun untell(ctx: Context, n: BillNote): Boolean {
        val a = shelf(ctx).of(n); val c = a.bill?.takeIf { a.kept } ?: return false; val w = FolderDesk.work(ctx)
        if (c.open) return n.paidOn != null && c.rest != null && !n.bill.amount.isNullOrEmpty() && w.partBack(a.folder, c.id, n.bill.amount).isNotEmpty()
        return word(ctx, a)?.let { w.unpaid(a.folder, c, it) } != null
    }
    /** The word that the bill of [a] is paid, which the person can take back, or null when a paper settles it. */
    private suspend fun word(ctx: Context, a: Answer): FolderEntry? { val dao = FolderDesk.dao(ctx); val mails = dao.mailsOnce(a.folder)
        return BillCases.word(FolderState(mails, FolderPapers.counted(mails, dao.entriesOnce(a.folder))), a.bill!!) }

    /** **Not a bill** on the card [n]: said of its bill in Your bills, or kept on the card while its paper gave none yet. Gives the card. */
    suspend fun none(ctx: Context, n: BillNote): BillNote {
        val a = shelf(ctx).of(n); val w = FolderDesk.work(ctx)
        // A second tap: another word about it would need another Undo.
        if (a.say == Say.nothing) return n
        if (a.bill != null && a.kept && w.notBill(a.folder, a.step).isNotEmpty()) return n
        if (n.keptIn != 0L && n.keptPaper != 0L) w.decide(n.keptIn, n.keptPaper, false)
        return n.copy(none = true)
    }

    /** Undo on a card with nothing to pay, whatever took it out and wherever that was said. Gives the card, without its paper when that is gone for good. */
    suspend fun back(ctx: Context, n: BillNote): BillNote {
        var a = shelf(ctx).of(n); if (a.gone == null) return n; val w = FolderDesk.work(ctx); val next = n.copy(none = false); var now: Shelf; var tries = 0
        // Its paper can be out and the bill on it called none too: one Undo takes both back.
        do {
            val g = a.gone!!
            if (a.kept) when { g.entry == 0L -> if (g.mail != 0L) w.decide(a.folder, g.mail, true); g.why == Why.sent -> w.sentBill(a.folder, g.entry, sent = false); else -> w.takeBack(a.folder, g.entry) }
            now = shelf(ctx); val was = a; a = now.of(next)
        } while (a.say == Say.nothing && a.kept && a.gone != was.gone && ++tries < 3)
        // A closed Your bills takes nothing back, so the card alone is one to pay again.
        return if (now.of(next).say == Say.nothing) BillsKeep.out(next) else if (n.none && now.books.none { it.holds(BillLink.card(next)) }) next.copy(keptIn = 0, keptPaper = 0) else next
    }

    /**
     * Notes on each card that notes none the paper of Your bills that is the same file, with the same sum: a mail can bring the bill that the person
     * shares too. Without this that bill would show twice. One that they took out stays out.
     */
    suspend fun join(ctx: Context) = withContext(Dispatchers.IO) {
        val db = AppDb.get(ctx); val dao = FolderDesk.dao(ctx)
        val left = messages(db).mapNotNull { m -> val n = BillNote.of(m)?.takeIf { it.bill.kind == Bill.PAY && it.keptPaper == 0L && !it.keepDone && !it.none }; val f = m.mediaPath?.let(::File)?.takeIf { it.isFile }; if (n == null || f == null) null else Triple(m.id, n, f) }
        if (left.isEmpty()) return@withContext
        for (b in shelf(ctx).books.filter { it.open }) {
            val files = dao.allFiles().filter { it.folderId == b.id }.associateBy { it.id }; val papers = dao.mailsOnce(b.id).filter { it.isPaper && it.place == FolderMail.IN }.mapNotNull { p -> files[p.file]?.let { p.id to it } }.groupBy { it.second.size }
            for ((id, n, f) in left) {
                val sum = BillTotals.cents(n.bill.amount.orEmpty()) ?: continue; val like = papers[f.length()]?.filter { (p, _) -> b.on(p)?.let { BillTotals.cents(it.amount) } == sum }?.ifEmpty { null } ?: continue
                val hash = PrivatePapers.key(f).hash; val paper = like.firstOrNull { (_, x) -> FolderFiles.file(ctx, x).let { it.isFile && PrivatePapers.key(it).hash == hash } }?.first ?: continue
                // The person may tap on the card at this moment.
                db.withTransaction { db.dao().message(id)?.let { m -> BillNote.of(m)?.takeIf { it.keptPaper == 0L && !it.keepDone && !it.none }?.let { db.dao().update(it.copy(keptIn = b.id, keptPaper = paper, keepDone = true).on(m)) } } }
            }
        }
    }

    private suspend fun messages(db: AppDb): List<Message> { val chats = db.dao().allConversations().map { it.id }.toSet(); return db.dao().ofKind(BillNote.KIND).filter { it.conversationId in chats } }
    /** The cards of kept chats, each with its note. */
    private suspend fun cards(db: AppDb): List<BillNote> = messages(db).mapNotNull(BillNote::of)

    /** Tells Your bills of the cards that were paid before their bill came there. */
    suspend fun carry(ctx: Context) {
        val paid = cards(AppDb.get(ctx)).filter { it.paidOn != null && it.bill.kind == Bill.PAY }.ifEmpty { return }
        var shelf = shelf(ctx)
        for (n in paid) if (shelf.of(n).let { it.untold && it.kept } && tell(ctx, n, LocalDate.parse(n.paidOn), shelf) != null) shelf = shelf(ctx)
    }

    /** The reminders of cards whose bill needs none any more. They stay planned and say nothing, so they are back when the bill is open again. */
    suspend fun quiet(db: AppDb): Set<Long> {
        val l = cards(db).filter { it.reminder > 0L }.ifEmpty { return emptySet() }; val shelf = shelf(db.folders())
        return l.filter {
            val a = shelf.of(it)
            a.closed(it.paidOn) ||
                a.bill?.info?.let { i -> i.unstatedShare || i.shareCurrencyMismatch || i.isInsurerPaysAll || i.isRefundCase } == true ||
                a.bill?.insurerReminder != null
        }.map { it.reminder }.toSet()
    }
}
