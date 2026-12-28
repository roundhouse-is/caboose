package app.caboose.bills

import androidx.room.*
import app.caboose.data.Message
import app.caboose.actions.MorningWords
import app.caboose.folders.BillTotals
import app.caboose.net.Json
import app.caboose.scan.Amounts
import app.caboose.scan.Spot
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.time.LocalDate

/** A bill whose details went to the bank app or were marked as paid. It stays on this phone and in a locked backup, and no model is ever told of it. [paidOn] is blank until the person said so. */
@Entity(tableName = "bills", indices = [Index("account")])
@Serializable
data class BillRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val payee: String, val account: String, val amount: String, val currency: String, val reference: String, val due: String, val paidOn: String = "", val at: Long,
    /** The chat with its card. It is deleted with that chat. */ val chat: String = "",
)

@Dao
interface BillDao {
    @Query("SELECT * FROM bills ORDER BY at DESC, id DESC") fun all(): Flow<List<BillRow>>
    @Query("SELECT * FROM bills ORDER BY at DESC, id DESC") suspend fun allOnce(): List<BillRow>
    @Insert suspend fun insert(r: BillRow): Long
    @Update suspend fun update(r: BillRow)
    @Query("DELETE FROM bills WHERE payee = :payee AND account = :account") suspend fun forget(payee: String, account: String)
    /** Takes [p] out and gives its rows, which [back] puts in again as they were. */
    @Transaction suspend fun takeOut(p: Payee): List<BillRow> = allOnce().filter { it.payee == p.name && it.account == p.account }.also { forget(p.name, p.account) }
    @Transaction suspend fun back(old: List<BillRow>) { val here = allOnce().map { it.id }.toSet(); old.filter { it.id !in here }.forEach { insert(it) } }
    @Query("DELETE FROM bills WHERE chat = :chat") suspend fun deleteOf(chat: String)
    @Query("DELETE FROM bills") suspend fun clear()
}

/** Matches what Room generates for [BillRow]. */
internal val MIGRATION_BILLS = listOf(
    "CREATE TABLE IF NOT EXISTS `bills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `payee` TEXT NOT NULL, `account` TEXT NOT NULL, `amount` TEXT NOT NULL, `currency` TEXT NOT NULL, `reference` TEXT NOT NULL, `due` TEXT NOT NULL, `paidOn` TEXT NOT NULL, `at` INTEGER NOT NULL, `chat` TEXT NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_bills_account` ON `bills` (`account`)",
)

/** Somebody who was paid before, for the list where the person finds memories. */
data class Payee(val name: String, val account: String, val bills: Int, val last: Long)

/** What earlier bills say about a new one. Pure. */
object BillMemory {
    private fun same(a: String, b: String) = key(a) == key(b)
    private fun bare(account: String) = account.filterNot(Char::isWhitespace).uppercase()
    private fun key(s: String) = s.lowercase().filter(Char::isLetterOrDigit)

    /** Whether this payee and account were kept. Every row is a kept payee; Not now stores none. */
    fun kept(seen: List<BillRow>, payee: String?, account: String?): Boolean {
        if (payee == null || account == null) return false
        return seen.any { same(it.payee, payee) && it.account == account }
    }

    /** The account that this payee had last time, when it is another one now. Null for a new payee and for an account that was seen with it before. */
    fun changed(seen: List<BillRow>, payee: String?, account: String?): String? {
        if (payee == null || account == null) return null
        val his = seen.filter { same(it.payee, payee) }
        return his.maxByOrNull { it.at }?.account.takeIf { his.none { bare(it.account) == bare(account) } }
    }

    /** A payee is kept by its account, or by its BPAY biller code. */
    fun account(b: Bill): String? = b.account ?: b.biller?.let { "BPAY $it" }

    /**
     * Whether a bill card asks to keep its payee: a bill to pay with a payee and an account, not kept yet, in a chat that is kept,
     * asked once per card. [kept] is null until it is known. While the bill is kept in Your bills, a second question would read as if it still waited.
     */
    fun asksKeep(n: BillNote, temporary: Boolean, kept: Boolean?): Boolean {
        val b = n.bill
        return b.kind == Bill.PAY && !temporary && !n.keepAsked && b.differs.isEmpty() && b.payee != null && account(b) != null && kept == false &&
            (n.keptIn == 0L || n.keepDone)
    }

    private fun row(seen: List<BillRow>, b: Bill) = seen.firstOrNull { it.account == account(b) && it.amount == b.amount.orEmpty() && it.reference == b.reference.orEmpty() && it.due == b.due.orEmpty() }

    /** The day the same bill was marked as paid. A bill with the same amount and reference for another month has another date to pay by. */
    fun paid(seen: List<BillRow>, b: Bill): String? = row(seen, b)?.paidOn?.ifEmpty { null }

    private suspend fun save(dao: BillDao, b: Bill, paidOn: LocalDate?, now: Long, chat: String) {
        val account = account(b) ?: return; val payee = b.payee ?: return
        val old = row(dao.allOnce(), b); val on = paidOn?.toString().orEmpty()
        if (old == null) dao.insert(BillRow(payee = payee, account = account, amount = b.amount.orEmpty(), currency = b.currency.orEmpty(), reference = b.reference.orEmpty(), due = b.due.orEmpty(), paidOn = on, at = now, chat = chat))
        else dao.update(old.copy(payee = payee, paidOn = on.ifEmpty { old.paidOn }, at = now, chat = chat))
    }

    /** Saves the payee and this account when the person chose Keep. */
    suspend fun keep(dao: BillDao, b: Bill, paidOn: LocalDate?, now: Long, chat: String) = save(dao, b, paidOn, now, chat)

    /** Keeps [b] once, with the day it was paid if the person said so. A payee that was not kept is not stored. */
    suspend fun note(dao: BillDao, b: Bill, paidOn: LocalDate?, now: Long, chat: String) {
        val payee = b.payee ?: return; val account = account(b) ?: return
        if (!kept(dao.allOnce(), payee, account)) return
        save(dao, b, paidOn, now, chat)
    }

    /** The person took back that [b] is paid, so the next card of it does not say so. */
    suspend fun unpaid(dao: BillDao, b: Bill) { row(dao.allOnce(), b)?.takeIf { it.paidOn.isNotEmpty() }?.let { dao.update(it.copy(paidOn = "")) } }

    fun payees(rows: List<BillRow>): List<Payee> = rows.groupBy { it.payee to it.account }.map { (k, l) -> Payee(k.first, k.second, l.size, l.maxOf { it.at }) }.sortedByDescending { it.last }
}

/** A way into a bank app, in the order in which they are tried. */
@Suppress("EnumEntryName")
enum class Way { link, picture, pdf, saved }

/** The card of one bill: what it says, and how far the person has come with it. It is the content of a message that only the app writes and that no model reads. */
@Serializable
data class BillNote(
    val bill: Bill,
    /** The person compared the lines that could not be confirmed. */
    val matched: Boolean = false,
    /** Fields the person typed. */
    val typed: Set<String> = emptySet(),
    /** The sum is what was left of the bill in Your bills after a part was paid, see [left]. */
    val rest: Boolean = false,
    /** Cut-outs of the bill by field, in the picture [strips], which lies beside the bill itself. */
    val cuts: Map<String, Spot> = emptyMap(), val strips: String = "",
    /** The account that the same payee had last time. */
    val before: String? = null,
    /** The day on which the same bill was marked as paid. */
    val again: String? = null,
    /** The last way that was tried, with the app, until the person said what came of it. */
    val way: Way? = null, val app: String = "", /** False when the person said that this way did not work. A card of an older version can have true for a way that did. */ val took: Boolean? = null,
    /** The next bill starts with another way, because one of this card did not work. The card says so until the next hand-over. */
    val other: Boolean = false,
    /** A picture in the photos of the phone, which goes when the bill is paid. */
    val saved: String = "",
    /** The person answered Keep or Not now on this card. */
    val keepAsked: Boolean = false,
    val notYet: Boolean = false, val paidOn: String? = null, /** When the reminder comes, as a date, and its row in the Timetable. */ val remindOn: String? = null, val reminder: Long = 0,
    /** The folder Your bills that this bill went into by itself or was started from, and its paper there. 0 for none. See [BillsKeep]. */
    val keptIn: Long = 0, val keptPaper: Long = 0,
    /** Nothing more goes into Your bills by itself and nothing is offered: it was taken out again, started from here, or made from it. */
    val keepDone: Boolean = false,
    /** Its paper is one of a medical bill of Your bills, or of a card with one, so it asks for the screen lock while the person said nothing about it. Null on a card from before 0.20.0, for which Your bills is asked, see [app.caboose.folders.BillLink]. */
    val medical: Boolean? = null,
    /** The person said that it is not paid while Your bills could not take that back: a receipt settles it there, or that folder is closed. */
    val owed: Boolean = false,
    /** The person said on the card that it is no bill while Your bills had none of it to say that of. */
    val none: Boolean = false,
) {
    /** "Water works, 84.20 EUR, due today", or words without a name when it [hides]. */
    fun words(today: LocalDate, hides: Boolean = false): String = MorningWords.bill(bill.payee.orEmpty(), bill.amount?.let { a -> listOfNotNull(a, bill.currency).joinToString(" ") }.orEmpty(),
        bill.due?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, today, hides)
    /** The card as it is made from the paper [from]. */
    fun madeFrom(from: app.caboose.scan.PaperSource) = copy(medical = from.medical)
    /** Nobody can be paid from here, and all the rest is known: the card keeps the bill, reminds of it and is closed when it is paid. */
    val keepsOnly get() = with(bill) { kind == Bill.PAY && scheme == null && account == null && accounts.isEmpty() && wrong.isEmpty() && payee != null && amount != null && sums.isEmpty() && coins.isEmpty() }
    val ready get() = with(bill) {
        val destination = if (scheme == Bill.AU) biller != null && reference != null else account != null
        kind == Bill.PAY && destination && payee != null && amount != null && coins.isEmpty() && sums.isEmpty() && differs.isEmpty() && (matched || look.isEmpty())
    }
    fun row(chat: String, at: Long, file: String?) = Message(conversationId = chat, role = "system", content = Json.encodeToString(this), createdAt = at, kind = KIND, mediaPath = file)
    fun on(m: Message) = m.copy(content = Json.encodeToString(this))

    /** [value] in place of what was read. The code on the bill no longer says the same, so it is not used any more, except as [Bill.withAmount] says. */
    fun type(field: String, value: String): BillNote {
        val b = if (field == "amount") bill.withAmount(value, bill.currency, Mark.sum) else bill.copy(raw = null, link = null, rawBefore = null, linkBefore = null); val m = b.marks
        val next = when (field) {
            "payee" -> b.copy(payee = value, marks = m.copy(payee = Mark.sum))
            "account" -> b.copy(account = value, accounts = emptyList(), wrong = emptyList(), differs = b.differs.filter { it.field != "account" }, marks = m.copy(account = Mark.sum))
            "amount" -> b.copy(differs = b.differs.filter { it.field != "amount" })
            "reference" -> b.copy(reference = value.ifEmpty { null }?.let { if (b.scheme == Bill.NZ) it.take(12) else it }, marks = m.copy(reference = if (value.isEmpty()) Mark.missing else Mark.sum))
            "biller" -> b.copy(biller = value.ifEmpty { null }, marks = m.copy(biller = if (value.isEmpty()) Mark.missing else Mark.sum))
            "particulars" -> b.copy(particulars = value.ifEmpty { null }?.take(12), marks = m.copy(particulars = if (value.isEmpty()) Mark.missing else Mark.sum))
            "code" -> b.copy(codeField = value.ifEmpty { null }?.take(12), marks = m.copy(codeField = if (value.isEmpty()) Mark.missing else Mark.sum))
            "due" -> b.copy(due = value.ifEmpty { null }, marks = m.copy(due = if (value.isEmpty()) Mark.missing else Mark.printed))
            else -> b
        }
        return copy(bill = next, typed = typed + field, rest = rest && field != "amount", way = null, took = null)
    }

    /**
     * The card of a bill whose sum the person typed on its page: that sum stands on it and is said to be theirs. [own] is the bill as its page
     * holds it. A code for another sum is not offered, and of several payments only one that fits.
     */
    fun yours(own: Bill): BillNote {
        val sum = own.amount ?: return this; val coin = own.currency ?: bill.currency
        fun fits(c: PayCode) = c.amount == null || BillTotals.cents(c.amount) == BillTotals.cents(sum) && (own.currency == null || c.currency.equals(own.currency, true))
        if (bill.kind != Bill.PAY && bill.kind != Bill.SEVERAL && bill.kind != Bill.NOTHING) return this
        val left = bill.options.filter(::fits)
        val b = when {
            bill.kind == Bill.PAY -> bill
            left.size == 1 -> BillRead.pick(bill.copy(confirmed = null), left[0])
            left.isNotEmpty() -> return copy(bill = bill.copy(options = left, confirmed = listOfNotNull(sum, coin).joinToString(" ")), typed = typed + "amount")
            // Nothing on the paper itself says where the money goes, so what the page has is compared with it.
            else -> { fun look(v: String?) = if (v == null) Mark.missing else Mark.compare
                own.copy(due = bill.due, marks = Marks(look(own.payee), look(own.account), Mark.sum, look(own.reference), bill.marks.due)) }
        }
        return copy(bill = b.withAmount(sum, coin, Mark.sum).copy(differs = b.differs.filter { it.field != "amount" }, rawBefore = null, linkBefore = null), typed = typed + "amount")
    }

    /** The card with the sum that is to pay of the bill [own] now, for a new way to pay: what is left of it, or the whole when [rest] is false. Nobody typed that sum. */
    fun left(own: Bill, rest: Boolean): BillNote = yours(own).copy(typed = typed - "amount", rest = rest, way = null, took = null)

    /** The card with what the person [said] on the page of the bill, and with what the bills [seen] before say about that. */
    fun with(said: app.caboose.folders.BillsPage.Said, seen: List<BillRow>): BillNote { val next = chosen(said.account).let { n -> said.typed?.let { if (said.rest) n.left(it, true) else n.yours(it) } ?: n }; return if (next == this) this else next.knownFrom(seen) }

    /** With what the bills [seen] before say about its account and its sum. */
    fun knownFrom(seen: List<BillRow>): BillNote = copy(before = BillMemory.changed(seen, bill.payee, BillMemory.account(bill)), again = BillMemory.paid(seen, bill))

    /** The card of a bill of which the person took the [account] on its page: the question about the two accounts is answered when one of them is it, and else it is asked. So it is when only another account was found this time. */
    fun chosen(account: String): BillNote {
        fun plain(a: String) = a.filterNot(Char::isWhitespace).uppercase()
        // Another paper of the bill names the account that this one does not.
        if (account.isNotEmpty() && bill.kind == Bill.PAY && bill.account == null && bill.accounts.isEmpty() && bill.wrong.isEmpty()) return type("account", account).let { it.copy(typed = it.typed - "account") }
        val d = bill.differs.firstOrNull { it.field == "account" } ?: return bill.account?.takeIf { account.isNotEmpty() && plain(it) != plain(account) }?.let { found ->
            copy(bill = bill.copy(differs = listOf(if (bill.marks.account == Mark.code) Differ("account", found, account) else Differ("account", account, found)) + bill.differs))
        } ?: this
        return when (plain(account)) { plain(d.print) -> pick(d, true); plain(d.code) -> pick(d, false); else -> this }
    }

    /** The person said which of the two sums it is. */
    fun sum(picked: String): BillNote = copy(bill = bill.withAmount(picked, bill.currency, Mark.printed))

    /** The person said which currency the bill is in, or null for one that is not in the list. */
    fun coin(picked: String?): BillNote = copy(bill = bill.withAmount(bill.amount, picked).copy(coins = emptyList()))

    /** The person picked what the code says or what the print says, and that is what the bill pays. A sum confirmed on a letter may stand on the card instead of the sum of the code. */
    fun pick(d: Differ, print: Boolean): BillNote = if (print) type(d.field, d.print).let { it.copy(typed = it.typed - d.field) } else {
        val b = if (d.field == "amount") bill.withCode(d) else if (bill.account != d.code) type("account", d.code).bill.copy(differs = bill.differs) else bill
        copy(bill = b.copy(differs = b.differs - d))
    }

    companion object {
        const val KIND = "bill"
        fun of(m: Message): BillNote? = if (m.kind != KIND) null else runCatching { Json.decodeFromString<BillNote>(m.content) }.getOrNull()
        /** The files of a card: the bill as it came, and the cut-outs. */
        fun files(m: Message): List<String> = if (m.kind != KIND) emptyList() else m.mediaPath?.takeIf { it.startsWith("/") }?.let { p -> listOfNotNull(p, of(m)?.strips?.ifEmpty { null }?.let { p.substringBeforeLast('/') + "/" + it }) }.orEmpty()
    }
}

/** The words on the card. Pure, so that they can be tested. */
object BillSay {
    /** The main button for an app that takes nothing from other apps: it says what happens. */
    fun saveAndOpen(app: String) = "Save the code and open $app"
    /** The one line to read before the bank app opens without the details. */
    const val OPENS_EMPTY = "Your bank app opens empty.\n1. Start a transfer in your bank app.\n2. Tap its scan icon.\n3. Pick the code from your photos."
    /** Said once above the fields that were read from the code. */
    const val FROM_CODE = "Read from the QR code"
    /** The name of a field with where its value came from, see [mark]. */
    fun titled(title: String, mark: String): String = if (mark.isEmpty()) title else "$title (${mark.replaceFirstChar(Char::lowercase)})"
    /** The [state] of the bill in Your bills on a card that did not hear of it itself. */
    fun paidThere(state: String) = "$state. Noted in Your bills."
    /** What a card says that has nothing to pay, by [why]. */
    fun nothing(why: app.caboose.folders.BillPaid.Why?) = when (why) {
        app.caboose.folders.BillPaid.Why.sent -> "You sent this invoice, so there is nothing to pay."
        app.caboose.folders.BillPaid.Why.nothing -> "Nothing to pay, as you said."
        app.caboose.folders.BillPaid.Why.out -> "You took it out of Your bills, so nothing is to pay here."
        else -> "Not a bill, as you said."
    }
    /** The one question once the person is back from the bank app. */
    const val ASK_PAID = "Did you pay it?"
    /** The small action under it, for a bank app that opened without the details or did not read the code. */
    const val NOT_WORKED = "It did not work"
    /** Said once after [NOT_WORKED], when there is another way. */
    const val OTHER_NEXT = "Caboose will try another way first next time."
    private val day = java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.ENGLISH)
    private val dayYear = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH)
    fun date(iso: String, today: LocalDate): String = LocalDate.parse(iso).let { if (it.year == today.year || it < today.plusMonths(6) && it > today) day.format(it) else dayYear.format(it) }

    fun account(s: String): String = if ('-' in s || '@' in s || s.startsWith("BPAY ")) s else s.chunked(4).joinToString(" ")
    fun tail(account: String) = "..." + account.takeLast(3)
    /** "1234.56" as "1,234.56 EUR", with the sign where there is one that everybody knows. */
    fun amount(v: String, currency: String?): String {
        val n = java.text.DecimalFormat("#,##0.00", java.text.DecimalFormatSymbols(java.util.Locale.ENGLISH)).format(java.math.BigDecimal(v))
        return when (currency) { null -> n; "EUR" -> "€$n"; "GBP" -> "£$n"; "USD" -> "$$n"; "AUD" -> "A$$n"; "NZD" -> "NZ$$n"; "INR" -> "₹$n"; else -> "$currency $n" }
    }
    /** The card as a text, for a bill that came without a file. */
    fun paper(b: Bill): String = listOfNotNull(b.payee?.let { "Pay to $it" }, b.amount?.let { "Amount ${amount(it, b.currency)}" }, b.account?.let { "Account ${account(it)}" }, b.reference?.let { "Reference $it" }, b.due?.let { "Pay by ${LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH))}" }).joinToString("\n")
    fun mark(m: Mark, typed: Boolean, matched: Boolean, scheme: String? = null, field: String = ""): String = when {
        typed -> "You typed it"
        m == Mark.compare && scheme == Bill.AU && field == "reference" -> "Compare with the bill"
        m == Mark.compare && matched -> "You compared it"
        else -> when (m) { Mark.code -> FROM_CODE; Mark.sum -> "Number checks out"; Mark.adds -> "Adds up"; Mark.compare -> "Compare"; else -> "" }
    }

    data class Detail(val title: String, val field: String, val shown: String, val copy: String)

    /** The fields to copy in the order the bank app asks for them. */
    fun details(b: Bill): List<Detail> {
        fun amountCopy(v: String) = if (b.account.orEmpty().take(2) in setOf("DE", "AT")) v.replace('.', ',') else v
        fun d(title: String, field: String, value: String?, shown: String = value ?: "") = value?.let { Detail(title, field, shown, if (field == "amount") amountCopy(it) else it) }
        val amountShown = b.amount?.let { amount(it, b.currency) } ?: ""
        return when (b.scheme) {
            Bill.AU -> listOfNotNull(d("Biller code", "biller", b.biller), d("Reference (CRN)", "reference", b.reference), d("Amount", "amount", b.amount, amountShown))
            Bill.NZ -> listOfNotNull(d("Payee", "payee", b.payee), d("Account", "account", b.account, b.account?.let(::account) ?: ""), d("Amount", "amount", b.amount, amountShown),
                d("Particulars", "particulars", b.particulars), d("Code", "code", b.codeField), d("Reference", "reference", b.reference))
            else -> listOfNotNull(d("Payee", "payee", b.payee), d(if (b.scheme == Bill.UPI) "UPI ID" else "Account", "account", b.account, b.account?.let(::account) ?: ""), d("Amount", "amount", b.amount, amountShown), d("Reference", "reference", b.reference))
        }
    }
    fun allDetails(b: Bill): String = details(b).joinToString("\n") { it.copy }
    /** [typed]: the person gave the day, so it is not "from the bill". */
    fun due(b: Bill, today: LocalDate, typed: Boolean = false): String? = b.due?.let { d ->
        (if (b.late(today)) "This was due on " else "Due ") + date(d, today) + (if (b.late(today) || b.marks.due == Mark.counted || b.marks.due == Mark.printed && !typed) "." else "") +
            if (b.marks.due == Mark.counted) " Counted from the date of the bill." else if (b.marks.due == Mark.printed && !typed) " From the bill." else ""
    }

    /** The lines above the button, at most one of each kind. */
    fun abroad(a: Abroad): String = "This account is in ${land(a.account)}, the sender is in ${land(a.sender)}. That can be right."
    private fun land(code: String) = java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.ENGLISH).ifEmpty { code }
    fun changed(before: String) = "New account. Last time it ended in ${before.takeLast(3)}. Call them on a number you already have."
    fun another(account: String) = "Another paper of this bill names another account. It ends in ${account.takeLast(3)}. Call them on a number you already have."
    fun keep(payee: String) = "Keep $payee and this account for next time?"
    fun differs(d: Differ, currency: String?): String = if (d.field == "account") "The code and the print do not match. The code says account ${tail(d.code)}, the bill says ${tail(d.print)}."
        else "The code and the print do not match. The code says ${amount(d.code, d.currency ?: currency)}, the bill says ${amount(d.print, currency)}."

    const val COLLECTED = "This bill says the money is collected by itself. You may not need to pay."
    const val CREDIT = "This is a credit note. You may not need to pay."
    const val NOTHING = "I found no payment details. Take the photo again, or share the PDF."
    const val POOR = "This phone could not read the picture well, so its words are not used. Take the photo again, flat and in good light, or share the PDF."
    const val MISREAD = "The account number was not read correctly. Type it from the bill."
    const val NO_SERVER = "Some details were not found, and your server does not answer. Try again later, or type them from the bill."
    /** There is no server that could answer later. */
    const val NOT_SET_UP = "Some details were not found. Type them from the bill."
    /** The bill names no account that Caboose knows, so nothing is handed over. The card still keeps it, reminds of it and is closed when it is paid. */
    const val NO_ACCOUNT = "No account for a bank transfer was found. Pay it the way the bill says, or type the account."
    const val WHICH_SUM = "The numbers on the bill can be read in two ways. How much is it?"
    const val WHICH_COIN = "The bill does not say clearly which currency this is. Which one is it?"
    const val OTHER_COIN = "Another currency"
    fun coin(code: String): String = when (code) { "EUR" -> "Euro (€)"; "CHF" -> "Swiss francs (CHF)"; "GBP" -> "Pounds (£)"; "USD" -> "US dollars ($)"
        else -> "${java.util.Currency.getInstance(code).getDisplayName(java.util.Locale.ENGLISH)} ($code)" }

    /** The day of a reminder: two days before, or tomorrow when that is over. A bill without a date comes back in three days. */
    fun remindOn(due: String?, today: LocalDate): LocalDate = if (due == null) today.plusDays(3) else maxOf(LocalDate.parse(due).minusDays(2), today.plusDays(1))
    /** Without a name and an amount, because a locked screen may show it. */
    fun reminder(due: String?, today: LocalDate) = if (due == null) "A bill is waiting." else if (LocalDate.parse(due) < today) "A bill was due on ${date(due, today)}." else "A bill is due on ${date(due, today)}."
}

/** What a person typed for a field. A wrong number is said to be wrong and is never put right. */
object BillTyped {
    sealed interface Result
    data class Ok(val value: String) : Result
    data class No(val why: String) : Result

    fun check(field: String, text: String): Result {
        val t = text.replace(Regex("\\s+"), " ").trim()
        return when (field) {
            "account" -> Checks.compact(t).let { a -> when {
                Checks.account(a) -> Ok(a)
                else -> BillCheck.nzAccount(t)?.let { Ok(it) } ?: when {
                    BillCheck.nzCanonical(t) != null -> No("One character is wrong. Compare it with the bill.")
                    Checks.length(a.take(2)) == null -> No("An IBAN starts with two letters for the country, such as DE. A bill without one can stay as it is.")
                    a.length != Checks.length(a.take(2)) -> No("It has ${a.length} characters. One from ${a.take(2)} has ${Checks.length(a.take(2))}.")
                    else -> No("One character is wrong. Compare it with the bill.")
                }
            } }
            "amount" -> Amounts.of(t).singleOrNull()?.takeIf { it.value.signum() > 0 }?.let { Ok(it.text) } ?: t.toIntOrNull()?.takeIf { it > 0 }?.let { Ok("$it.00") } ?: No("Type it with two decimals, such as 84.30.")
            "due" -> if (t.isEmpty()) Ok("") else BillCheck.dates(t).singleOrNull()?.let { Ok(it.toString()) } ?: No("Type a date such as 28.12.2026.")
            "payee" -> if (t.length in 1..70) Ok(t) else No("Type a name of at most 70 characters.")
            "particulars", "code" -> if (t.length <= 12) Ok(t) else No("At most 12 characters fit.")
            "biller" -> Checks.compact(t).let { d -> if (d.length in 2..12 && d.all(Char::isDigit)) Ok(d) else No("The BPAY biller code is digits only.") }
            else -> if (t.length > 140) No("At most 140 characters fit.") else Checks.compact(t).let { c -> Ok(if (Checks.reference(c)) c else t) }
        }
    }
}
