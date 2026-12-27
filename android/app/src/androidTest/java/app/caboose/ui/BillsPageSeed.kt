package app.caboose.ui

import android.content.Context
import android.graphics.*
import app.caboose.bills.BillCode
import app.caboose.bills.Bill
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.*
import java.time.LocalDate
import java.time.ZoneId

/** Your bills as its design shows it, with invented companies and sums, for the pictures of its page. */
internal class BillsPageSeed(private val ctx: Context) {
    enum class Mode { PAGE, STARTED, HALFWAY, DONE, NOTHING, NO_MAIL, ASKED, CHECKS, SENT, ANSWERS, NAMES }
    companion object {
        /** The last day to pay the invoice that may be one of the person's own: ahead of the day of the run, or the bill is late. */
        val SENT_DUE: LocalDate = LocalDate.now().plusDays(19)
    }

    private val dao = AppDb.get(ctx).folders(); private val heads = AppDb.get(ctx).mailHeads()
    private val zone = ZoneId.systemDefault(); private val today = LocalDate.now(); private val iban = "DE89370400440532013000"
    private var folder = 0L; private var uid = 0L; private var harbour = ""; private var oakpost = ""
    private fun ms(d: LocalDate, hour: Int = 9) = d.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private suspend fun mail(name: String, domain: String, subject: String, day: LocalDate, text: String, place: String = FolderMail.IN, box: String = harbour, listed: Boolean = false, found: LocalDate = day): Long =
        dao.insertMail(FolderMail(folderId = folder, account = box, box = "all", uid = ++uid, messageId = "<$uid@$domain>", sender = "service@$domain", senderName = name, subject = subject, at = ms(day), text = text, newsletter = listed, place = place, why = if (place == FolderMail.WAITS) FolderFit.UNSURE else "", readAt = ms(found, 10), filesAt = ms(found), foundAt = ms(found)))

    /** One bill that came by mail on [day], with a page as its paper unless [paper] is null. */
    private suspend fun bill(name: String, day: LocalDate, info: FolderBill.Info, paper: List<Pair<String, String>>? = emptyList(), paid: LocalDate? = null, how: String = BillMail.HOW_YOU, found: LocalDate = day, box: String = harbour, codes: List<String> = emptyList()): Long {
        val domain = name.lowercase().filter(Char::isLetter).take(12) + ".example"
        val m = mail(name, domain, "Your bill", day, "Your bill is attached.", box = box, found = found)
        val source = if (paper == null) m else {
            val lines = paper.ifEmpty { listOf("Total, ${info.currency}" to info.amount) }
            val row = FolderMail(folderId = folder, account = "", box = "", paper = FolderMail.ATTACHED, uid = 0, sender = "service@$domain", senderName = name, subject = "Bill of $name", at = ms(day), text = (listOf(name) + lines.map { "${it.first} ${it.second}" }).joinToString("\n"), place = FolderMail.IN, readAt = ms(found, 10), filesAt = ms(found), foundAt = ms(found), part = m)
            val id = dao.insertMail(row.copy(codes = if (codes.isEmpty()) "" else FolderBill.keepCodes(codes))); val bytes = page(name, lines); val f = FolderFile(folderId = folder, mailId = id, name = "bill.pdf", mime = FolderFile.PDF, size = bytes.size.toLong()); val file = dao.insertFile(f)
            FolderFiles.dir(ctx).mkdirs(); FolderFiles.file(ctx, f.copy(id = file)).writeBytes(bytes); dao.setPaper(id, file); id
        }
        val i = info.copy(payee = name, how = "model")
        val id = dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "", source = FolderEntry.MAIL, sourceId = source, at = ms(day), plan = FolderBill.write(i)))).single()
        if (paid != null) dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "event", label = FolderEntry.DONE, words = FolderState.did(FolderBill.pay(i)), quote = "Done", source = FolderEntry.SAID, sourceId = -id, at = ms(paid), fix = FolderEntry.MINE, fixedAt = ms(paid), plan = BillMail.writePaid(BillMail.PaidProof(how = how, who = name, day = "$paid")))))
        return id
    }

    /** One white page with [lines], as a PDF. */
    private fun page(name: String, lines: List<Pair<String, String>>): ByteArray {
        val doc = android.graphics.pdf.PdfDocument(); val p = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(420, 594, 1).create()); val c = p.canvas; c.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 16f }; val bold = Paint(ink).apply { typeface = Typeface.DEFAULT_BOLD }
        c.drawText(name, 24f, 36f, bold)
        lines.forEachIndexed { i, (a, b) -> val y = 66f + i * 26; val t = if (a.startsWith("Total")) bold else ink; c.drawText(a, 24f, y, t); c.drawText(b, 396f - t.measureText(b), y, t)
            if (b.startsWith("?")) c.drawOval(300f, y - 18, 404f, y + 8, Paint().apply { color = Color.rgb(150, 110, 80) }) }
        doc.finishPage(p); return java.io.ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
    }

    suspend fun folder(mode: Mode): Long {
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true) }
        val accounts = MailHub.accounts(ctx); accounts.all.toList().forEach { accounts.remove(it.id) }
        fun box(address: String, name: String) = accounts.save(MailAccount(address = address, imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = name), "", System.currentTimeMillis()).also { a -> a.store.update { it.copy(read = true, send = true) } }.id
        harbour = box("lena@harbour.example", "Harbour Mail"); oakpost = box("lena.h@oakpost.example", "Oakpost")
        dao.allOnce().filter { it.kind == Folder.BILLS }.forEach { dao.drop(it.id) }
        AppDb.get(ctx).mailReads().clear(); FolderReadStatus.clear(); uid = 0
        val on = if (mode == Mode.NO_MAIL) emptySet() else setOf(harbour, oakpost)
        folder = FolderDesk.work(ctx).bills(on); val now = System.currentTimeMillis()
        if (mode == Mode.NO_MAIL) return folder
        dao.setChecked(folder, today.atTime(14, 6).atZone(zone).toInstant().toEpochMilli())
        dao.setTold(folder, FolderTold.write(FolderTold.of(dao.one(folder)!!).copy(billsAgain = true, billsDone = mode != Mode.DONE)))
        look(mode, now)
        if (mode == Mode.PAGE || mode == Mode.DONE || mode == Mode.HALFWAY) bills(mode)
        if (mode == Mode.ASKED) asked()
        if (mode == Mode.CHECKS) checks()
        if (mode == Mode.SENT) sent()
        if (mode == Mode.ANSWERS) answers()
        if (mode == Mode.NAMES) names()
        dao.updateEntries(FolderState.settle(dao.entriesOnce(folder), dao.mailsOnce(folder), zone))
        return folder
    }

    /** The heads of 3,180 mails in two mailboxes, and how many of them are judged. */
    private suspend fun look(mode: Mode, now: Long) {
        val judged = when (mode) { Mode.STARTED -> 80; Mode.HALFWAY -> 1_240; else -> 3_180 }
        val all = (0 until 3_180).map { i -> val at = ms(today) - i * (365L * 86_400_000 / 3_180)
            MailHead(folder, if (i % 318 < 241) harbour else oakpost, 10_000L + i, "hello@club${i % 60}.example", "Club ${i % 60}", "News of the week", at, done = i < judged).let { if (it.done) it.bare() else it } }
        heads.putHeads(all)
        for (b in listOf(harbour, oakpost)) heads.putSpan(MailBoxSpan(folder, b, 1, doneAt = if (judged == 3_180) now else 0, open = judged < 3_180))
    }

    private suspend fun bills(mode: Mode) {
        val m = { month: Int, day: Int -> LocalDate.of(2026, month, day) }; fun i(amount: String, currency: String, due: LocalDate?, section: String) = FolderBill.Info("", amount, currency, due?.toString().orEmpty(), section = section)
        val power = BillSections.SUBSCRIPTIONS; val old = mode == Mode.DONE
        bill("Town of Ammerfeld", m(12, 1), i("25.00", "EUR", m(12, 22), "fines").copy(paper = "pay", paperWord = "parking fine", account = iban, reference = "AZ 77-120"))
        bill("Riverside Energy", m(12, 10), i("84.00", "EUR", m(12, 27), power).copy(paper = "pay", account = iban, reference = "KD 40021", sub = BillSubs.Data(what = "Electricity, November")))
        val first = bill("Alder Dental", m(11, 3), i("187.40", "EUR", m(11, 28), "medical").copy(paper = "pay", account = iban, reference = "2026-118", number = "2026-118", treated = "2026-10-14"))
        bill("Alder Dental", m(12, 15), i("189.90", "EUR", m(12, 28), "medical").copy(paper = "pay", account = iban, reference = "2026-118", number = "2026-118", treated = "2026-10-14", kind = BillJoin.REMINDER, join = BillJoin.SAME, into = first, rule = 1, lines = listOf(BillJoin.Line("claim", "187.40 EUR"), BillJoin.Line("fee", "2.50 EUR"))))
        bill("Bluebird Mobile", m(12, 16), i("799.00", "INR", m(12, 30), power).copy(paper = "pay", codes = listOf("upi://pay?pa=bluebird@bank&pn=Bluebird%20Mobile&am=799.00&cu=INR"), link = "https://bluebird.example/pay", sub = BillSubs.Data(what = "Phone bill for December")))
        bill("Lakeside Storage", m(12, 15), i("48.00", "USD", m(12, 31), power).copy(paper = "pay", reference = "LS-2048", link = "https://lakeside.example/pay", sub = BillSubs.Data(what = "Storage unit 14, January")), paper = null)
        fun taken(name: String, sum: String, what: String, sub: BillSubs.Data = BillSubs.Data()) = i(sum, "EUR", null, power).copy(paper = BillPaper.DEBIT, sub = sub.copy(provider = name, what = what, billing = BillSubs.MONTH))
        for (k in 1..12) bill("Tidewater Internet", m(12, 4).minusMonths(12L - k), taken("Tidewater Internet", "34.95", "Internet at home", BillSubs.Data(term = BillSubs.Clause("none", "Can be cancelled any time."), notice = BillSubs.Clause("1 month", "One month ahead, in writing."))).copy(paid = "${LocalDate.of(2027, 1, 4).minusMonths(12L - k)}"))
        bill("StreamBox", m(12, 20), taken("StreamBox", "12.99", "Films").copy(paid = "2027-01-03"))
        if (mode == Mode.HALFWAY) return
        bill("Harbour Gym", m(12, 1), taken("Harbour Gym", "29.90", "Gym", BillSubs.Data(term = BillSubs.Clause("12 months", "Runs for 12 months."), cancelBy = BillSubs.Clause("2026-12-31", "Cancel by 31 December."))).copy(paid = "2026-12-03"))
        bill("Lantern Cloud", m(12, 5), taken("Lantern Cloud", "9.90", "Storage").copy(paid = "2026-12-05")); bill("Northline Insurance", m(12, 7), taken("Northline Insurance", "41.00", "Household").copy(paid = "2026-12-07"))
        bill("Fern Street Garage", m(12, 9), i("", "EUR", LocalDate.of(2027, 1, 8), "one_off").copy(paper = "pay", sub = BillSubs.Data(what = "Visit on 9 Dec")), paper = listOf("Labour, 2 hours" to "140.00", "Parts" to "62.50", "Total with tax, EUR" to "?40.98", "Please pay by 8 January 2027." to ""))
        // Name, came, day, paid, sum, section, what for.
        listOf(listOf("Millrace Lab", "2026-11-06", "2026-11-28", "2026-11-20", "31.00", "medical", "Blood test, 6 Nov"), listOf("Dr. Linde", "2026-08-12", "2026-09-05", "2026-09-02", "64.20", "medical", "Check-up"), listOf("Dr. Linde", "2026-02-20", "2026-03-15", "2026-03-12", "42.10", "medical", "Check-up"), listOf("Millrace Lab", "2026-01-12", "2026-02-10", "2026-02-03", "18.50", "medical", "Blood test"),
            listOf("Riverside Energy", "2026-11-10", "2026-11-27", "2026-11-26", "84.10", power, "Electricity, October"), listOf("Riverside Energy", "2026-10-10", "2026-10-27", "2026-10-25", "84.20", power, "Electricity, September"), listOf("Riverside Energy", "2026-09-10", "2026-09-27", "2026-09-24", "84.30", power, "Electricity, August"), listOf("Lakeside Storage", "2026-06-10", "2026-06-30", "2026-06-24", "47.00", power, "Storage unit 14, July"), listOf("Riverside Energy", "2025-12-27", "2026-01-20", "2026-01-15", "81.00", power, "Electricity, December"),
            listOf("Gable Roofing", "2026-09-28", "2026-10-12", "2026-10-09", "412.00", "one_off", "Gutter repair"), listOf("Quill Books", "2026-07-28", "2026-08-12", "2026-08-04", "23.50", "one_off", "Books"), listOf("Copper Kettle", "2026-12-02", "2026-12-14", "2026-12-09", "110.34", "one_off", "Repair"), listOf("Orchard Press", "2026-05-02", "2026-05-20", "2026-05-12", "19.80", "one_off", "Print"), listOf("Meadow Bikes", "2026-04-02", "2026-04-20", "2026-04-11", "76.00", "one_off", "Service"), listOf("Lamp and Wire", "2026-03-02", "2026-03-20", "2026-03-09", "54.00", "one_off", "Lamp"), listOf("Birch Joinery", "2026-01-08", "2026-01-28", "2026-01-22", "140.00", "one_off", "Shelf"),
            listOf("Town of Ammerfeld", "2026-05-28", "2026-06-15", "2026-06-11", "15.00", "fines", "Fee"), listOf("Ammerfeld tax office", "2026-07-20", "2026-08-15", "2026-08-14", "118.00", "taxes", "Property tax"), listOf("Ammerfeld tax office", "2026-04-20", "2026-05-15", "2026-05-14", "118.10", "taxes", "Property tax")).forEachIndexed { n, l ->
            val unpaid = old && l[4] in setOf("42.10", "18.50", "81.00", "19.80", "76.00", "54.00", "140.00", "15.00")
            bill(l[0], LocalDate.parse(l[1]), i(l[4], if (l[0].startsWith("Lakeside")) "USD" else "EUR", LocalDate.parse(l[2]), l[5]).copy(paper = "pay", sub = BillSubs.Data(what = l[6])), paper = null, paid = if (unpaid) null else LocalDate.parse(l[3]), how = if (n == 4) BillMail.HOW_MAIL else BillMail.HOW_YOU, found = if (old) today else LocalDate.parse(l[1]), box = if (n < 4) oakpost else harbour) }
        mail("Willow Vet", "willowvet.example", "Thank you for your visit", m(12, 16), "Check-up on Wednesday\nTotal 58.00 EUR\nThank you for your visit.", FolderMail.WAITS)
        for (d in listOf(19, 12, 5, 2)) mail("Harbour Choir", "choir.example", "Money for the trip", m(12, d), "Please bring 40.00 EUR for the bus.", FolderMail.WAITS)
        mail("Cedar Music School", "cedar.example", "Spring term, please confirm", m(12, 14), "Spring term from 01.03.2027\nFee 96.00 EUR", FolderMail.WAITS, listed = true)
        for (k in 1..41) mail("Pine Street Shop $k", "pine$k.example", "Your order is on its way", m(11, 30).minusDays(k.toLong()), "It comes on Friday.", box = if (k % 4 == 0) oakpost else harbour)
    }

    /** A mail over 150.00 that the person said is paid, with a bill of 84.00 and one of 66.00 as its papers, and a bill to pay. */
    private suspend fun asked() {
        fun i(amount: String, day: Int, section: String, what: String) = FolderBill.Info("", amount, "EUR", "${LocalDate.of(2026, 12, day)}", section = section, paper = "pay", account = iban, sub = BillSubs.Data(what = what))
        bill("Town of Ammerfeld", LocalDate.of(2026, 12, 1), i("25.00", 30, "one_off", "Library fee"))
        val both = listOf(bill("Riverside Energy", LocalDate.of(2026, 12, 10), i("84.00", 29, BillSections.SUBSCRIPTIONS, "Electricity, November")), bill("Riverside Energy", LocalDate.of(2026, 12, 10), i("66.00", 29, BillSections.SUBSCRIPTIONS, "Gas, November")))
        val at = ms(LocalDate.of(2026, 12, 12))
        dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "event", label = FolderEntry.DONE, words = "Paid Riverside Energy, 150.00 EUR", quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at, plan = BillMail.writePaid(BillMail.PaidProof(step = BillMail.GONE, of = FolderBill.Of(amount = "150.00", currency = "EUR"), asks = both)))))
    }

    /** Bills of one company each that ask the same: no day to pay by, taken by itself, and a credit note. */
    private suspend fun answers() {
        fun i(amount: String, due: String, section: String = "one_off") = FolderBill.Info("", amount, "EUR", due, section = section, paper = "pay", looked = true, join = BillJoin.NEW)
        for ((n, sum) in listOf("84.00", "91.20", "79.50").withIndex()) bill("Riverside Energy", LocalDate.of(2026, 12, 7 + n), i(sum, "").copy(number = "RE-${20261 + n}"), listOf("Invoice RE-${20261 + n}" to "", "Total, EUR" to sum))
        for ((n, due) in listOf("2027-01-04", "2027-02-04").withIndex()) bill("Moor Gym", LocalDate.of(2026, 12, 10 + n), i("39.00", due).copy(number = "MG-${4401 + n}", check = true, why = Bill.COLLECTED, noPay = Bill.COLLECTED, money = "will_be_taken"), listOf("Membership" to "39.00", "Total, EUR" to "39.00"))
        for (n in 0..1) bill("Dune Books", LocalDate.of(2026, 12, 12 + n), i("18.90", "2027-01-1$n").copy(number = "DB-${701 + n}", check = true, why = Bill.CREDIT, noPay = Bill.CREDIT, money = "back", paperWord = "Credit note"), listOf("Returned book" to "18.90", "Total, EUR" to "18.90"))
    }

    /** A bill found long after its day, a paid one that names neither its sender nor its currency, one that was paid once and came from a company written in two ways, and a bill to pay. */
    private suspend fun names() {
        fun i(amount: String, currency: String, due: String) = FolderBill.Info("", amount, currency, due, section = "one_off", paper = "pay", looked = true, join = BillJoin.NEW)
        bill("Nordlicht Strom", LocalDate.of(2026, 10, 1), i("84.20", "EUR", "2026-10-18").copy(account = iban), found = LocalDate.of(2026, 12, 20))
        bill("Fennel Dental", LocalDate.of(2026, 12, 10), i("48.50", "EUR", "2027-01-08").copy(account = iban))
        bill("", LocalDate.of(2026, 12, 4), i("48250.00", "", ""), listOf("Total" to "48250.00"), paid = LocalDate.of(2026, 12, 11))
        bill("Harbour Print Ltd.", LocalDate.of(2026, 12, 14), i("96.00", "EUR", "").copy(paper = BillPaper.PAID, paid = "2026-12-15"))
        bill("Harbour Print Limited", LocalDate.of(2026, 12, 14), i("96.00", "EUR", "2026-12-22"), paid = LocalDate.of(2026, 12, 15))
    }

    /** An invoice that the person may have sent, an earlier one that they did send, a large bill, and one that names nobody. */
    private suspend fun sent() {
        fun i(amount: String, due: String) = FolderBill.Info("", amount, "EUR", due, section = "one_off", paper = "pay", looked = true)
        bill("Gable Roofing", LocalDate.of(2026, 12, 9), i("12450.00", "2026-12-30").copy(account = iban, sub = BillSubs.Data(what = "New roof")))
        bill("Harbour Print", LocalDate.of(2026, 12, 10), i("96.00", "2027-01-08").copy(account = iban, check = true, why = FolderBill.PAID, noPay = FolderBill.PAID), listOf("Invoice 5531" to "", "Flyers" to "96.00", "Total, EUR" to "96.00"))
        bill("", LocalDate.of(2026, 12, 11), i("64.00", "2027-01-05").copy(account = iban))
        val own = { n: Int, day: LocalDate, due: String -> i("23575.00", due).copy(billedTo = "Muster GmbH", number = "BS-2026-$n", account = "EE382200221020145685") }
        val lines = { n: Int -> listOf("Invoice BS-2026-$n" to "", "Sent by" to "Beispiel Studio OU", "Sent to" to "Muster GmbH", "20 days of work" to "23575.00", "Total, EUR" to "23575.00") }
        val old = LocalDate.of(2026, 11, 14); val new = LocalDate.of(2026, 12, 14)
        val first = bill("Beispiel Studio OU", old, own(13, old, "2026-12-14"), lines(13)); bill("Beispiel Studio OU", new, BillSide.asked(own(14, new, "$SENT_DUE")), lines(14))
        dao.entriesOnce(folder).first { it.id == first }.let { dao.updateEntries(listOf(BillSide.sent(it, FolderBill.of(it)!!, by = false))) }
    }

    /** Bills as version 0.18.1 kept them, each with a check that gave no reason: one plain bill, and one for each reason to look. The app looks at them again. */
    private suspend fun checks() {
        fun code(amount: String, account: String = iban) = "BCD\n002\n1\nSCT\n\nBill\n$account\n$amount\n\n\nR-7"
        suspend fun kept(name: String, amount: String, paper: List<Pair<String, String>>, currency: String = "EUR", codes: List<String> = emptyList(), why: String = "") =
            bill(name, LocalDate.of(2026, 12, 10), FolderBill.Info("", amount, currency, "2026-12-30", section = "one_off", paper = "pay", account = iban, check = true, why = why), paper + ("IBAN" to iban), codes = codes)
        val one = listOf("Total, EUR" to "84.00")
        kept("Fennel Dental", "48.50", listOf("Total, EUR" to "48.50"))
        kept("Marsh Energy", "48.00", one); kept("Cliff Telecom", "84.00", one, currency = "CHF")
        kept("Stone Builders", "66.00", one + ("Total, EUR" to "66.00"), why = FolderBill.TOTALS)
        kept("Oak Kennels", "84.00", one + ("Already paid" to "84.00"))
        kept("Vale Water", "84.00", one, codes = listOf(code("EUR84"), code("EUR66"))); kept("Reed Insurance", "84.00", one, codes = listOf(code("EUR84", "FR1420041010050500013M02606")))
        kept("Dune Books", "84.00", listOf("Credit note" to "") + one); kept("Moor Gym", "84.00", one + ("It will be collected by direct debit." to ""))
        FolderDesk.work(ctx).recheckBills()
    }

    /** What a search for "roof" finds. */
    fun roof(): List<Pair<String, Full>> = listOf("Work done, second part" to LocalDate.of(2026, 10, 5), "When we come" to LocalDate.of(2026, 9, 24)).mapIndexed { i, (s, d) ->
        oakpost to Full(Header(900L - i, "office@gable.example", "Gable Roofing", s, ms(d)), "", Parsed(emptyMap(), "", emptyList(), emptyList())) }
    /** What reading a mail that the person called a bill leaves: a bill without a day. */
    suspend fun read(mail: Long) {
        val i = FolderBill.Info("Willow Vet", "58.00", "EUR", "", section = "one_off", how = "model", paper = "pay")
        dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), quote = "", source = FolderEntry.MAIL, sourceId = mail, at = ms(LocalDate.of(2026, 12, 16)), plan = FolderBill.write(i))))
    }
    /** A second copy of the bill of [name], which names no number, so that the page asks whether they are the same. [rule] and [change]: any other paper that asks. */
    suspend fun copy(name: String, rule: Int = BillJoin.COPY, change: (FolderBill.Info) -> FolderBill.Info = { it }) {
        val first = step(name); val i = dao.entriesOnce(folder).first { it.id == first }.let { FolderBill.of(it) }!!
        bill(name, LocalDate.of(2026, 12, 14), change(i).copy(join = BillJoin.ASK, ask = first, rule = rule), listOf("Total, EUR" to change(i).amount))
    }
    /** Papers with the number of the bill of [name], each two days after the last: [later] makes them from that bill, and each asks whether it is about it unless [later] joins it. */
    suspend fun follow(name: String, vararg later: (FolderBill.Info) -> FolderBill.Info) {
        val first = step(name); val i = dao.entriesOnce(folder).first { it.id == first }.let { FolderBill.of(it) }!!
        later.forEachIndexed { n, change -> change(i.copy(number = "R-7", join = BillJoin.ASK, ask = first, rule = 1)).let { bill(name, LocalDate.of(2026, 12, 12 + 2 * n), it, listOf("Total, EUR" to it.amount)) } }
    }
    /** An invoice of a dentist that the person sent, a bill of a dentist, and a letter about the same treatment day that names another account and is no medical bill by its section. Gives both steps. */
    suspend fun medical(): Pair<Long, Long> {
        val i = FolderBill.Info("", "187.40", "EUR", "2026-12-30", section = "medical", paper = "pay", account = iban, number = "2026-118", treated = "2026-10-14", join = BillJoin.NEW)
        val first = bill("Alder Dental", LocalDate.of(2026, 12, 10), i)
        val sent = bill("Alder Dental", LocalDate.of(2026, 12, 9), i.copy(billedTo = "Ann Muster", number = "2026-90", account = "EE382200221020145685"))
        dao.entriesOnce(folder).first { it.id == sent }.let { dao.updateEntries(listOf(BillSide.sent(it, FolderBill.of(it)!!, by = true, lock = true))) }
        return first to bill("Alder Dental", LocalDate.of(2026, 12, 14), i.copy(section = "one_off", number = "", account = "FR1420041010050500013M02606", join = BillJoin.ASK, ask = first, rule = 3), listOf("Total, EUR" to "187.40", "Second letter" to ""))
    }
    /** The receipt of the bill of [name], which names no number. Gives the step of the bill. */
    suspend fun receipt(name: String): Long { val bill = step(name); copy(name, BillJoin.SETTLES) { it.copy(paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, due = "", account = "", paid = "2026-12-14") }; return bill }
    /** The step of the newest bill of [name]. */
    suspend fun step(name: String): Long = dao.entriesOnce(folder).filter { FolderBill.of(it)?.payee == name }.maxBy { it.at }.id
}
