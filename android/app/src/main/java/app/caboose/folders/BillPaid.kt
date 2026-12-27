package app.caboose.folders

import android.content.Context
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.data.AppDb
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
    /** [step] is the paper of [bill] that the card is of. [kept]: its folder is open, so that something can be told to it. */
    data class Answer(val say: Say = Say.unknown, val bill: BillCase? = null, val step: Long = 0, val folder: Long = 0, val kept: Boolean = false, /** The person took back a word that it is paid. */ val denied: Boolean = false) {
        /** Nobody told Your bills anything of its payment yet, so a card that is paid is news. */
        val untold: Boolean get() = say == Say.open && !denied && bill!!.let { c -> c.earlier == null && c.rest == null && !c.info.owed && c.papers.none { it.info.owed } }
        /** The bill of a card on which the person said so on the day [own], or did not when it is null. */
        fun paid(own: String?): Boolean = say == Say.paid || own != null && (say != Say.open || untold)
        /** The card has nothing to pay. */
        fun closed(own: String?): Boolean = paid(own) || say == Say.nothing
    }

    /** One Your bills: its [cases], the papers and bills that the person said are none, and how to find them. It is made once and asked for each card. */
    class Book(val id: Long, val open: Boolean, val cases: List<BillCase>, private val out: Set<Long> = emptySet(), private val none: List<FolderBill.Info> = emptyList(), /** The papers whose word that they are paid was taken back. */ private val denied: Set<Long> = emptySet()) {
        private val papers = HashMap<Long, Pair<BillCase, Long>>()
        private val sums = HashMap<Pair<Long, String>, MutableList<Pair<BillCase, CasePaper>>>()
        init { for (c in cases) for (p in c.papers) { papers.putIfAbsent(p.mail, c to p.step); BillTotals.cents(p.info.amount)?.let { sums.getOrPut(it to p.info.due) { ArrayList() } += c to p } } }

        fun of(card: BillLink.Card): Answer {
            fun said(c: BillCase, step: Long) = Answer(if (c.open) Say.open else Say.paid, c, step, id, open, c.papers.any { it.step in denied })
            if (card.paper != 0L && card.folder == id) { papers[card.paper]?.let { (c, step) -> return said(c, step) }; if (card.paper in out) return Answer(Say.nothing, folder = id, kept = open) }
            val sum = BillTotals.cents(card.info.amount) ?: return Answer()
            val found = sums[sum to card.info.due].orEmpty().filter { (_, p) -> same(card.info, p.info) }.distinctBy { it.first.id }
            if (found.isNotEmpty()) return found.singleOrNull()?.let { (c, p) -> said(c, p.step) } ?: Answer()
            // A card that was taken out of Your bills by itself is still one to pay.
            return if ((card.folder != 0L || !card.from) && none.any { same(card.info, it) }) Answer(Say.nothing, folder = id, kept = open) else Answer()
        }
    }

    /** Several Your bills, of which the open one counts first. */
    class Shelf(val books: List<Book>) {
        private val l = books.sortedByDescending { it.open }
        fun of(card: BillLink.Card): Answer = (l.map { it.of(card) }.let { a -> a.firstOrNull { it.say != Say.unknown } } ?: Answer())
            // The person said on the card that it is not paid, and nothing in Your bills could be taken back for it.
            .let { if (card.owed && it.say == Say.paid) Answer() else it }
        fun of(n: BillNote): Answer = if (n.bill.kind != Bill.PAY || books.isEmpty()) Answer() else of(BillLink.card(n))
    }

    /**
     * Whether a card and a paper are surely one bill: from one sender, with the same number, sum and day to pay by, and no other account or currency.
     * The rent has the same number each month, and two phones of one family the same sum on the same day, so each of these has to be there. Without a
     * number it only may be the same bill, as for [BillJoin.COPY]. [BillLink] is less strict, as it only locks.
     */
    fun same(card: FolderBill.Info, paper: FolderBill.Info): Boolean {
        fun key(s: String) = BillJoin.key(s).uppercase()
        val number = key(card.reference); val named = number.isNotEmpty() && (number == key(paper.reference) || number == key(paper.number))
        fun fits(a: String, b: String) = a.isEmpty() || b.isEmpty() || a == b
        return named && card.due.isNotEmpty() && card.due == paper.due && BillTotals.cents(card.amount).let { it != null && it == BillTotals.cents(paper.amount) } && BillJoin.sender(card, paper) &&
            fits(key(card.account), key(paper.account)) && fits(card.currency.uppercase(), paper.currency.uppercase())
    }

    fun book(id: Long, open: Boolean, state: FolderState, entries: List<FolderEntry>, cases: List<BillCase>): Book {
        val out = state.mails.filter { it.place == FolderMail.OUT && it.byPerson }.map { it.id }.toSet()
        val mine = entries.filter { BillSide.of(it)?.side == BillSide.SENT }
        val none = state.nothing.values + entries.filter { it.source == FolderEntry.MAIL && it.sourceId in out } + mine
        return Book(id, open, cases, out + state.nothing.keys + mine.map { it.sourceId }, none.distinctBy { it.id }.mapNotNull { FolderBill.of(it) ?: BillSide.of(it) },
            entries.filter { it.gone }.mapNotNull { BillMail.paidOf(it)?.step }.toSet())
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
        val a = (shelf ?: shelf(ctx)).of(n); val c = a.bill?.takeIf { a.say == Say.open && a.kept } ?: return null; val w = FolderDesk.work(ctx); val f = a.folder
        val sum = BillTotals.cents(n.bill.amount.orEmpty()); val owed = BillTotals.cents(c.info.amount)
        // Nobody can say how much of a sum in another currency that is.
        if (!n.bill.currency.isNullOrEmpty() && c.info.currency.isNotEmpty() && !n.bill.currency.equals(c.info.currency, true)) return null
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

    /** The cards of kept chats, each with its note. */
    private suspend fun cards(db: AppDb): List<BillNote> { val chats = db.dao().allConversations().map { it.id }.toSet(); return db.dao().ofKind(BillNote.KIND).filter { it.conversationId in chats }.mapNotNull(BillNote::of) }

    /** Tells Your bills of the cards that were paid before their bill came there. */
    suspend fun carry(ctx: Context) {
        val paid = cards(AppDb.get(ctx)).filter { it.paidOn != null && it.bill.kind == Bill.PAY }.ifEmpty { return }
        var shelf = shelf(ctx)
        for (n in paid) if (shelf.of(n).let { it.untold && it.kept } && tell(ctx, n, LocalDate.parse(n.paidOn), shelf) != null) shelf = shelf(ctx)
    }

    /** The reminders of cards whose bill needs none any more. They stay planned and say nothing, so they are back when the bill is open again. */
    suspend fun quiet(db: AppDb): Set<Long> {
        val l = cards(db).filter { it.reminder > 0L }.ifEmpty { return emptySet() }; val shelf = shelf(db.folders())
        return l.filter { shelf.of(it).closed(it.paidOn) }.map { it.reminder }.toSet()
    }
}
