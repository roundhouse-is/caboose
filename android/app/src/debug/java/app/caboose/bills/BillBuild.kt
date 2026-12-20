package app.caboose.bills

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.BillJoin
import app.caboose.folders.FolderBill
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderState
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
        val ago: Int = 25, val number: String = "", val kind: String = "", val collector: String = "", val lines: List<BillJoin.Line> = emptyList(), val join: String = "", val to: Int = 0, val rule: Int = 0)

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

    /** The scanned paper of [s], some weeks before [today]. */
    fun paper(folder: Long, s: Seeded, today: LocalDate, zone: ZoneId): FolderMail {
        val at = today.minusDays(s.ago.toLong()).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val words = listOfNotNull(s.payee, "Rechnung", "Betrag ${s.amount} EUR", s.due?.let { "Bitte zahlen Sie bis zum ${it.format(DAY)}." }, "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: ${s.reference}")
        return FolderPapers.added(folder, FolderMail.CAMERA, "A bill from ${s.payee}", at, words.joinToString("\n")).copy(readAt = at)
    }

    /** What reading [paper] leaves, and the person's Paid when [s] was paid. */
    fun entries(paper: FolderMail, s: Seeded, zone: ZoneId): List<FolderEntry> {
        val bill = Bill(payee = s.payee, account = IBAN_YOURS, amount = s.amount, currency = "EUR", reference = s.reference, due = s.due?.toString())
        val made = FolderBill.merge(paper, emptyList(), bill)
        val first = made.first { it.kind == "step" }
        val step = first.copy(plan = FolderBill.write(FolderBill.of(first)!!.copy(section = s.section, how = if (s.section.isEmpty()) "" else s.how, check = s.check, creditor = s.creditor, doctor = s.doctor, treated = s.treated?.toString().orEmpty(),
            number = s.number, kind = s.kind, collector = s.collector, word = if (s.kind.isEmpty()) "" else s.kind, lines = s.lines, join = if (s.join.isEmpty() && s.number.isNotEmpty()) BillJoin.NEW else s.join)))
        val done = s.paid?.let { d -> d.atTime(18, 0).atZone(zone).toInstant().toEpochMilli().let { at ->
            FolderEntry(folderId = paper.folderId, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at)
        } }
        return made.map { if (it === first) step else it } + listOfNotNull(done)
    }

    /** With `seed_bill=yours`: Your bills with eight invented bills, one of each state and three more. Gives its id. */
    fun yoursFolder(ctx: Context, theme: String?, medical: Boolean = false, join: Boolean = false): Long = runBlocking(Dispatchers.IO) {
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
        val steps = mutableListOf<Long>()
        for (s in if (join) joined(today) else if (medical) medical(today) else yours(today)) {
            val p = paper(id, s, today, zone).let { it.copy(id = dao.insertMail(it)) }
            // A paper that joined or may belong to an earlier one names its step.
            val made = entries(p, s, zone).map { e -> if (e.kind == "step" && s.join.isNotEmpty()) e.copy(plan = FolderBill.write(FolderBill.of(e)!!.let { i -> if (s.join == BillJoin.SAME) i.copy(into = steps[s.to], rule = s.rule) else i.copy(ask = steps[s.to], rule = s.rule) })) else e }
            val ids = dao.insertEntries(made); steps += ids[made.indexOfFirst { it.kind == "step" && it.label == FolderBill.PAY }]
        }
        dao.updateEntries(FolderState.settle(dao.entriesOnce(id), dao.mailsOnce(id), zone))
        id
    }

    private const val IBAN_YOURS = "DE89370400440532013000"
    private val DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy")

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
