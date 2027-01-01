package app.caboose.ui

import android.content.Context
import android.net.Uri
import app.caboose.bills.*
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.docs.Reading
import app.caboose.folders.BillPaid
import app.caboose.folders.BillsPage
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderWatch
import app.caboose.folders.PaperFault
import app.caboose.letters.LetterNote
import app.caboose.letters.LetterRun
import app.caboose.letters.LetterSay
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.scan.PaperSource
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Prefill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** What a person does with bills in a chat: scan one or a letter, look at its card, hand it to the bank app and say what came of it. */
class BillDesk(private val ctx: Context, private val scope: CoroutineScope, private val prefs: Prefs, private val say: (String) -> Unit, /** A new card of this chat and message is in the thread. It opens at its top. */ private val shown: (String, Long) -> Unit, private val here: () -> Place) {
    /** The chat that was open when something was asked for. [chat] makes it if it has no message yet, with that title. */
    class Place(val db: AppDb, val dir: File, val temp: Boolean, /** Where files for other apps go, null for the usual place. */ val out: File?, /** An attached file as it came, by its name there. */ val whole: (String) -> File?, val chat: suspend (String) -> String)

    /** The bill that is being read, for the line above the text box. */
    val reading = MutableStateFlow<Reading?>(null)
    private var job: Job? = null
    private val lock = Mutex()

    fun stop() { job?.cancel() }

    /** Reads what the person took or picked. [uris] are the pages of one bill. */
    fun scan(uris: List<Uri>, done: () -> Unit = {}) {
        if (uris.isEmpty()) return
        val p = here(); val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            var files: List<File> = emptyList()
            try {
                files = withContext(Dispatchers.IO) { uris.mapNotNull(::copy) }
                if (files.size < uris.size) say("A picture could not be opened.")
                if (files.isNotEmpty()) make(p, PaperSource(files))
            } finally { reading.value = null; withContext(NonCancellable + Dispatchers.IO) { files.forEach { it.delete() }; done() } }
        }
    }

    /** One way in for both, because who holds a paper may not know which it is. See [LetterRun.paper]. */
    private suspend fun make(p: Place, from: PaperSource) {
        fun step(n: Int, of: Int) { reading.value = Reading(NAME, n, of) }
        when (val made = safely { LetterRun.paper(ctx, from, prefs.value, p.letters(), ::step) }) {
            is LetterRun.ABill -> show(p, made.made)
            is LetterRun.Letter -> show(p, made)
            is LetterRun.No -> say(made.why)
            null -> say(LetterSay.NOTHING)
        }
    }

    private suspend fun <T> safely(f: suspend () -> T): T? = try { f() } catch (e: CancellationException) { throw e } catch (_: OutOfMemoryError) { null } catch (_: Exception) { null }
    private fun Place.letters() = LetterRun.Place(db, dir, temp)

    private suspend fun show(p: Place, made: LetterRun.Letter) {
        val chat = p.chat(LetterSay.chat(made.note.letter, LocalDate.now()))
        shown(chat, p.db.dao().insert(made.note.row(chat, System.currentTimeMillis(), made.path)))
    }

    /** The card of one paper as the other kind: a letter wants money, or a bill says more than what to pay. */
    private fun again(what: String, from: PaperSource, read: suspend (Place) -> Unit) {
        val p = here(); val before = job; if (from.files.isEmpty() && from.words.isBlank()) return
        reading.value = Reading(what)
        job = scope.launch { before?.join(); try { read(p) } finally { reading.value = null } }
    }
    fun pay(m: Message, n: LetterNote) {
        if (n.letter.asked.any { !it.sure }) { say("Confirm the amount first."); return }
        val confirmed = n.letter.confirmed
        // Two sums are asked for and one bill pays one of them, so the person looks at the one that the card has.
        val open = confirmed == null && n.letter.asked.size > 1
        LetterRun.source(m, n).let { from -> again("the bill", from) { p ->
        var poor = false; val made = safely { BillRun.read(ctx, from, prefs.value, if (p.temp) null else p.db.bills(), p.dir, poor = { poor = true }, confirmed = confirmed, compare = open) }; if (made == null) say(if (poor) BillSay.POOR else BillSay.NOTHING) else show(p, made)
    } } }
    fun letter(m: Message) { val f = m.mediaPath?.let(::File)?.takeIf { it.isFile }; if (f == null) say(GONE) else PaperSource(listOf(f), medical = BillNote.of(m)?.medical).let { from -> again("the letter", from) { p ->
        when (val made = safely { LetterRun.letter(ctx, from, prefs.value, p.letters(), here = false) }) { is LetterRun.Letter -> show(p, made); is LetterRun.No -> say(made.why); else -> say(LetterSay.UNREAD) }
    } } }

    private suspend fun show(p: Place, made: BillRun.Made, note: BillNote = made.note) {
        // The title goes into the list of chats, which a model may search. So it names nobody.
        val chat = p.chat(note.bill.due?.let { "Bill, due ${BillSay.date(it, LocalDate.now())}" } ?: "Bill")
        val id = p.db.dao().insert(note.row(chat, System.currentTimeMillis(), made.file?.path))
        shown(chat, id)
        if (made.say.isNotEmpty()) say(made.say)
        val yours = yours()
        if (yours != null && BillsKeep.keeps(note, p.temp, true)) p.db.dao().message(id)?.let { m -> keepIn(m, yours)?.let(say) }
    }

    /** Your bills, or null before it is started. */
    private suspend fun yours(): Folder? = withContext(Dispatchers.IO) { FolderDesk.dao(ctx).keptOnce().firstOrNull { it.kind == Folder.BILLS } }

    /** Puts the bill of the card [m] into Your bills [f] and notes its paper on the card, for Undo. Gives what went wrong. */
    private suspend fun keepIn(m: Message, f: Folder): String? {
        var why: String? = null
        val (id, paper) = put(m, f) { why = it } ?: run {
            // A mail may have brought the same file: then the card is of that bill.
            BillPaid.join(ctx); return why.takeIf { here().db.dao().message(m.id)?.let(BillNote::of)?.keptPaper == 0L }
        }
        change(m) { n, _ -> n.copy(keptIn = id, keptPaper = paper, keepDone = false) }
        return null
    }
    /** The folder and the number of the paper of [m] once it is in [f], or null when it could not be kept. */
    private suspend fun put(m: Message, f: Folder, why: (String) -> Unit = say): Pair<Long, Long>? {
        val dao = FolderDesk.dao(ctx); val before = withContext(Dispatchers.IO) { dao.mailsOnce(f.id).map { it.id }.toSet() }
        file(m, f)?.let { why(it); return null }
        return f.id to (withContext(Dispatchers.IO) { dao.mailsOnce(f.id).filter { it.id !in before }.maxOfOrNull { it.id } } ?: 0L)
    }
    /** **Keep in Your bills** from the menu of the card, which then notes its paper as one that went there by itself does. */
    fun keepHere(m: Message, f: Folder) { scope.launch { say(keepIn(m, f) ?: "Kept in ${f.shown}") } }

    /** **Not a bill** on the card: it has nothing to pay, and neither has its bill in Your bills. */
    fun notBill(m: Message) = change(m, ::settled) { n, _ -> withContext(Dispatchers.IO) { BillPaid.none(ctx, n) }}
    /** Undo of that, and of what was said on the page of the bill. A paper that is gone from Your bills meanwhile goes in again. */
    fun billAgain(m: Message) = change(m, ::settled) { n, p ->
        val next = withContext(Dispatchers.IO) { BillPaid.back(ctx, n) }
        yours()?.takeIf { n.none && BillsKeep.keeps(next, p.temp, true) }?.let { f -> p.db.dao().message(m.id)?.let { put(next.on(it), f) } }?.let { (id, paper) -> next.copy(keptIn = id, keptPaper = paper) } ?: next
    }
    private suspend fun settled(n: BillNote) { FolderWatch.refresh(ctx); if (n.keptIn != 0L) FolderDesk.rest(ctx, n.keptIn) }

    /** Undo: the paper leaves Your bills again, and the card stays out of it. It is still a bill to pay. */
    fun keptOut(m: Message) = change(m) { n, _ ->
        // Once its bill is gone from there, the card alone knows that it is paid.
        val paid = n.paidOn ?: BillPaid.shelf(ctx).of(n).takeIf { it.say == BillPaid.Say.paid }?.let { "${it.bill?.paid ?: LocalDate.now()}" }
        if (n.keptIn != 0L && n.keptPaper != 0L) FolderDesk.work(ctx).decide(n.keptIn, n.keptPaper, false)
        BillsKeep.out(n).copy(paidOn = paid)
    }

    /** Starts Your bills from a card, with this bill in it. */
    fun startBills(m: Message) { scope.launch {
        val f = withContext(Dispatchers.IO) { FolderDesk.work(ctx).bills().let { FolderDesk.dao(ctx).one(it) } } ?: return@launch
        val now = here().db.dao().message(m.id) ?: return@launch
        keepIn(now, f)?.let(say)
    } }

    /** The card of the bill on a paper of Your bills, read again, for Pay on its case. It is in the folder already. [said] is what the person said on its page, and [medical] is for one whose paper asks there. */
    fun payFrom(file: File?, words: String, said: BillsPage.Said = BillsPage.Said(), medical: Boolean = false) = PaperSource(listOfNotNull(file), if (file == null) words else "", medical = medical).let { from -> again("the bill", from) { p ->
        var poor = false; val made = safely { BillRun.read(ctx, from, prefs.value, if (p.temp) null else p.db.bills(), p.dir, poor = { poor = true }) }
        val card = made ?: said.typed?.takeIf { it.account != null }?.let { BillRun.Made(BillNote(Bill(Bill.NOTHING), medical = medical), null) }
        if (card == null) say(if (poor) BillSay.POOR else BillSay.NOTHING) else show(p, card, card.note.with(said, seen(p)).copy(keepDone = true, keptIn = said.folder, keptPaper = said.paper))
    } }

    /** Something was shared with the app. With a payment code in it the card comes by itself and nothing is sent. Otherwise [otherwise] goes on as with any other share. */
    fun shared(s: Prefill, otherwise: () -> Unit) {
        val files = s.images + s.files.filter { classify(it.mime, it.name) == FileKind.Pdf }.map { it.uri }
        if (files.isEmpty() || s.text.isNotBlank() || files.size < s.images.size + s.files.size) { otherwise(); return }
        reading.value = Reading("what you shared")
        job = scope.launch {
            val bill = try { BillRun.hasCode(ctx, files.mapNotNull { it.path?.let(::File) }) } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } finally { reading.value = null }
            if (bill) scan(files) { files.forEach { u -> u.path?.let { File(it).delete() } } } else otherwise()
        }
    }

    /** Reads what waits beside the text box as one paper, so that nobody has to ask for the card in words. */
    fun attached(l: List<Attachment>) {
        val p = here(); val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            var copies: List<File> = emptyList()
            try {
                val docs = l.filterIsInstance<Attachment.Doc>()
                copies = withContext(Dispatchers.IO) { l.filterIsInstance<Attachment.Image>().filter { i -> docs.none { it.id == i.of } }.mapNotNull { copy(it.uri) } }
                make(p, PaperSource(copies + docs.mapNotNull { p.whole(it.id) }, docs.filter { p.whole(it.id) == null }.joinToString("\n") { it.text.pages.joinToString("\n") }))
            } finally { reading.value = null; withContext(NonCancellable + Dispatchers.IO) { copies.forEach { it.delete() } } }
        }
    }

    private fun copy(uri: Uri): File? = runCatching { File(ctx.cacheDir, "${app.caboose.agent.TempChat.SHARED}bill-${System.nanoTime()}").also { f -> (ctx.contentResolver.openInputStream(uri) ?: error("closed")).use { i -> f.outputStream().use { i.copyTo(it) } } } }.getOrNull()

    /** Changes the card as it is now, also when two taps come close together. */
    fun change(m: Message, then: suspend (BillNote) -> Unit = {}, f: suspend (BillNote, Place) -> BillNote) { val p = here(); scope.launch { lock.withLock { withContext(NonCancellable) {
        val now = p.db.dao().message(m.id) ?: return@withContext; val old = BillNote.of(now) ?: return@withContext
        val next = f(old, p); if (next != old) p.db.dao().update(next.on(now)); then(next)
    } } } }

    /** A typed or picked account may be another one than last time. */
    fun edit(m: Message, f: (BillNote) -> BillNote) = change(m) { n, p -> f(n).knownFrom(seen(p)) }
    /** The bills before this one. A temporary chat knows of none. */
    private suspend fun seen(p: Place): List<BillRow> = if (p.temp) emptyList() else p.db.bills().allOnce()

    fun tell(s: String) = say(s)

    /** Whether this payee and account are kept. A temporary chat keeps nothing. */
    suspend fun kept(b: Bill): Boolean {
        val p = here(); if (p.temp) return false
        return BillMemory.kept(p.db.bills().allOnce(), b.payee, BillMemory.account(b))
    }

    /** Saves the payee and this account for next time. */
    fun keep(m: Message) = change(m) { n, p ->
        if (!p.temp && n.bill.payee != null && BillMemory.account(n.bill) != null) BillMemory.keep(p.db.bills(), n.bill, n.paidOn?.let(LocalDate::parse), System.currentTimeMillis(), m.conversationId)
        n.copy(keepAsked = true)
    }

    /** Keeps nothing and does not ask again on this card. */
    fun notNow(m: Message) = change(m) { n, _ -> n.copy(keepAsked = true) }

    /** Puts the bill of the card [m] into the folder [f], as the file it came in or else as the words of the card. Gives what went wrong. */
    suspend fun file(m: Message, f: Folder): String? {
        val b = BillNote.of(m)?.bill ?: return "The paper could not be kept."; val name = b.payee?.let { "A bill from $it" } ?: "A bill"
        val from = m.mediaPath?.let(::File)?.takeIf { it.isFile } ?: return try { FolderFiles.add(ctx, f.id, FolderMail.BILL, name, BillSay.paper(b)); null } catch (e: PaperFault) { e.message }
        return keepPaper(ctx, f.id, FolderMail.BILL, listOf(Uri.fromFile(from)), "$name.${from.extension}")
    }

    // ----- to the bank -----

    /** The ways that are left for this card in the chosen bank app, best first. */
    fun ways(n: BillNote): List<Way> = prefs.value.bank.let { k -> k.order(BankApps.ways(ctx, k.id, n.bill)) }

    fun choose(a: BankApp) = prefs.update { it.copy(bank = it.bank.copy(id = a.id, name = a.name)) }
    fun gone() = prefs.value.bank.id.isNotEmpty() && !BankApps.there(ctx, prefs.value.bank.id)

    /** Hands the bill over by [way] and notes it. */
    fun hand(m: Message, way: Way) = change(m) { n, p -> handOver(m, n, p, way, other = false) }

    /** The card after the hand-over by [way], with [other] as its line about the next bill. When nothing was handed over the person reads why, and the card stays as it was. */
    private suspend fun handOver(m: Message, n: BillNote, p: Place, way: Way, other: Boolean): BillNote {
        // A link is tried only with an app that says it takes it. Any other app is opened with the picture of the code.
        if (way == Way.link && Way.link !in ways(n)) return n
        val bank = prefs.value.bank; var saved = n.saved; var why = ""
        val ok = withContext(Dispatchers.Default) { when (way) {
            Way.link -> BankApps.openLink(ctx, bank.id, n.bill)
            Way.picture, Way.pdf -> {
                if (p.temp) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
                BankApps.handPicture(ctx, bank.id, n.bill, way == Way.pdf, p.out).let { said -> if (said == null) true else { why = said; false } }
            }
            Way.saved -> {
                if (saved.isEmpty()) {
                    saved = BankApps.save(ctx, n.bill)?.toString().orEmpty()
                    if (saved.isNotEmpty() && p.temp) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SAVE, true)
                }
                saved.isNotEmpty() && BankApps.open(ctx, bank.id)
            }
        } }
        if (!ok) { say(why.ifEmpty { if (way == Way.saved && saved.isEmpty()) "The picture could not be saved." else "${bank.name} did not open." }); return n.copy(saved = saved) }
        remember(p, n, null, m); return n.copy(way = way, app = bank.name, took = null, other = other, saved = saved, notYet = false)
    }

    /** A link that is on the bill, for any bank app. */
    fun public(m: Message) = change(m) { n, p -> if (n.bill.link?.let { BankApps.openPublic(ctx, it) } == true) { remember(p, n, null, m); n.copy(way = Way.link, app = "", took = null, other = false, notYet = false) } else { say("No app on this phone opens the link on the bill."); n.copy(bill = n.bill.copy(link = null)) } }

    /**
     * The bank app that the card went to, when it is still the chosen one. What the person says is kept for the next bill of that app only:
     * the link on a bill goes to any app, and another app may have been chosen since.
     */
    private fun used(n: BillNote): BankPick? = prefs.value.bank.takeIf { n.app.isNotEmpty() && it.name == n.app }

    /** The way [shown] on the card did not work, so the other ways open. A second tap does not count for the way that came after it. */
    fun failed(m: Message, shown: Way) = change(m) { n, p ->
        if (n.way != shown || n.took == false) return@change n
        val mine = used(n) != null
        if (mine) prefs.update { it.copy(bank = it.bank.said(shown, false)) }
        val bank = prefs.value.bank; val can = ways(n).toSet()
        val next = n.copy(took = false, other = mine && bank.hopes(can))
        // A link that opened the app empty leads straight to the saved picture, without another question.
        if (mine && shown == Way.link && bank.after(Way.link, can) == Way.saved) handOver(m, next, p, Way.saved, next.other) else next
    }

    /** The bill as it came, for a bank app that reads words better than the picture. */
    fun original(m: Message) = change(m) { n, p ->
        val from = m.mediaPath?.let(::File)?.takeIf { it.isFile }; val id = prefs.value.bank.id
        if (from == null) { say(GONE); return@change n }
        val mime = if (from.extension == "pdf") ShareFiles.PDF else "image/jpeg"
        if (p.temp) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
        val sent = ShareFiles.hand(ctx, choose = false, give = { k -> BankApps.send(ctx, id, k) }, make = {
            ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, p.out), "bill-${System.currentTimeMillis()}.${from.extension}", mime, from)
        })
        if (sent != ShareFiles.Sent.DONE) say(if (sent == ShareFiles.Sent.NO_APP) "${prefs.value.bank.name} takes no files from other apps." else sent.why)
        n
    }

    /** Puts the payment picture into the photos. */
    fun save(m: Message) = change(m) { n, p -> if (n.saved.isNotEmpty()) { say(SAVED); n } else { val u = withContext(Dispatchers.Default) { BankApps.save(ctx, n.bill) }; if (u != null && p.temp) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SAVE, true); say(if (u == null) "The picture could not be saved." else SAVED); n.copy(saved = u?.toString().orEmpty()) } }

    /** Paid after the bank app also says that its way works, except when the person said that it did not. */
    fun paid(m: Message) = change(m) { n, p ->
        n.way?.takeIf { n.took != false && used(n) != null }?.let { w -> prefs.update { it.copy(bank = it.bank.said(w, true)) } }
        val today = LocalDate.now(); val now = p.db.dao().message(m.id) ?: return@change n
        withContext(Dispatchers.IO) { if (p.temp) BillTold.card(ctx, null, n, today, m.conversationId) else { BillTold.paid(ctx, p.db, now, n, today); BillNote.of(p.db.dao().message(m.id) ?: now) ?: n } }
    }
    /** The person tapped Paid too early. */
    fun unpaid(m: Message) = change(m) { n, p -> val now = p.db.dao().message(m.id); if (p.temp || now == null) BillTold.open(n) else withContext(Dispatchers.IO) { BillTold.unpaid(ctx, p.db, now, n) } }
    fun notYet(m: Message) = change(m) { n, _ -> n.copy(notYet = true) }

    private suspend fun remember(p: Place, n: BillNote, on: LocalDate?, m: Message) { if (!p.temp) BillMemory.note(p.db.bills(), n.bill, on, System.currentTimeMillis(), m.conversationId) }

    fun remind(m: Message) = change(m) { n, _ ->
        val today = LocalDate.now(); val on = BillSay.remindOn(n.bill.due, today)
        // A morning, and in words that name nobody: reminders are also in a backup without a password.
        val id = Reminders.add(ctx, PlainReminder(text = BillSay.reminder(n.bill.due, on), at = on.atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()))
        n.copy(remindOn = on.toString(), reminder = id, notYet = false)
    }

    private companion object { const val NAME = "the paper"; const val SAVED = "Saved to your photos."; const val GONE = "The paper is no longer on this phone." }
}
