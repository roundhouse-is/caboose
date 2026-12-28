package app.caboose.folders

import android.content.Context
import app.caboose.bills.BillNote
import app.caboose.letters.LetterNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The bill of Your bills that a card in a chat is of. A card of version 0.19.0 or before does not say whether its paper is of a medical bill, so
 * it is asked of Your bills each time, and so is every one whose paper is there, as its bill may move to another section. A closed Your bills
 * counts too, since its papers are still private. The cases are under `cards` in lock.json, which both apps are held to.
 */
object BillLink {
    /** What a card says of its bill in [info]. [paper] is the paper that it notes in [folder], 0 for none. [from]: it was made on the page of a bill, or taken out of Your bills. */
    data class Card(val info: FolderBill.Info, val paper: Long = 0, val from: Boolean = false, val folder: Long = 0, /** The person said on it that it is not paid, whatever a receipt says. */ val owed: Boolean = false, /** The person said on it that it is no bill, see [BillNote.none]. */ val none: Boolean = false)
    /** [medical]: the paper of the card asks for the lock while the person said nothing about it. [bill] is the one bill that it surely is, or null. [sure]: 2 for its bill, 1 for one that it may be, 0 for nothing. */
    data class Found(val medical: Boolean, val bill: BillCase?, val sure: Int = 0, /** The folder of [bill]. */ val folder: Long = 0, /** Whether that folder is open. */ val open: Boolean = true,
        /** The paper of the card is there: the one that it notes, or one with the bytes of its file. */ val here: Boolean = false,
        /** The bill of the paper that the card notes. */ val noted: BillCase? = null,
        /** The bill whose page asks which of two accounts is right, for the card to wait: the noted one, also in a closed folder, or else the one found in an open folder. */ val held: Found? = null)
    /** One Your bills as it is now. */
    class Bills(val id: Long, val open: Boolean, val mails: List<FolderMail>, val entries: List<FolderEntry>, val files: List<FolderFile>)

    /**
     * [same] are the papers there with the bytes of the card's file, and [under] the rows that ask as those of a medical bill. When only the account
     * is the same it may be another bill, so one medical bill with it is enough. A card that came from Your bills and finds nothing there asks while
     * a medical bill is there, as it may be of one that is gone. Any other was never of a bill in Your bills.
     */
    fun of(card: Card, same: Set<Long>, cases: List<BillCase>, under: Set<Long>, /** The invoices that the person sent, see [BillCases.sent]. A card may be of one from when it was a bill. */ sent: List<BillCase> = emptyList()): Found {
        val rows = same.ifEmpty { setOf(card.paper) - 0L }; val into = BillJoin.payInto(card.info)
        fun infos(c: BillCase) = c.papers.map { it.info } + c.info
        val sure = cases.filter { c -> c.papers.any { it.mail in rows } }.ifEmpty { cases.filter { c -> infos(c).any { exact(card.info, it) } } }
        val like = sure.ifEmpty { cases.filter { c -> into.isNotEmpty() && infos(c).any { BillJoin.payInto(it) == into } } }
        // The surest that is found counts, as among the bills.
        val out = if (sure.isNotEmpty()) emptyList() else sent.filter { c -> infos(c).any { exact(card.info, it) || into.isNotEmpty() && BillJoin.payInto(it) == into } }
        val medical = rows.any { it in under } || if (like.isEmpty() && out.isEmpty()) card.from && (cases + sent).any { it.medical } else (like + out).any { BillCases.hidden(it, under) }
        return Found(medical, sure.singleOrNull(), if (sure.isNotEmpty()) 2 else if (like.isNotEmpty()) 1 else 0, here = rows.any { r -> r in under || cases.any { c -> c.papers.any { it.mail == r } } }, noted = cases.firstOrNull { c -> card.paper != 0L && c.papers.any { it.mail == card.paper } })
    }
    /** What several folders say, the open one first: the surest counts, and one that is medical is enough among those. */
    fun among(l: List<Found>): Found {
        val best = l.filter { f -> f.sure == l.maxOf { it.sure } }; val one = best.firstOrNull { it.bill != null }
        val asked = (l.firstOrNull { it.noted != null } ?: l.firstOrNull { it.open && it.bill != null })?.let { it.copy(bill = it.noted ?: it.bill) }
        return Found(best.any { it.medical }, one?.bill, best.firstOrNull()?.sure ?: 0, one?.folder ?: 0, here = best.any { it.here }, held = asked?.takeIf { it.bill?.held != null })
    }
    /** Whether the paper asks. A [mark] is what the card said when it was made. Its bill says it better: that of its paper, and for one that notes a paper of Your bills, see [page], also the one that it surely is of. */
    fun asks(mark: Boolean?, page: Boolean, f: Found): Boolean = if (mark == null || f.here || page && f.sure == 2) f.medical else mark
    /** The card notes a paper of Your bills: a scan that went there, or one that the page of a bill made. */
    fun page(n: BillNote): Boolean = n.keptPaper != 0L
    /** From one sender, with the same number, or with the same sum and day. */
    private fun exact(a: FolderBill.Info, b: FolderBill.Info): Boolean {
        fun key(s: String) = BillJoin.key(s).uppercase()
        val number = key(a.reference); val sum = BillTotals.cents(a.amount)
        return BillJoin.sender(a, b) && (number.isNotEmpty() && (number == key(b.reference) || number == key(b.number)) ||
            sum != null && sum == BillTotals.cents(b.amount) && a.due.isNotEmpty() && a.due == b.due)
    }

    fun card(n: BillNote): Card = with(n.bill) { Card(FolderBill.Info(payee.orEmpty(), amount.orEmpty(), currency.orEmpty(), due.orEmpty(), account = account.orEmpty(), reference = reference.orEmpty()), n.keptPaper, n.keepDone || n.keptIn != 0L, n.keptIn, n.owed, n.none) }
    fun card(n: LetterNote): Card {
        val day = n.letter.todo.firstOrNull { it.label == "pay" && it.sure }?.value.orEmpty().take(10); val account = n.letter.contacts.firstOrNull { it.label == "account" }?.value.orEmpty()
        return Card(FolderBill.Info(n.letter.sender, n.letter.confirmed.orEmpty().substringBefore(' '), due = day, account = account))
    }

    /** The same for the card with the [papers] on this phone, in each of [bills]. It reads files. A paper has its number only in its own folder. */
    fun find(ctx: Context, card: Card, papers: List<File>, bills: List<Bills>, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now()): Found {
        fun hash(f: File) = runCatching { PrivatePapers.key(f).hash }.getOrNull()
        val sizes = papers.map { it.length() }.toSet() - 0L; val hashes = papers.mapNotNull(::hash).toSet()
        return among(bills.map { b ->
            val state = FolderState(b.mails, FolderPapers.counted(b.mails, b.entries), zone); val cases = BillCases.of(state, zone, today)
            val said = PrivatePapers.said(ctx, state, b.files); val twins = b.files.filter { f -> FolderFiles.file(ctx, f).let { it.length() in sizes && hash(it) in hashes } }.map { it.id }.toSet()
            of(if (b.id == card.folder) card else card.copy(paper = 0), state.papers.filter { it.file in twins }.map { it.id }.toSet(), cases, PaperLock.rows(state, BillCases.medical(state, b.files, zone, today, said, cases), said).keys, BillCases.sent(state, zone, today)).copy(folder = b.id, open = b.open)
        })
    }
    /** Every Your bills that the person has, the open one first, each time one of them changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun bills(dao: FolderDao): Flow<List<Bills>> = dao.shelf().map { l -> l.filter { it.kind == Folder.BILLS }.map { it.id to (it.state == Folder.KEPT) } }.distinctUntilChanged().flatMapLatest { ids ->
        if (ids.isEmpty()) flowOf(emptyList()) else combine(ids.map { (id, open) -> combine(dao.mails(id), dao.entries(id), dao.files(id)) { m, e, f -> Bills(id, open, m, e, f) } }) { it.toList() }
    }
    /** Whether the card of a letter asks that has the [mark], or none when it is an old one. */
    suspend fun medical(ctx: Context, mark: Boolean?, card: Card, papers: List<File>): Boolean =
        withContext(Dispatchers.IO) { asks(mark, page = false, find(ctx, card, papers, bills(FolderDesk.dao(ctx)).first())) }
}
