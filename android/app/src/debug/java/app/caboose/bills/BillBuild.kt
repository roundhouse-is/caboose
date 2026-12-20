package app.caboose.bills

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderBill
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderState
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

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
        val paper = FolderPapers.added(id, FolderMail.CAMERA, "Scan", now, REMINDER).copy(readAt = now, filesAt = now).let { it.copy(id = dao.insertMail(it)) }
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

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis(); val id = "seed-bill"
        runBlocking(Dispatchers.IO) {
            Prefs.get(ctx).update { st -> st.copy(servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers, onboarded = true, theme = theme ?: st.theme) }
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(id); dao.deleteConversation(id)
            dao.upsert(Conversation(id, "Test bill", now - 60_000L, now))
            val bill = Bill(payee = PAYEE, account = IBAN, amount = AMOUNT, currency = "EUR", reference = REFERENCE, marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = BillCode.make(PAYEE, IBAN, AMOUNT, "EUR", REFERENCE))
            dao.insert(BillNote(bill, matched = true).row(id, now, null))
        }
        chat.open(id)
    }
}
