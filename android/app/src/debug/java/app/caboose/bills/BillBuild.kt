package app.caboose.bills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.BillJoin
import app.caboose.folders.BillMail
import app.caboose.folders.BillPaper
import app.caboose.folders.BillSubs
import app.caboose.folders.FolderBill
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTold
import app.caboose.folders.MailCursor
import app.caboose.folders.ReadCause
import app.caboose.folders.ReadState
import app.caboose.mail.ReadPlan
import app.caboose.ui.ChatVm
import app.caboose.ui.FolderReadStatus
import app.caboose.ui.ReadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Debug builds only: a test bill with invented data, for tapping through the bank app hand-over on a phone (`seed_bill`, with
 * `seed_bill_theme` `light` or `dark`). The card is ready to open at once. Nothing of it is a real payee.
 */
object BillBuild {
    const val PAYEE = "Muster Praxis GmbH"
    const val IBAN = "DE89370400440532013000"
    const val AMOUNT = "1.00"
    const val REFERENCE = "TEST 4711"

    /** The words of an invented reminder, as a scan gives them. */
    val REMINDER = listOf("Abrechnungsstelle Nord GmbH", "Postfach 12 34, 20999 Hamburg", "Zahlungserinnerung", "Rechnung Nr. 2026-118804 vom 03.11.2026",
        "Behandlung vom 14.10.2026, Praxis Dr. med. Erika Muster", "Rechnungsbetrag 187,40 EUR", "Mahngebühr 2,50 EUR", "Offener Betrag 189,90 EUR",
        "Bitte überweisen Sie den offenen Betrag bis zum 30.12.2026.", "Zahlungsempfänger: Abrechnungsstelle Nord GmbH", "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: 2026-118804").joinToString("\n")

    /** With `seed_bill=folder`: a folder made from a scan of that reminder, as reading it leaves it, without a model. Gives its id. */
    /** With [changed], a mail from the payee after the scan names another account, which the folder warns about. */
    fun folder(ctx: Context, theme: String?, changed: Boolean = false): Long = runBlocking(Dispatchers.IO) {
        Prefs.get(ctx).update { st -> st.copy(servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers, onboarded = true, theme = theme ?: st.theme) }
        val dao = AppDb.get(ctx).folders(); val now = System.currentTimeMillis()
        dao.allOnce().filter { it.name == FolderBill.DEFAULT_NAME || it.name == "Abrechnungsstelle Nord GmbH" }.forEach { dao.drop(it.id) }
        val id = dao.insert(Folder(name = FolderBill.DEFAULT_NAME, state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE))
        val paper = FolderPapers.added(id, FolderMail.CAMERA, "A bill from Abrechnungsstelle Nord GmbH", now, REMINDER).copy(readAt = now, filesAt = now).let { it.copy(id = dao.insertMail(it)) }
        val case = FolderEntry(folderId = id, kind = "number", label = "case", words = "Invoice number", value = "2026-118804", quote = "Rechnung Nr. 2026-118804 vom 03.11.2026", sourceId = paper.id, at = now)
        val made = FolderBill.merge(paper, listOf(case), FolderBill.read(REMINDER, java.time.LocalDate.now()))
        dao.insertEntries(made)
        val all = dao.entriesOnce(id); dao.updateEntries(FolderState.settle(all, dao.mailsOnce(id)))
        dao.one(id)?.let { f -> FolderBill.name(f, dao.mailsOnce(id), dao.entriesOnce(id))?.let { dao.setName(id, it) } }
        if (changed) {
            val line = "Unsere Bankverbindung hat sich geändert, IBAN: DE02 1203 0000 0000 2020 51"
            val mail = dao.insertMail(FolderMail(folderId = id, account = "seed", box = "INBOX", uid = 1, sender = "service@abrechnung-nord.example", senderName = "Abrechnungsstelle Nord GmbH",
                subject = "Neue Bankverbindung", at = now + 60_000L, text = "Sehr geehrte Damen und Herren,\n$line\nMit freundlichen Grüßen", place = FolderMail.IN))
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "number", label = "account", words = "Account", value = "DE02 1203 0000 0000 2020 51", quote = line, sourceId = mail, at = now + 60_000L, doubt = FolderEntry.NEW)))
        }
        id
    }

    /** One invented bill of `seed_bill=yours`. [paid] is the day the person said it was paid. */
    data class Seeded(val payee: String, val amount: String, val due: LocalDate?, val paid: LocalDate? = null, val reference: String,
        /** The section the decision model chose, and how sure it was; [check] is an amount that did not agree with its paper. */
        val section: String = "", val how: String = "model", val check: Boolean = false,
        /** For `seed_bill=medical`: whom the bill is owed to, the doctor as printed and the treatment day. */
        val creditor: String = "", val doctor: String = "", val treated: LocalDate? = null,
        /** For `seed_bill=join`: days since the paper came, what it is and its lines, and the earlier paper (its index) that it joined or may belong to. */
        val ago: Int = 25, val number: String = "", val kind: String = "", val collector: String = "", val lines: List<BillJoin.Line> = emptyList(), val join: String = "", val to: Int = 0, val rule: Int = 0,
        /** For `seed_bill=subscriptions`: the contract fields and the sender of its mail. */
        val sub: BillSubs.Data = BillSubs.Data(), val sender: String = "",
        /** For `seed_bill=bills-paid`: what the paper is (a debit, a receipt, no bill), and the day it was taken or paid. */
        val paper: String = "", val day: LocalDate? = null)

    /** One bill of each state around [today], with the payees and amounts of the `one-of-each` case of bills.json, then three more for the other sections. */
    fun yours(today: LocalDate) = listOf(
        Seeded("Abrechnungsstelle Nord GmbH", "189.90", today.plusDays(11), reference = "2026-118804", section = "medical"),
        Seeded("Stromwerk Beispiel", "84.00", today.plusDays(2), reference = "KD 40021-7", section = "subscriptions"),
        Seeded("Funkwelle Mobil", "44.99", today.minusDays(4), reference = "RE 99812", section = "subscriptions"),
        Seeded("Kraftraum Studio", "29.00", today.minusDays(18), today.minusDays(1), reference = "M-2211", section = "subscriptions"),
        Seeded("Malerbetrieb Lindner", "1,250.00", null, reference = "AN-0412", section = "one_off", how = "unsure"),
        Seeded("Finanzamt Beispiel", "310.00", today.plusDays(25), reference = "ST-2026-04", section = "taxes"),
        Seeded("Stadt Beispielstadt", "25.00", today.plusDays(6), reference = "VW-77120", section = "fines"),
        Seeded("Labor Beispiel", "31.00", today.plusDays(9), reference = "L-5530", section = "medical", check = true),
    )

    /** The subscriptions of `seed_bill=subscriptions`: a yearly contract with a cancel page, one due its 14-day cancel row today, a monthly rolling one and one without a contract. */
    fun subscriptions(today: LocalDate) = listOf(
        Seeded("StreamBox", "12.99", today.plusDays(15), reference = "SB-2041", section = "subscriptions", ago = 20, sender = "service@streambox.example",
            sub = BillSubs.Data(provider = "StreamBox", what = "streaming", billing = BillSubs.MONTH, start = BillSubs.Clause("2026-03-01", "Beginn: 01.03.2026"),
                term = BillSubs.Clause("12 months", "Mindestlaufzeit: 12 Monate"), notice = BillSubs.Clause("1 month", "Kündigungsfrist: 1 Monat"),
                renewal = BillSubs.Clause("12 months", "Verlängerung: 12 Monate"),
                cancelUrl = BillSubs.Clause("https://streambox.example/cancel", "Kündigung unter https://streambox.example/cancel"))),
        Seeded("Kraftraum Studio", "29.00", today.plusDays(20), reference = "M-2211", section = "subscriptions", ago = 20, sender = "service@kraftraum.example",
            sub = BillSubs.Data(provider = "Kraftraum Studio", what = "gym", billing = BillSubs.MONTH, start = BillSubs.Clause(today.minusMonths(10).toString(), "Beginn"),
                term = BillSubs.Clause("12 months", "Mindestlaufzeit: 12 Monate"), notice = BillSubs.Clause("1 month", "Kündigungsfrist: 1 Monat"),
                cancelBy = BillSubs.Clause(today.plusDays(14).toString(), "Kündigen bis " + today.plusDays(14)))),
        Seeded("Stromwerk Beispiel", "84.00", today.plusDays(25), reference = "KD 40021-7", section = "subscriptions", ago = 20, sender = "service@stromwerk.example",
            sub = BillSubs.Data(provider = "Stromwerk Beispiel", what = "power", billing = BillSubs.MONTH, term = BillSubs.Clause("none", "Jederzeit kündbar"))),
        Seeded("Funkwelle Mobil", "44.99", today.plusDays(30), reference = "RE 99812", section = "subscriptions", ago = 20, sender = "service@funkwelle.example",
            sub = BillSubs.Data(provider = "Funkwelle Mobil", what = "phone", billing = BillSubs.MONTH)),
        Seeded("Malerbetrieb Lindner", "1,250.00", today.plusDays(1), reference = "AN-0412", section = "one_off", how = "unsure", ago = 20),
        Seeded("Stadt Beispielstadt", "25.00", today.plusDays(2), reference = "VW-77120", section = "fines", ago = 20),
        Seeded("Finanzamt Beispiel", "310.00", today.plusDays(3), reference = "ST-2026-04", section = "taxes", ago = 20),
    )

    /** The bills of `seed_bill=medical`: one visit with a billing service and a lab, a visit of another doctor, and a medical bill with no visit. */
    fun medical(today: LocalDate) = listOf(
        Seeded("Abrechnungsstelle Nord GmbH", "189.90", today.plusDays(11), reference = "2026-118804", section = "medical", creditor = "Praxis Dr. Muster", doctor = "Dr. med. Erika Muster", treated = today.minusDays(30)),
        Seeded("Labor Beispiel", "31.00", today.plusDays(9), reference = "L-5530", section = "medical", doctor = "Dr. med. Erika Muster", treated = today.minusDays(30)),
        Seeded("Zahnarztpraxis Beispiel", "64.20", today.plusDays(2), reference = "Z-1180", section = "medical", doctor = "Dr. Jörg Käfer", treated = today.minusDays(12)),
        Seeded("Apotheke Beispiel", "12.80", today.minusDays(3), reference = "A-0071", section = "medical"),
        Seeded("Stromwerk Beispiel", "84.00", today.plusDays(4), reference = "KD 40021-7", section = "subscriptions"),
    )

    /** The bills of `seed_bill=join`: a reminder that joined its invoice, one whose lines do not make its total, one to compare, a final notice and a collector's letter. */
    fun joined(today: LocalDate) = listOf(
        Seeded("Abrechnungsstelle Nord GmbH", "187.40", today.minusDays(20), reference = "2026-118804", section = "medical", creditor = "Praxis Dr. Muster", ago = 40, number = "2026-118"),
        Seeded("Abrechnungsstelle Nord GmbH", "189.90", today.plusDays(11), reference = "2026-118804", ago = 5, number = "2026-118", kind = BillJoin.REMINDER, join = BillJoin.SAME, to = 0, rule = 1, lines = listOf(BillJoin.Line("claim", "187.40 EUR"), BillJoin.Line("fee", "2.50 EUR"))),
        Seeded("Stromwerk Beispiel", "84.00", today.minusDays(18), reference = "KD 40021-7", section = "subscriptions", ago = 38, number = "R-100"),
        Seeded("Stromwerk Beispiel", "88.00", today.plusDays(4), reference = "KD 40021-7", ago = 4, number = "R-100", kind = BillJoin.REMINDER, join = BillJoin.SAME, to = 2, rule = 1, lines = listOf(BillJoin.Line("claim", "84.00 EUR"), BillJoin.Line("fee", "2.50 EUR"))),
        Seeded("Malerbetrieb Lindner", "1,250.00", today.minusDays(14), reference = "M-2210", ago = 34),
        Seeded("Malerbetrieb Lindner", "1,257.50", today.plusDays(9), reference = "M-2210", ago = 3, kind = BillJoin.REMINDER, join = BillJoin.ASK, to = 4, rule = 4, lines = listOf(BillJoin.Line("fee", "7.50 EUR"))),
        Seeded("Funkwelle Mobil", "44.99", today.minusDays(30), reference = "F-7731", ago = 55, number = "F-7731"),
        Seeded("Funkwelle Mobil", "49.99", today.minusDays(9), reference = "F-7731", ago = 30, number = "F-7731", kind = BillJoin.REMINDER, join = BillJoin.SAME, to = 6, rule = 1, lines = listOf(BillJoin.Line("claim", "44.99 EUR"), BillJoin.Line("fee", "5.00 EUR"))),
        Seeded("Funkwelle Mobil", "59.99", today.plusDays(6), reference = "F-7731", ago = 2, number = "F-7731", kind = BillJoin.FINAL, join = BillJoin.SAME, to = 6, rule = 1, lines = listOf(BillJoin.Line("claim", "49.99 EUR"), BillJoin.Line("costs", "10.00 EUR"))),
        Seeded("Kraftraum Studio", "29.00", today.minusDays(40), reference = "K-90", ago = 70, number = "K-90"),
        Seeded("Inkasso Beispiel GmbH", "46.60", today.plusDays(8), reference = "K-90", ago = 1, number = "K-90", kind = BillJoin.COLLECTOR, collector = "Inkasso Beispiel GmbH", join = BillJoin.SAME, to = 9, rule = 1, lines = listOf(BillJoin.Line("claim", "29.00 EUR"), BillJoin.Line("costs", "17.60 EUR"))),
    )

    /** The bills of `seed_bill=bills-paid`: the brief's example. An invoice to pay, a direct debit, two receipts and a mail that gave no bill. */
    fun paid(today: LocalDate) = listOf(
        Seeded("Abrechnungsstelle Nord GmbH", "189.90", today.plusDays(8), reference = "2026-118804", section = "medical", creditor = "Praxis Dr. Muster", ago = 20, number = "2026-118"),
        Seeded("Telefon Beispiel GmbH", "19.99", null, reference = "8812004", section = "one_off", ago = 3, paper = BillPaper.DEBIT, day = today),
        Seeded("StreamBox", "12.99", null, reference = "SB-2041", section = "one_off", ago = 3, paper = BillPaper.RECEIPT, day = today.minusDays(1)),
        Seeded("Kraftraum Studio", "29.00", null, reference = "M-2211", section = "one_off", ago = 2, paper = BillPaper.RECEIPT, day = today.minusDays(1)),
        Seeded("Stadtwerke Beispiel", "", null, reference = "SW-9001", section = "", ago = 2, paper = BillPaper.OTHER),
    )

    /** The scanned paper of [s], some weeks before [today]. */
    fun paper(folder: Long, s: Seeded, today: LocalDate, zone: ZoneId): FolderMail {
        val at = today.minusDays(s.ago.toLong()).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val words = listOfNotNull(s.payee, "Rechnung", "Betrag ${s.amount} EUR", s.due?.let { "Bitte zahlen Sie bis zum ${it.format(DAY)}." }, "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: ${s.reference}")
        val title = if (s.paper == BillPaper.OTHER) "Statement from ${s.payee}" else "A bill from ${s.payee}"
        return FolderPapers.added(folder, FolderMail.CAMERA, title, at, words.joinToString("\n")).copy(readAt = at, sender = s.sender)
    }

    /** What reading [paper] leaves, and the person's Paid when [s] was paid. */
    fun entries(paper: FolderMail, s: Seeded, zone: ZoneId): List<FolderEntry> {
        val bill = Bill(payee = s.payee, account = IBAN_YOURS.takeIf { s.paper != BillPaper.DEBIT && s.paper != BillPaper.RECEIPT && s.paper != BillPaper.OTHER }, amount = s.amount.ifEmpty { null }, currency = "EUR", reference = s.reference, due = s.due?.toString())
        val made = FolderBill.merge(paper, emptyList(), bill)
        val first = made.first { it.kind == "step" }
        val step = first.copy(plan = FolderBill.write(FolderBill.of(first)!!.copy(section = s.section, how = if (s.section.isEmpty()) "" else s.how, check = s.check, creditor = s.creditor, doctor = s.doctor, treated = s.treated?.toString().orEmpty(),
            number = s.number, kind = s.kind, collector = s.collector, word = if (s.kind.isEmpty()) "" else s.kind, lines = s.lines, join = if (s.join.isEmpty() && s.number.isNotEmpty()) BillJoin.NEW else s.join, sub = s.sub,
            paper = s.paper, paperWord = s.paper.replaceFirstChar(Char::uppercase), paid = s.day?.toString().orEmpty())))
        val done = s.paid?.let { d -> d.atTime(18, 0).atZone(zone).toInstant().toEpochMilli().let { at ->
            FolderEntry(folderId = paper.folderId, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at)
        } }
        return made.map { if (it === first) step else it } + listOfNotNull(done)
    }

    /** With `seed_bill=yours`: Your bills with eight invented bills, one of each state and three more. Gives its id. `paidMode` is `seed_bill=bills-paid`, the brief's example. */
    fun yoursFolder(ctx: Context, theme: String?, medical: Boolean = false, join: Boolean = false, subs: Boolean = false, paidMode: Boolean = false): Long = runBlocking(Dispatchers.IO) {
        Prefs.get(ctx).update { st -> st.copy(servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers, onboarded = true, theme = theme ?: st.theme) }
        val dao = AppDb.get(ctx).folders(); val zone = ZoneId.systemDefault(); val today = LocalDate.now()
        dao.allOnce().filter { it.kind == Folder.BILLS }.forEach { dao.drop(it.id) }
        val id = FolderDesk.work(ctx).bills()
        if (medical) {
            // Your health holds the appointment of the first visit, so that its case links to it.
            dao.allOnce().filter { it.kind == Folder.HEALTH }.forEach { dao.drop(it.id) }
            val h = FolderDesk.work(ctx).health()
            val at = today.minusDays(30).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            dao.insertEntries(listOf(FolderEntry(folderId = h, kind = "appointment", words = "Appointment at Praxis Dr. Muster", value = today.minusDays(30).toString() + "T09:30", quote = "Appointment", at = at)))
        }
        if (subs) {
            val mail = MailHub.accounts(ctx)
            if (mail.all.none { it.address == "sam@example.org" }) {
                val core = mail.save(MailAccount(address = "sam@example.org", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "pass", provider = "Fastmail"), "", System.currentTimeMillis())
                core.store.update { it.copy(send = true, read = true, watch = false) }
            }
        }
        val steps = mutableListOf<Long>()
        for (s in if (subs) subscriptions(today) else if (join) joined(today) else if (medical) medical(today) else if (paidMode) paid(today) else yours(today)) {
            val base = paper(id, s, today, zone)
            val p = base.let { it.copy(id = dao.insertMail(it)) }.let { row ->
                if (!subs) row else {
                    val bytes = scanJpeg(row.text.lines())
                    val fRow = FolderFile(folderId = id, mailId = row.id, name = "${s.payee}.jpg", mime = "image/jpeg", size = bytes.size.toLong())
                    val fileId = dao.insertFile(fRow)
                    FolderFiles.dir(ctx).mkdirs()
                    FolderFiles.file(ctx, fRow.copy(id = fileId)).writeBytes(bytes)
                    dao.setPaper(row.id, fileId)
                    row.copy(file = fileId)
                }
            }
            // A paper that joined or may belong to an earlier one names its step.
            val made = entries(p, s, zone).map { e -> if (e.kind == "step" && s.join.isNotEmpty()) e.copy(plan = FolderBill.write(FolderBill.of(e)!!.let { i -> if (s.join == BillJoin.SAME) i.copy(into = steps[s.to], rule = s.rule) else i.copy(ask = steps[s.to], rule = s.rule) })) else e }
            val ids = dao.insertEntries(made); steps += ids[made.indexOfFirst { it.kind == "step" && it.label == FolderBill.PAY }]
        }
        dao.updateEntries(FolderState.settle(dao.entriesOnce(id), dao.mailsOnce(id), zone))
        id
    }

    /** A page of invented bill words as a camera takes it, matching the iPhone fixture thumbnails. */
    private fun scanJpeg(lines: List<String>): ByteArray {
        val w = 620; val h = 877
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(245, 245, 245))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD }
        lines.forEachIndexed { i, line ->
            paint.textSize = if (i == 0) 48f else 34f
            c.drawText(line.take(36), 40f, 90f + i * 110f, paint)
        }
        return ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 80, out); bmp.recycle(); out.toByteArray() }
    }

    private const val IBAN_YOURS = "DE89370400440532013000"
    private val DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    /**
     * Seeds slice 7 states (`mail`, `mail-slow`, `mail-where`, `statement`, `start-mail`) with invented data only.
     * Mailboxes use `.example` domains and status lines use `MailName` provider names, never email addresses.
     */
    fun mailFolder(ctx: Context, mode: String, theme: String?): Long = runBlocking(Dispatchers.IO) {
        Prefs.get(ctx).update { st ->
            st.copy(
                servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers,
                onboarded = true,
                theme = theme ?: st.theme,
            )
        }
        val accounts = MailHub.accounts(ctx)
        accounts.all.filter { it.address.endsWith(".example") }.forEach { accounts.remove(it.id) }
        val now = System.currentTimeMillis()
        val gCore = accounts.save(MailAccount(address = "lena.hartwig@mail.example", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = "Gmail"), "", now)
        gCore.store.update { it.copy(read = true, send = true) }
        val pCore = accounts.save(MailAccount(address = "lena@posteo.example", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = "Posteo"), "", now)
        pCore.store.update { it.copy(read = true, send = true) }

        val dao = AppDb.get(ctx).folders()
        dao.allOnce().filter { it.kind == Folder.BILLS }.forEach { dao.drop(it.id) }
        AppDb.get(ctx).mailReads().clear()
        FolderReadStatus.clear()

        if (mode == "start-mail") {
            FolderDesk.start.value = app.caboose.folders.FolderStart(step = 2, bills = true, boxes = emptySet(), months = 12)
            return@runBlocking 0L
        }

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val id = FolderDesk.work(ctx).bills(boxes = setOf(gCore.id, pCore.id), since = BillMail.sinceDate(today).toString())
        dao.setChecked(id, now)
        // Both mailboxes were looked through before, so the page is the one of every day.
        for (b in listOf(gCore.id, pCore.id)) AppDb.get(ctx).mailHeads().putSpan(app.caboose.folders.MailBoxSpan(id, b, 1, doneAt = now, open = false))
        dao.setTold(id, FolderTold.write(FolderTold.of(dao.one(id)!!).copy(billsAgain = true, billsDone = true)))
        if (mode == "mail-slow") {
            AppDb.get(ctx).mailReads().put(MailCursor.of(id, gCore.id, ReadPlan.Cursor(), cause = ReadCause.SLOW, nextAt = now + 30 * 60_000L, failures = 1))
            FolderReadStatus.set(id, ReadStatus(ReadState.SOME_FAILING, ReadCause.SLOW, name = "Gmail", time = "18:40", others = "Posteo is read."))
        } else {
            FolderReadStatus.set(id, ReadStatus(ReadState.ALL_WELL, time = "18:42"))
        }

        // Case 1: Stromwerk Beispiel paid via creditor confirmation mail.
        val inv1At = today.minusDays(18).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val inv1Mail = dao.insertMail(FolderMail(folderId = id, account = gCore.id, box = "all", uid = 101, messageId = "<inv-100@stromwerk.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = inv1At, text = "Stromwerk Beispiel\nInvoice R-100\nAmount 84.00 EUR\nDue ${today.minusDays(2).format(DAY)}\nIBAN: DE89 3704 0044 0532 0130 00", place = FolderMail.IN, readAt = inv1At, filesAt = inv1At))
        val info1 = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = today.minusDays(2).toString(), account = IBAN_YOURS, reference = "R-100", section = "subscriptions", how = "model", number = "R-100", join = BillJoin.NEW)
        val step1 = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info1), due = info1.due, quote = "Invoice R-100", source = FolderEntry.MAIL, sourceId = inv1Mail, at = inv1At, plan = FolderBill.write(info1)))).single()
        val rcptDay = today.minusDays(3)
        val rcptAt = rcptDay.atTime(14, 15).atZone(zone).toInstant().toEpochMilli()
        val rcptMail = dao.insertMail(FolderMail(folderId = id, account = gCore.id, box = "all", uid = 102, messageId = "<rcpt-100@stromwerk.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Payment received", at = rcptAt, text = "Thank you for your payment of 84.00 EUR received on ${rcptDay.format(DAY)} for invoice R-100.", place = FolderMail.IN, readAt = rcptAt, filesAt = rcptAt))
        val proof1 = BillMail.PaidProof(how = BillMail.HOW_MAIL, who = "Stromwerk Beispiel", day = rcptDay.toString(), mail = rcptMail)
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(FolderBill.pay(info1)), quote = "Payment received", source = FolderEntry.MAIL, sourceId = rcptMail, at = rcptAt, plan = BillMail.writePaid(proof1))))

        // Case 2: Funkwelle Mobil paid via shared bank statement.
        val inv2At = today.minusDays(16).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val inv2Mail = dao.insertMail(FolderMail(folderId = id, account = pCore.id, box = "all", uid = 201, messageId = "<inv-99812@funkwelle.example>", sender = "rechnung@funkwelle.example", senderName = "Funkwelle Mobil", subject = "Invoice RE 99812", at = inv2At, text = "Funkwelle Mobil\nInvoice RE 99812\nAmount 44.99 EUR\nDue ${today.minusDays(1).format(DAY)}\nIBAN: DE71 1102 2033 0123 4567 89", place = FolderMail.IN, readAt = inv2At, filesAt = inv2At))
        val info2 = FolderBill.Info(payee = "Funkwelle Mobil", amount = "44.99", currency = "EUR", due = today.minusDays(1).toString(), account = "DE71110220330123456789", reference = "RE 99812", section = "subscriptions", how = "model", number = "RE 99812", join = BillJoin.NEW)
        val step2 = FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info2), due = info2.due, quote = "Invoice RE 99812", source = FolderEntry.MAIL, sourceId = inv2Mail, at = inv2At, plan = FolderBill.write(info2))
        dao.insertEntries(listOf(step2))
        val stDay = today.minusDays(4)
        val stAt = stDay.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val proof2 = BillMail.PaidProof(how = BillMail.HOW_STATEMENT, day = stDay.toString())
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step2.words), quote = "SEPA Funkwelle Mobil RE 99812 44.99 EUR", source = FolderEntry.SAID, sourceId = -stAt, at = stAt, fix = FolderEntry.MINE, fixedAt = stAt, plan = BillMail.writePaid(proof2))))

        // Case 3: Reminder after Paid (for "I paid, write to them" and "Not paid after all").
        val inv3At = today.minusDays(30).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val inv3Mail = dao.insertMail(FolderMail(folderId = id, account = gCore.id, box = "all", uid = 301, messageId = "<inv-118@nord.example>", sender = "service@abrechnung-nord.example", senderName = "Abrechnungsstelle Nord GmbH", subject = "Invoice 2026-118804", at = inv3At, text = "Abrechnungsstelle Nord GmbH\nInvoice 2026-118804\nAmount 187.40 EUR\nIBAN: DE89 3704 0044 0532 0130 00", place = FolderMail.IN, readAt = inv3At, filesAt = inv3At))
        val info3 = FolderBill.Info(payee = "Abrechnungsstelle Nord GmbH", amount = "187.40", currency = "EUR", due = today.minusDays(10).toString(), account = IBAN_YOURS, reference = "2026-118804", section = "medical", how = "model", creditor = "Praxis Dr. Muster", number = "2026-118804", join = BillJoin.NEW)
        val step3 = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info3), due = info3.due, quote = "Invoice 2026-118804", source = FolderEntry.MAIL, sourceId = inv3Mail, at = inv3At, plan = FolderBill.write(info3)))).single()
        val paid3Day = today.minusDays(6)
        val paid3At = paid3Day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(FolderBill.pay(info3)), quote = "Done", source = FolderEntry.SAID, sourceId = -paid3At, at = paid3At, fix = FolderEntry.MINE, fixedAt = paid3At, plan = BillMail.writePaid(BillMail.PaidProof(how = BillMail.HOW_YOU, day = paid3Day.toString())))))
        val rem3At = today.minusDays(1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val rem3Mail = dao.insertMail(FolderMail(folderId = id, account = gCore.id, box = "all", uid = 302, messageId = "<rem-118@nord.example>", sender = "service@abrechnung-nord.example", senderName = "Abrechnungsstelle Nord GmbH", subject = "Payment reminder 2026-118804", at = rem3At, text = "Zahlungserinnerung\nInvoice 2026-118804\n187.40 + 2.50 = 189.90 EUR\nDue ${today.plusDays(11).format(DAY)}", place = FolderMail.IN, readAt = rem3At, filesAt = rem3At))
        val info3r = info3.copy(amount = "189.90", due = today.plusDays(11).toString(), kind = BillJoin.REMINDER, word = "Zahlungserinnerung", lines = listOf(BillJoin.Line("claim", "187.40 EUR"), BillJoin.Line("fee", "2.50 EUR")), join = BillJoin.SAME, into = step3, rule = 1)
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info3r), due = info3r.due, quote = "Payment reminder", source = FolderEntry.MAIL, sourceId = rem3Mail, at = rem3At, plan = FolderBill.write(info3r))))

        // Case 4: Open bill ready to match on statement sheet.
        val inv4At = today.minusDays(8).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val inv4Mail = dao.insertMail(FolderMail(folderId = id, account = pCore.id, box = "all", uid = 401, messageId = "<inv-2211@kraftraum.example>", sender = "info@kraftraum.example", senderName = "Kraftraum Studio", subject = "Invoice M-2211", at = inv4At, text = "Kraftraum Studio\nInvoice M-2211\nAmount 29.00 EUR\nDue ${today.plusDays(5).format(DAY)}", place = FolderMail.IN, readAt = inv4At, filesAt = inv4At))
        val info4 = FolderBill.Info(payee = "Kraftraum Studio", amount = "29.00", currency = "EUR", due = today.plusDays(5).toString(), account = IBAN_YOURS, reference = "M-2211", section = "subscriptions", how = "model", number = "M-2211", join = BillJoin.NEW)
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info4), due = info4.due, quote = "Invoice M-2211", source = FolderEntry.MAIL, sourceId = inv4Mail, at = inv4At, plan = FolderBill.write(info4))))

        dao.updateEntries(FolderState.settle(dao.entriesOnce(id), dao.mailsOnce(id), zone))
        if (mode == "mail-where") FolderDesk.openWhere.value = id
        if (mode == "statement") {
            val todayDay = today.minusDays(2).toString()
            val cases = app.caboose.folders.BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)
            val kCase = cases.firstOrNull { it.name.contains("Kraftraum") }
            val pCase = cases.firstOrNull { it.name.contains("Muster") }
            val matches = listOfNotNull(
                kCase?.let { app.caboose.folders.BillStatement.Match(it.id, it.name, "29.00 EUR", todayDay, "M-2211", "SEPA Kraftraum Studio M-2211 29.00 EUR") },
                pCase?.let { app.caboose.folders.BillStatement.Match(it.id, it.name, "189.90 EUR", todayDay, "2026-118804", "SEPA Abrechnungsstelle Nord 2026-118804 189.90 EUR") },
            )
            FolderDesk.openStatement.value = id to app.caboose.ui.StatementUi.Ready(matches)
        }
        if (mode == "statement-reading") FolderDesk.openStatement.value = id to app.caboose.ui.StatementUi.Reading
        if (mode == "statement-empty") FolderDesk.openStatement.value = id to app.caboose.ui.StatementUi.Ready(emptyList())
        if (mode == "statement-error") FolderDesk.openStatement.value = id to app.caboose.ui.StatementUi.ServerError
        id
    }

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis(); val id = "seed-bill"
        runBlocking(Dispatchers.IO) {
            Prefs.get(ctx).update { st -> st.copy(servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers, onboarded = true, theme = theme ?: st.theme) }
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(id); dao.deleteConversation(id)
            dao.upsert(Conversation(id, "Test bill", now - 60_000L, now))
            val bill = Bill(payee = PAYEE, account = IBAN, amount = AMOUNT, currency = "EUR", reference = REFERENCE, marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = BillCode.make(PAYEE, IBAN, AMOUNT, "EUR", REFERENCE))
            // With `kept`, the card of a bill that went into Your bills by itself.
            val yours = if (mode == "kept") AppDb.get(ctx).folders().keptOnce().firstOrNull { it.kind == Folder.BILLS }?.id ?: FolderDesk.work(ctx).bills() else 0L
            dao.insert(BillNote(bill, matched = true, keptIn = yours).row(id, now, null))
        }
        chat.open(id)
    }
}
