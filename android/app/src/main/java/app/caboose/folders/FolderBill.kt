package app.caboose.folders

import app.caboose.bills.Bill
import app.caboose.bills.Checks
import app.caboose.bills.BillRead
import app.caboose.bills.Mark
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * A paper of a folder that reads as a bill, by the rules of the bill card and without a model. Its pay-by day becomes a step of the person, so
 * it has its reminder and its row in Your turn, and a folder of papers only is drawn as a bill: named after the payee, with a sentence the app
 * draws from the bill. See docs/design/bills-folder.md, slice 1. Pure.
 */
object FolderBill {
    /**
     * What the bill said, kept on its step as JSON in [FolderEntry.plan]. [counted] when the day was counted from the date of the bill. [section]
     * is the section of Your bills and [how] says how it came, see [BillSections]; both are blank until one is chosen. [check] when the amount did
     * not agree with the paper, so that no total counts it.
     */
    @Serializable
    data class Info(val payee: String = "", val amount: String = "", val currency: String = "", val due: String = "", val counted: Boolean = false, val account: String = "", val reference: String = "",
        val section: String = "", val how: String = "", val check: Boolean = false,
        val creditor: String = "", val doctor: String = "", val treated: String = "",
        /** What the model said the paper is, see [BillJoin]: [kind] reminder, final or collector, blank for a bill; its own [word]; the invoice [number] and the number it [names] as the earlier one; the [collector]'s name; the [lines] that add to the total. */
        val kind: String = "", val word: String = "", val number: String = "", val names: String = "", val collector: String = "", val lines: List<BillJoin.Line> = emptyList(),
        /** Whether the paper joins an earlier bill, see [BillJoin]: blank until decided; [into] is the step of the case it joined, [ask] the one it may belong to, [rule] the row of the matching table that decided, 0 for the person. */
        val join: String = "", val into: Long = 0, val ask: Long = 0, val rule: Int = 0,
        /** The subscription contract read from the paper, see [BillSubs]. */
        val sub: BillSubs.Data = BillSubs.Data(),
        /** What the model said the paper is, see [BillPaper]: [BillPaper.PAY] for a bill to pay, a debit, a paid invoice, a receipt or other, blank when it said nothing; its own [word]. */
        val paper: String = "", val paperWord: String = "",
        /** The day the money is taken (a debit) or was paid (a receipt), ISO. Blank when the paper gives none. */
        val paid: String = "",
        /** The texts of the payment codes on the paper, and the link of the sender's own domain where it can be paid. Both are shown, never opened or paid by themselves. */
        val codes: List<String> = emptyList(), val link: String = "",
        /** What the person typed because it could not be read: [AMOUNT], [DAY]. [noDay] when they said that the bill has no day to pay by. */
        val typed: List<String> = emptyList(), val noDay: Boolean = false,
        /** The person said that it is not paid yet, so it is open however old it is. */
        val owed: Boolean = false,
        /** What the paper itself said, where the words of the person about the bill of its mail stand now, see [carry]. */
        val held: Held? = null,
        /** The words of a bill to pay say that there may be nothing to pay: [Bill.CREDIT] or [Bill.COLLECTED], else blank. */
        val noPay: String = "") {
        /** All the ways to pay that stand on it, the best first: [ACCOUNT], [CODE], [LINK], and always [PAPER]. */
        val ways: List<String> get() = listOfNotNull(ACCOUNT.takeIf { account.isNotEmpty() }, CODE.takeIf { codes.isNotEmpty() }, LINK.takeIf { link.isNotEmpty() }, PAPER)
        /** What a bill to pay does not say, never guessed: [AMOUNT], [DAY]. */
        val missing: List<String> get() = if (paper in BillPaper.settled) emptyList() else listOfNotNull(AMOUNT.takeIf { amount.isEmpty() }, DAY.takeIf { due.isEmpty() && !noDay })
        /** What the case says of a bill to pay that names no account, blank for any other. */
        val noAccount: String get() = if (account.isNotEmpty() || paper !in setOf("", BillPaper.PAY)) "" else "$NO_ACCOUNT. " + when (ways.first()) {
            CODE -> "It has a code to pay with."
            LINK -> "It is paid at ${runCatching { java.net.URI(link).host }.getOrNull().orEmpty()}."
            else -> "See the paper for how to pay."
        }
    }
    /** What [carry] put something else in place of: the fields that came from the bill of the mail, and what the paper said there. */
    @Serializable
    data class Held(val fields: List<String> = emptyList(), val amount: String = "", val currency: String = "", val due: String = "", val counted: Boolean = false, val check: Boolean = false, /** The bill of the mail that this was said of. */ val of: Of? = null)
    /** The bill of a mail that something was said of, to find it again among the bills of its papers. [loose] when its sum was typed, missing or doubtful, so another sum says nothing against a paper. */
    @Serializable
    data class Of(val number: String = "", val amount: String = "", val currency: String = "", val loose: Boolean = false)
    fun mark(i: Info) = Of(i.number, i.amount, i.currency, AMOUNT in i.typed || i.check || BillTotals.cents(i.amount) == null)
    const val NO_DAY = "noDay"; const val OWED = "owed"
    const val ACCOUNT = "account"; const val CODE = "code"; const val LINK = "link"; const val PAPER = "paper"
    const val AMOUNT = "amount"; const val DAY = "day"
    const val NO_ACCOUNT = "No account on the paper"
    private val list = kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())
    /** The codes of a paper as [FolderMail.codes] keeps them. An empty list says that there are none, a blank text that nobody looked. */
    fun keepCodes(l: List<String>): String = Json.encodeToString(list, l.distinct())
    /** The payment codes of the paper or mail [m]: those of its pages, and those that its text writes as a link. */
    fun codes(m: FolderMail): List<String> = ((if (m.codes.isEmpty()) emptyList() else runCatching { Json.decodeFromString(list, m.codes) }.getOrDefault(emptyList())) +
        m.text.split(Regex("\\s+")).filter { it.startsWith("upi://", true) }).distinct().filter { t -> app.caboose.bills.BillCode.read(t)?.misread == false }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    const val DEFAULT_NAME = "New folder"
    /** The name of the folder of all bills, see [FolderWork.bills]. */
    const val YOURS = "Your bills"

    /**
     * The bill on [text], or null when the model said it is no bill. A paper is a bill when the model said so ([said], see [BillPaper]) and
     * the code checked what it gave against the page. A bill to pay needs an amount, and a payee or a day; one whose amount is not on it is
     * kept with the amount [Info.missing]. An account is one way to pay, others are in [Info.ways]. A direct debit, a paid invoice and a receipt need no
     * account either. Without a model's word, only a bill to pay with an account and an amount counts. [codes] are the payment codes on it.
     */
    fun read(text: String, today: LocalDate, said: BillPaper.Read? = null, codes: List<String> = emptyList()): Bill? {
        val rule = BillRead.read(listOf(text), codes.map { app.caboose.bills.Found(1, it) }, today)
        if (said?.kind == BillPaper.OTHER) return null
        val kind = said?.kind?.takeIf { it in BillPaper.kinds }
        // Without a kind from the model, the bill's own rule still decides: a bill to pay only, with account and amount.
        if (said == null || kind == null) return rule.takeIf { it.kind == Bill.PAY && it.account != null && it.amount != null }?.let(::bank)
        val (modelAmount, modelCurrency) = BillMail.splitMoney(said.amount.value)
        val currencyModel = said.currency.value.trim().ifEmpty { modelCurrency }
        if (kind != BillPaper.PAY) {
            // A direct debit, a paid invoice and a receipt take their fields from the model's checked reading alone: no account to pay into.
            return Bill(kind = Bill.PAY, payee = said.payee.value.ifEmpty { null }, amount = modelAmount.ifEmpty { null },
                currency = currencyModel.ifEmpty { null }, reference = said.reference.value.ifEmpty { null }, due = said.due.value.ifEmpty { null })
        }
        val currency = currencyModel.ifEmpty { rule.currency.orEmpty() }.ifEmpty { null }
        val account = said.account.value.filterNot(Char::isWhitespace).uppercase().ifEmpty { bank(rule).account }
        // Two readings that differ are for the person to compare, and what the rules said of their own value does not hold for another.
        val read = BillTotals.cents(modelAmount); val ruled = rule.amount?.let(BillTotals::cents)
        // A sign such as € or a short form such as Fr. is not a code, so it is no other currency.
        val otherMoney = currency != null && currency.length == 3 && currency.all(Char::isLetter) && rule.currency != null && !currency.equals(rule.currency, true)
        val differs = read != null && ruled != null && (read != ruled || otherMoney)
        // The rules read a credit note or a direct debit where the model read a bill to pay: the person looks before any money goes.
        val noPay = BillRead.noPay(text).isNotEmpty()
        val otherDay = said.due.value.isNotEmpty() && said.due.value != rule.due
        val bill = rule.copy(
            // The sum of a code can be anybody's, so it counts when the paper says the same one. An account in the code that is not the printed one is for the person to look at, and so are two codes that ask for different things.
            marks = rule.marks.copy(amount = if (differs || noPay || rule.kind == Bill.SEVERAL || rule.differs.any { it.field == "account" }) Mark.compare else if (read != null && ruled == read && codes.isNotEmpty()) Mark.printed else rule.marks.amount,due = if (otherDay) Mark.printed else rule.marks.due),
            kind = Bill.PAY,
            payee = said.payee.value.ifEmpty { rule.payee },
            account = account,
            amount = modelAmount.ifEmpty { rule.amount },
            currency = currency,
            reference = said.reference.value.ifEmpty { rule.reference },
            due = said.due.value.ifEmpty { rule.due },
        )
        // Nothing is made up: a bill without an account or an amount is kept as such, and says so. One without an amount needs a payee and a day or a way to pay.
        val way = bill.account != null || codes.isNotEmpty() || said.link.value.isNotEmpty()
        return bill.takeIf { if (it.amount != null) it.account != null || it.payee != null || it.due != null else it.payee != null && (it.due != null || way) }
    }

    /** What a UPI code names is no bank account: it stays in the code, which is the way to pay. */
    private fun bank(b: Bill) = if (b.scheme == Bill.UPI) b.copy(account = null) else b

    /**
     * What the person said of the bill [old] of a mail, on [new]: the bill that its paper gave after that. What they typed holds, that there is
     * no day only while the paper names none.
     */
    fun carried(new: Info, old: Info): Info {
        val moved = if (old.how == BillSections.PERSON) new.copy(section = old.section, how = old.how) else new
        if (new.paper in BillPaper.settled) return moved
        val sum = if (AMOUNT in old.typed) moved.copy(amount = old.amount, currency = old.currency, check = false) else moved
        val day = if (DAY in old.typed) sum.copy(due = old.due, counted = false) else if (old.noDay && sum.due.isEmpty()) sum.copy(noDay = true) else sum
        return day.copy(typed = old.typed, owed = old.owed)
    }
    /** [carried] for the paper that has the bill of its mail, see [one], with what it said itself kept for [released]. [alone] is false for any other: nobody knows whether a sum, a day or a word was about it. */
    fun carry(new: Info, old: Info, alone: Boolean, of: Of = mark(old)): Info {
        val i = carried(new, old)
        if (!alone) return new.copy(section = i.section, how = i.how)
        val fields = listOfNotNull(AMOUNT.takeIf { it in i.typed }, DAY.takeIf { it in i.typed }, NO_DAY.takeIf { i.noDay && !new.noDay }, OWED.takeIf { i.owed })
        return i.copy(held = if (fields.isEmpty()) null else Held(fields, new.amount, new.currency, new.due, new.counted, new.check, of))
    }

    /** What the bill [i] of a paper holds of the words about the bill of its mail, and nothing that was said of [i] itself. */
    fun heldOf(i: Info): Info { val f = i.held?.fields.orEmpty(); return i.copy(typed = i.typed.filter { it in f }, noDay = i.noDay && NO_DAY in f, owed = i.owed && OWED in f) }
    /** [i] as its paper said it, when another bill has more of the bill of the mail. What the person said of [i] itself after that stays. */
    fun released(i: Info): Info {
        val h = i.held ?: return i
        var o = i.copy(held = null)
        if (AMOUNT in h.fields) o = o.copy(amount = h.amount, currency = h.currency, check = h.check, typed = o.typed - AMOUNT)
        if (DAY in h.fields || NO_DAY in h.fields) o = o.copy(due = h.due, counted = h.counted, noDay = false, typed = o.typed - DAY)
        return if (OWED in h.fields) o.copy(owed = false) else o
    }
    /** [i] after the person said something of its [fields] themselves. */
    fun own(i: Info, vararg fields: String): Info = i.held?.let { h -> i.copy(held = h.copy(fields = h.fields - fields.toSet()).takeIf { it.fields.isNotEmpty() }) } ?: i

    /** The same words on both, or on one of them only. */
    private fun fits(a: String, b: String) = a.isEmpty() || b.isEmpty() || a.equals(b, true)
    /** True for two papers of one mail that are one bill, such as an invoice twice or with its payment slip: the same sum, and nothing that one says against the other. */
    fun twins(a: Info, b: Info): Boolean = BillTotals.cents(a.amount) != null && BillTotals.cents(a.amount) == BillTotals.cents(b.amount) && a.kind == b.kind && a.paper == b.paper && a.noPay == b.noPay &&
        fits(a.currency, b.currency) && fits(BillJoin.key(a.number), BillJoin.key(b.number)) && fits(BillJoin.key(a.reference), BillJoin.key(b.reference)) && fits(a.due, b.due) && fits(a.account, b.account) && fits(a.treated, b.treated) && fits(a.doctor, b.doctor) &&
        (BillJoin.sender(a, b) || a.payee.isEmpty() || b.payee.isEmpty())
    /** [i] with what only its twin [b] says. A sum that one of them is sure of needs no look. */
    fun filled(i: Info, b: Info): Info = i.copy(payee = i.payee.ifEmpty { b.payee }, currency = i.currency.ifEmpty { b.currency }, number = i.number.ifEmpty { b.number }, reference = i.reference.ifEmpty { b.reference }, account = i.account.ifEmpty { b.account },
        due = i.due.ifEmpty { b.due }, counted = if (i.due.isEmpty()) b.counted else i.counted, noDay = i.noDay && b.due.isEmpty(), check = i.check && b.check, doctor = i.doctor.ifEmpty { b.doctor }, treated = i.treated.ifEmpty { b.treated },
        codes = (i.codes + b.codes).distinct(), link = i.link.ifEmpty { b.link }, held = i.held?.let { h -> if (h.due.isEmpty()) h.copy(due = b.due, counted = b.counted) else h })
    /**
     * The place in [bills], all that came with one mail, of the one that is the bill [of] of that mail: the only one with its number, else the only
     * one with its sum. Null when none or several fit, and when they add up to its sum: then the mail was about all of them. With [paid] a
     * single bill of another sum is not taken for it either, nor one that the person said is not paid. Papers of one number are one bill, and the last of them stands for it.
     */
    fun one(of: Of, bills: List<Info>, paid: Boolean): Int? {
        val l = bills.map(::released); val sum = BillTotals.cents(of.amount)
        fun coin(i: Info) = fits(i.currency, of.currency)
        val groups = l.indices.filter { l[it].paper !in BillPaper.settled }.ifEmpty { l.indices.toList() }.groupBy { BillJoin.key(l[it].number).ifEmpty { " $it" } }.values
        if (groups.size > 1 && sum != null && groups.all { coin(l[it.last()]) } && groups.map { BillTotals.cents(l[it.last()].amount) }.let { s -> null !in s && s.sumOf { it!! } == sum }) return null
        val number = BillJoin.key(of.number); val free = if (paid) groups.filter { g -> g.none { l[it].owed } } else groups.toList()
        val fit = free.filter { g -> number.isNotEmpty() && BillJoin.key(l[g.last()].number) == number }
            .ifEmpty { free.filter { g -> sum != null && g.any { BillTotals.cents(l[it].amount) == sum && coin(l[it]) } } }
        return (if (fit.isEmpty() && (of.loose || !paid)) free.singleOrNull() else fit.singleOrNull())?.last()
    }

    /** False for two bills of one mail that ask for different things on the same day: other numbers, or other sums as their papers say them. */
    fun sameBill(a: FolderEntry, b: FolderEntry): Boolean {
        val x = of(a)?.let(::released) ?: return true; val y = of(b)?.let(::released) ?: return true
        val n = BillJoin.key(x.number); val m = BillJoin.key(y.number)
        return if (n.isNotEmpty() && m.isNotEmpty()) n == m else x.amount == y.amount
    }

    /** [e] as it is when the steps have the numbers in [to]. A bill whose case did not come along is matched again. */
    fun renumbered(e: FolderEntry, to: Map<Long, Long>): FolderEntry {
        val i = of(e)?.takeIf { it.into != 0L || it.ask != 0L } ?: return e
        val into = if (i.into == 0L) 0L else to[i.into]; val ask = if (i.ask == 0L) 0L else to[i.ask]
        return e.copy(plan = write(if (into == null || ask == null) unmatched(i) else i.copy(into = into, ask = ask)))
    }
    /** After two folders became one: what names a bill that another one took the place of names the one that stays. */
    fun toTwins(l: List<FolderEntry>): List<FolderEntry> {
        val byId = l.associateBy { it.id }
        val to = l.filter { it.replacedBy != null && of(it) != null }.mapNotNull { e ->
            var at = e; val seen = hashSetOf(e.id)
            while (true) at = at.replacedBy?.takeIf(seen::add)?.let(byId::get)?.takeIf { of(it) != null } ?: break
            (e.id to at.id).takeIf { at.id != e.id }
        }.toMap()
        if (to.isEmpty()) return l
        return l.map { e ->
            val p = BillMail.paidOf(e); val i = if (p == null) of(e) else null
            when {
                p != null && (p.step in to || p.asks.any { it in to }) -> e.copy(plan = BillMail.writePaid(p.copy(step = to[p.step] ?: p.step, asks = p.asks.map { to[it] ?: it }.distinct())))
                i != null && (i.into in to || i.ask in to) -> { val into = to[i.into] ?: i.into; val ask = to[i.ask] ?: i.ask
                    e.copy(plan = write(if (into == e.id || ask == e.id) unmatched(i) else i.copy(into = into, ask = ask))) }
                else -> e
            }
        }
    }
    private fun unmatched(i: Info) = i.copy(join = "", into = 0, ask = 0, rule = 0)

    /**
     * The [entries] of one folder from a backup of before the links between bills went along: one that names something else than a bill of the
     * same payee or number is matched again, also when only the payee fits though a number decided, as with a bill of every month, and a word that a bill is paid names no mail that is another one.
     */
    fun mended(entries: List<FolderEntry>, mails: List<FolderMail>): List<FolderEntry> {
        val bills = entries.filter { !it.gone }.mapNotNull { e -> of(e)?.let { e.id to it } }.toMap(); val there = mails.associateBy { it.id }
        fun fits(i: Info, head: Info) = i.rule !in 1..2 && BillJoin.sender(i, head) || BillJoin.key(head.number).let { n -> n.isNotEmpty() && (n == BillJoin.key(i.number) || n == BillJoin.key(i.names)) }
        return entries.map { e ->
            val i = of(e)?.takeIf { it.into != 0L || it.ask != 0L }; val p = if (i == null) BillMail.paidOf(e) else null
            when {
                i != null -> if (listOf(i.into, i.ask).all { n -> n == 0L || n != e.id && bills[n]?.let { fits(i, it) } == true }) e else e.copy(plan = write(unmatched(i)))
                p != null && p.mail != 0L && there[p.mail]?.let { m -> p.who.isEmpty() || BillMail.cleanWho(m.senderName) == p.who } != true -> e.copy(plan = BillMail.writePaid(p.copy(mail = 0)))
                else -> e
            }
        }
    }

    /** [i] as it is kept on its step. */
    fun write(i: Info): String = json.encodeToString(Info.serializer(), i)

    /** The bill of a step that this reading made, or null for any other entry. */
    fun of(e: FolderEntry): Info? = if (e.kind != "step" || e.label != PAY || e.plan.isEmpty()) null else runCatching { json.decodeFromString<Info>(e.plan) }.getOrNull()?.takeIf { it.paper != BillPaper.OTHER }

    /**
     * What the folder keeps of [paper]: the bill's own step and account take the place of what the model read for them, since they were
     * checked by rule. Everything else the model read stays. [link] is where the mail of the paper said that it is paid.
     */
    fun merge(paper: FolderMail, model: List<FolderEntry>, bill: Bill?, saidPaper: BillPaper.Read? = null, link: String = ""): List<FolderEntry> {
        if (bill == null) return model.filterNot { it.kind == BillJoin.KIND || it.kind == BillPaper.KIND }
        val lines = paper.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val due = bill.due?.let(LocalDate::parse)
        val visit = BillVisit.of(model, paper.id); val said = BillJoin.read(model, paper.id); val subs = BillSubs.read(model, paper.id, paper.sender)
        val info = Info(bill.payee.orEmpty(), bill.amount.orEmpty(), bill.currency.orEmpty(), bill.due.orEmpty(), bill.marks.due == Mark.counted, bill.account.orEmpty(), bill.reference.orEmpty(), check = bill.marks.amount == Mark.compare,
            noPay = if (saidPaper?.kind in BillPaper.settled) "" else BillRead.noPay(paper.text),
            doctor = visit?.doctor.orEmpty(), treated = visit?.day.orEmpty(),
            kind = said.kind, word = said.word, number = said.number, names = said.names, collector = said.collector, lines = said.lines, sub = subs,
            paper = saidPaper?.kind.orEmpty(), paperWord = saidPaper?.word.orEmpty(),
            paid = saidPaper?.takeIf { it.kind in BillPaper.settled }?.day.orEmpty(),
            codes = if (saidPaper?.kind in BillPaper.settled) emptyList() else codes(paper), link = if (saidPaper?.kind in BillPaper.settled) "" else BillSubs.url(saidPaper?.link?.value.orEmpty(), paper.sender).ifEmpty { link })
        fun entry(kind: String, label: String, words: String, quote: String, value: String = "", who: String = "", due: String = "", plan: String = "") =
            FolderEntry(folderId = paper.folderId, kind = kind, label = label, who = who, words = words, value = value, due = due, quote = quote, source = FolderEntry.MAIL, sourceId = paper.id, at = paper.at, plan = plan)
        val step = entry("step", PAY, pay(info), quote(lines, due, bill.amount), who = "person", due = bill.due.orEmpty(), plan = json.encodeToString(Info.serializer(), info))
        // In groups of four, as banks print it, so that it breaks between groups at a large text size.
        val account = bill.account?.let { a -> lines.firstOrNull { Checks.compact(it).contains(a) }?.let { entry("number", "account", "Account", it, value = a.chunked(4).joinToString(" ")) } }
        // What the model said of the paper is kept in the step, not as entries of their own.
        val kept = model.filterNot { it.kind == BillJoin.KIND || it.kind == BillPaper.KIND || it.kind == BillSubs.KIND || it.sourceId == paper.id && (it.kind == "step" && it.label == PAY || it.kind == "number" && it.label == "account") }
        return kept + listOfNotNull(step, account)
    }

    /** The words of the step: who and how much. The day stands beside them wherever a step is shown. A direct debit or a receipt says what happened, not what to do. */
    fun pay(i: Info): String = when (i.paper) {
        BillPaper.DEBIT -> listOfNotNull("Collected", i.payee.ifEmpty { null }?.let { "$it," }, money(i)).joinToString(" ")
        BillPaper.RECEIPT, BillPaper.PAID -> listOfNotNull("Paid", i.payee.ifEmpty { null }?.let { "$it," }, money(i)).joinToString(" ")
        else -> listOfNotNull("Pay", i.payee.ifEmpty { null }?.let { "$it," }, money(i) ?: "the bill").joinToString(" ")
    }

    private fun money(i: Info) = i.amount.ifEmpty { null }?.let { listOf(it, i.currency).filter(String::isNotEmpty).joinToString(" ") }

    /** The line that names the pay-by day, else the one that says how many days, else the one with the amount. */
    private fun quote(lines: List<String>, due: LocalDate?, amount: String?): String =
        due?.let { d -> lines.firstOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) && PAYING.containsMatchIn(l) } ?: lines.lastOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) } }
            ?: lines.firstOrNull { DAYS.containsMatchIn(it) }
            ?: amount?.let { a -> lines.firstOrNull { app.caboose.scan.Amounts.of(it).any { m -> m.text == a } } }
            ?: lines.first()

    /** True when the folder reads a mailbox: one is turned on for it, or a mail is in it. A folder of papers only has no mail to look for. */
    fun readsMail(f: Folder, mails: List<FolderMail>): Boolean = f.boxIds().isNotEmpty() || mails.any { !it.isPaper }

    /** The newest bill of the folder whose step is not taken out. */
    fun newest(state: FolderState): Pair<FolderEntry, Info>? = state.bills.lastOrNull()

    /** The payee as the folder's name, when the folder holds papers only, has the app's first name, and the person gave none. */
    fun name(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>): String? {
        if (f.given.isNotBlank() || f.name != DEFAULT_NAME || readsMail(f, mails)) return null
        return entries.filter { !it.gone }.sortedBy { it.at }.mapNotNull(::of).lastOrNull()?.payee?.ifEmpty { null }
    }

    /**
     * The sentence on top of a folder that holds a bill, drawn from the bill alone: always in a folder of papers only, see [drawn], and in one
     * that reads mail while no model wrote a sentence. A model's sentence could say what a bill cannot hold, such as an answer to wait for. It
     * names no step: Your turn under it does. Null when the folder holds no bill, or a model's sentence stands.
     */
    fun line(f: Folder, state: FolderState, today: LocalDate): String? {
        if (readsMail(f, state.mails) && f.said.isNotBlank()) return null
        val (e, i) = newest(state) ?: return null
        val head = (i.payee.ifEmpty { null }?.let { "A bill from $it" } ?: "A bill") + (money(i)?.let { ", $it" } ?: "")
        if (state.askedBills.any { it.id == e.id }) return "$head. It is not known whether it is paid."
        val open = state.stepCards.any { it.id == e.id }
        val due = i.due.ifEmpty { null }?.let(LocalDate::parse)
        val paid = i.paid.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when {
            i.paper == BillPaper.DEBIT -> "$head, " + (paid?.let { d ->
                if (d < today) "collected ${BillCases.short(d, today)}, not checked." else "collected on ${BillCases.short(d, today)}."
            } ?: "collected.")
            i.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) -> "$head, " + (paid?.let { "paid ${BillCases.short(it, today)}, by mail." } ?: "paid, by mail.")
            !open -> "$head, paid, you said."
            due == null -> "$head. It names no day."
            due < today -> "$head. The pay-by day was ${day(due, today)}."
            else -> "$head, to pay by ${day(due, today)}" + (if (i.counted) ", counted from the date of the bill." else ".")
        }
    }

    /**
     * The sentence on top of the folder page. While the bill's step is open it says nothing the Your turn card under it says: only that the
     * day was counted, when it was. Null where a model's sentence stands, as for [line].
     */
    fun page(f: Folder, state: FolderState, today: LocalDate): String? {
        val said = line(f, state, today) ?: return null
        val (e, i) = newest(state) ?: return said
        if (state.stepCards.none { it.id == e.id }) return said
        return if (i.counted && i.due.isNotEmpty()) "The pay-by day is counted from the date of the bill." else ""
    }

    /** True when the app draws the sentence of [f] from its bill and asks no model: a folder of papers only that holds a bill. */
    fun drawn(f: Folder, state: FolderState): Boolean = !readsMail(f, state.mails) && newest(state) != null

    /** "Wed 30 Dec", with the year when it is not this year's. */
    fun day(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) SHORT else SHORT_YEAR)
    private val SHORT = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)
    private val SHORT_YEAR = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.ENGLISH)

    const val PAY = "pay"
    private val PAYING = Regex("(?i)zahl|überweis|begleich|fällig|\\bpay|\\bdue\\b|\\bsettle")
    private val DAYS = Regex("(?i)\\b\\d{1,3}\\s+(tagen?|wochen?|days?|weeks?)\\b")
}
