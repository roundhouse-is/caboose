package app.caboose.letters

import android.content.Context
import app.caboose.bills.*
import app.caboose.data.AppDb
import app.caboose.data.PersonLanguage
import app.caboose.data.Settings
import app.caboose.docs.DocText
import app.caboose.folders.Folder
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderDesk
import app.caboose.scan.PaperRead
import app.caboose.scan.PaperSource
import app.caboose.scan.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Turns a paper into a card. The phone reads the words, the chat model says what they want, and [LetterCheck] keeps what stands on the paper. */
object LetterRun {
    private const val SESSION = "letter"
    private const val MOST = 4_000

    /** What a paper turned out to be. */
    sealed interface Made
    class Letter(val note: LetterNote, /** The first page as it came. */ val path: String?) : Made
    class ABill(val made: BillRun.Made) : Made
    class No(val why: String) : Made

    /** Where cards are kept. [temp] knows nothing of before and leaves nothing. */
    class Place(val db: AppDb, val dir: File, val temp: Boolean)

    /**
     * A paper that nobody named. The rules decide where they can: with a payment code, or with everything a transfer needs in words, it is a
     * bill, and nothing is sent. Anything else is read as a letter, and when money is all that one wants the bill takes over.
     */
    suspend fun paper(ctx: Context, from: PaperSource, s: Settings, at: Place, step: (Int, Int) -> Unit): Made = withContext(Dispatchers.IO) {
        val sheets = PaperRead.pages(ctx, from, s, step); val today = LocalDate.now()
        val b = BillRun.rules(sheets, today)
        suspend fun bill() = BillRun.make(ctx, sheets, s, if (at.temp) null else at.db.bills(), at.dir, today)?.let(::ABill)
        if (b.kind == Bill.SEVERAL || sheets.any { p -> p.page.codes.any { BillCode.read(it) != null } } || b.kind == Bill.PAY && !BillAnswer.useful(b)) bill()?.let { return@withContext it }
        when (val l = letter(ctx, sheets, s, at, here = false, b, today)) {
            is Letter -> {
                val asked = l.note.letter.asked
                if (l.note.letter.onlyPay && b.kind == Bill.PAY && asked.isNotEmpty() && asked.all { it.sure && it.value.isNotEmpty() } && l.note.letter.todo.none { it.label == "pay" && it.doubt == LetterItem.MISSING } && destination(b)) bill()?.also { drop(l) } ?: l else l
            }
            is No -> if (b.kind != Bill.NOTHING) bill() ?: l else if (l.why == LetterSay.NO_SERVER || l.why == LetterSay.NOT_SET_UP) No("${LetterSay.NO_BILL} ${l.why}") else l
            is ABill -> l
        }
    }

    /** A bill that can be paid: an account, accounts, a wrong account, a biller or a payment code. */
    private fun destination(b: Bill) = b.account != null || b.accounts.isNotEmpty() || b.wrong.isNotEmpty() || b.biller != null || b.scheme != null || b.link != null

    /** A paper that the person calls a letter. [here]: it is in a message of the chat. */
    suspend fun letter(ctx: Context, from: PaperSource, s: Settings, at: Place, here: Boolean, step: (Int, Int) -> Unit = { _, _ -> }): Made = withContext(Dispatchers.IO) {
        val sheets = PaperRead.pages(ctx, from, s, step); val today = LocalDate.now()
        letter(ctx, sheets, s, at, here, BillRun.rules(sheets, today), today).let { if (it is Letter) Letter(it.note.copy(medical = from.medical), it.path) else it }
    }

    private suspend fun letter(ctx: Context, sheets: List<Sheet>, s: Settings, at: Place, here: Boolean, bill: Bill, today: LocalDate): Made {
        val text = LetterCheck.text(sheets.map { it.page.text })
        if (text.count(Char::isLetter) < 20) return No(if (sheets.any { it.poor }) LetterSay.POOR else LetterSay.NOTHING)
        val room = PaperRead.room(ctx, s); val cut = text.length > room; val read = if (cut) text.take(room) else text
        val known = if (at.temp) emptyList() else LetterCheck.known(at.db.dao().ofKind(LetterNote.KIND).mapNotNull { m -> LetterNote.of(m)?.let { it.letter to m.createdAt } }) + at.db.bills().allOnce().map { Known(it.payee, LetterCheck.ACCOUNT, it.account, it.at) }
        val ask = LetterCheck.ask(PersonLanguage.name(s))
        var l: app.caboose.letters.Letter? = null
        repeat(2) { n -> if (l == null) l = LetterCheck.of(PaperRead.ask(s, ask, LetterCheck.input(read), SESSION, MOST) ?: return No(if (s.servers.isEmpty()) LetterSay.NOT_SET_UP else LetterSay.NO_SERVER), read, today, Locale.getDefault().country, known, cut, bare = n == 1) }
        val got = l ?: return No(LetterSay.UNREAD)
        val stamp = System.nanoTime(); at.dir.mkdirs()
        val files = sheets.mapNotNull { it.file }.distinct().mapIndexedNotNull { i, f -> runCatching { PaperRead.keep(ctx, f, at.dir, "letter_${stamp}_$i").also { if (!at.temp) app.caboose.folders.PrivatePapers.copied(ctx, listOf(f), it) } }.getOrNull() }
        val words = at.dir.resolve("letter_$stamp.txt").apply { writeText(DocText.ofPages(sheets.map { it.page.text }).encode()) }
        return Letter(LetterNote(got, files.map { it.name }, words.name, sheets.flatMap { it.page.codes }.filter { BillCode.read(it) != null }, pays = bill.kind == Bill.PAY && destination(bill) || bill.kind == Bill.SEVERAL, here = here, folder = if (at.temp) 0 else folder(at.db, text), medical = false), (files.firstOrNull() ?: words).path)
    }

    private fun drop(l: Letter) { l.path?.let { File(it).parentFile }?.let { d -> (l.note.files + l.note.words).forEach { d.resolve(it).delete() } } }

    /** The one open folder that has a number of this letter, such as the case number. 0 for none, and for two. */
    private suspend fun folder(db: AppDb, text: String): Long = db.folders().keptOnce().filter { f -> f.state == Folder.KEPT && numbers(db, f.id).any { FolderCheck.has(text, it) } }.singleOrNull()?.id ?: 0
    private suspend fun numbers(db: AppDb, id: Long) = (app.caboose.folders.FolderPapers.counted(db.folders().mailsOnce(id), db.folders().entriesOnce(id)).filter { it.kind == "number" && it.current && it.label !in setOf("phone", "account", "address") }.map { it.value } + db.folders().mailsOnce(id).filter { it.place == app.caboose.folders.FolderMail.IN }.map { it.number }).filter { it.count(Char::isDigit) >= 4 }.distinct()

    /** The pages of the letter that are still on this phone. */
    fun files(m: app.caboose.data.Message, n: LetterNote): List<File> = LetterNote.pages(m, n).map(::File).filter { it.isFile }

    /** Whether the letter is kept in a health folder, which the lock of the app covers. */
    suspend fun covered(ctx: Context, n: LetterNote): Boolean = n.kept && n.folder != 0L && FolderDesk.dao(ctx).one(n.folder)?.kind == Folder.HEALTH

    /** The same paper for the card of a bill. */
    fun source(m: app.caboose.data.Message, n: LetterNote): PaperSource {
        val files = files(m, n)
        val asked = n.letter.confirmed.orEmpty()
        return PaperSource(files, if (files.isEmpty()) words(m, n)?.pages?.joinToString("\n").orEmpty() else "", n.codes, card = true, confirmed = asked, letterCard = true, medical = n.medical)
    }
    fun words(m: app.caboose.data.Message, n: LetterNote): DocText? = LetterNote.words(m, n)?.let(::File)?.takeIf { it.isFile }?.let { DocText.decode(it.readText()) }
}
