package app.caboose.folders

import app.caboose.data.PersonLanguage
import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A model without tools. [room] is how many characters of mail one request may hold. */
class FolderModel(val room: Int, val ask: suspend (system: String, user: String) -> String)

/** One message of a chat, for a folder. Only those of the person can become entries. [id] is the message, and [text] holds no file and no quoted answer. */
class ChatLine(val id: Long, val at: Long, val text: String, val mine: Boolean, val pasted: Boolean = false)

/** Finds the mails of a matter, reads them, and keeps the folder in line with what was read. Free of Android, so the steps can be tested. */


/** What two folders put together are called, and the key for a pair kept apart. */
object FolderJoin {
    fun name(keep: Folder, other: Folder): String {
        val given = keep.given.ifBlank { other.given }
        if (given.isNotBlank()) return given
        return (if (other.createdAt < keep.createdAt) other else keep).name
    }
    fun apartKey(a: Long, b: Long): String = if (a <= b) "$a:$b" else "$b:$a"
}


/** What a tidy changed, and what it left because a folder changed since it was read. */
class TidyReceipt(
    val oldFolders: List<Folder>,
    val oldMails: List<FolderMail>,
    val oldEntries: List<FolderEntry>,
    val oldFiles: List<FolderFile>,
    val made: Int,
    val skipped: Int,
    val summary: String = "",
    /** Rows the person kept as they are. */
    val kept: Int = 0,
)

/** What a move changed on both sides, enough to put either back exactly. */
@Serializable
data class FolderMoveReceipt(
    val from: Long,
    val to: Long,
    val fromName: String,
    val toName: String,
    val oldFrom: Folder,
    val oldTo: Folder? = null,
    val oldFromMails: List<FolderMail> = emptyList(),
    val oldToMails: List<FolderMail> = emptyList(),
    val oldFromEntries: List<FolderEntry> = emptyList(),
    val oldToEntries: List<FolderEntry> = emptyList(),
    val oldFromFiles: List<FolderFile> = emptyList(),
    val oldToFiles: List<FolderFile> = emptyList(),
    val createdTo: Boolean = false,
    val removedTo: Boolean = false,
    /** The rows that the move took out of the old folder. Null on a card of an older version. */
    val out: Set<Long>? = null,
)

class FolderWork(
    internal val dao: FolderDao,
    internal val accounts: () -> List<Linked>,
    internal val model: () -> FolderModel,
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val zone: ZoneId = ZoneId.systemDefault(),
    /** The English name of the person's language, see [PersonLanguage]. */
    private val language: String = PersonLanguage.name(""),
    /** The days of a folder that the card of a letter takes care of, see [FolderRemind.day]. */
    internal val cards: suspend (Long) -> Set<String> = { emptySet() },
    /** Whether the owner has to do a step the reading put on the other side, by the decision model. Null when it has no answer. */
    internal val owner: suspend (line: String, task: String) -> Boolean? = { _, _ -> null },
    /** Whether a mail the person sent actually completes or answers an open step, by the decision model, see [FolderRead.ANSWERED_STEP]. Null when it has no answer. */
    internal val answered: suspend (step: FolderEntry, mail: FolderMail) -> Boolean? = { _, _ -> null },
    /** Whether a sentence of the person's own mail asks the others for something, by the decision model, see [FolderOwed.ASKS]. Null when it has no answer. */
    internal val asks: suspend (line: String) -> Boolean? = { null },
    /** Whether the others still owe the person something, by the decision model, see [FolderOwed.questions]. Null when it has no answer. */
    internal val owes: suspend (kotlinx.serialization.json.JsonObject) -> FolderOwed.Said? = { null },
    /** Whether a sentence of the person asks the assistant to do something rather than say what goes on, by the decision model. Null when it has no answer. */
    internal val request: suspend (line: String) -> Boolean? = { null },
    /** Whether a mail entry asks an assistant to act or is from an advert, by the decision model, see [FolderRead.reviewed]. Null when it has no answer. */
    internal val mailCheck: suspend (FolderMail, FolderEntry) -> Boolean? = { _, _ -> null },
    /** Whether two words for a step ask for the same thing, by the decision model. Null when it has no answer. */
    internal val same: suspend (before: String, now: String) -> Boolean? = { _, _ -> null },
    /** Whether a later appointment or deadline is the same one moved, by the decision model. Null when it has no answer. */
    internal val moved: suspend (FolderEntry, FolderEntry) -> Boolean? = { _, _ -> null },
    /** Whether a candidate mail is a cost of this trip, by the decision model. Null when it has no answer. */
    internal val receipt: suspend (question: String, state: kotlinx.serialization.json.JsonObject) -> Boolean? = { _, _ -> null },
    /** The chances that the decision model gives the sections of a bill, by key. Null when it has no answer: the reading rules decide then. */
    internal val section: suspend (BillSections.Facts) -> Map<String, Double>? = { null },
    /** The chances that the decision model gives whom a bill is owed to: `paid_to` or a line on top of the paper. Null when it has no answer. */
    internal val creditor: suspend (BillSections.Facts) -> Map<String, Double>? = { null },
    /** Whether the words of a paper say what a question of [BillSide.proof] asks, by the decision model. False when it has no answer. */
    internal val proven: suspend (question: String, words: String) -> Boolean = { _, _ -> false },
    /** The chances that a paper of Your bills follows one of the open cases, by [BillJoin.options], or null when the model gave none. */
    internal val follows: suspend (List<BillJoin.Group>, FolderBill.Info) -> Map<String, Double>? = { _, _ -> null },
    /** The chances that a mail belongs in Your bills as a bill, a payment confirmation, or neither. Null when the model gave none. */
    internal val billMail: suspend (BillMail.MailFacts) -> Map<String, Double>? = { null },
    /** The chances of each ticket that a mail may cancel, see [TicketCancel.QUESTION]. Null when the model gave none. */
    internal val cancelled: suspend (TicketCancel.Ask, text: String) -> Map<String, Double>? = { _, _ -> null },
    /** Numbers that were read before this time were not held to the person's own matter, see [numbersAgain]. 0 when there are none. */
    private val numbersBefore: suspend () -> Long = { 0 },
    /** Whether a paper is one that every customer gets alike, such as general terms, by the decision model, see [FolderRead.GENERIC]. Null when it has no answer. */
    internal val generic: suspend (kotlinx.serialization.json.JsonObject) -> Boolean? = { null },
    /** Whether a number is about the person's own matter, by the decision model, see [FolderRead.PERSONAL]. Null when it has no answer. */
    internal val personal: suspend (kotlinx.serialization.json.JsonObject) -> Boolean? = { null },
    /** How sure the decision model is that a number of the kind other is needed on the day of its booking, see [TripNumbers.NEED]. Null when it has no answer. */
    internal val needed: suspend (kotlinx.serialization.json.JsonObject) -> Double? = { null },
    /** Whether a mail belongs to a folder, by the decision model. Null when it has no answer. */
    internal val belongs: suspend (question: String, state: kotlinx.serialization.json.JsonObject) -> Boolean? = { _, _ -> null },
    /** Whether a mail could be about a folder at all, by the decision model or a word of the chat model. Null when there is no answer. */
    internal val could: suspend (question: String, state: kotlinx.serialization.json.JsonObject) -> Boolean? = { _, _ -> null },
    /** Whether two folders or two groups are one matter, by the decision model. Null when it has no answer. */
    internal val sameMatter: suspend (question: String, state: kotlinx.serialization.json.JsonObject) -> Boolean? = { _, _ -> null },
    /** True for an order page inside Your shopping, which has its own reading. */
    internal val isOrder: suspend (Long) -> Boolean = { false },
    /** True for Your shopping itself, which sorts its own mails. */
    internal val isShopping: suspend (Long) -> Boolean = { false },
    /** True when a mail of an order is from a carrier of that order and holds its parcel number. */
    internal val isCheckedCarrier: suspend (orderId: Long, sender: String, text: String) -> Boolean = { _, _, _ -> false },
    /** After an order page's mails are read: whether it is an order, food or a ride, see [app.caboose.shop.Spend]. */
    internal val orderRead: suspend (Long) -> Unit = { },
    /** Where each folder's mailbox cursors are kept, when they are stored on the phone. */
    internal val cursors: MailReadDao? = null,
    /** Polite reading shares the shop's robots cache when the app gives one. */
    internal val robots: app.caboose.shop.ShopStore? = null,
    /** Whether the geocoder knows a word as a town, region or country. False when it cannot tell. */
    internal val where: suspend (String) -> Boolean = { false },
    /** How sure the decision model is that a line is about travel. Null when there is no model. */
    internal val travel: suspend (String) -> Double? = { null },
    /** Whether a paper that names no agreement belongs to one candidate of the same kind and sender, by the decision model. Null when it has no answer. */
    internal val links: suspend (TermFact, List<String>) -> Boolean? = { _, _ -> null },
    /** Whether a line says what to bring or to do before leaving, by the decision model. Null when it has no answer, and then the line stays. */
    internal val brings: suspend (String) -> Boolean? = { null },
    /** Whether two bring lines of one booking ask for the same thing, by the decision model. Null when it has no answer. */
    internal val sameBring: suspend (String, String) -> Boolean? = { _, _ -> null },
    /** Keeps a copy of a file for another folder and the mail or paper there, see [FolderFiles.duplicate]. Gives its number, or 0 when it could not. */
    internal val copied: suspend (file: FolderFile, folder: Long, mail: Long) -> Long = { _, _, _ -> 0L },
    /** SHA-256 hex digest for a stored [FolderFile] id, or empty when unavailable. Used for exact PDF duplicate merging. */
    internal val fileHash: suspend (Long) -> String = { "" },
    /** Extracts per-page text from a stored PDF [FolderFile] id for multi-invoice splitting. */
    internal val pdfPages: suspend (Long) -> List<String> = { emptyList() },
    /** The chance of each sender that bills or payment notes come from there, null for one without a readable answer, or null when nobody answered. Without a judge every sender may have sent some. */
    internal val billSenders: suspend (List<BillMail.SenderFacts>) -> List<Double?>? = { l -> l.map { null } },
    /** Where the look of Your bills keeps how far it came. */
    internal val billHeads: MailHeadDao = HeadsInMemory(),
    /** Between two steps of a look through a whole span, see [MailSpan]. */
    internal val pause: () -> Unit = { Thread.sleep(MailSpan.PAUSE_MS) },
) {
    /** True when a question to the decision model could not reach the server. */
    var serverUnreachable: () -> Boolean = { false }

    internal fun row(l: Linked, box: String, f: Full): FolderMail {
        val h = f.header; val own = h.from.equals(l.address, true); val check = f.parsed.header("authentication-results")
        // A forward keeps who sent it as sender, with the original sender retained inside the forwarded header block.
        val j = Forwarded.judge(h.from, MailText.header(h.fromName), MailText.header(h.subject), h.dateMs, f.parsed.text, relayed(l, f))
        // A number of a folder is one of all mail or the inbox, so a mail of the sent folder has none, like a reply that this app sent.
        return FolderMail(account = l.id, box = box, uid = if (h.sent) 0 else h.uid, messageId = h.messageId, refs = (h.references + " " + h.inReplyTo).split(Regex("\\s+")).filter { it.isNotBlank() }.distinct().joinToString(" "),
            sender = j.sender, senderName = j.name, subject = j.subject, at = j.at, text = MailText.clean(f.parsed.text), hosts = hosts(f), data = f.parsed.data, look = f.parsed.look,
            // A sent mail was never checked. One that came in with the person's own address is like any other.
            own = own && check.isBlank(), newsletter = h.listHeader, failed = FolderFit.failed(check), auto = Conversations.auto(f.parsed::header))
    }

    /** The original sender of a mail that a relay brought to [l]. */
    internal fun relayed(l: Linked, f: Full): Pair<String, String>? = Relay.original(f.parsed, l.address, l.provider)?.let { (s, n) -> s to MailText.header(n) }

    private fun hosts(f: Full) = f.parsed.links.mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.distinct().take(40).joinToString(" ")

    /** One connection for each mailbox while many mails are fetched, so that a long list is not as many sign-ins. */
    internal class Held(boxes: List<Linked>) : AutoCloseable {
        private val all = boxes.associateBy { it.id }; private val open = HashMap<String, MailBackend>()
        fun of(box: String): MailBackend? = open[box] ?: all[box]?.takeIf { it.trouble == null }?.open()?.keepOpen()?.also { open[box] = it }
        override fun close() { open.values.forEach { runCatching { it.close() } }; open.clear() }
    }

    private class SearchBox(val mails: List<FolderMail>, val missed: String? = null, val more: Boolean = false)
    /** What a search gave, why some mailboxes could not say, and whether one of them has [more] than was asked for. */
    private data class Got(val mails: List<FolderMail>, val missed: List<String>, val more: Boolean = false)

    /** The ids of the mailboxes that did not answer a search of this work. */
    internal val silent: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** What the mailboxes have for [criteria], and why some of them could not say. Each reads in kept steps on one connection. */
    private suspend fun search(criteria: List<String>, most: Int, reach: Reach = Reach(), folderId: Long = 0, readListHeaders: Boolean = false): Got {
        val allowed = accounts().filter { reach.boxes == null || it.id in reach.boxes }
        if (allowed.isEmpty()) return Got(emptyList(), emptyList())
        val pick = MailRoute.readable(allowed, "", "Read and search") { it.read }
        val fan = try { Fan.out(pick.use) { l -> readOne(l, criteria, most, folderId, readListHeaders) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { silent += pick.use.map { it.id }; throw if (e is MailToolException) e else Faults.classify(e) }
        silent += (fan.missed.map { it.first } + fan.got.filter { it.second.missed != null }.map { it.first }).map { it.id } - fan.noSearch.toSet()
        return Got(fan.got.flatMap { it.second.mails }, pick.out.map { "${it.name} needs you to sign in again." } + fan.missed.map { (l, why) -> if (l.id in fan.noSearch) "${l.name}: $why." else "${l.name} could not be reached." } + fan.got.mapNotNull { it.second.missed }, fan.got.any { it.second.more })
    }

    /** One mailbox's pass through the plan. Every finished step is kept in its cursor, so a timeout keeps what already came. */
    private fun readOne(l: Linked, criteria: List<String>, most: Int, folderId: Long, readListHeaders: Boolean = false): SearchBox {
        val saved = if (folderId > 0) cursors?.let { c -> runBlocking { c.one(folderId, l.id) } } else null
        val plan = ReadPlan()
        val finished = ArrayList<FolderMail>()
        val res = l.open().collect(criteria, most, cursor = saved?.planCursor(), since = saved?.since.orEmpty(), plan = plan, readListHeaders = readListHeaders) { step, cur ->
            if (step.isNotEmpty()) finished += step.map { row(l, BOX, it) }
            if (folderId > 0 && cursors != null) runBlocking {
                // A finished step resets the gap to the first one.
                cursors.put(MailCursor.of(folderId, l.id, cur, null, 0, 0))
            }
        }
        if (folderId > 0 && cursors != null) {
            val now = clock()
            val failed = res.error != null
            val cause = if (failed) {
                if (res.timedOut) ReadCause.SLOW else ReadLine.causeOf(Faults.classify(res.error!!).fault)
            } else null
            val state = if (failed) ReadRetry.afterFailure(ReadRetry.TryState(saved?.causeOrNull(), saved?.failures ?: 0, 0), cause!!, now) else ReadRetry.afterGood()
            val next = if (failed) ReadRetry.nextAt(state, now) ?: 0 else 0
            runBlocking {
                cursors.put(MailCursor.of(folderId, l.id, res.cursor, state.cause, next, state.failures))
            }
        }
        if (res.error != null && res.mails.isEmpty() && finished.isEmpty()) throw res.error
        val mails = if (res.mails.isNotEmpty()) res.mails.map { row(l, BOX, it) } else finished
        val missed = if (res.error != null) {
            if (res.timedOut) "${l.name} did not answer in time." else "${l.name} could not be reached."
        } else null
        return SearchBox(mails, missed, res.more)
    }

    /**
     * What the person wrote in the conversations of [mails], which a search for others does not give. One of the sent folder has no number of
     * its own, like a reply that this app sent, because a number of a folder is one of all mail or the inbox. A mailbox that does not answer
     * is asked again at the next look.
     */
    private fun answers(mails: List<FolderMail>, reach: Reach): List<FolderMail> = accounts().filter { it.trouble == null && it.store.value.read && (reach.boxes == null || it.id in reach.boxes) }.flatMap { l ->
        val of = mails.filter { it.account == l.id && !it.isPaper && it.messageId.isNotBlank() }.sortedByDescending { it.at }
        val ids = of.filter { it.place != FolderMail.OUT }.take(THREADS).map { it.messageId }
        if (ids.isEmpty()) return@flatMap emptyList()
        try { l.open().answers(ids, of.filter { it.own }.take(THREADS).map { it.messageId }).map { p -> row(l, BOX, p.mail).let { it.copy(own = true, uid = if (p.folder == BOX) it.uid else 0) } } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }

    /** The mails with these [ids], as a chat knows them, each with a number of its own. One that is gone is left out. */
    suspend fun rows(ids: List<String>): Map<String, FolderMail> = withContext(Dispatchers.IO) {
        val all = accounts(); val want = ids.mapNotNull { raw -> runCatching { MsgId.parse(raw, all) }.getOrNull()?.let { (id, l) -> Triple(raw, id, l) } }; val out = LinkedHashMap<String, FolderMail>()
        for ((at, of) in want.groupBy { it.third to it.second.folder }) at.first.open().list(at.second, "UID " + of.map { it.second.uid }.distinct().joinToString(","), of.size).forEach { f ->
            of.firstOrNull { it.second.uid == f.header.uid }?.let { out[it.first] = row(at.first, at.second, f).copy(id = out.size + 1L) }
        }
        out
    }
    /** Mails that the shopping look reads, searched in the mailboxes from [since] on, at most [most]. */
    suspend fun candidates(terms: List<String>, since: String, most: Int = 200, reach: Reach = Reach(), folderId: Long = 0, readListHeaders: Boolean = false): List<FolderMail> {
        return looked(terms, since, most, reach, folderId, readListHeaders).first
    }
    /** The same, with a sentence for each mailbox that could not say all. */
    internal suspend fun looked(terms: List<String>, since: String, most: Int = 200, reach: Reach = Reach(), folderId: Long = 0, readListHeaders: Boolean = false): Pair<List<FolderMail>, List<String>> {
        if (terms.isEmpty() || reach.boxes?.isEmpty() == true) return emptyList<FolderMail>() to emptyList()
        val per = maxOf(20, most / terms.size)
        val (got, missed) = search(terms.map { ImapSearch.build(text = it, after = since) }, per, reach, folderId, readListHeaders)
        return same(got).sortedByDescending { it.at }.take(most) to missed
    }
    /** Each of [l] as a whole, with its mailbox and its headers, on one connection for each mailbox. One that is gone is left out. */
    internal suspend fun fulls(l: List<FolderMail>): List<Triple<FolderMail, Linked, Full>> = withContext(Dispatchers.IO) {
        val boxes = accounts().associateBy { it.id }
        Held(boxes.values.toList()).use { held -> l.mapNotNull { m -> val box = boxes[m.account] ?: return@mapNotNull null; held.of(m.account)?.get(m.box, m.uid)?.let { Triple(row(box, m.box, it), box, it) } } }
    }
    /** One mail by where it is in the mailbox, for the small waiting list. Null when it is gone. */
    suspend fun mailAt(account: String, box: String, uid: Long): FolderMail? = withContext(Dispatchers.IO) {
        val l = accounts().firstOrNull { it.id == account } ?: return@withContext null
        val full = l.open().get(box, uid) ?: return@withContext null
        row(l, box, full)
    }

    /** One of them, with its account. */
    suspend fun mail(raw: String): Pair<String, Full>? = withContext(Dispatchers.IO) { val (id, l) = MsgId.parse(raw, accounts()); l.open().get(id.folder, id.uid)?.let { l.id to it } }

    private fun same(l: List<FolderMail>) = l.distinctBy { FolderFit.same(it) }

    /**
     * [l] with what the model says about each, for a folder like [f]. A mail with no words is not shown to it and
     * stays unsure. A no would take a mail away that [others] or its number speak for, so there it needs a second opinion,
     * and with no text, such as a scan, it is not enough.
     */
    private suspend fun sort(f: TidyFolder, l: List<FolderMail>, others: List<FolderKey> = emptyList()): List<FolderMail> {
        val name = f.folder.shown; val has = FolderRead.has(f.mails); val here = FolderKey.of(f.mails)
        val (ask, rest) = l.partition { !it.own && !it.failed && !FolderFit.wordless(it) }
        val m = model()
        // The start of a mail says what it is about. All senders share a request here: what it says is only a proposal to the rules.
        val per = ((m.room - has.length) / (SNIPPET + 350)).coerceIn(1, 30)
        return rest.map { if (it.own || it.failed) it else it.copy(fits = "unsure") } + ask.chunked(per).flatMap { c ->
            val pieces = c.map { FolderRead.Piece(it, FolderRead.fresh(it.text).take(SNIPPET)) }
            val input = FolderRead.input(name, pieces, zone, known = has)
            FolderRead.sorted(m.ask(FolderRead.SORT, input), pieces) ?: FolderRead.sorted(m.ask(FolderRead.SORT, input), pieces) ?: c.map { it.copy(fits = "unsure") }
        }.map { if (it.fits == "no" && FolderFit.doubt(it, here, others) && (FolderRead.fresh(it.text).isBlank() || could(FolderRead.COULD, FolderTidy.belongsState(f, it, zone)) != false)) it.copy(fits = "unsure") else it }
    }

    private suspend fun others(but: Long = 0) = dao.keptOnce().filter { it.id != but }.map { FolderKey.other(dao.mailsOnce(it.id), matter = it.kind != Folder.BILLS && !it.apart && !isOrder(it.id) && !isShopping(it.id)) }

    /** Searches the mailbox and keeps what it found as an offer, with what the person said about it in [chat]. Null when there is nothing. */
    suspend fun find(name: String, words: List<String>, chat: List<ChatLine> = emptyList(), progress: suspend (String) -> Unit = {}, reach: Reach = Reach()): Long? {
        progress("Searching your mail")
        val terms = words.map { it.trim() }.filter { it.length > 1 }.distinctBy { it.lowercase() }.take(TERMS).ifEmpty { listOf(name) }
        val first = same(search(terms.map { ImapSearch.build(text = it, after = reach.since) }, PER_TERM, reach).mails).sortedByDescending { it.at }.take(MOST)
        if (first.isEmpty()) return offer(name, emptyList(), chat, reach.kept)
        progress(if (first.size == 1) "Looking at 1 mail" else "Looking at ${first.size} mails")
        val others = others(); var all = sort(TidyFolder(app.caboose.folders.Folder(name = name, createdAt = clock()), emptyList(), emptyList()), first, others)
        val start = FolderFit.start(all); var back: FolderTold? = null
        if (start != null) {
            val (more, told) = around(name, all, start, others, reach) { maxOf(it.minusDays(7).toString(), reach.since) }
            all = more; back = told
        }
        return offer(name, (if (start == null) all.map { it.copy(place = FolderMail.WAITS, why = FolderFit.UNSURE) } else FolderFit.settle(all, start, others)).filterNot { FolderFit.stray(it, start) }, chat, reach.kept, back)
    }

    /**
     * [all] with the other mails of the matter. The numbers first: they say how far back it goes, and its senders are asked for from the day that
     * [since] makes of its oldest mail. With it, what the folder keeps of that, or null when a later look has to do it.
     */
    private suspend fun around(name: String, all: List<FolderMail>, start: FolderKey, others: List<FolderKey>, reach: Reach = Reach(), since: (java.time.LocalDate) -> String): Pair<List<FolderMail>, FolderTold?> {
        val far = start.numbers.all(FolderFit::far)
        val got = if (start.numbers.isEmpty()) null else numbered(start.numbers, if (far) PER_NUMBER else PER_TERM, reach); val more = if (got == null) all else wider(name, all, start, others, got.mails)
        val oldest = FolderFit.settle(more, start, others).filter { it.fits == "yes" || it.place == FolderMail.IN }.minOfOrNull { it.at } ?: clock()
        val from = since(Instant.ofEpochMilli(oldest).atZone(zone).toLocalDate())
        val wide = start.written.flatMap { ImapSearch.forSender(it, from) }
        return (if (wide.isEmpty()) more else wider(name, more, start, others, search(wide, PER_LOOK, reach).mails)) to
            (if (got != null && far && got.missed.isEmpty()) FolderTold(backTries = BACK_TRIES, backMore = got.more) else null)
    }

    /** The mails of any age with one of [numbers], up to [most] for each. A server also gives those where it is a part of a longer one. */
    private suspend fun numbered(numbers: Collection<String>, most: Int, reach: Reach): Got =
        search(numbers.map { ImapSearch.build(text = it) }, most * numbers.size, reach).let { g -> g.copy(mails = g.mails.filter { m -> numbers.any { FolderFit.has(m, it) } }) }

    /**
     * The [numbered] mails for a folder from before the first search went back to the oldest one. It is the heavy search, so it is asked for once a
     * day at most and not for ever, and when it fails the new mails come all the same. Null when it is done or not its day.
     */
    private suspend fun back(f: Folder, key: FolderKey, today: LocalDate): Got? {
        val far = key.numbers.filter(FolderFit::far); val told = FolderTold.of(f)
        if (f.kind == Folder.HEALTH || far.isEmpty() || told.backTries >= BACK_TRIES || told.backOn == "$today") return null
        writing.withLock { dao.one(f.id)?.let { dao.setTold(f.id, FolderTold.write(FolderTold.of(it).copy(backTries = told.backTries + 1, backOn = "$today"))) } }
        return try { numbered(far, PER_NUMBER, Reach()) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /** [all] with what a search [found] besides. */
    private suspend fun wider(name: String, all: List<FolderMail>, start: FolderKey, others: List<FolderKey>, found: List<FolderMail>): List<FolderMail> {
        val more = same(all + found).drop(all.size)
        return all + asked(TidyFolder(app.caboose.folders.Folder(name = name, createdAt = clock()), all.filter { it.fits == "yes" }.map { it.copy(place = FolderMail.IN) }, emptyList()), more, others) { FolderFit.settle(all + it, start, others) }
    }

    /** The same for a [mail] that the person has before them, or asks about in a [chat]. It is sure to belong, unless the provider says that it is forged. */
    suspend fun from(account: String, mail: Full, chat: List<ChatLine> = emptyList(), progress: suspend (String) -> Unit = {}): Long? {
        val l = accounts().firstOrNull { it.id == account } ?: throw MailToolException("The account of this mail is no longer on this phone.")
        progress("Reading the mail")
        val seed = row(l, if (mail.header.messageId.isBlank()) "inbox" else BOX, mail).copy(fits = "yes")
        val bare = seed.subject.replace(reply, "").trim().take(60).ifBlank { seed.senderName.ifBlank { seed.sender } }
        // A mail whose sender check failed is not shown to the model for this.
        val (name, number) = if (seed.failed) bare to "" else {
            val m = model(); val input = FolderRead.input(bare, listOf(FolderRead.Piece(seed, FolderRead.fresh(seed.text).take(minOf(m.room, START)))), zone)
            (FolderRead.named(m.ask(FolderRead.nameAsk(language), input), seed) ?: FolderRead.named(m.ask(FolderRead.nameAsk(language), input), seed) ?: (bare to "")).let { (n, x) -> n.ifBlank { bare } to x }
        }
        if (seed.failed) return offer(name, listOf(seed.copy(place = FolderMail.WAITS, why = FolderFit.FAILED)), emptyList())
        progress("Looking for mails that belong to it")
        val first = seed.copy(number = number, place = FolderMail.IN, byPerson = true); val others = others()
        val start = FolderKey.of(listOf(first)); val back = Instant.ofEpochMilli(seed.at).atZone(zone).toLocalDate().minusDays(BACK)
        val (all, told) = around(name, listOf(first), start, others) { minOf(back, it.minusDays(7)).toString() }
        // The yes is that of the button on the card, like for every other mail on it.
        return offer(name, FolderFit.settle(all, start, others).filterNot { FolderFit.stray(it, start) }.map { it.copy(byPerson = false) }, chat, back = told)
    }

    /** The same for the matter that a [chat] is about. Null when it is about none, or when nothing was found and the person said nothing about it. */
    suspend fun from(chat: List<ChatLine>, progress: suspend (String) -> Unit = {}): Long? {
        progress("Reading this chat")
        val m = model(); var left = m.room
        val text = chat.asReversed().map { l -> (if (l.mine) "Person: " else "Assistant: ") + l.text.trim().take(CHAT_LINE) }.takeWhile { left -= it.length + 1; left > 0 }.asReversed().joinToString("\n")
        val input = MailText.wrap(MailView("chat", "A chat", "", "", text))
        val (name, words) = FolderRead.matter(m.ask(FolderRead.matterAsk(language), input)) ?: FolderRead.matter(m.ask(FolderRead.matterAsk(language), input)) ?: return null
        return if (name.isBlank()) null else find(name, words, chat, progress)
    }

    /**
     * Where the guided start looks: the mailboxes [boxes], all when null, mails from [since] on, as 2026-09-15. [kept] keeps the folder at
     * once, since the person asked for it, also when nothing was found.
     */
    class Reach(val boxes: Set<String>? = null, val since: String = "", val kept: Boolean = false)

    /** A folder for what the person wrote in one [line], such as "my laptop repair", found with [reach]. The model names it and its search words. */
    suspend fun begin(line: String, reach: Reach, trip: Boolean = false, setup: TripData = TripData(), progress: suspend (String) -> Unit = {}): Long {
        progress("Reading what you wrote")
        val words = line.trim().take(CHAT_LINE)
        val input = MailText.wrap(MailView("line", "The person", "", "", "Person: Keep track of $words"))
        val m = model()
        var raw = m.ask(FolderRead.matterAsk(language), input)
        val (name, terms) = FolderRead.matter(raw) ?: m.ask(FolderRead.matterAsk(language), input).also { raw = it }.let(FolderRead::matter) ?: (words to emptyList())
        val named = name.ifBlank { words }.replaceFirstChar { it.uppercase() }
        val since = clock()
        val id = if (reach.boxes?.isEmpty() == true) empty(named) else find(named, terms.ifEmpty { listOf(words) }, emptyList(), progress, Reach(reach.boxes, reach.since, kept = true)) ?: empty(named)
        // What the person typed is the title. The model's name only stays behind it, for Use Caboose's name.
        dao.one(id)?.takeIf { it.given.isBlank() && it.createdAt >= since }?.let { f -> FolderName.givenFor(words.replaceFirstChar { it.uppercase() }, f).ifEmpty { null }?.let { dao.setGiven(id, it) } }
        kind(id, words, FolderRead.place(raw), trip, setup)
        // A trip is searched over the span of its frame at once, not at the next look.
        if (dao.one(id)?.kind == Folder.TRIP) { progress("Looking around the trip"); look(id) }
        return id
    }

    /** Rules 1 and 2 of [TripKind], from the line: a trip folder keeps the place of its line as a stop. */
    /** [setup]: what the person set on the steps of a new trip, the place of Where to? and the calendar switch. */
    suspend fun kind(id: Long, line: String, said: String, tapped: Boolean, setup: TripData = TripData()) {
        val f = dao.one(id) ?: return
        val data = TripData.of(f.trip)
        val place = TripKind.place(line, said, where)
        val travel = if (place != null && !tapped && f.kind.isEmpty()) travel(line) else null
        val kind = TripKind.of(f.kind, tapped, data.not, line, place, travel, 0, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate())
        if (kind != f.kind) dao.setKind(id, kind)
        if (kind != Folder.TRIP) return
        var next = data.copy(not = false, calendar = data.calendar || setup.calendar)
        val towns = listOfNotNull(place?.let { TripStated(it, source = TripStated.LINE) }) + setup.stops
        for (t in towns) if (next.stops.none { TripFrame.same(it.place, t.place) }) next = next.copy(stops = next.stops + t, seen = (next.seen + t.place).distinct())
        if (next != data) dao.setTrip(id, next.text)
    }

    /** Rule 3 of [TripKind]: a folder with two bookings that hold is a trip from that reading on, unless the person said Not a trip. */
    suspend fun trips(folders: List<Folder>) {
        for (f in folders) {
            if (f.kind.isNotEmpty() || f.state != Folder.KEPT || TripData.of(f.trip).not) continue
            val trip = FolderTrip.of(FolderState(dao.mailsOnce(f.id), dao.entriesOnce(f.id), zone), zone, doubts = false)?.takeUnless { it.ownDays } ?: continue
            // A journey that was over when the old mails came in is not what the folder is about, and as a trip it would close by itself.
            val back = FolderCheck.date(FolderTold.of(f).backOn)
            if (back == null || trip.stops.any { (it.endDay ?: it.day) >= back }) dao.setKind(f.id, Folder.TRIP)
        }
    }

    /**
     * Looks at the kept bills of an earlier version that ask about their sum, see [FolderBill.rechecked], and at those that it made history of, see
     * [billsBack]: a folder without a mailbox reads nothing by itself, so they do not wait for a reading. Nothing is written when
     * there are none. Only the section of a bill that came back is asked, since the papers of a medical one are under the lock.
     */
    suspend fun recheckBills() { val back = dao.turnedAway().filter { billsBack(it) }; recheckSums(); back.forEach { sectionBills(it) } }
    private suspend fun recheckSums() = writing.withLock {
        val l = dao.asking().filter { e -> FolderBill.of(e)?.let(FolderBill::unsaid) == true }
        // Only their own papers, a few at a time.
        for (some in l.chunked(50)) dao.updateEntries(FolderBill.rechecked(some, dao.mailsOf(some.filter { it.source == FolderEntry.MAIL }.map { it.sourceId })))
    }

    /** Not a trip, or This is a trip, from the menu. Gives back the kind and data before, for Undo. */
    suspend fun setTrip(id: Long, on: Boolean): Pair<String, String>? = writing.withLock {
        val f = dao.one(id) ?: return null
        val data = TripData.of(f.trip)
        dao.setKind(id, if (on) Folder.TRIP else "")
        dao.setTrip(id, data.copy(not = !on).text)
        f.kind to f.trip
    }

    /** A kept folder named [name] with nothing in it yet. */
    suspend fun empty(name: String = "New folder"): Long = dao.insert(Folder(name = name.trim().ifBlank { "New folder" }, state = Folder.KEPT, createdAt = clock(), checkedAt = 0L))

    /** The kept health folder, or a new empty one named Your health. When [patient] is non-blank, always creates a new folder for that person. */
    suspend fun health(patient: String = ""): Long {
        val clean = patient.trim()
        if (clean.isEmpty()) {
            val kept = dao.keptOnce().filter { it.kind == Folder.HEALTH }
            return (kept.firstOrNull { it.name == HealthWords.TITLE } ?: kept.firstOrNull())?.id
                ?: dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = clock(), checkedAt = clock(), kind = Folder.HEALTH))
        }
        val t = clock()
        val id = dao.insert(Folder(name = HealthWords.someoneHealth(clean), state = Folder.KEPT, createdAt = t, checkedAt = t, kind = Folder.HEALTH))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "person", label = "patient", value = clean, quote = "Added by you", at = t, fix = FolderEntry.MINE, fixedAt = t, confirmed = true)))
        return id
    }

    /** Your bills, made once: kept, with its recipe and the mailboxes the person turned on (empty by default). */
    suspend fun bills(boxes: Set<String> = emptySet(), since: String = ""): Long = writing.withLock {
        val existing = dao.keptOnce().firstOrNull { it.kind == Folder.BILLS }?.id
        if (existing != null) return@withLock existing
        val told = if (since.isNotBlank()) FolderTold.write(FolderTold(billsSince = since)) else ""
        dao.insert(Folder(name = FolderBill.YOURS, state = Folder.KEPT, createdAt = clock(), checkedAt = clock(), said = Folder.NONE, kind = Folder.BILLS, boxes = boxes.joinToString(","), told = told, recipe = Recipes.text(Recipes.builtin(Folder.BILLS)!!)))
    }

    enum class PutStatus { ADDED, ALREADY, MOVED_FROM_WAITS }
    class AddMailResult(val status: PutStatus, val mail: FolderMail, val oldMail: FolderMail? = null, val threadMails: List<FolderMail> = emptyList())

    /** Puts the [mail] of [account] into the folder [id] by the person's word. False when it was in it already. */
    suspend fun put(id: Long, account: String, mail: Full): Boolean = addMail(id, account, mail).status != PutStatus.ALREADY

    /**
     * Puts the [mail] of [account] into the folder [id] by the person's word, bringing earlier mails in the same thread and moving a
     * waiting mail in. Returns what happened so a receipt can Undo it exactly.
     */
    suspend fun addMail(id: Long, account: String, mail: Full): AddMailResult {
        if (dao.one(id)?.isPeople == true) throw MailToolException(People.ONLY)
        val l = accounts().firstOrNull { it.id == account } ?: throw MailToolException("The account of this mail is no longer on this phone.")
        val box = if (mail.header.messageId.isBlank()) "inbox" else BOX
        val r = row(l, box, mail)
        val refIds = r.refs.split(' ').filter { it.isNotBlank() }.take(10)
        val earlier = if (refIds.isEmpty() || l.trouble != null) emptyList() else withContext(Dispatchers.IO) {
            val open = l.open()
            refIds.flatMap { ref -> runCatching { open.list(BOX, ImapSearch.byId(ref), 1) }.getOrDefault(emptyList()) }
                .map { row(l, BOX, it) }
                .filter { it.at <= r.at && it.messageId != r.messageId }
                .distinctBy { FolderFit.same(it) }
        }
        return writing.withLock {
            val all = dao.mailsOnce(id)
            val same = all.firstOrNull { !it.isPaper && ((it.messageId.isNotEmpty() && it.messageId == r.messageId) || (it.account == r.account && it.uid != 0L && it.uid == r.uid)) }
            // Your bills keeps a mail that it left out without its words, so the mail takes the place of that row.
            val had = same?.takeUnless { it.place == FolderMail.OUT && it.sender.isEmpty() && it.text.isEmpty() }; if (same != null && had == null) dao.dropMails(listOf(same.id))
            if (had?.place == FolderMail.IN) return@withLock AddMailResult(PutStatus.ALREADY, had)
            val now = clock()
            val added = if (had != null) {
                val moved = had.copy(place = FolderMail.IN, why = "", byPerson = true, foundAt = now)
                // If a waiting representative leaves via manual add, promote one grouped sibling so it is never orphaned.
                val promoted = if (!had.isPaper && had.place == FolderMail.WAITS && had.why.isNotEmpty()) {
                    val sender = FolderFit.sender(had.sender)
                    if (sender.isEmpty() || all.any { it.id != had.id && !it.isPaper && it.place == FolderMail.WAITS && it.why == had.why && FolderFit.sender(it.sender) == sender }) null
                    else all.filter { it.id != had.id && !it.isPaper && !it.byPerson && it.place == FolderMail.OUT && it.why == "${FolderFit.GROUPED}${had.why}" && FolderFit.sender(it.sender) == sender }
                        .minWithOrNull(compareBy({ it.at }, { it.id }))
                        ?.copy(place = FolderMail.WAITS, why = had.why)
                } else null
                dao.updateMails(listOfNotNull(moved, promoted))
                AddMailResult(PutStatus.MOVED_FROM_WAITS, moved, oldMail = had)
            } else {
                val existing = all.mapTo(HashSet()) { FolderFit.same(it) }
                val thread = earlier.filter { FolderFit.same(it) !in existing }.map { it.copy(folderId = id, place = FolderMail.IN, byPerson = true, fits = "yes", foundAt = now) }
                val insertedThread = thread.map { it.copy(id = dao.insertMail(it)) }
                val main = r.copy(folderId = id, place = FolderMail.IN, byPerson = true, fits = "yes", foundAt = now)
                val mainId = dao.insertMail(main)
                AddMailResult(PutStatus.ADDED, main.copy(id = mainId), threadMails = insertedThread)
            }
            if (had != null && had.readAt > 0L) settled(id)
            added
        }
    }

    /** Undoes an [addMail] or paper add: restores moved mails, drops newly inserted mails/papers and their entries so they count as never added. */
    suspend fun unadd(id: Long, mailIds: List<Long>, oldMails: List<FolderMail>, entryIds: List<Long>) = writing.withLock {
        val restoredIds = oldMails.map { it.id }.toSet()
        val restoredGroups = oldMails.filter { !it.isPaper && it.place == FolderMail.WAITS && it.why.isNotEmpty() }
            .mapNotNull { m -> FolderFit.sender(m.sender).takeIf { it.isNotEmpty() }?.let { it to m.why } }.toSet()
        // Only shopping folders collapse waiting mails into grouped:, so regular folders keep separate waiting rows intact.
        val demoted = if (restoredGroups.isEmpty() || !isShopping(id)) emptyList() else dao.mailsOnce(id).filter { m ->
            m.id !in restoredIds && !m.isPaper && !m.byPerson && m.place == FolderMail.WAITS && m.why.isNotEmpty() &&
                (FolderFit.sender(m.sender) to m.why) in restoredGroups
        }.map { it.copy(place = FolderMail.OUT, why = "${FolderFit.GROUPED}${it.why}") }
        val toRestore = oldMails + demoted
        if (toRestore.isNotEmpty()) dao.updateMails(toRestore)
        val all = dao.mailsOnce(id)
        val dropMailIds = (mailIds.filter { it !in restoredIds } + all.filter { it.part != 0L && it.part in mailIds && it.part !in restoredIds }.map { it.id }).distinct()
        val dropEntryIds = (entryIds + dao.entriesOnce(id).filter { it.source == FolderEntry.MAIL && it.sourceId in dropMailIds }.map { it.id }).distinct()
        if (dropEntryIds.isNotEmpty()) dao.dropEntries(dropEntryIds)
        if (dropMailIds.isNotEmpty()) dao.dropMails(dropMailIds)
        settled(id)
    }

    /** Keeps what was found as an offer, or gives the folder that the person has for it. */
    private suspend fun offer(name: String, mails: List<FolderMail>, chat: List<ChatLine>, kept: Boolean = false, back: FolderTold? = null): Long? {
        // Asked for twice, it is the one that is there. A card that nobody answered makes way for the newer one.
        val twins = dao.allOnce().filter { it.state != Folder.REMOVED && FolderFit.twin(mails, dao.mailsOnce(it.id)) }
        twins.filter { it.state != Folder.OFFER }.maxWithOrNull(compareBy({ it.state == Folder.KEPT }, { it.createdAt }))?.let { return it.id }
        twins.forEach { dao.drop(it.id) }
        if (mails.isEmpty()) named(name)?.let { return it }
        // The mails are worth a card also when this part fails.
        val told = try { heard(name, chat).entries } catch (e: RhException) { if (mails.isEmpty()) throw e else emptyList() }
        if (mails.isEmpty() && told.isEmpty()) return if (kept) empty(name) else null
        val id = dao.insert(Folder(name = name, state = if (kept) Folder.KEPT else Folder.OFFER, createdAt = clock(), checkedAt = clock(), told = back?.let(FolderTold::write).orEmpty()))
        dao.insertMails(mails.sortedBy { it.at }.map { it.copy(folderId = id) }); dao.insertEntries(told.map { it.copy(folderId = id) })
        return id
    }

    /** What the person says about the matter [name] in their own lines of [chat]. [open] is what they still have to do, [known] the days that the folder already holds. */
    private suspend fun heard(name: String, chat: List<ChatLine>, open: String = "", known: List<java.time.LocalDate> = emptyList()): FolderRead.Told {
        val none = FolderRead.Told(emptyList(), false)
        val mine = chat.filter { it.mine && it.text.any(Char::isLetterOrDigit) }.takeLast(SAID_MOST).ifEmpty { return none }
            .map { FolderMail(id = it.id, account = "", box = "", uid = 0, sender = "", senderName = "The person", subject = "", at = it.at, text = MailText.clean(it.text), own = true) }
        val m = model(); val system = FolderRead.heard(language)
        val told = FolderRead.batches(mine, m.room).fold(none) { all, b ->
            val input = FolderRead.input(name, b, zone) + if (open.isEmpty()) "" else "\n" + MailText.wrap(MailView("open", "The folder", "What the person still has to do", "", open))
            all + (FolderRead.told(m.ask(system, input), b, zone, known) ?: FolderRead.told(m.ask(system, input), b, zone, known) ?: throw RhException("Your server's answer could not be read. Try again."))
        }
        return FolderRead.Told(FolderRead.unasked(told.entries, request), told.unclear)
    }

    /**
     * The person tells the folder something in a chat, with the message [l]. It counts like a correction: from then on a later mail that says
     * otherwise only asks. Gives the entries as they are kept. Null for a folder that takes nothing in.
     */
    suspend fun tell(id: Long, l: ChatLine, known: List<java.time.LocalDate> = emptyList()): FolderRead.Told? {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null
        val open = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).next?.takeIf { it.yours && it.entry?.sure == true }?.words.orEmpty()
        val told = heard(f.shown, listOf(l), open, known)
        if (told.entries.isEmpty()) return told
        val snapEntries = dao.entriesOnce(id); val snapMails = dao.mailsOnce(id)
        val seeds = told.entries.mapIndexed { i, e -> e.copy(id = -(i + 1L)) }
        val asked = askMoved(id, snapEntries + seeds, snapMails)
        var returned = emptyList<FolderEntry>()
        var closed = false
        writing.withLock {
            if (dao.one(id)?.state != Folder.KEPT) { closed = true; return@withLock }
            // A model that calls twice for one message does not note it twice.
            val old = dao.entriesOnce(id).filter { it.said && it.sourceId == l.id }
            fun twin(e: FolderEntry) = old.firstOrNull { it.kind == e.kind && it.label == e.label && it.value == e.value && it.due == e.due && (e.value.isNotEmpty() || it.quote == e.quote) }
            val live = seeds.filter { twin(it) == null }
            val ids = if (live.isEmpty()) emptyList() else dao.insertEntries(live.map { it.copy(id = 0, folderId = id) })
            val remap = live.mapIndexed { i, e -> e.id to ids[i] }.toMap()
            mergeMoved(id, asked.answers, remap)
            if (live.isNotEmpty()) settled(id)
            returned = told.entries.mapNotNull(::twin).distinct() + live.mapIndexed { i, e -> e.copy(id = ids[i], folderId = id) }
        }
        asked.cancel?.let { throw it }
        if (closed) return null
        return FolderRead.Told(returned, told.unclear)
    }

    /** Takes back what [tell] kept, as if it had not been said. */
    suspend fun untell(id: Long, entries: List<Long>) = writing.withLock { dao.dropEntries(dao.entriesOnce(id).filter { it.said && it.id in entries }.map { it.id }); settled(id) }

    /** Reads what [l] says in the context of folder [id] without writing any entry to the database. [known] are the days that the folder already holds. */
    suspend fun tellPreview(id: Long, l: ChatLine, open: String = "", known: List<java.time.LocalDate> = emptyList()): FolderRead.Told {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return FolderRead.Told(emptyList(), false)
        return heard(f.shown, listOf(l), open, known)
    }

    /** The folders that can be asked, the open ones first. */
    suspend fun all(): List<FolderWhole> = dao.allOnce().filter { it.state == Folder.KEPT || it.state == Folder.CLOSED }.sortedWith(compareBy({ it.state == Folder.CLOSED }, { -it.createdAt })).map { whole(it) }
    suspend fun whole(id: Long): FolderWhole? = dao.one(id)?.let { whole(it) }
    private suspend fun whole(f: Folder) = FolderWhole(f, dao.mailsOnce(f.id), dao.entriesOnce(f.id), zone)

    /** [l] with the word of the model on those that nothing else [placed]. */
    private suspend fun asked(f: TidyFolder, l: List<FolderMail>, others: List<FolderKey>, placed: (List<FolderMail>) -> List<FolderMail>): List<FolderMail> {
        val at = placed(l).associateBy { FolderFit.same(it) }
        val (ask, rest) = l.partition { at[FolderFit.same(it)]?.why.let { w -> w == FolderFit.UNSURE || w == FolderFit.TWO } }
        return rest + if (ask.isEmpty()) ask else sort(f, ask, others)
    }

    /** The folder with this very name, for when no search can be made. */
    suspend fun named(name: String): Long? = dao.allOnce().filter { (it.state == Folder.KEPT || it.state == Folder.CLOSED) && (it.shown.equals(name.trim(), true) || it.name.equals(name.trim(), true)) }.maxByOrNull { it.createdAt }?.id

    /** True when the mailbox has not been looked at for [LOOK_MS], or when the person asks for it [now]. Never for a closed folder or without a mailbox. */
    suspend fun due(id: Long, now: Boolean = false) = dao.one(id)?.let { it.state == Folder.KEPT && !it.isPeople && ReadLine.lookRuns(accounts().isNotEmpty()) && (now || clock() - it.checkedAt !in 0 until LOOK_MS || unfinished(it)) } == true

    /** True when Your bills [f] has a mailbox, one of [only] when given, whose span was not looked through to its end and that does not wait for its next try. */
    suspend fun unfinished(f: Folder, only: Set<String>? = null): Boolean {
        if (f.kind != Folder.BILLS || f.state != Folder.KEPT) return false
        val spans = billHeads.spans(f.id).associateBy { it.boxId }; val waits = cursors?.all(f.id).orEmpty().associateBy { it.boxId }; val now = clock()
        return accounts().filter { it.id in f.boxIds() && it.trouble == null && it.store.value.read && (only == null || it.id in only) }
            .any { l -> spans[l.id]?.finished != true && waits[l.id].let { it?.causeOrNull() == null || it.nextAt in 1..now } }
    }
    /** True when the span of every mailbox that is on for Your bills [f] was looked through to its end. */
    suspend fun through(f: Folder): Boolean = billHeads.spans(f.id).filter { it.finished }.map { it.boxId }.containsAll(accounts().map { it.id }.filter { it in f.boxIds() })
    /** How far the look through the span of Your bills is, as so many of about so many. */
    suspend fun far(id: Long): Pair<Int, Int> = BillLook.far(billHeads, id)
    /** The same for each mailbox by itself. */
    suspend fun reach(id: Long): List<BoxReach> = BillLook.reach(billHeads, id)
    /** True while the first look of [f] goes on, see [BillsPage.first]. */
    suspend fun firstLook(f: Folder): Boolean {
        val spans = billHeads.spans(f.id).associateBy { it.boxId }; val waits = cursors?.all(f.id).orEmpty().associateBy { it.boxId }
        return BillsPage.first(accounts().map { it.id }.filter { it in f.boxIds() }.map { b -> ((spans[b]?.doneAt ?: 0L) > 0L) to (waits[b]?.causeOrNull() != null) })
    }

    /**
     * Looks for mails that came since the last look and places them by the rules. What fits is in and gets read next, the rest waits.
     * Gives why a mailbox could not be asked, one sentence for each. [far] hears how far the first look through the span of Your bills is.
     */
    suspend fun look(id: Long, far: (Int, Int) -> Unit = { _, _ -> }): List<String> {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT && !it.isPeople } ?: return emptyList(); val at = clock()
        if (!ReadLine.lookRuns(accounts().isNotEmpty())) return emptyList()
        val today = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        if (f.kind == Folder.BILLS) return BillLook(this, f, at, today, far).run()
        val isHealth = f.kind == Folder.HEALTH
        val healthBoxes = if (isHealth) f.boxIds() else emptySet()
        if (isHealth && healthBoxes.isEmpty()) return emptyList()
        val old = dao.mailsOnce(id); val key = FolderKey.of(old)
        // A search goes by whole days in the time of the mail server.
        val base = if (f.checkedAt > 0L) f.checkedAt else f.createdAt
        val since = if (isHealth && old.none { !it.isPaper }) HealthMail.sinceDate(today).toString()
            else Instant.ofEpochMilli(base).atZone(zone).toLocalDate().minusDays(2).toString()
        val title = f.shown
        val baseTerms = key.numbers.map { ImapSearch.build(text = it, after = since) } + key.written.flatMap { ImapSearch.forSender(it, since) }
        val healthTerms = if (isHealth) HealthMail.searchTerms(title, FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id))).map { ImapSearch.build(text = it, after = since) } else emptyList()
        val trip = if (f.kind == Folder.TRIP) tripSearch(f, old, today) else null
        val tripTerms = trip?.let { t -> t.words.map { ImapSearch.build(text = it, after = t.since(since), before = t.before) } }.orEmpty()
        val words = (baseTerms + healthTerms + tripTerms).distinct()
        val reach = if (isHealth) Reach(boxes = healthBoxes) else Reach()
        val (found, missed) = search(words.ifEmpty { listOf(ImapSearch.build(text = title, after = since)) }, PER_LOOK, reach = reach, folderId = id)
        // What the person put away is known here and stays away.
        val back = back(f, key, today); val got = found + back?.mails.orEmpty()
        val late = back?.mails.orEmpty().map(FolderFit::same).toSet() - found.map(FolderFit::same).toSet()
        val new = same(old + got + answers(old + got, reach)).drop(old.size)
        val two = old.filter { FolderFit.open(it) && (it.why == FolderFit.TWO || it.why == FolderFit.NUMBER) }
        if (new.isNotEmpty() || two.isNotEmpty()) {
            val others = others(id); fun waits(l: List<FolderMail>) = l.filter(FolderFit::open)
            val now = TidyFolder(f, old, dao.entriesOnce(id))
            val came = asked(now, new, others) { FolderFit.settle(waits(old) + it, key, others) }.map { it.copy(folderId = id, foundAt = if (FolderFit.same(it) in late) FolderMail.OLD else at) }
            // An earlier version asked about these without the word of the model. They wait on when it does not answer.
            val word = two.filter { it.fits.isEmpty() }.let { l -> if (l.isEmpty()) l else try { sort(now, l, others) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }.associateBy { it.id }
            writing.withLock {
                if (dao.one(id)?.state != Folder.KEPT) return emptyList()
                // Read anew: the person may have decided something while the model was asked, also in another folder.
                val all = dao.mailsOnce(id); val still = FolderKey.of(all); val before = waits(all).associateBy { it.id }
                val open = before.values.map { m -> word[m.id]?.let { m.copy(fits = it.fits, number = it.number, foundAt = FolderMail.OLD) } ?: m }
                val placed = other(FolderFit.settle(open + came, still, others(id)), trip?.frame, today)
                // One that the model called something else stays known by its id alone, so that the next look does not ask again.
                dao.insertMails(placed.filter { it.id == 0L }.mapNotNull { m -> if (!FolderFit.stray(m, still)) m else if (m.fits == "no") m.copy(sender = "", senderName = "", subject = "", text = "", hosts = "", refs = "", number = "", data = "") else null })
                dao.updateMails(placed.filter { m -> m.id != 0L && m != before[m.id] })
            }
        }
        // What one mailbox could not say is looked for again from the same day.
        if (missed.isEmpty()) {
            // A day that went by since the last look may stand in the sentences as one to come.
            fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            if (f.checkedAt > 0 && FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).passed(day(f.checkedAt), day(at))) writing.withLock { if (dao.one(id)?.said?.isNotEmpty() == true) dao.setSaid(id, "") }
            dao.setChecked(id, at)
            if (trip?.window != null) writing.withLock { dao.one(id)?.let { cur -> TripData.of(cur.trip).let { d -> if (d.searched != trip.window.key) dao.setTrip(id, d.copy(searched = trip.window.key).text) } } }
        }
        if (back != null) writing.withLock { dao.one(id)?.let { cur -> FolderTold.of(cur).let { t -> dao.setTold(id, FolderTold.write(t.copy(backTries = if (back.missed.isEmpty()) BACK_TRIES else t.backTries, backMore = back.more))) } } }
        lookReceipts(id, at)
        return missed
    }

    /**
     * Looks up the branch of each rental of a trip whose mails name the company and the town but no address, once per booking, and keeps what
     * it found on the booking's entry. A later mail with an address stands in its place, see [FolderTrip.of].
     */
    suspend fun branches(id: Long, web: RentalBranch.Web) {
        val f = dao.one(id)?.takeIf { it.kind == Folder.TRIP && it.state == Folder.KEPT } ?: return
        val all = dao.entriesOnce(f.id); val s = FolderState(dao.mailsOnce(f.id), all, zone); val plans = all.associate { it.id to it.plan }
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        for (st in FolderTrip.of(s, zone, least = 1, doubts = false)?.stops.orEmpty().filter { RentalBranch.wanted(it.leg, it.entry) && s.place(it.entry)?.on.isNullOrEmpty() }.distinctBy { it.entry.id }) {
            val p = RentalBranch.find(st.leg.name, RentalBranch.town(st.leg), s.mail(st.entry)?.sender?.let(Mime::domain).orEmpty(), today, web)
            writing.withLock {
                val e = dao.entriesOnce(id).firstOrNull { it.id == st.entry.id && it.kind == Leg.KIND && it.plan == plans[it.id] } ?: return@withLock
                dao.updateEntries(listOf(e.copy(place = TripPlace.text(p))))
            }
        }
    }

    /**
     * Looks through the folder once for what each booking of the next two days lacks: its time, address, number or telephone. After that only
     * when a new mail about it is there. What stands in a mail as the model says is kept with that mail, and all else stays open. A server that
     * does not answer leaves it for the next time.
     */
    suspend fun lookAhead(id: Long) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone); val now = Instant.ofEpochMilli(clock()); var told = FolderTold.of(f).looked
        for (c in Ahead.of(s, zone, looked = told).map { it.card }.filter { !it.closed && !it.cancelled && !it.asks && it.at > now && it.at <= now.plusSeconds(AheadLook.HOURS * 3_600) }) {
            val e = s.given.firstOrNull { it.id == c.entryId } ?: continue; val lacks = AheadLook.lacks(c).ifEmpty { continue }
            val mails = AheadLook.about(c, e, s).sortedBy { it.at }; val newest = mails.maxOfOrNull { it.id } ?: continue
            if ((told[e.id] ?: 0) >= newest) continue
            val m = try { model() } catch (x: CancellationException) { throw x } catch (_: Throwable) { return }
            val found = ArrayList<AheadLook.Found>()
            try {
                for (pieces in FolderRead.batches(mails, m.room - AheadLook.ASK.length)) for (tryNo in 0..1) {
                    found += AheadLook.found(m.ask(AheadLook.ASK, AheadLook.input(c, lacks, pieces, f.shown, zone)), pieces, c, lacks) ?: continue; break
                }
            } catch (x: CancellationException) { throw x } catch (_: Throwable) { return }
            writing.withLock {
                val cur = dao.entriesOnce(id).firstOrNull { it.id == e.id }?.takeIf { it.value == e.value && it.plan == e.plan && !it.mine && !it.gone } ?: return@withLock
                val ids = dao.entriesOnce(id).map { it.id }.toSet(); told = told.filterKeys(ids::contains) + (e.id to newest)
                FolderCare(this).looked(id, told)
                // Two mails that disagree are for the person to say, not for this look.
                val sure = found.groupBy { it.field }.values.mapNotNull { l -> l.first().takeIf { l.all { o -> Leg.plain(o.value) == Leg.plain(l[0].value) } } }
                // An appointment keeps its one entry. A booking takes from another mail as from any that is read.
                val (own, other) = sure.partition { cur.kind != Leg.KIND || it.mail.id == cur.sourceId && cur.source == FolderEntry.MAIL }
                if (own.isNotEmpty()) dao.updateEntries(listOf(AheadLook.with(cur, c, own)))
                val more = other.groupBy { it.mail.id }.values.map { l -> AheadLook.with(cur, c, l).copy(id = 0, source = FolderEntry.MAIL, sourceId = l[0].mail.id, at = l[0].mail.at, quote = l[0].quote, doubt = "", confirmed = false, replacedBy = null) }
                if (more.isNotEmpty()) dao.insertEntries(more)
                if (sure.isNotEmpty()) settled(id)
            }
        }
    }

    /**
     * The added papers of Your bills whose bill was turned into history because its day had passed, by version 0.18.1 or 0.19.0 or in another folder:
     * the whole bill is still kept with that entry, so it is a bill again and no paper is sent a second time. Not one that the person put a word on,
     * nor one that is listed already: these stay history and are not looked at again. The others are matched with the papers that are here, and so
     * is each paper that came after one of them and was matched without it. No model is asked for that.
     */
    private suspend fun billsBack(id: Long): Boolean = cameBack(id).also { if (it) joinBills(id, byModel = false) }
    private suspend fun cameBack(id: Long): Boolean = writing.withLock {
        val entries = dao.entriesOnce(id); val old = entries.mapNotNull { e -> FolderBill.turnedAway(e)?.let { e to it } }.ifEmpty { return@withLock false }
        val mails = dao.mailsOnce(id); val added = mails.filter { it.added && it.place == FolderMail.IN && it.readAt > 0 }.map { it.id }.toSet()
        val word = entries.filter { it.source == FolderEntry.MAIL && (it.fix.isNotEmpty() || it.confirmed) }.map { it.sourceId }.toSet()
        val listed = entries.filter { !it.gone }.mapNotNull { e -> FolderBill.of(e)?.let { e.sourceId to it } }
        val (back, spent) = old.filter { it.first.sourceId in added }.partition { (e, i) -> e.sourceId !in word && listed.none { (from, o) -> from == e.sourceId || BillJoin.listed(i, o) } }
            .let { (a, b) -> a.map { (e, i) -> e.copy(kind = "step", label = FolderBill.PAY, who = "person", due = i.due) } to b.map { it.first.copy(plan = "") } }
        // One of 0.18.1 has its check without the reason.
        val checked = FolderBill.rechecked(back, mails).associateBy { it.id }
        val here = back.map { checked[it.id] ?: it }
        dao.updateEntries(spent + here + rematched(entries, here)); if (here.isNotEmpty()) settled(id)
        here.isNotEmpty()
    }

    /** The papers among [entries] that came after one of the bills [here] and were matched without it, to be matched again. */
    private fun rematched(entries: List<FolderEntry>, here: List<FolderEntry>): List<FolderEntry> {
        val heads = entries.mapNotNull(FolderBill::of).flatMap { listOf(it.into, it.ask) }.toSet()
        return entries.mapNotNull { e -> FolderBill.of(e)?.takeIf { !e.gone && it.join == BillJoin.NEW && it.rule == 0 && e.id !in heads }?.let { e to it.copy(join = "") } }.filter { (e, i) ->
            val before = here.filter { it.at < e.at || it.at == e.at && it.id < e.id }.map { it to FolderBill.of(it)!! }
            before.isNotEmpty() && BillJoin.match(i, BillJoin.groups(before)) != BillJoin.Verdict.None
        }.map { (e, i) -> e.copy(plan = FolderBill.write(i)) }
    }

    /**
     * Asks the server's model once about each open bill of Your bills whose side the person is on and whether its money was taken, and about a
     * paid one that lacks its name, sum or day, see [BillSide]. All that came with the mails and papers [fresh], and of those that an earlier
     * version kept a few at a time. Without an answer a bill waits for the next reading.
     */
    internal suspend fun sideBills(id: Long, fresh: Set<Long>) {
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id).map(BillVendor::free), zone); val mails = state.mails.associateBy { it.id }
        /** The bills whose case is not paid. */
        fun open(s: FolderState): Set<Long> { val open = s.stepCards.map { it.id }.toSet(); return s.groups.filter { it.newest.id in open }.flatMap { g -> g.all.map { it.id } }.toSet() }
        val cases = open(state)
        val want = state.bills.filter { (e, i) -> e.source == FolderEntry.MAIL && e.fix.isEmpty() && !e.confirmed && BillSide.wants(i, mails[e.sourceId]?.text.orEmpty()) && (i.paper in BillPaper.settled || e.id in cases) }.map { it.first }
        val (new, old) = want.partition { it.sourceId in fresh }
        val todo = (new + old.takeLast(OLD_SIDES)).ifEmpty { return }
        val m = try { model() } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val own = accounts().map { it.address }.filter { it.isNotBlank() }
        Held(accounts()).use { held -> for (first in todo) {
            val paper = mails[first.sourceId]?.takeIf { it.text.isNotBlank() } ?: continue
            val mail = if (paper.isPaper) mails[paper.part] else paper
            val head = mail?.let { x -> runCatching { held.of(x.account)?.get(x.box, x.uid) }.getOrNull()?.takeIf { it.header.messageId == x.messageId } }
            val facts = BillSide.Facts(paper.text, own, Instant.ofEpochMilli(paper.at).atZone(zone).toLocalDate(), mail?.sender.orEmpty(), mail?.senderName.orEmpty(),
                BillSide.addresses(head?.to.orEmpty()), BillSide.addresses(head?.parsed?.header("cc").orEmpty()), mail?.subject.orEmpty(), if (paper.isPaper) mail?.text.orEmpty() else "")
            val read = BillSide.parsed(try { m.ask(BillSide.READING, BillSide.input(facts, m.room)) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }, facts) ?: BillSide.Said()
            // Words that do not say it prove nothing, and neither do those that nobody could judge: the person is asked then.
            val unproven = read.says.isNotEmpty() && FolderBill.of(first)?.paper !in BillPaper.settled && BillSide.proof(read.money)?.let { proven(it, read.says) } == false
            // An offer to take the money, if the person likes, is no word that it will be taken.
            val offer = read.money == "will_be_taken" && read.says.isNotEmpty() && BillUnpaid.conditional(paper.text, read.says)
            val said = if (unproven || offer) read.copy(says = "") else read
            writing.withLock {
                // Not when the person said something of it while the model was asked.
                val entries = dao.entriesOnce(id).map(BillVendor::free); val now = entries.firstOrNull { it.id == first.id && !it.gone && it.plan == first.plan && !it.confirmed } ?: return@withLock
                if (dao.one(id)?.state != Folder.KEPT) return
                val kept = FolderBill.of(now) ?: return@withLock; val here = FolderState(dao.mailsOnce(id), entries, zone)
                // Paid by a word of the person that came meanwhile.
                if (kept.paper !in BillPaper.settled && first.id !in open(here)) return@withLock
                // The person said that it is not paid after this paper of it had come.
                val owed = here.groups.first { g -> g.all.any { it.id == now.id } }.all.any { x -> x.info.owed && entries.first { it.id == x.id }.let { it.at > now.at || it.at == now.at && it.id >= now.id } }
                val i = BillSide.filled(kept.copy(marked = kept.marked && !owed), said, facts).copy(looked = true, marked = kept.marked, money = if (offer) "" else said.money).let { if (kept.paper in BillPaper.settled && it.paper !in BillPaper.settled) it.copy(codes = FolderBill.codes(paper)) else it }
                val side = BillSide.side(i, said, facts, BillSide.known(entries))
                if (side == BillSide.Side.SENT) dao.updateEntries(listOf(BillSide.sent(now, i, by = false, lock = now.id in locked(here))) + left(entries, setOf(now.id)))
                else (if (side == BillSide.Side.DOUBT && i.paper !in BillPaper.settled) BillSide.asked(i) else i).let { o -> dao.updateEntries(listOf(now.copy(plan = FolderBill.write(o), words = FolderBill.pay(o), due = o.due))) }
                settled(id)
            }
        } }
    }
    /** The steps of the bills whose papers are under the lock, see [BillCase.medical]. */
    private fun locked(s: FolderState): Set<Long> = BillCases.of(s, zone, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()).filter { it.medical }.flatMap { c -> c.papers.map { it.step } }.toSet()
    /** The bills among [entries] that were matched with one of [gone], which is no bill any more, to be matched again. */
    private fun left(entries: List<FolderEntry>, gone: Set<Long>): List<FolderEntry> = entries.filter { it.id !in gone }.mapNotNull { e -> FolderBill.of(e)?.takeIf { it.into in gone || it.ask in gone }?.let { e.copy(plan = FolderBill.write(FolderBill.unmatched(it))) } }

    /**
     * The person's answer to "Did you send this invoice?" for the entry [entry], also later, from a bill or from an invoice that they sent. The
     * other bills that wait for the same answer get it too, and after a no those that counted as sent by the earlier yes alone. Gives the entries as they were, for Undo with [undo], or an empty list when nothing changed.
     */
    suspend fun sentBill(id: Long, entry: Long, sent: Boolean): List<FolderEntry> {
        val old = writing.withLock {
            if (dao.one(id)?.state != Folder.KEPT) return emptyList()
            val raw = dao.entriesOnce(id); val entries = raw.map(BillVendor::free); val mails = dao.mailsOnce(id).associateBy { it.id }
            fun text(e: FolderEntry) = mails[e.sourceId]?.text.orEmpty()
            fun codes(e: FolderEntry) = mails[e.sourceId]?.let(FolderBill::codes).orEmpty()
            if (entries.none { it.id == entry && !it.gone }) return emptyList()
            val state = FolderState(mails.values.toList(), entries, zone); val lock = if (sent) locked(state) else emptySet(); val own = accounts().map { it.address }.filter { it.isNotBlank() }
            // A reminder of the person is about the same invoice, so a case goes as a whole.
            val case = if (sent) state.groups.firstOrNull { g -> g.all.any { it.id == entry } }?.all?.map { it.id }.orEmpty().toSet() else setOf(entry)
            // The one who wrote the invoice itself is the company of the person, and not a collector whose letter is about it.
            val issuer = entries.filter { it.id in case }.mapNotNull(FolderBill::of).let { l -> l.firstOrNull { it.kind.isEmpty() } ?: l.firstOrNull { it.kind != BillJoin.COLLECTOR } }?.let { BillSections.payeeKey(it.payee) }
            fun told(e: FolderEntry): FolderEntry? {
                val i = FolderBill.of(e)
                if (sent) return i?.let { BillSide.sent(e, it, by = true, lock = e.id in lock, issuer = it.kind != BillJoin.COLLECTOR && BillSections.payeeKey(it.payee) == issuer) }
                return if (i != null) BillSide.pays(e, FolderBill.unmatched(i), text(e), codes(e)) else BillSide.back(e, text(e), codes(e))
            }
            fun untold(e: FolderEntry) = e.copy(plan = FolderBill.write(FolderBill.of(e)!!.copy(side = "")))
            val now = entries.filter { it.id in case }.mapNotNull(::told).ifEmpty { return emptyList() }
            val known = BillSide.known(entries.map { x -> now.firstOrNull { it.id == x.id } ?: x }); val here = entries.first { it.id == entry }.let { BillSide.of(it) ?: FolderBill.of(it) }
            val more = entries.mapNotNull { o ->
                // One that the person did not answer themselves rests on their yes for its company, and the letter of somebody else on that for its invoice.
                if (!sent && o.id !in case) BillSide.of(o)?.takeIf { it.side.isEmpty() || it.side == BillSide.WITH && here != null && BillSide.about(it, here) }?.let { x -> return@mapNotNull if (BillSide.answered(x, known, own) == BillSide.Side.SENT) null else if (BillSide.answered(x, known, own) == BillSide.Side.PAY) BillSide.back(o, text(o), codes(o))?.let(::untold) else BillSide.askedAgain(o) }
                val x = FolderBill.of(o)?.takeIf { o.id !in case && !o.gone && BillSide.asks(it) } ?: return@mapNotNull null
                when (BillSide.answered(x, known, own)) { BillSide.Side.SENT -> BillSide.sent(o, x, by = false, lock = o.id in lock); BillSide.Side.PAY -> untold(BillSide.pays(o, x, text(o), codes(o))); else -> null }
            }
            val changed = now + more; val bills = changed.filter { FolderBill.of(it) != null }
            val rest = (left(entries, changed.filter { BillSide.of(it) != null }.map { it.id }.toSet()) + rematched(entries, bills)).filter { r -> changed.none { it.id == r.id } }.distinctBy { it.id }
            val all = changed + rest; dao.updateEntries(all); settled(id)
            raw.filter { o -> all.any { it.id == o.id } }
        }
        joinBills(id, byModel = false)
        return old
    }

    /**
     * Once after the update that learned to keep a bill without an account: the mails and papers of Your bills that gave no bill are read again.
     * What they gave stays until the new answer is here, see [read], so nothing is lost while the server is away. One that the person put a word
     * on, or whose paper gave the bill, is not touched.
     */
    private suspend fun billsAgain(id: Long) = writing.withLock {
        val f = dao.one(id)?.takeIf { it.kind == Folder.BILLS } ?: return@withLock; val told = FolderTold.of(f)
        if (told.billsAgain) return@withLock
        val mails = dao.mailsOnce(id); val entries = dao.entriesOnce(id); val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val word = entries.filter { it.source == FolderEntry.MAIL && (it.fix.isNotEmpty() || it.confirmed) }.map { it.sourceId }.toSet()
        val bills = entries.filter { it.source == FolderEntry.MAIL && !it.gone && FolderBill.of(it) != null }.map { it.sourceId }.toSet()
        val again = mails.filter { m -> m.place == FolderMail.IN && !m.own && m.id !in word && mails.none { it.part == m.id && (it.id in bills || it.id in word) } && BillMail.mailLine(m, entries, today, mails) == BillMail.NO_BILL }
        dao.updateMails(again.map { it.copy(readAt = 0, why = "") })
        dao.setTold(id, FolderTold.write(told.copy(billsAgain = true)))
    }

    /** What a trip folder's look searches for: the [words] of its frame, over the [window] of its days. [again]: the frame's span is not the one last searched. */
    private class TripLook(val frame: TripFrame?, val window: TripSearch.Window?, val words: List<String>, val again: Boolean) {
        /** The span of the frame is searched from its start once, then only what came since [usual]. */
        fun since(usual: String) = when { window == null -> usual; again -> window.from.toString(); else -> maxOf(usual, window.from.toString()) }
        val before get() = window?.until?.plusDays(1)?.toString().orEmpty()
    }

    private suspend fun tripSearch(f: Folder, mails: List<FolderMail>, today: LocalDate): TripLook {
        val data = TripData.of(f.trip)
        val bookings = FolderTrip.of(FolderState(mails, dao.entriesOnce(f.id), zone), zone, least = 1, doubts = false)?.booked().orEmpty()
        val frame = TripFrame.of(data, bookings, f.shown, emptyList(), today).takeIf { !it.empty }
        val window = TripSearch.window(frame, today)
        return TripLook(frame, window, frame?.let { TripSearch.words(it, bookings) }.orEmpty(), window != null && window.key != data.searched)
    }

    /** A mail that holds a booking at a place on days wholly outside the frame waits under Not sure about, with the question. */
    private fun other(mails: List<FolderMail>, frame: TripFrame?, today: LocalDate): List<FolderMail> {
        if (frame == null) return mails
        return mails.map { m ->
            if (m.byPerson || m.place == FolderMail.OUT || m.data.isBlank()) return@map m
            val ask = Bookings.of(m.data, m.text).firstNotNullOfOrNull { b -> TripSearch.outside(frame, b.leg, b.start, today) }
            if (ask == null) m else m.copy(place = FolderMail.WAITS, why = FolderFit.OTHER + ask)
        }
    }

    /** Moves the mails and papers of [sourceIds] that hold a booking wholly outside the trip's frame to Not sure about. */
    private suspend fun outsideTrip(id: Long, sourceIds: Set<Long>, today: LocalDate) {
        if (sourceIds.isEmpty()) return
        val f = dao.one(id)?.takeIf { it.kind == Folder.TRIP } ?: return
        val mails = dao.mailsOnce(id); val entries = dao.entriesOnce(id)
        val state = FolderState(mails, entries, zone)
        val frame = state.frame(TripData.of(f.trip), f.shown, today) ?: return
        val stops = FolderTrip.of(state, zone, least = 1, doubts = false)?.stops.orEmpty()
        val bySource = stops.filter { it.entry.source == FolderEntry.MAIL && it.entry.sourceId in sourceIds }.groupBy { it.entry.sourceId }
        val changed = mails.mapNotNull { m ->
            if (m.id !in sourceIds || m.place != FolderMail.IN) return@mapNotNull null
            val ask = bySource[m.id].orEmpty().firstNotNullOfOrNull { s -> TripSearch.outside(frame, s.leg, s.start, today) } ?: return@mapNotNull null
            m.copy(place = FolderMail.WAITS, why = FolderFit.OTHER + ask)
        }
        if (changed.isNotEmpty()) { dao.updateMails(changed); settled(id) }
    }

    /** Looks for trip-day receipt mails in the mailbox while a trip runs and for a week after, offering them with one tap. */
    private suspend fun lookReceipts(id: Long, at: Long) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val existingMails = dao.mailsOnce(id)
        val state = FolderState(existingMails, dao.entriesOnce(id), zone)
        val trip = (if (f.kind == Folder.TRIP) FolderTrip.of(state, zone, least = 1, doubts = false) else FolderTrip.of(state, zone, doubts = false)?.takeUnless { it.ownDays }) ?: return
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        // The days of a trip folder are its frame's, also those that no booking holds.
        val win = (if (f.kind == Folder.TRIP) TripSearch.receipts(state.frame(TripData.of(f.trip), f.shown, day), day) else null) ?: FolderExpenses.receiptWindow(trip, day) ?: return
        val told = FolderTold.of(f)
        val queries = FolderExpenses.queryTerms().map { ImapSearch.build(text = it, after = win.first.toString(), before = win.second.plusDays(1).toString()) }
        val (found, _) = runCatching { search(queries, 15, folderId = id) }.getOrNull() ?: return
        val seenIds = existingMails.mapNotNull { it.messageId.ifBlank { null } }.toSet()
        val seenUids = existingMails.filter { it.uid != 0L }.map { "${it.account}:${it.uid}" }.toSet()
        val dismissed = told.notReceipts.toSet()
        val expenses = FolderExpenses.items(state, zone)
        val candidates = ArrayList<ReceiptOffer>()
        for (m in same(found)) {
            val key = FolderExpenses.receiptKey(m)
            val day = Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()
            if (day < win.first || day > win.second) continue
            if (m.messageId !in seenIds && "${m.account}:${m.uid}" !in seenUids &&
                key !in dismissed && m.messageId !in dismissed &&
                !m.own && !m.failed) {
                // Without a decision model nothing is offered: a wrong receipt costs more than a missing one.
                val yes = receipt(FolderRead.RECEIPT, FolderExpenses.receiptAsk(m, trip, win, zone)) ?: continue
                if (!yes) continue
                val amt = app.caboose.scan.Amounts.of(m.text).maxByOrNull { it.value }?.let { "${it.text} ${it.currency ?: "EUR"}" }.orEmpty()
                val offer = ReceiptOffer(m.account, m.box, m.uid, m.messageId, m.subject, m.sender, m.senderName, m.at, amt)
                if (!FolderExpenses.covered(offer, expenses, trip, zone)) candidates += offer
            }
        }
        if (candidates.isEmpty()) return
        writing.withLock {
            val cur = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return@withLock
            val t = FolderTold.of(cur)
            val off = t.notReceipts.toSet()
            val fresh = candidates.filter { it.key !in off && it.messageId !in off }
            if (fresh.isEmpty()) return@withLock
            val merged = (t.receipts + fresh).distinctBy { it.key }.take(12)
            if (merged != t.receipts) dao.setTold(id, FolderTold.write(t.copy(receipts = merged)))
        }
    }

    /** Adds selected trip-day [offers] to the folder and removes them from pending offers. */
    suspend fun acceptReceipts(id: Long, offers: List<ReceiptOffer>) {
        val boxes = accounts().associateBy { it.id }
        for (o in offers) {
            val l = boxes[o.account] ?: continue
            val full = runCatching { l.open().get(o.box, o.uid) }.getOrNull() ?: continue
            addMail(id, l.id, full)
        }
        val acceptedKeys = offers.map { it.key }.toSet()
        writing.withLock {
            dao.one(id)?.let { cur ->
                val t = FolderTold.of(cur)
                dao.setTold(id, FolderTold.write(t.copy(receipts = t.receipts.filterNot { it.key in acceptedKeys })))
            }
        }
    }

    /** Dismisses [offers] so they are not offered again. */
    suspend fun dismissReceipts(id: Long, offers: List<ReceiptOffer>) = writing.withLock {
        val keys = offers.map { it.key }.toSet()
        dao.one(id)?.let { cur ->
            val t = FolderTold.of(cur)
            dao.setTold(id, FolderTold.write(t.copy(
                receipts = t.receipts.filterNot { it.key in keys },
                notReceipts = (t.notReceipts + keys).distinct().takeLast(60),
            )))
        }
    }

    /** The person's health folder was started; its notes are health ones. */
    suspend fun healthStart(id: Long) {
        val f = dao.one(id) ?: return
        if (f.state != Folder.KEPT || f.kind != Folder.HEALTH) return
    }

    /** Keeps a waiting read entry: confirmed, or its fields go into a kept medicine with the same name. */
    suspend fun keepEntry(id: Long, entryId: Long) {
        keepEntries(id, listOf(entryId))
    }

    /** Keeps waiting read entries in one transaction, returning the prior rows for Undo. */
    suspend fun keepEntries(id: Long, entryIds: List<Long>): List<FolderEntry> = writing.withLock {
        if (entryIds.isEmpty()) return@withLock emptyList()
        val all = dao.entriesOnce(id).toMutableList()
        val targetSet = entryIds.toSet()
        val changed = LinkedHashMap<Long, FolderEntry>()
        val updates = LinkedHashMap<Long, FolderEntry>()
        val now = clock()
        for (i in all.indices) {
            val e = all[i]
            if (e.id !in targetSet || e.gone || e.confirmed) continue
            if (e.kind == "medicine") {
                val name = e.value.trim().lowercase()
                val existingIdx = all.indexOfFirst { it.kind == "medicine" && it.id != e.id && !it.gone && it.value.trim().lowercase() == name && it.sure }
                if (existingIdx >= 0) {
                    val existing = all[existingIdx]
                    val ei = HealthOrders.parseInfo(existing); val ni = HealthOrders.parseInfo(e)
                    val eiCourse = ei.course.trim().lowercase()
                    val niCourse = ni.course.trim().lowercase()
                    // Never demote a legacy blank-course repeating medicine or attach short-term duration fields to it.
                    val legacyRepeating = eiCourse.isEmpty() && HealthOrders.repeats(ei)
                    val copyShortDuration = !legacyRepeating && eiCourse != HealthOrders.COURSE_ONGOING && niCourse != HealthOrders.COURSE_ONGOING
                    val copyOngoingQuote = (legacyRepeating || eiCourse == HealthOrders.COURSE_ONGOING) && niCourse == HealthOrders.COURSE_ONGOING
                    val mergedCourse = when {
                        eiCourse.isNotEmpty() -> ei.course
                        legacyRepeating -> if (niCourse == HealthOrders.COURSE_ONGOING) HealthOrders.COURSE_ONGOING else ""
                        else -> ni.course
                    }
                    val merged = ei.copy(
                        per_day = ei.per_day.ifBlank { ni.per_day },
                        as_needed = if (existing.mine) ei.as_needed else ni.as_needed || ei.as_needed,
                        pack = ei.pack.ifBlank { ni.pack },
                        links = (ei.links + ni.links).distinctBy { it.diagnosis to it.by },
                        course = mergedCourse,
                        duration_days = if (copyShortDuration) ei.duration_days.ifBlank { ni.duration_days } else ei.duration_days,
                        end_date = if (copyShortDuration) ei.end_date.ifBlank { ni.end_date } else ei.end_date,
                        duration_quote = if (copyShortDuration || copyOngoingQuote) ei.duration_quote.ifBlank { ni.duration_quote } else ei.duration_quote,
                    )
                    val updated = existing.copy(words = existing.words.ifBlank { e.words }, plan = HealthOrders.encodeInfo(merged))
                    // Marked and not deleted, so that a second reading of its paper knows it and does not bring it back.
                    val consumed = e.copy(fix = FolderEntry.GONE, fixedAt = now, confirmed = false)
                    changed.putIfAbsent(existing.id, existing)
                    changed.putIfAbsent(e.id, e)
                    all[existingIdx] = updated; all[i] = consumed
                    updates[updated.id] = updated; updates[consumed.id] = consumed
                    continue
                }
            }
            val confirmed = e.copy(confirmed = true)
            changed.putIfAbsent(e.id, e)
            all[i] = confirmed
            updates[confirmed.id] = confirmed
        }
        if (updates.isNotEmpty()) {
            dao.updateEntries(updates.values.toList())
            settled(id)
        }
        changed.values.toList()
    }

    /** Skips waiting read entries (marks gone, leaving source papers untouched) and returns prior rows for Undo. */
    suspend fun skipEntries(id: Long, entryIds: List<Long>): List<FolderEntry> = writing.withLock {
        if (entryIds.isEmpty()) return@withLock emptyList()
        val targetSet = entryIds.toSet()
        val old = dao.entriesOnce(id).filter { it.id in targetSet && !it.gone }
        if (old.isEmpty()) return@withLock emptyList()
        val now = clock()
        dao.updateEntries(old.map { it.copy(fix = FolderEntry.GONE, fixedAt = now, confirmed = false) })
        settled(id)
        old
    }

    /** Converts a health entry between diagnosis and finding. Waiting items stay waiting; kept items stick across re-reads. */
    suspend fun convertCategory(id: Long, entryId: Long, toKind: String): FolderEntry? =
        convertCategories(id, listOf(entryId), toKind).firstOrNull()

    /** Converts multiple health entries between diagnosis and finding atomically, returning prior rows for Undo. */
    suspend fun convertCategories(id: Long, entryIds: List<Long>, toKind: String): List<FolderEntry> = writing.withLock {
        if (toKind != "diagnosis" && toKind != "finding") return@withLock emptyList()
        if (entryIds.isEmpty()) return@withLock emptyList()
        val targetSet = entryIds.toSet()
        val olds = dao.entriesOnce(id).filter { it.id in targetSet && !it.gone && it.kind != toKind }
        if (olds.isEmpty()) return@withLock emptyList()
        val now = clock()
        val updated = olds.map { old ->
            val nextPlan = if (toKind == "finding") {
                val d = HealthOrders.parseDiagnosis(old)
                HealthOrders.encodeFinding(FindingInfo(side = d.side, date = d.date, paper_kind = d.paper_kind))
            } else {
                val fn = HealthOrders.parseFinding(old)
                HealthOrders.encodeDiagnosis(DiagnosisInfo(side = fn.side, date = fn.date, paper_kind = fn.paper_kind))
            }
            val keepWaiting = old.doubt == FolderEntry.AWAITS && !old.confirmed && !old.mine
            if (keepWaiting) {
                old.copy(kind = toKind, plan = nextPlan, doubt = FolderEntry.AWAITS, confirmed = false, fix = "", fixedAt = 0L)
            } else {
                old.copy(kind = toKind, plan = nextPlan, fix = FolderEntry.MINE, fixedAt = now)
            }
        }
        dao.updateEntries(updated)
        settled(id)
        olds
    }

    /** Marks a health follow_up or appointment care_step as booked, leaving it out of Today & next. */
    suspend fun markBooked(id: Long, entryId: Long): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId && !it.gone && it.kind == "care_step" } ?: return@withLock null
        val info = HealthOrders.parseCareStep(old)
        val next = old.copy(
            label = "booked",
            confirmed = true,
            fix = FolderEntry.MINE,
            fixedAt = clock(),
            plan = HealthOrders.encodeCareStep(info.copy(kind = "booked")),
        )
        dao.updateEntries(listOf(next))
        settled(id)
        old
    }

    /** Archives or restores a care episode, or marks it kept active. Returns the previous FolderTold for Undo. */
    suspend fun setEpisodeState(id: Long, sourceId: Long, archived: Boolean, keptActive: Boolean = false): FolderTold? = writing.withLock {
        val f = dao.one(id) ?: return@withLock null
        val old = FolderTold.of(f)
        val nextArchived = if (archived) (old.archivedEpisodes + sourceId).distinct() else old.archivedEpisodes - sourceId
        val nextKept = if (keptActive) (old.keptActiveEpisodes + sourceId).distinct() else old.keptActiveEpisodes - sourceId
        dao.setTold(id, FolderTold.write(old.copy(archivedEpisodes = nextArchived, keptActiveEpisodes = nextKept)))
        old
    }

    /** Hides or shows a safety_net entry on the Overview/Episode card. The report itself stays untouched. */
    suspend fun setSafetyNetHidden(id: Long, entryId: Long, hidden: Boolean): FolderTold? = writing.withLock {
        val f = dao.one(id) ?: return@withLock null
        val old = FolderTold.of(f)
        val next = if (hidden) (old.hiddenSafetyNets + entryId).distinct() else old.hiddenSafetyNets - entryId
        dao.setTold(id, FolderTold.write(old.copy(hiddenSafetyNets = next)))
        old
    }

    /** Restores a FolderTold snapshot after an undo. */
    suspend fun restoreTold(id: Long, told: FolderTold) = writing.withLock {
        dao.setTold(id, FolderTold.write(told))
    }

    /** Saves an Explain chat answer as a linked text paper in the health folder, excluded from healthRead extraction. */
    suspend fun saveExplanationPaper(folderId: Long, sourcePaperId: Long, sourcePaperName: String, content: String): Long? = writing.withLock {
        val f = dao.one(folderId)?.takeIf { it.state != Folder.REMOVED } ?: return@withLock null
        val now = clock()
        val cleanName = sourcePaperName.trim().ifBlank { "report" }
        val title = "${HealthWords.EXPLAIN_EXPLANATION_PREFIX} $cleanName"
        val body = if (content.trimStart().startsWith(HealthWords.EXPLAIN_FIRST_LINE)) content.trim() else "${HealthWords.EXPLAIN_FIRST_LINE}\n\n${content.trim()}"
        val linkJson = if (sourcePaperId > 0L) "{\"explains\":$sourcePaperId}" else "{\"explains\":0}"
        val row = FolderPapers.added(folderId, FolderMail.DOC, title, now, body).copy(
            readAt = now,
            filesAt = now,
            title = title,
            data = linkJson,
        )
        val newId = dao.insertMail(row)
        val told = FolderTold.of(f)
        dao.setTold(folderId, FolderTold.write(told.copy(health = (told.health + newId).distinct())))
        newId
    }

    /** Marks a waiting entry as not right: gone, as any entry. */
    suspend fun notRightEntry(id: Long, entryId: Long) = takeOut(id, entryId)

    /** Edits a health entry from its sheet: the person's value wins for good. */
    suspend fun saveHealth(id: Long, e: FolderEntry, plan: String, words: String, value: String, label: String = e.label): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == e.id } ?: return@withLock null
        val now = clock()
        val updated = old.copy(
            label = label, words = words, value = value, plan = plan,
            fix = FolderEntry.MINE, fixedAt = now, was = old.was.ifEmpty { old.value.ifBlank { old.words } }, doubt = "",
            source = if (old.source == FolderEntry.ADDED) FolderEntry.ADDED else old.source,
        )
        dao.updateEntries(listOf(updated)); settled(id)
        old
    }

    /** Edits an unconfirmed review entry without committing it, so keepEntries handles confirmation and duplicate merges. */
    suspend fun editWaitingHealth(id: Long, e: FolderEntry, plan: String): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == e.id && !it.gone } ?: return@withLock null
        if (old.doubt != FolderEntry.AWAITS || old.confirmed || old.mine) return@withLock null
        val updated = old.copy(plan = plan, doubt = FolderEntry.AWAITS, confirmed = false, fix = "", fixedAt = 0L)
        dao.updateEntries(listOf(updated)); settled(id)
        old
    }

    /** Adds a person by hand to the People part. */
    suspend fun addPerson(id: Long, name: String, what: String, phone: String): FolderEntry = addHealth(id, FolderEntry(kind = "person", label = "person", value = name.trim(), words = what.trim(), quote = "Added by you", plan = HealthPeople.encode(HealthPeople.PersonInfo(phone = phone.trim()))))

    /** Sets Your GP, Preferred doctor or Pharmacy on a person row. */
    suspend fun setPersonRole(id: Long, entryId: Long, role: String): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId && it.kind == "person" && !it.gone } ?: return@withLock null
        val info = HealthPeople.parse(old).copy(role = role)
        val next = old.copy(plan = HealthPeople.encode(info), fix = FolderEntry.MINE, fixedAt = clock())
        dao.updateEntries(listOf(next)); settled(id); old
    }

    /** Saves the person's insurance answer in the practice entry, once. */
    suspend fun savePracticeInsurance(id: Long, insurance: String): FolderEntry? = writing.withLock {
        val old = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
        val now = clock()
        if (old != null) {
            val info = HealthOrders.parsePractice(old).copy(insurance = insurance.trim(),
                phone = HealthOrders.parsePractice(old).phone.trim(), app = HealthOrders.parsePractice(old).app)
            val next = old.copy(plan = HealthOrders.encodePractice(info), fix = FolderEntry.MINE, fixedAt = now)
            dao.updateEntries(listOf(next)); settled(id); old
        } else {
            val row = FolderEntry(folderId = id, kind = "person", label = "practice", value = "", words = "", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now,
                fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(PracticeInfo(insurance = insurance.trim())))
            val ins = dao.insertEntries(listOf(row)).single(); settled(id); row.copy(id = ins)
        }
    }

    private suspend fun ensureDoctorLocked(id: Long, all: List<FolderEntry>, info: DoctorFind.CandidateInfo, fallbackName: String = ""): FolderEntry? {
        val name = info.name.trim().ifBlank { fallbackName.trim() }
        if (name.isEmpty() || all.any { it.kind == "person" && it.label != "practice" && it.label != "patient" && it.label != "referral" && it.value.trim().equals(name, true) && !it.gone }) return null
        val what = listOf(info.kind, info.practice, info.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        val place = listOf(info.practice, info.address).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        val now = clock()
        val person = FolderEntry(folderId = id, kind = "person", label = "doctor", value = name, words = what, quote = "Added by you",
            source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true,
            plan = HealthPeople.encode(HealthPeople.PersonInfo(place = place)))
        val ins = dao.insertEntries(listOf(person)).single()
        return person.copy(id = ins)
    }

    /** Keeps one candidate card as a person in People, and keeps the card from going after 30 days. */
    suspend fun keepCandidate(id: Long, entryId: Long): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId && it.kind == "candidate" && !it.gone } ?: return@withLock null
        val info = DoctorFind.decodeCandidate(old.plan)
        val all = dao.entriesOnce(id)
        ensureDoctorLocked(id, all, info, old.value)
        val next = old.copy(fix = FolderEntry.MINE, fixedAt = clock())
        dao.updateEntries(listOf(next)); settled(id); old
    }

    /** Keeps a doctor found in a chat in People, once. */
    suspend fun keepDoctor(id: Long, info: DoctorFind.CandidateInfo): FolderEntry? = writing.withLock {
        val all = dao.entriesOnce(id)
        val person = ensureDoctorLocked(id, all, info)
        settled(id)
        person
    }

    /** The own doctor My doctor would take the place of: Your practice for a family doctor, else the doctor with that role. */
    suspend fun ownOfKind(id: Long, kind: String): FolderEntry? {
        val all = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id))
        if (kind == "gp") all.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone && it.value.isNotBlank() }?.let { return it }
        return all.firstOrNull { HealthPeople.isOwnDoctor(it) && HealthPeople.parse(it).role == kind }
    }

    /** What an undo of an own-doctor change needs: the entries as they were, and the ids it added. */
    data class Was(val entries: List<FolderEntry>, val added: List<Long>, /** The private notes that changed or went, and the new ones. */ val notes: List<PrivateNote> = emptyList(), val newNotes: List<Long> = emptyList())

    /** Puts back what [w] took: the entries as they were, without what was added. */
    suspend fun undoWas(id: Long, w: Was) = writing.withLock { dao.updateEntries(w.entries); if (w.added.isNotEmpty()) dao.dropEntries(w.added); settled(id) }

    /**
     * My doctor on a found doctor: it leaves the found list and becomes Your practice (a family doctor, when none is set or [replace]),
     * or one of Your doctors of the searched kind. [replace] takes the place of [ownOfKind]; false keeps both.
     */
    suspend fun myDoctor(id: Long, entryId: Long, replace: Boolean): Was? = writing.withLock {
        val all = dao.entriesOnce(id)
        val cand = all.firstOrNull { it.id == entryId && it.kind == "candidate" && !it.gone } ?: return@withLock null
        val info = DoctorFind.decodeCandidate(cand.plan)
        val kind = info.searched.ifBlank { HealthWords.kindKey(info.kind) }.ifBlank { "doctor" }
        val name = info.name.trim().ifBlank { info.practice.trim() }.ifBlank { cand.value.trim() }
        val phone = DoctorFind.phone(info); val site = DoctorFind.site(info); val address = info.address.trim()
        val now = clock()
        val old = ArrayList<FolderEntry>(); val added = ArrayList<Long>()
        old += cand
        dao.updateEntries(listOf(cand.copy(fix = FolderEntry.GONE, fixedAt = now, confirmed = false)))
        val practice = FolderPapers.counted(dao.mailsOnce(id), all).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
        if (kind == "gp" && (practice == null || practice.value.isBlank() || replace)) {
            val pname = info.practice.trim().ifBlank { name }
            val under = if (info.practice.isNotBlank() && info.name.isNotBlank()) info.name.trim() else ""
            if (practice != null) {
                val pi = HealthOrders.parsePractice(practice)
                old += practice
                dao.updateEntries(listOf(practice.copy(value = pname, words = under, was = practice.value, fix = FolderEntry.MINE, fixedAt = now,
                    plan = HealthOrders.encodePractice(PracticeInfo(phone = phone, address = address, site = site, insurance = pi.insurance)))))
            } else {
                val row = FolderEntry(folderId = id, kind = "person", label = "practice", words = under, value = pname, quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now,
                    fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(PracticeInfo(phone = phone, address = address, site = site)))
                added += dao.insertEntries(listOf(row)).single()
            }
            settled(id); return@withLock Was(old, added)
        }
        if (replace) {
            all.firstOrNull { HealthPeople.isOwnDoctor(it) && HealthPeople.parse(it).role == kind }?.let { o ->
                old += o
                dao.updateEntries(listOf(o.copy(plan = HealthPeople.encode(HealthPeople.parse(o).copy(role = "")), fix = FolderEntry.MINE, fixedAt = now)))
            }
        }
        val words = info.practice.trim().takeIf { it.isNotEmpty() && !it.equals(name, true) }.orEmpty()
        val person = HealthPeople.PersonInfo(role = kind, phone = phone, address = address, site = site)
        val same = all.firstOrNull { HealthPeople.isPersonRow(it) && it.label != "referral" && it.value.trim().equals(name, true) }
        if (same != null) {
            old += same
            dao.updateEntries(listOf(same.copy(words = same.words.ifBlank { words }, plan = HealthPeople.encode(HealthPeople.parse(same).copy(role = kind, phone = phone, address = address, site = site)), fix = FolderEntry.MINE, fixedAt = now)))
        } else {
            val row = FolderEntry(folderId = id, kind = "person", label = "doctor", value = name, words = words, quote = "Added by you",
                source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true, plan = HealthPeople.encode(person))
            added += dao.insertEntries(listOf(row)).single()
        }
        settled(id); Was(old, added)
    }

    /** My doctor on a doctor found in a chat: the same as on a found row of the folder, keeping both when one of that kind is set. */
    suspend fun myDoctorFromChat(id: Long, info: DoctorFind.CandidateInfo): Was? {
        val c = addCandidate(id, info)
        return myDoctor(id, c.id, replace = false)?.let { it.copy(added = it.added + c.id) }
    }

    /** Adds one of Your doctors by hand or by words in a chat, or saves the one [entryId] names. [source] is [FolderEntry.ADDED] or [FolderEntry.SAID]. */
    suspend fun saveDoctor(id: Long, entryId: Long?, kind: String, name: String, words: String, address: String, phone: String, site: String, source: String = FolderEntry.ADDED): Was = writing.withLock {
        val now = clock()
        val role = HealthWords.kindKey(kind).ifBlank { "doctor" }
        val old = entryId?.let { e -> dao.entriesOnce(id).firstOrNull { it.id == e && !it.gone } }
        val info = (old?.let { HealthPeople.parse(it) } ?: HealthPeople.PersonInfo()).copy(role = role, phone = phone.trim(), address = address.trim(), site = site.trim())
        if (old != null) {
            dao.updateEntries(listOf(old.copy(value = name.trim(), words = words.trim(), plan = HealthPeople.encode(info), fix = FolderEntry.MINE, fixedAt = now, was = old.was.ifEmpty { old.value })))
            settled(id); return@withLock Was(listOf(old), emptyList())
        }
        val row = FolderEntry(folderId = id, kind = "person", label = "doctor", value = name.trim(), words = words.trim(), quote = if (source == FolderEntry.SAID) "Said in a chat" else "Added by you",
            source = source, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true, plan = HealthPeople.encode(info))
        val ins = dao.insertEntries(listOf(row)).single()
        settled(id); Was(emptyList(), listOf(ins))
    }

    /** The fields of one doctor read from pasted text. Each value is one the text has, word for word; the kind is the server's reading. */
    suspend fun pasteDoctor(text: String): HealthPeople.Pasted {
        val t = text.trim().take(6_000)
        if (t.isEmpty()) return HealthPeople.Pasted()
        val m = model()
        return HealthPeople.pasted(t, m.ask(HealthPeople.PASTE_SYSTEM, t))
    }

    private suspend fun bookLocked(id: Long, info: DoctorFind.CandidateInfo, value: String, candidate: FolderEntry?): FolderEntry {
        val all = dao.entriesOnce(id)
        ensureDoctorLocked(id, all, info, candidate?.value.orEmpty())
        val now = clock()
        val name = info.name.trim().ifBlank { candidate?.value?.trim().orEmpty() }
        val words = HealthWords.appointmentWith(name)
        val existing = all.firstOrNull { it.kind == "appointment" && !it.gone && it.label == "doctor" && it.words == words }
        val appt = if (existing != null) {
            existing.copy(value = value.trim(), words = words, fix = FolderEntry.MINE, fixedAt = now)
        } else {
            FolderEntry(folderId = id, kind = "appointment", label = "doctor", words = words, value = value.trim(), quote = "Added by you",
                source = FolderEntry.ADDED, sourceId = 0, at = now, confirmed = true, fix = FolderEntry.MINE, fixedAt = now)
        }
        if (candidate != null) dao.updateEntries(listOf(candidate.copy(fix = FolderEntry.MINE, fixedAt = now)))
        if (existing != null) {
            dao.updateEntries(listOf(appt)); settled(id); return appt
        }
        val ins = dao.insertEntries(listOf(appt)).single()
        settled(id)
        return appt.copy(id = ins)
    }

    /** I booked on a candidate card: adds the appointment and the doctor in People, once each. */
    suspend fun bookCandidate(id: Long, entryId: Long, value: String): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId && it.kind == "candidate" && !it.gone } ?: return@withLock null
        bookLocked(id, DoctorFind.decodeCandidate(old.plan), value, old)
    }

    /** I booked on a card in a chat: adds the appointment and the doctor in People, once each. */
    suspend fun bookDoctor(id: Long, info: DoctorFind.CandidateInfo, value: String): FolderEntry = writing.withLock {
        bookLocked(id, info, value, null)
    }

    /** Adds a candidate card as a read row that goes after 30 days unless kept. */
    suspend fun addCandidate(id: Long, info: DoctorFind.CandidateInfo, now: Long = clock()): FolderEntry = writing.withLock {
        val row = FolderEntry(folderId = id, kind = "candidate", value = info.name.trim(), words = listOf(info.kind, info.practice, info.address).filter { it.isNotBlank() }.joinToString(", "),
            quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, confirmed = true, plan = DoctorFind.encodeCandidate(info))
        val ins = dao.insertEntries(listOf(row)).single(); settled(id); row.copy(id = ins)
    }

    /** Candidate cards older than 30 days go, unless kept. */
    suspend fun sweepCandidates(id: Long, now: Long = clock()) = writing.withLock {
        val gone = dao.entriesOnce(id).filter { it.kind == "candidate" && !it.gone && DoctorFind.expired(it.at, now, it.mine) }.map { it.id }
        if (gone.isNotEmpty()) { dao.dropEntries(gone); settled(id) }
    }

    /** Adds a typed health entry (a medicine or the practice) as the person's own. */
    suspend fun addHealth(id: Long, e: FolderEntry): FolderEntry = writing.withLock {
        val row = e.copy(folderId = id, source = FolderEntry.ADDED, sourceId = 0, at = if (e.at > 0) e.at else clock(), doubt = "", confirmed = false, fix = FolderEntry.MINE, fixedAt = clock())
        val inserted = dao.insertEntries(listOf(row)).single()
        settled(id)
        row.copy(id = inserted)
    }

    /** Sets the practice entry: replaces the one kept, or adds it. */
    suspend fun savePractice(id: Long, name: String, phone: String): FolderEntry? = writing.withLock {
        val old = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
        val now = clock(); val plan = HealthOrders.encodePractice(PracticeInfo(phone.trim()))
        if (old != null) {
            val e = old.copy(words = "", value = name.trim(), plan = plan, fix = FolderEntry.MINE, fixedAt = now, was = old.value)
            dao.updateEntries(listOf(e)); settled(id); old
        } else {
            val row = FolderEntry(folderId = id, kind = "person", label = "practice", words = "", value = name.trim(), quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = plan)
            val ins = dao.insertEntries(listOf(row)).single(); settled(id); row.copy(id = ins)
        }
    }

    /** Marks a medicine ordered, collect stage, or collected, order stage. Gives the entry as it was for Undo. */
    suspend fun medicineOrdered(id: Long, entryId: Long, on: LocalDate = java.time.Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId } ?: return@withLock null
        val info = HealthOrders.parseInfo(old)
        val next = old.copy(plan = HealthOrders.encodeInfo(HealthOrders.ordered(info, on)), fix = if (old.mine || old.source == FolderEntry.ADDED) FolderEntry.MINE else old.fix)
        dao.updateEntries(listOf(next)); settled(id); old
    }

    suspend fun medicineCollected(id: Long, entryId: Long, on: LocalDate = java.time.Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entryId } ?: return@withLock null
        val info = HealthOrders.parseInfo(old)
        val next = old.copy(plan = HealthOrders.encodeInfo(HealthOrders.collected(info, on)))
        dao.updateEntries(listOf(next)); settled(id); old
    }

    /** Changes a diagnosis's chronic mark: person or none. */
    suspend fun chronicDiagnosis(id: Long, entryIds: List<Long>, on: Boolean) = writing.withLock {
        val l = dao.entriesOnce(id).filter { it.id in entryIds }.map { e ->
            val i = HealthOrders.parseDiagnosis(e)
            e.copy(plan = HealthOrders.encodeDiagnosis(i.copy(chronic = if (on) "person" else "", chronic_quote = if (on) i.chronic_quote else "")))
        }
        if (l.isNotEmpty()) { dao.updateEntries(l); settled(id) }
    }

    /** Links a medicine to a diagnosis by the person's word today. */
    suspend fun linkMedicine(id: Long, entryId: Long, diagnosisId: Long, on: LocalDate) = writing.withLock {
        val e = dao.entriesOnce(id).firstOrNull { it.id == entryId } ?: return@withLock
        val info = HealthOrders.parseInfo(e)
        val link = MedLink(diagnosisId, "person", on.toString())
        val next = e.copy(plan = HealthOrders.encodeInfo(info.copy(links = (info.links.filterNot { it.diagnosis == diagnosisId } + link))))
        dao.updateEntries(listOf(next)); settled(id)
    }

    suspend fun restoreEntry(id: Long, old: FolderEntry) = writing.withLock { dao.updateEntries(listOf(old)); settled(id) }

    /** The person's yes to the card. [ticked] are the mails that belong, and [without] is what they said and do not want in it. */
    suspend fun keep(id: Long, ticked: Set<Long>, without: Set<Long> = emptySet()) {
        if (dao.one(id)?.state != Folder.OFFER) return
        dao.dropEntries(without.toList())
        dao.updateMails(dao.mailsOnce(id).map { m ->
            when { m.id in ticked -> m.copy(place = FolderMail.IN, why = "", byPerson = true); m.place == FolderMail.IN -> m.copy(place = FolderMail.OUT, byPerson = true); else -> m }
        })
        dao.setState(id, Folder.KEPT)
        writing.withLock { settled(id) }
    }

    /**
     * The person's word on a mail. The rest of its thread, and for a yes the mails of its sender, follow by the rules. A mail that was in the
     * folder goes by itself when other mails of the thread stay. Gives the mails as they were, for [undo].
     */
    suspend fun decide(id: Long, mail: Long, belongs: Boolean): List<FolderMail> = decide(id, setOf(mail), belongs)

    /** The same for several [mails] at once, such as a whole conversation, with one look at the page after it. */
    suspend fun decide(id: Long, mails: Set<Long>, belongs: Boolean): List<FolderMail> = writing.withLock {
        val all = dao.mailsOnce(id); val picked = all.filter { it.id in mails }; if (picked.isEmpty()) return emptyList()
        val thread = picked.flatMap { FolderFit.ids(it) }.toSet() - FolderKey.of(all.filter { it.id !in mails }).ids
        val grouped = picked.filter { it.place == FolderMail.WAITS && it.why.isNotEmpty() }.mapNotNull { m ->
            FolderFit.sender(m.sender).takeIf { it.isNotEmpty() }?.let { it to "${FolderFit.GROUPED}${m.why}" }
        }.toSet()
        val now = all.map { when {
            it.id in mails || !it.byPerson && it.place == FolderMail.OUT && (FolderFit.sender(it.sender) to it.why) in grouped ->
                it.copy(place = if (belongs) FolderMail.IN else FolderMail.OUT, why = "", byPerson = true)
            !belongs && it.place == FolderMail.WAITS && FolderFit.ids(it).any(thread::contains) -> it.copy(place = FolderMail.OUT, byPerson = true)
            else -> it
        } }
        val hand = FolderPapers.handOff(now)
        val (waits, rest) = hand.rows.partition { it.place == FolderMail.WAITS }
        val key = FolderKey.of(rest)
        val placed = if (belongs && !isShopping(id)) FolderFit.settle(waits, key, others(id)) else waits
        val moved = (rest + placed).filter { n -> all.first { it.id == n.id } != n }
        dao.updateMails(moved)
        handTold(id, hand.handed)
        if (!belongs && FolderState(all, dao.entriesOnce(id), zone).trip != null) {
            val t = FolderTold.of(dao.one(id) ?: return@withLock moved.map { n -> all.first { it.id == n.id } })
            val keys = picked.flatMap { m -> listOfNotNull(FolderExpenses.receiptKey(m), m.messageId.takeIf { it.isNotEmpty() }) }
            dao.setTold(id, FolderTold.write(t.copy(notReceipts = (t.notReceipts + keys).distinct().takeLast(60))))
        }
        // A mail that only waited gave the page nothing that would have to go.
        if (picked.any { it.place == FolderMail.IN } || gather(id)) settled(id)
        moved.map { n -> all.first { it.id == n.id } }
    }

    /** What a paper says, which the person put into the folder. */
    suspend fun add(id: Long, l: List<FolderEntry>) {
        if (dao.one(id)?.isPeople == true) return
        val snapEntries = dao.entriesOnce(id); val snapMails = dao.mailsOnce(id)
        val seeds = l.mapIndexed { i, e -> e.copy(id = -(i + 1L)) }
        val asked = askMoved(id, snapEntries + seeds, snapMails)
        writing.withLock {
            if (dao.one(id) == null) return@withLock
            val ids = if (l.isEmpty()) emptyList() else dao.insertEntries(l)
            val remap = seeds.mapIndexed { i, e -> e.id to ids[i] }.toMap()
            mergeMoved(id, asked.answers, remap)
            settled(id)
        }
        asked.cancel?.let { throw it }
    }

    /** Adds an entry typed directly by the person on the folder page, with source [FolderEntry.ADDED] and no model. */
    suspend fun addTyped(id: Long, e: FolderEntry): FolderEntry = writing.withLock {
        val row = e.copy(folderId = id, source = FolderEntry.ADDED, sourceId = 0, at = if (e.at > 0L) e.at else clock(), doubt = "", confirmed = false, fix = FolderEntry.MINE, fixedAt = clock())
        val insertedId = dao.insertEntries(listOf(row)).single()
        settled(id)
        row.copy(id = insertedId)
    }

    /** Puts the planned stops of [marks], by the id of the entry, on another time or in another order. Gives them as they were. */
    suspend fun plan(id: Long, marks: Map<Long, StopMark>): List<FolderEntry> = writing.withLock {
        val old = dao.entriesOnce(id).filter { it.id in marks && StopMark.of(it) != null }
        dao.updateEntries(old.map { it.copy(plan = marks.getValue(it.id).text, fixedAt = clock()) })
        old
    }

    /** Puts the stops [new] of a plan on [day] in place of those of an earlier one, and gives the person's own stops their [times]. */
    suspend fun usePlan(id: Long, day: String, new: List<FolderEntry>, times: Map<Long, String>): Was = writing.withLock {
        val mine = dao.entriesOnce(id).filter { !it.gone }.mapNotNull { e -> StopMark.of(e)?.takeIf { it.on == day }?.let { e to it } }; val now = clock()
        val changed = mine.mapNotNull { (e, m) -> if (e.id in times) e to e.copy(plan = m.copy(about = times.getValue(e.id), turn = null).text, fixedAt = now) else if (m.made) e to e.copy(fix = FolderEntry.GONE, fixedAt = now) else null }
        dao.updateEntries(changed.map { it.second })
        val added = if (new.isEmpty()) emptyList() else dao.insertEntries(new.map { it.copy(folderId = id, source = FolderEntry.ADDED, sourceId = 0, fix = FolderEntry.MINE, fixedAt = now) })
        settled(id); Was(changed.map { it.first }, added)
    }
    /** Takes the stops of the plan off [day]. What the person put there stays. Gives them as they were. */
    suspend fun clearPlan(id: Long, day: String): List<FolderEntry> = writing.withLock {
        val old = dao.entriesOnce(id).filter { e -> !e.gone && StopMark.of(e)?.let { it.on == day && it.made } == true }
        dao.updateEntries(old.map { it.copy(fix = FolderEntry.GONE, fixedAt = clock()) }); settled(id); old
    }

    /** Notes [words] as what a plan of this trip goes by, in place of what the person said before in the words [old]. */
    suspend fun goesBy(id: Long, words: String, old: String) = writing.withLock {
        val now = clock(); dao.updateEntries(dao.entriesOnce(id).filter { it.said && it.current && it.kind == "event" && it.words == old }.map { it.copy(fix = FolderEntry.GONE, fixedAt = now) })
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", words = words, quote = words, source = FolderEntry.SAID, sourceId = -now, at = now))); settled(id)
    }

    /** Undoes a typed entry add by removing that entry. */
    suspend fun dropTyped(id: Long, entryIds: List<Long>) = writing.withLock {
        if (entryIds.isNotEmpty()) { dao.dropEntries(entryIds); settled(id) }
    }

    /** [done] is all that the card of the letter [source] says is done now. What it said before and says no more is taken back. */
    suspend fun letter(id: Long, source: Long, done: List<FolderEntry>) = writing.withLock {
        val old = dao.entriesOnce(id).filter { it.source == FolderEntry.LETTER && it.sourceId == source && it.label == FolderEntry.DONE }
        fun twin(a: FolderEntry, b: FolderEntry) = a.words == b.words && a.quote == b.quote
        val gone = old.filter { o -> done.none { twin(it, o) } }; val new = done.filter { d -> old.none { twin(it, d) } }
        if (gone.isEmpty() && new.isEmpty() || dao.one(id) == null) return@withLock
        dao.dropEntries(gone.map { it.id }); dao.insertEntries(new); settled(id)
    }

    /** The person gives the folder [name], or [null] for Caboose's own name. Gives what `given` was, for Undo. The app's `name` is never touched. */
    suspend fun rename(id: Long, name: String?): String? = writing.withLock {
        val f = dao.one(id) ?: return@withLock null
        val old = f.given
        val given = name?.let { FolderName.givenFor(it, f) }.orEmpty()
        if (old != given) dao.setGiven(id, given)
        old
    }

    /** Undo of [rename]: puts back what `given` was. */
    suspend fun restoreGiven(id: Long, given: String) = writing.withLock { dao.setGiven(id, given) }

    /** Puts back mails and entries as they were before the person's last word. */
    suspend fun undo(id: Long, mails: List<FolderMail> = emptyList(), entries: List<FolderEntry> = emptyList()) {
        // What came once more of a bill that is one again is matched with it.
        val bills = entries.map { it.id }.toSet().let { ids -> dao.entriesOnce(id).any { it.id in ids && wasNoBill(it) } }
        writing.withLock { putBack(id, mails, entries) }
        if (bills) joinBills(id, byModel = false)
    }
    private suspend fun putBack(id: Long, mails: List<FolderMail>, entries: List<FolderEntry>) {
        val cur = dao.entriesOnce(id).associateBy { it.id }
        val changed = entries.mapNotNull { e -> cur[e.id] }.filter { old -> entries.any { e -> e.id == old.id && (e.words != old.words || e.value != old.value || e.kind != old.kind) } }.map { it.id }.toSet() +
            entries.filter { it.id !in cur }.map { it.id }.toSet()
        if (changed.isNotEmpty()) dropMoved(id, changed)
        val back = FolderPapers.putBack(dao.mailsOnce(id), mails)
        dao.updateMails(back.rows); handTold(id, back.handed); dao.updateEntries(entries); settled(id)
    }

    /** The person says what is right, as [e] with other words, value, day or turn. No later reading changes it. Gives the entry as it was. */
    suspend fun correct(id: Long, e: FolderEntry): List<FolderEntry> = fix(id, e.id) { old ->
        e.copy(folderId = old.folderId, kind = old.kind, quote = old.quote, source = old.source, sourceId = old.sourceId, at = old.at, doubt = old.doubt, confirmed = false, fix = FolderEntry.MINE, fixedAt = clock(), was = old.was.ifEmpty { old.value.ifEmpty { old.words } })
    }

    /** The person writes the time that the booking [entry] left open. All else that is known of it stays. Gives the entry as it was. */
    suspend fun writeTime(id: Long, entry: Long, time: LocalTime): List<FolderEntry> {
        val e = dao.entriesOnce(id).firstOrNull { it.id == entry && it.kind == Leg.KIND && FolderCheck.date(it.value) != null && FolderCheck.time(it.value) == null } ?: return emptyList()
        return correct(id, e.copy(value = "${e.value.take(10)}T$time"))
    }

    /** The person picks [c] for the booking [entry], see [BookingCompare.card]. Gives the entries as they were. */
    suspend fun choose(id: Long, entry: Long, c: BookingCompare.Choice): List<FolderEntry> =
        if (c.part.isNotEmpty()) rental(id, entry, c.part) else (listOfNotNull(c.entry) + c.also).flatMap { correct(id, it) }

    /** The person says what a rental without a return is: [Leg.END] of another one or a car of its [Leg.OWN]. Gives the entry as it was. */
    suspend fun rental(id: Long, entry: Long, part: String): List<FolderEntry> = fix(id, entry) { e -> Leg.of(e)?.let { e.copy(plan = it.copy(part = part).text, confirmed = true) } ?: e }

    /** The person says that this is not so. */
    suspend fun takeOut(id: Long, entry: Long): List<FolderEntry> = fix(id, entry, parts = true) { it.copy(fix = FolderEntry.GONE, fixedAt = clock(), confirmed = false) }

    /** Writes [to] of [entry], and with [parts] of the other parts of its rental, see [FolderState.parts]. Gives them as they were, [entry] first. */
    private suspend fun fix(id: Long, entry: Long, parts: Boolean = false, to: (FolderEntry) -> FolderEntry): List<FolderEntry> = writing.withLock {
        // Your people is written by [PeopleWork] alone, which takes out all that is about a person with them.
        if (dao.one(id)?.isPeople != false) return@withLock emptyList()
        val all = dao.entriesOnce(id); val old = all.firstOrNull { it.id == entry } ?: return@withLock emptyList()
        val updated = to(old)
        if (updated.words != old.words || updated.value != old.value || updated.kind != old.kind) dropMoved(id, setOf(entry))
        val more = if (parts && old.kind == Leg.KIND) FolderState(dao.mailsOnce(id), all, zone).parts(old).let { p -> all.filter { it.id in p && it.id != entry } } else emptyList()
        dao.updateEntries(listOf(updated) + more.map(to)); settled(id)
        listOf(old) + more
    }

    /** Reads the mails of the folder that were not read yet, oldest first, and writes the sentences anew when something changed. [progress] gets how many of how many are done. */
    suspend fun read(id: Long, first: Map<Long, app.caboose.shop.FirstReading> = emptyMap(), progress: suspend (Int, Int) -> Unit = { _, _ -> }) {
        if (dao.one(id)?.takeIf { !it.isPeople }?.state != Folder.KEPT) return
        // Asked before anything is read, so that what is read now is not taken for old.
        val before = numbersBefore()
        // A mail still marked as being read took the app down with it. It is not read again, so the reading goes on past it.
        writing.withLock { dao.mailsOnce(id).filter { it.why == FolderMail.READING && it.readAt == 0L }.takeIf { it.isNotEmpty() }?.let { l -> dao.updateMails(l.map { it.copy(why = FolderMail.UNREADABLE, readAt = clock()) }) } }
        val freed = writing.withLock { if (invited(id) or gather(id)) settled(id); relink(id) }
        if (freed.size > 1) retwin(id, freed)
        val isBills = dao.one(id)?.kind == Folder.BILLS
        val isHealth = dao.one(id)?.kind == Folder.HEALTH
        if (isBills) { billsBack(id); billsAgain(id) }
        val pendingPaid = ArrayList<BillMail.PaidRead>()
        val todo = dao.mailsOnce(id).let { all -> all.filter { it.place == FolderMail.IN && it.readAt == 0L && FolderPapers.ready(it, all) } }.sortedBy { it.at }
        if (isOrder(id)) readOrder(id, todo, first, progress)
        else if (isHealth) {
            if (todo.isNotEmpty()) {
                progress(0, todo.size)
                val fetched = try {
                    Held(accounts()).use { held -> todo.map { m -> whole(m, held, false).first } }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    todo
                }
                val texts = fetched.associateBy { it.id }
                val readNow = clock()
                writing.withLock {
                    if (dao.one(id)?.state != Folder.KEPT) return@withLock
                    dao.updateMails(dao.mailsOnce(id).filter { it.id in texts }.map { row ->
                        val n = texts.getValue(row.id)
                        row.copy(text = n.text, hosts = n.hosts, data = n.data, look = n.look, sender = n.sender, senderName = n.senderName, readAt = readNow)
                    })
                }
                progress(todo.size, todo.size)
            }
        }
        else if (todo.isNotEmpty()) {
            progress(0, todo.size)
            val fetched = Held(accounts()).use { held -> todo.map { m -> whole(m, held, isBills) } }; val whole = fetched.map { it.first }
            val texts = whole.associateBy { it.id }
            // The papers of a mail are there when it was read before, as after a restore.
            val files = dao.mailsOnce(id).let { all -> fetched.associate { (m, names) -> m.id to (names + all.filter { it.part == m.id }.map { it.subject }).distinct() } }
            // Stays the same for all requests of this reading.
            val known = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).let(FolderRead::known)
            writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id in texts }.map { texts.getValue(it.id).let { n -> it.copy(text = n.text, hosts = n.hosts, data = n.data, look = n.look, sender = n.sender, senderName = n.senderName) } }) }
            val m = model(); val system = FolderRead.entries(language); val name = dao.one(id)?.shown ?: return
            val batches = whole.groupBy(FolderPapers::writer).values.flatMap { FolderRead.batches(it, if (it[0].own) m.room - FolderRead.beside(m.room) else m.room) }
            // A long mail is in several requests. It counts as read, with all of its entries, once each of them was answered.
            val open = batches.flatten().groupingBy { it.mail.id }.eachCount().toMutableMap(); val found = HashMap<Long, List<FolderEntry>>(); val lost = HashSet<Long>(); val titles = HashMap<Long, String>()
            for (batch in batches) {
                val ids = batch.map { it.mail.id }.toSet()
                suspend fun mark(from: String, to: String, read: Boolean = false) = writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id in ids && it.why == from }.map { it.copy(why = to, readAt = if (read) clock() else it.readAt) }) }
                suspend fun clearReading() = mark(FolderMail.READING, "")
                // Closed or deleted meanwhile.
                if (dao.one(id)?.state != Folder.KEPT) { clearReading(); return }
                try {
                val answered = FolderRead.answered(batch, dao.mailsOnce(id), m.room); val input = FolderRead.input(name, batch, zone, files, known, answered)
                // Marked only while the phone works on the answer, so a phone that ends the app while the server thinks marks nothing.
                var raw = ""
                suspend fun answer(): List<FolderEntry>? {
                    clearReading()
                    raw = m.ask(system, input).also { mark("", FolderMail.READING) }
                    return FolderRead.parsed(raw, batch, zone, answered = answered)
                }
                val got = answer() ?: run { clearReading(); answer() }
                FolderRead.titles(raw, batch).forEach { (k, v) -> if (k !in titles) titles[k] = v }
                batch.forEach { p -> open[p.mail.id] = open.getValue(p.mail.id) - 1 }
                if (got == null) lost += batch.map { it.mail.id } else {
                    val mailList = batch.map { it.mail }
                    val owned = FolderRead.own(FolderOwed.handed(FolderRead.turned(got, owner), mailList, asks), batch, { generic(FolderRead.generic(it)) }, { personal(FolderRead.personal(name, it)) })
                    TripNumbers.asked(FolderRead.reviewed(owned, mailList, mailCheck), needed).groupBy { it.sourceId }.forEach { (k, v) -> found[k] = found[k].orEmpty() + v }
                }
                val ready = batch.map { it.mail.id }.distinct().filter { open[it] == 0 && it !in lost }
                if (ready.isNotEmpty()) { val mailNow = dao.mailsOnce(id); dao.entriesOnce(id).let { had -> ready.forEach { i -> found[i] = again(found[i].orEmpty(), FolderPapers.counted(mailNow, had)) } } }
                val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
                val papers = dao.mailsOnce(id); val snapKnown = FolderPapers.counted(papers, dao.entriesOnce(id))
                val dropIds = ArrayList<Long>()
                val rows = ready.flatMap { i -> texts.getValue(i).let { m ->
                    val raw = found[i].orEmpty().map { e ->
                        if (m.isPaper && m.added && e.kind == "money" && e.label == "paid") {
                            val pc = FolderExpenses.verifyPhotoAmount(e.value, m.text)
                            if (pc.agreed) e else e.copy(
                                doubt = FolderEntry.COMPARE,
                                plan = FolderExpenses.encodeInfo(FolderExpenses.parseInfo(e).copy(otherAmount = pc.otherAmount, readings = 2)),
                            )
                        } else e
                    }
                    val checked = when (m.photoKind) {
                        app.caboose.scan.PictureLook.THING, app.caboose.scan.PictureLook.UNSURE -> emptyList()
                        app.caboose.scan.PictureLook.LABEL -> raw.filter { app.caboose.scan.PictureLook.keeps(m.photoKind, it) }
                        else -> raw
                    }
                    // A paper is a bill when the model said so: a debit, a paid invoice and a receipt need no account, and code checked its fields.
                    val saidPaper = BillPaper.read(checked, m.id, m.text, mail = m.part != 0L)
                    if (isBills) BillMail.readPaid(checked, m, zone)?.let { pendingPaid += it }
                    val readBill = if ((m.isPaper || isBills) && FolderPapers.terms(m)) FolderBill.read(m.text, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate(), saidPaper, FolderBill.codes(m), alone = isBills) else null
                    // A mail that is read again: what it gave before goes with the new answer, except a bill, what says that one was paid, and what the person put a word on.
                    if (isBills) dropIds += dao.entriesOnce(id).filter { it.source == FolderEntry.MAIL && it.sourceId == m.id && it.fix.isEmpty() && !it.confirmed && it.label != FolderEntry.DONE && FolderBill.of(it) == null }.map { it.id }
                    // A mail whose attached paper already gave the bill does not make a second one when it is read again.
                    val siblingPaperBill = isBills && !m.isPaper && papers.any { p -> p.part == m.id && snapKnown.any { e -> e.source == FolderEntry.MAIL && e.sourceId == p.id && !e.gone && (FolderBill.of(e) != null || BillSide.of(e) != null) } }
                    // The person said that they sent it, so it is not read into a bill once more.
                    val sentBefore = snapKnown.any { e -> e.source == FolderEntry.MAIL && e.sourceId == m.id && e.confirmed && BillSide.of(e) != null }
                    var payLink = ""
                    val replacedIds = if (isBills && m.isPaper && m.part != 0L && readBill != null) {
                        // The attached PDF replaces any preliminary bill step read from the parent mail body.
                        // Drop rather than mark GONE, because GONE tells FolderState.settle the person rejected it.
                        val parentSteps = snapKnown.filter { it.source == FolderEntry.MAIL && it.sourceId == m.part && FolderBill.of(it) != null && !it.gone }
                        dropIds += parentSteps.map { it.id }
                        payLink = parentSteps.firstNotNullOfOrNull { e -> FolderBill.of(e)?.link?.ifEmpty { null } }.orEmpty()
                        parentSteps.map { it.id }.toSet()
                    } else emptySet()
                    val pdfHash = if (isBills && m.isPaper && m.file != 0L && readBill != null) fileHash(m.file) else ""
                    val billed = if (m.isPaper || isBills) FolderBill.merge(m, checked, if (siblingPaperBill || sentBefore) null else readBill, saidPaper, payLink, pdfHash, mails = papers) else checked.filterNot { it.kind == BillJoin.KIND }
                    val knownForFit = if (replacedIds.isEmpty()) snapKnown else snapKnown.filterNot { it.id in replacedIds }
                    Invites.join(m, Bookings.join(m, billed), zone).let { BoardingCode.join(m, it, snapKnown, zone) }.let { if (m.isPaper) FolderPapers.fit(m, it, papers, knownForFit, zone, isBills) else it }
                        .mapNotNull { e ->
                            val fromPicture = e.source == FolderEntry.MAIL && e.sourceId == m.id && m.photoKind.isNotEmpty()
                            if (fromPicture && !app.caboose.scan.PictureLook.keeps(m.photoKind, e)) return@mapNotNull null
                            if (e.source == FolderEntry.MAIL && e.sourceId == m.id && e.quote.isNotBlank() && FolderCheck.find(m.text, e.quote) == null) {
                                if (fromPicture && !app.caboose.scan.PictureLook.compares(m.photoKind)) null else e.copy(doubt = FolderEntry.COMPARE)
                            } else if (fromPicture && e.doubt == FolderEntry.COMPARE && !app.caboose.scan.PictureLook.compares(m.photoKind)) null else e
                        }
                } }
                val tempRows = rows.mapIndexed { i, e -> e.copy(id = -(i + 1L)) }
                val asked = askMoved(id, snapKnown.filter { it.id !in dropIds } + tempRows, papers)
                withContext(NonCancellable) {
                    var stored = false
                    writing.withLock {
                        if (dao.one(id)?.state != Folder.KEPT) return@withLock
                        // A paper may have been taken out, moved or read anew meanwhile. Its facts go to the row that has these words, or nowhere.
                        val nowMails = dao.mailsOnce(id); val homes = ready.associateWith { FolderPapers.reader(texts.getValue(it), nowMails)?.id }
                        val at = homes.entries.mapNotNull { (from, to) -> to?.let { it to from } }.toMap()
                        val stay = rows.indices.filter { rows[it].source != FolderEntry.MAIL || rows[it].sourceId !in homes || homes[rows[it].sourceId] != null }
                        val kept = stay.map { i -> rows[i].let { e -> if (e.source == FolderEntry.MAIL) e.copy(sourceId = homes[e.sourceId] ?: e.sourceId) else e } }
                        // What a bill of a paper replaces stays when that bill is not kept.
                        val dropped = if (homes.values.any { it == null } && kept.none { FolderBill.of(it) != null }) emptyList() else dropIds
                        // What the person said of the bill of a mail holds for the bill of its paper, also when they said it while the paper was read.
                        val part = nowMails.filter { it.part != 0L }.associate { it.id to it.part }
                        val came = kept.filter { FolderBill.of(it) != null }.map { it.sourceId }.toSet().filter { it in part }
                        val before = if (dropped.isEmpty() && came.isEmpty()) null else FolderState(nowMails, dao.entriesOnce(id).map(BillVendor::free), zone)
                        // The bills that other papers of the same mails gave before.
                        val beside = before?.bills.orEmpty().filter { (e, _) -> e.id !in dropped && e.sourceId !in came && part[e.sourceId]?.let { m -> came.any { part[it] == m } } == true }
                        // Two papers of a mail that are one bill make one: the first of them, with what only the other says.
                        val besides = beside.associateTo(LinkedHashMap()) { (e, i) -> e.id to i }; val news = LinkedHashMap<Int, FolderBill.Info>(); val twins = HashSet<Int>()
                        for ((n, e) in kept.withIndex()) {
                            val i = FolderBill.of(e) ?: continue; val mail = part[e.sourceId] ?: continue
                            val there = beside.firstOrNull { (o, _) -> part[o.sourceId] == mail && FolderBill.twins(FolderBill.released(besides.getValue(o.id)), i) }?.first?.id
                            val here = news.keys.firstOrNull { part[kept[it].sourceId] == mail && FolderBill.twins(news.getValue(it), i) }
                            if (there != null) besides[there] = FolderBill.filled(besides.getValue(there), i) else if (here != null) news[here] = FolderBill.filled(news.getValue(here), i) else { news[n] = i; continue }
                            twins += n
                        }
                        // What was said of the bill of a mail, that it is paid too, goes to the one bill of its papers that is the same. When none is, or all of them together are, the person is asked.
                        class Word(val entry: FolderEntry?, val of: FolderBill.Of, val besides: List<Long>, val news: List<Int>, val at: Int?)
                        val words = came.mapNotNull { part[it] }.distinct().mapNotNull { mail ->
                            val old = before?.bills.orEmpty().lastOrNull { (e, _) -> e.id in dropped && e.sourceId == mail }
                            val near = beside.map { it.first }.filter { part[it.sourceId] == mail }.map { it.id }; val mine = news.keys.filter { part[kept[it].sourceId] == mail }
                            val holder = near.firstOrNull { besides.getValue(it).held != null }
                            val entry = old?.let { before!!.paidBy(it.first) } ?: before?.paidOver(near.toSet())
                            val of = old?.second?.let(FolderBill::mark) ?: entry?.let(BillMail::paidOf)?.of ?: holder?.let { besides.getValue(it).held?.of } ?: return@mapNotNull null
                            val hit = FolderBill.one(of, near.map(besides::getValue) + mine.map(news::getValue), entry != null)
                            val source = old?.second ?: holder?.let { FolderBill.heldOf(besides.getValue(it)) }
                            if (source != null) mine.forEachIndexed { k, n -> val same = hit == near.size + k; if (same || old != null) news[n] = FolderBill.carry(news.getValue(n), source, same, of) }
                            near.forEachIndexed { k, id -> if (hit != k) besides[id] = FolderBill.released(besides.getValue(id)) }
                            Word(entry, of, near, mine, hit)
                        }
                        fun with(e: FolderEntry, i: FolderBill.Info) = e.copy(plan = FolderBill.write(i), words = FolderBill.pay(i), due = i.due)
                        val left = kept.indices.filter { it !in twins }; val said = left.map { n -> news[n]?.let { with(kept[n], it) } ?: kept[n] }
                        if (dropped.isNotEmpty()) dao.dropEntries(dropped)
                        val readMails = nowMails.filter { it.id in at }.map { it.copy(readAt = clock(), why = if (it.why == FolderMail.READING) "" else it.why, title = titles[at[it.id]] ?: it.title) }
                        val inserted = if (said.isNotEmpty()) dao.keepReadIds(said, readMails) else { if (readMails.isNotEmpty()) dao.updateMails(readMails); emptyList() }
                        val ids = left.zip(inserted).toMap()
                        val moves = words.mapNotNull { w -> w.entry?.let { d ->
                            val steps = w.besides + w.news.map(ids::getValue); val asks = if (w.at == null) steps.filterIndexed { k, _ -> (w.besides.getOrNull(k)?.let(besides::getValue) ?: news.getValue(w.news[k - w.besides.size])).paper !in BillPaper.settled } else emptyList()
                            d.copy(plan = BillMail.writePaid((BillMail.paidOf(d) ?: BillMail.PaidProof()).copy(step = w.at?.let(steps::get) ?: BillMail.GONE, of = w.of, asks = asks)))
                        } }
                        val changed = beside.filter { (e, i) -> besides[e.id] != i }.map { (e, _) -> with(e, besides.getValue(e.id)) }
                        (moves + changed).takeIf { it.isNotEmpty() }?.let { dao.updateEntries(it) }
                        val remap = left.mapIndexed { k, n -> tempRows[stay[n]].id to inserted[k] }.toMap()
                        mergeMoved(id, asked.answers, remap)
                        dao.one(id)?.let { f -> FolderBill.name(f, dao.mailsOnce(id), dao.entriesOnce(id))?.let { dao.setName(id, it) } }
                        settled(id)
                        stored = true
                    }
                    if (asked.cancel == null && stored) outsideTrip(id, ready.toSet(), today)
                    // The work on the answer is over, also for a row that got no facts because its words are new. It is read next time.
                    clearReading()
                }
                asked.cancel?.let { throw it }
                } catch (e: CancellationException) { mark(FolderMail.READING, ""); throw e
                } catch (e: Exception) { mark(FolderMail.READING, ""); throw e
                } catch (e: Throwable) {
                    // An error of the app in these mails, not of the server: they get a note, and the others are read.
                    mark(FolderMail.READING, FolderMail.UNREADABLE, read = true); mark("", FolderMail.UNREADABLE, read = true); ids.forEach { open[it] = 0 }; lost -= ids
                }
                progress(open.count { it.value == 0 }, todo.size)
            }
            if (lost.isNotEmpty()) throw RhException(if (lost.size == 1) "1 mail could not be read." else "${lost.size} mails could not be read.")
        }
        if (isBills) { sideBills(id, todo.map { it.id }.toSet()); joinBills(id); settlePaid(id, pendingPaid); sectionBills(id); subscribeBills(id); kindsAgain(id) }
        if (isHealth) healthRead(id)
        val folderNow = dao.one(id)
        if (folderNow != null && folderNow.state == Folder.KEPT && !isHealth) {
            val stateNow = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
            if (folderNow.kind == Folder.TRIP || stateNow.plans.isNotEmpty() || stateNow.trip != null || stateNow.dayTrip != null) {
                termsRead(id)
                cancelRead(id)
                hintRead(id)
            }
        }
        answeredAgain(id)
        bringAgain(id)
        numbersAgain(id, before)
        owedRead(id, todo.isNotEmpty())
        if (dao.one(id)?.said == "") { progress(0, 0); say(id) }
    }

    /**
     * Checks already-read own mails against open non-visit, non-bill steps so reading order and
     * upgrades never leave an answered step open. Pairs rejected by the decision model are kept
     * in [FolderTold.answeredRead] so they are not asked again; pairs whose DONE/ANSWERED event
     * was taken out are skipped without touching Undo; without an answer nothing is noted.
     */
    internal suspend fun answeredAgain(id: Long) {
        if (isOrder(id)) return
        val folder = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val mails = dao.mailsOnce(id)
        val ownMails = mails.filter { it.own && !it.isPaper && it.place == FolderMail.IN && it.readAt > 0L && FolderRead.fresh(it.text).isNotBlank() }
            .sortedWith(compareBy({ it.at }, { it.id }))
        if (ownMails.isEmpty()) return
        val entries = dao.entriesOnce(id)
        val state = FolderState(mails, entries, zone)
        val candidates = state.openSteps.filter { it.label != "visit" && FolderBill.of(it) == null }
        if (candidates.isEmpty()) return
        val checked = FolderTold.of(folder).answeredRead.toMutableSet()
        for (e in candidates) {
            val since = maxOf(e.at, if (e.mine) e.fixedAt else 0)
            for (m in ownMails) {
                if (m.at <= since || !state.answers(e, m)) continue
                val key = "${e.id}:${m.id}"
                if (key in checked || goneAnswered(entries, e, m)) continue
                val yes = answered(e, m) ?: return
                if (!yes) {
                    checked += key
                    val closed = writing.withLock {
                        val cur = dao.one(id)?.takeIf { it.state == Folder.KEPT }?.let(FolderTold::of) ?: return@withLock true
                        if (key !in cur.answeredRead) dao.setTold(id, FolderTold.write(cur.copy(answeredRead = cur.answeredRead + key)))
                        false
                    }
                    if (closed) return
                    continue
                }
                val stopStep = writing.withLock {
                    if (dao.one(id)?.state != Folder.KEPT) return@withLock null
                    val nowMails = dao.mailsOnce(id)
                    val nowEntries = dao.entriesOnce(id)
                    val nowState = FolderState(nowMails, nowEntries, zone)
                    val stillOpen = nowState.openSteps.firstOrNull { it.id == e.id && it.label != "visit" && FolderBill.of(it) == null } ?: return@withLock true
                    val stillMail = nowMails.firstOrNull { it.id == m.id && it.own && !it.isPaper && it.place == FolderMail.IN && it.readAt > 0L } ?: return@withLock false
                    val sinceNow = maxOf(stillOpen.at, if (stillOpen.mine) stillOpen.fixedAt else 0)
                    if (!nowState.answers(stillOpen, stillMail) || stillMail.at <= sinceNow || goneAnswered(nowEntries, stillOpen, stillMail)) return@withLock false
                    dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(stillOpen.words), quote = FolderEntry.ANSWERED, source = FolderEntry.MAIL, sourceId = stillMail.id, at = stillMail.at)))
                    settled(id)
                    true
                } ?: return
                if (stopStep) break
            }
        }
    }

    private fun goneAnswered(entries: List<FolderEntry>, e: FolderEntry, m: FolderMail): Boolean {
        val want = FolderState.plain(FolderState.did(e.words))
        return entries.any { d ->
            d.gone && d.label == FolderEntry.DONE && d.source == FolderEntry.MAIL &&
                d.quote == FolderEntry.ANSWERED && d.sourceId == m.id &&
                FolderState.plain(d.words) == want
        }
    }

    /**
     * Asks once about each line of what to bring that was read before, or had no answer then, whether it is one, see [BringSame.BRINGS]. What
     * the person wrote, corrected or confirmed is not asked about. Without an answer it waits.
     */
    internal suspend fun bringAgain(id: Long) {
        if (dao.one(id)?.state != Folder.KEPT) return
        fun open(e: FolderEntry) = TermFact.of(e)?.takeIf { it.topic == "bring" && !it.asked && e.source == FolderEntry.MAIL && e.fix.isEmpty() && !e.confirmed }
        for (e in dao.entriesOnce(id)) {
            val f = open(e) ?: continue; val yes = brings(f.summary) ?: return
            writing.withLock {
                // The person may have changed it meanwhile.
                val now = dao.entriesOnce(id).firstOrNull { it.id == e.id }?.takeIf { open(it) == f } ?: return@withLock
                dao.updateEntries(listOf(now.copy(plan = (if (yes) f.copy(asked = true) else f.ruled()).text())))
                if (!yes) settled(id)
            }
        }
    }

    /**
     * Goes once through the numbers that an earlier version read, when register numbers, hotlines and penalties of a terms paper still counted
     * as the person's. The questions are those of a new reading, see [FolderRead.own]. What the person wrote, corrected or confirmed is not
     * asked about. One paper after the other is settled and noted, so it goes on where it stopped, and without an answer it waits.
     */
    internal suspend fun numbersAgain(id: Long, before: Long) {
        if (before <= 0 || isOrder(id)) return
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val done = FolderTold.of(f).numbersRead.toSet()
        fun old(l: List<FolderEntry>) = l.filter { it.kind == "number" && it.source == FolderEntry.MAIL && it.fix.isEmpty() && !it.confirmed }
        val byMail = old(dao.entriesOnce(id)).groupBy { it.sourceId }
        for (m in dao.mailsOnce(id).filter { it.id in byMail && it.id !in done && it.readAt in 1 until before }) {
            val all = m.isPaper && (generic(FolderRead.generic(m)) ?: return)
            val drop = byMail.getValue(m.id).filter { e -> all || !(personal(FolderRead.personal(f.shown, e)) ?: return) }.map { it.id }.toSet()
            writing.withLock {
                val now = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
                // The person may have changed one meanwhile.
                val out = old(dao.entriesOnce(id)).map { it.id }.filter { it in drop }
                if (out.isNotEmpty()) { dao.dropEntries(out); settled(id) }
                val t = FolderTold.of(dao.one(id) ?: now)
                dao.setTold(id, FolderTold.write(t.copy(numbersRead = (t.numbersRead + m.id).distinct())))
            }
        }
    }

    /**
     * Asks once for each newest mail, and once more when the person said something, whether the others still owe something, see [FolderOwed].
     * A wait that no step and no promise tells of, in a folder whose mail was not read just now, gets a day of its own, so folders that were read
     * before this question existed do not all ask for news at once.
     */
    private suspend fun owedRead(id: Long, came: Boolean) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT && it.kind != Folder.BILLS } ?: return
        if (isOrder(id) || isShopping(id)) return
        val t = FolderTold.of(f); val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, cancels = t.cancels)
        val l = FolderOwed.mails(s, t.unneeded); val newest = l.lastOrNull() ?: return; val told = FolderOwed.told(s, t.unneeded); val last = told.lastOrNull()?.at ?: 0
        val had = t.owed?.takeIf { it.mail == newest.id }; if (had?.yes != null && had.told == last) return
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate(); val open = s.next?.yours == false || s.promisedAll.isNotEmpty(); val age = s.day(newest.at)
        if (!open && age < today.minusDays(FolderOwed.OLD)) return
        val from = had?.from.orEmpty().ifEmpty { if (came && age >= today.minusDays(FolderOwed.DAYS)) "$today" else "" }
        // The day of the last word and not of now: weeks later a refund would be taken for paid.
        val said = owes(FolderOwed.state(f.shown, s.day(maxOf(newest.at, last)), l, told, s::day)); val sent = l.takeLast(FolderOwed.MAILS)
        val since = sent.filterIndexed { i, _ -> i + 1 !in said?.adverts.orEmpty() }.lastOrNull()?.at ?: newest.at
        writing.withLock {
            val now = FolderTold.of(dao.one(id) ?: return)
            val day = if (from.isEmpty() && !open && said?.yes == true) "${FolderOwed.free(today, dao.keptOnce().mapNotNull { FolderTold.of(it).owed?.from }.toSet())}" else from
            val new = Owed(newest.id, said?.yes, day, if (said == null) 0 else since, last)
            if (new != now.owed) dao.setTold(id, FolderTold.write(now.copy(owed = new)))
            // The sentences may say that the others have the turn.
            if (new.yes == false && s.next?.yours == false) dao.setSaid(id, "")
        }
    }

    /** Matches verified creditor payment confirmations against open cases and records DONE events with proof. */
    internal suspend fun settlePaid(id: Long, reads: List<BillMail.PaidRead>) = writing.withLock {
        if (reads.isEmpty()) return@withLock
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        for (r in reads) {
            val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id).map(BillVendor::free), zone)
            // A receipt that is its own case counts once; it does not also settle another case.
            if (state.bills.any { (e, i) -> e.sourceId == r.mailId && i.paper == BillPaper.RECEIPT && i.join != BillJoin.SAME }) continue
            val cases = BillCases.of(state, zone, today)
            val hit = BillMail.matchPaid(r, cases) ?: continue
            val step = state.bills.firstOrNull { it.first.id == hit }?.first ?: continue
            val paidDay = FolderCheck.date(r.day) ?: today
            val paidMs = maxOf(paidDay.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), step.at + 1)
            val proof = BillMail.PaidProof(how = r.how, who = r.who, day = paidDay.toString(), title = r.title, mail = r.mailId, step = step.id)
            val done = FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = r.quote,
                source = FolderEntry.MAIL, sourceId = r.mailId, at = paidMs, plan = BillMail.writePaid(proof))
            dao.insertEntries(listOf(done))
        }
        settled(id)
    }

    /** Outcome of reading a shared bank statement once in memory. The statement is never persisted. */
    data class StatementResult(val matches: List<BillStatement.Match> = emptyList(), val serverError: Boolean = false)

    /** Reads [statementText] once through the server model and matches outgoing payments to open cases. Never stores the statement. */
    suspend fun checkStatement(id: Long, statementText: String): StatementResult {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT && it.kind == Folder.BILLS } ?: return StatementResult()
        val m = try { model() } catch (e: CancellationException) { throw e } catch (_: Exception) { return StatementResult(serverError = true) }
        val chunks = BillStatement.input(statementText, m.room)
        if (chunks.isEmpty()) return StatementResult()
        val payments = ArrayList<BillStatement.Payment>()
        for (chunk in chunks) {
            val raw = try { m.ask(BillStatement.READ, chunk) } catch (e: CancellationException) { throw e } catch (_: Exception) { return StatementResult(serverError = true) }
            payments += BillStatement.parse(raw, statementText)
        }
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val cases = BillCases.of(FolderState(dao.mailsOnce(f.id), dao.entriesOnce(f.id).map(BillVendor::free), zone), zone, today)
        return StatementResult(matches = BillStatement.match(payments, cases))
    }

    /** Marks confirmed statement [matches] as paid with `how = statement`. Returns inserted entry ids for Undo. */
    suspend fun applyStatementMatches(id: Long, matches: List<BillStatement.Match>): List<Long> = writing.withLock {
        if (matches.isEmpty()) return@withLock emptyList()
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id).map(BillVendor::free), zone)
        val openIds = state.stepCards.map { it.id }.toSet()
        val entries = matches.mapNotNull { m ->
            if (m.caseId !in openIds) return@mapNotNull null
            val step = state.bills.firstOrNull { it.first.id == m.caseId }?.first ?: return@mapNotNull null
            val paidDay = FolderCheck.date(m.day) ?: today
            val paidMs = maxOf(paidDay.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), step.at + 1)
            val proof = BillMail.PaidProof(how = BillMail.HOW_STATEMENT, day = paidDay.toString(), step = step.id)
            FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = m.quote,
                source = FolderEntry.SAID, sourceId = -paidMs, at = paidMs, fix = FolderEntry.MINE, fixedAt = clock(), plan = BillMail.writePaid(proof))
        }
        if (entries.isEmpty()) return@withLock emptyList()
        val ids = dao.insertEntries(entries)
        settled(id)
        ids
    }

    /**
     * Reads the terms of each agreement paper in a trip folder with the separate focused [TermsRead.ask] call, one paper at a time.
     * A failure is recorded on that source and never hides the other papers; a paper that yields nothing stores nothing.
     */
    internal suspend fun termsRead(id: Long, onlyIds: Set<Long>? = null) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val all = dao.mailsOnce(id)
        val todo = all.filter { m ->
            m.place == FolderMail.IN && m.termsAt == 0L && (onlyIds == null || m.id in onlyIds) && FolderPapers.ready(m, all) && FolderPapers.terms(m)
        }.sortedBy { it.at }
        if (todo.isEmpty()) return
        val m = try { model() } catch (e: CancellationException) { throw e } catch (_: Throwable) { return }
        val system = TermsRead.ask(language)
        for (source in todo) {
            if (dao.one(id)?.state != Folder.KEPT) return
            val at = clock()
            if (source.text.isBlank()) {
                writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id == source.id }.map { it.copy(termsAt = at, termsWhy = "unreadable") }) }
                continue
            }
            val text = source.text
            val chunks = TermsRead.pieces(text, (m.room - 400).coerceAtLeast(600))
            val found = ArrayList<FolderEntry>()
            var failed = ""
            for (chunk in chunks) {
                if (dao.one(id)?.state != Folder.KEPT) return
                val input = TermsRead.input(f.shown, source, chunk, zone)
                var got: List<FolderEntry>? = null
                try {
                    for (tryNo in 0..1) {
                        val raw = m.ask(system, input)
                        got = TermsRead.parsed(raw, text, id, source.id, source.at, zone)
                        if (got != null) break
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Throwable) { failed = TermsRead.reason(e); got = null }
                if (got == null) { if (failed.isEmpty()) failed = "server"; break }
                found += got
            }
            val mailsNow = dao.mailsOnce(id)
            val existingNow = FolderPapers.counted(mailsNow, dao.entriesOnce(id))
            val mailBy = mailsNow.associateBy { it.id }
            val told = found.map { e -> TermFact.of(e)?.takeIf { it.topic == "bring" }?.let { f -> brings(f.summary)?.let { e.copy(plan = (if (it) f.copy(asked = true) else f.ruled()).text()) } } ?: e }
            val linked = told.map { e ->
                val f = TermFact.of(e) ?: return@map e
                if (f.agreement_id.isNotBlank() || f.leg.isNotBlank()) return@map e
                val candidates = existingNow.mapNotNull { x ->
                    val tf = TermFact.of(x) ?: return@mapNotNull null
                    if (tf.agreement_id.isBlank() || tf.agreement_kind != f.agreement_kind) return@mapNotNull null
                    if (mailBy[x.sourceId]?.sender?.equals(source.sender, true) != true) return@mapNotNull null
                    tf.agreement_id
                }.distinct()
                if (candidates.size == 1 && links(f, candidates) == true) e.copy(plan = f.copy(agreement_id = candidates[0]).text()) else e
            }
            writing.withLock {
                if (dao.one(id)?.state != Folder.KEPT) return@withLock
                val now = clock()
                val existing = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).filter { it.kind == TermFact.KIND && it.sourceId == source.id }
                val fresh = linked.distinctBy { "${it.quote}\u0000${it.label}\u0000${it.value}" }.filter { e -> existing.none { it.quote == e.quote && it.label == e.label && it.value == e.value } }
                if (failed.isEmpty() && fresh.isNotEmpty()) dao.insertEntries(fresh)
                if (fresh.isNotEmpty() && failed.isEmpty()) settled(id)
                dao.updateMails(dao.mailsOnce(id).filter { it.id == source.id }.map { it.copy(termsAt = now, termsWhy = failed) })
            }
        }
    }

    private suspend fun terms(id: Long): AgreementTerms.Result {
        val mails = dao.mailsOnce(id)
        return AgreementTerms.of(FolderPapers.counted(mails, dao.entriesOnce(id)), mails, zone, dao.one(id)?.let { FolderTold.of(it).cancels }.orEmpty())
    }

    /** Asks the decision model once which ticket a mail cancels that does not say so. Where it is not sure, the page asks the person. */
    internal suspend fun cancelRead(id: Long) {
        for (a in terms(id).cancels) {
            if (!a.fresh) continue
            // Without an answer of the model it is a question for the person.
            val hit = cancelled(a, dao.mailsOnce(id).firstOrNull { it.id == a.mail.id }?.text.orEmpty())?.let { TicketCancel.pick(a, it) }
            writing.withLock {
                val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
                val t = FolderTold.of(f)
                // The person may have said something meanwhile, about this mail or about its tickets.
                if (terms(id).cancels.any { it.fresh && it.mail.id == a.mail.id }) setCancels(id, t, t.cancels + CancelTold(a.mail.id, hit?.paper ?: 0L, hit?.order.orEmpty(), by = if (hit == null) CancelTold.ASK else CancelTold.MODEL))
            }
        }
    }
    private suspend fun setCancels(id: Long, t: FolderTold, l: List<CancelTold>) { if (l != t.cancels) { dao.setTold(id, FolderTold.write(t.copy(cancels = l))); dao.setSaid(id, "") } }

    /** The person says which [ticket] a [mail] cancels, or none of them. Gives what was settled before, for [undoCancels]. */
    suspend fun cancels(id: Long, mail: Long, ticket: TicketCancel.Ticket?): List<CancelTold> = writing.withLock {
        val t = FolderTold.of(dao.one(id) ?: return@withLock emptyList())
        setCancels(id, t, t.cancels.filter { it.mail != mail || it.not && it.ticket != ticket?.paper } + CancelTold(mail, ticket?.paper ?: 0L, ticket?.order.orEmpty()))
        t.cancels
    }

    /**
     * Undo on a ticket marked as cancelled. What was chosen by the model or the person is open again, as a question. What the mail says
     * itself does not hold for this ticket, whatever a later mail says. Gives what was settled before, for [undoCancels].
     */
    suspend fun stands(id: Long, key: String): List<CancelTold> = writing.withLock {
        val t = FolderTold.of(dao.one(id) ?: return@withLock emptyList())
        val m = terms(id).agreements.firstOrNull { it.key == key }?.mark ?: return@withLock t.cancels
        var l = t.cancels
        // Each mail that marks it, so that no other one marks it again.
        for ((mail, by) in m.all) l = if (by.isNotEmpty()) l.filter { it.mail != mail || it.not } + CancelTold(mail, m.ticket, m.order, by = CancelTold.ASK)
        else (l + CancelTold(mail, m.ticket, m.order, not = true)).distinct()
        setCancels(id, t, l)
        t.cancels
    }
    /** Puts back what was settled before the person's last word about a cancelled ticket. */
    suspend fun undoCancels(id: Long, old: List<CancelTold>) = writing.withLock { dao.one(id)?.let { setCancels(id, FolderTold.of(it), old) }; Unit }

    /**
     * When a ticket's terms name a departure day and time no booking of the folder has, reads that paper once more for its bookings with
     * that day and time as the hint. Code only finds the missing time and compares it with the bookings; the model reads the booking from
     * the paper. No booking is ever made from a term alone, and each source is asked once.
     */
    internal suspend fun hintRead(id: Long) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return
        val all = dao.mailsOnce(id); val entries = FolderPapers.counted(all, dao.entriesOnce(id))
        val state = FolderState(all, entries, zone)
        val missing = TripTickets.missing(AgreementTerms.of(entries, all, zone), state)
        if (missing.isEmpty()) return
        val bySource = missing.groupBy { it.sourceId }
        val todo = all.filter { m -> m.id in bySource.keys && m.hintAt == 0L && m.place == FolderMail.IN && m.text.isNotBlank() && FolderPapers.terms(m) && FolderPapers.ready(m, all) }.sortedBy { it.at }
        if (todo.isEmpty()) return
        val m = try { model() } catch (e: CancellationException) { throw e } catch (_: Throwable) { return }
        val system = FolderRead.entries(language)
        for (source in todo) {
            if (dao.one(id)?.state != Folder.KEPT) return
            val hints = bySource[source.id].orEmpty().ifEmpty { continue }
            val pieces = listOf(FolderRead.Piece(source, source.text))
            val input = FolderRead.input(f.shown, pieces, zone, emptyMap(), FolderRead.known(FolderPapers.counted(all, dao.entriesOnce(id)))) + "\n" + TripTickets.hint(hints)
            var parsed: List<FolderEntry>? = null
            var failed = false
            try {
                for (tryNo in 0..1) {
                    val raw = m.ask(system, input)
                    parsed = FolderRead.parsed(raw, pieces, zone)
                    if (parsed != null) break
                }
            } catch (e: CancellationException) { throw e
            } catch (_: Throwable) { failed = true }
            if (failed) continue
            val got = if (parsed != null) TripTickets.onlyHint(parsed, hints) else emptyList()
            val owned = if (got.isEmpty()) emptyList() else {
                val mailList = pieces.map { it.mail }
                TripNumbers.asked(FolderRead.reviewed(FolderRead.own(FolderOwed.handed(FolderRead.turned(got, owner), mailList, asks), pieces, { generic(FolderRead.generic(it)) }, { personal(FolderRead.personal(f.shown, it)) }), mailList, mailCheck), needed)
            }
            writing.withLock {
                if (dao.one(id)?.state != Folder.KEPT) return@withLock
                dao.updateMails(dao.mailsOnce(id).filter { it.id == source.id }.map { it.copy(hintAt = clock()) })
                if (owned.isEmpty()) return@withLock
                val existing = FolderPapers.counted(all, dao.entriesOnce(id))
                val fresh = owned.filter { e -> existing.none { it.kind == e.kind && it.quote == e.quote && it.label == e.label && it.value == e.value && it.plan == e.plan } }
                    .map { e -> if (e.source == FolderEntry.MAIL && e.sourceId == source.id && e.quote.isNotBlank() && FolderCheck.find(source.text, e.quote) == null) e.copy(doubt = FolderEntry.COMPARE) else e }
                val joined = FolderPapers.fit(source, Bookings.join(source, fresh), all, existing, zone)
                if (joined.isNotEmpty()) { dao.insertEntries(joined); settled(id) }
            }
        }
    }

    /**
     * Puts each bill of Your bills that has not been matched into its case, oldest first, by the table of [BillJoin]: the rows that code decides,
     * then what the decision model says of the open cases, which only offers Compare. Nothing that fits makes a case of its own. Without [byModel]
     * a paper that code does not decide waits for the next reading.
     */
    internal suspend fun joinBills(id: Long, byModel: Boolean = true) {
        for (first in dao.entriesOnce(id).filter { FolderBill.of(it)?.follows != BillVendor.NO_BILL }.map(BillVendor::free).filter { !it.gone && FolderBill.of(it)?.join?.isEmpty() == true }.sortedWith(compareBy({ it.at }, { it.id }))) {
            if (dao.one(id)?.state != Folder.KEPT) return
            // A paper that follows is matched with the bills as they are without the answers of the person about others.
            val entries = dao.entriesOnce(id).map(BillVendor::free)
            val info = entries.firstOrNull { it.id == first.id && !it.gone }?.let(FolderBill::of)?.takeIf { it.join.isEmpty() && !BillSide.asks(it) } ?: continue
            val groups = BillJoin.groups(entries.filter { !it.gone && it.id != first.id && (it.at < first.at || it.at == first.at && it.id < first.id) }
                .sortedWith(compareBy({ it.at }, { it.id })).mapNotNull { e -> FolderBill.of(e)?.takeIf { !BillSide.asks(it) }?.let { e to it } })
            val got = when (val v = BillJoin.match(info, groups)) {
                is BillJoin.Verdict.Same -> BillJoin.joined(info, groups.first { it.head.id == v.head }, v.rule)
                is BillJoin.Verdict.Ask -> info.copy(join = BillJoin.ASK, ask = v.head, rule = v.rule)
                BillJoin.Verdict.None -> {
                    if (!byModel) continue
                    val open = FolderState(dao.mailsOnce(id), entries, zone).stepCards.map { it.id }.toSet()
                    val head = BillJoin.candidates(groups.filter { it.newest.id in open }).takeIf { it.isNotEmpty() }?.let { c -> BillJoin.follows(follows(c, info)) }
                    if (head != null && groups.any { it.head.id == head }) info.copy(join = BillJoin.ASK, ask = head, rule = 5) else info.copy(join = BillJoin.NEW)
                }
            }
            // A paper of a case has the section of the case.
            val into = (got.into + got.part).takeIf { it != 0L }?.let { to -> groups.firstOrNull { g -> g.all.any { it.id == to } } }?.let { g -> listOf(g.head.info) + g.all.map { it.info } }?.takeIf { it.first().section.isNotEmpty() }
            val kept = if (into == null) got else BillSections.joined(got, BillSections.leads(into).copy(creditor = into.first().creditor))
            writing.withLock {
                // Not when the person answered while the model was asked.
                val now = dao.entriesOnce(id).firstOrNull { it.id == first.id }?.let(BillVendor::free)?.takeIf { !it.gone } ?: return@withLock
                if (FolderBill.of(now)?.join?.isEmpty() != true) return@withLock
                dao.updateEntries(listOf(now.copy(plan = FolderBill.write(kept))))
            }
        }
        writing.withLock { followed(id) }
    }


    /**
     * Fills the subscription fields of a case from a contract paper added later: a paper whose model reading kept subscription entries is
     * matched to the newest subscription case of the same provider, and those fields fill the blanks. The model entries are then spent.
     */
    internal suspend fun subscribeBills(id: Long) {
        val entries = dao.entriesOnce(id)
        val papers = entries.filter { it.kind == BillSubs.KIND && it.doubt.isEmpty() && !it.gone }.map { it.sourceId }.distinct()
        for (paper in papers) {
            if (dao.one(id)?.state != Folder.KEPT) return
            val said = BillSubs.read(dao.entriesOnce(id), paper)
            val key = BillSections.merchantKey(said.provider).takeIf { it.isNotEmpty() } ?: continue
            val all = dao.entriesOnce(id).filter { !it.gone }
            val target = all.sortedWith(compareBy({ it.at }, { it.id })).lastOrNull { e ->
                val info = FolderBill.of(e) ?: return@lastOrNull false
                val pick = BillSections.of(info, dao.mailsOnce(id).firstOrNull { it.id == e.sourceId }?.text.orEmpty())
                pick.section == BillSections.SUBSCRIPTIONS && (BillSections.merchantKey(info.payee) == key || BillSections.merchantKey(info.creditor) == key)
            } ?: continue
            val info = FolderBill.of(target) ?: continue
            writing.withLock {
                val now = dao.entriesOnce(id).firstOrNull { it.id == target.id && !it.gone } ?: return@withLock
                val fresh = FolderBill.of(now) ?: return@withLock
                dao.updateEntries(listOf(now.copy(plan = FolderBill.write(fresh.copy(sub = fresh.sub.merged(said))))))
                val spent = dao.entriesOnce(id).filter { it.kind == BillSubs.KIND && it.sourceId == paper && !it.gone }
                // Spent model fields stay in the table as gone, so the next reading does not add them again.
                dao.updateEntries(spent.map { it.copy(fix = FolderEntry.GONE) })
            }
        }
    }

    /**
     * Once after the update that learned to read what a subscription is for: the newest two bills of each provider are asked about again, with the words
     * of any reading, so that a person who has bills for months does not wait for the next ones. Only blank fields of the subscription are filled, and on a bill that the
     * person put a word on only the kind. It is quiet: without an answer it is tried with a later look, [KINDS] times at most.
     */
    private suspend fun kindsAgain(id: Long) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return; val tries = FolderTold.of(f).kinds; if (tries >= KINDS) return
        suspend fun note(n: Int) = writing.withLock { dao.one(id)?.let { now -> dao.setTold(id, FolderTold.write(FolderTold.of(now).copy(kinds = n))) } }
        val mails = dao.mailsOnce(id); val state = FolderState(mails, FolderPapers.counted(mails, dao.entriesOnce(id)), zone)
        val todo = BillCases.of(state, zone, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()).filter { it.section == BillSections.SUBSCRIPTIONS && !it.medical }.groupBy { BillSections.merchantKey(it.name) }.values
            .flatMap { l -> l.sortedWith(compareByDescending<BillCase> { "${it.paid ?: it.due ?: ""}" }.thenByDescending { it.id }).take(2) }.filter { it.info.sub.kind.isEmpty() }
            .mapNotNull { c -> dao.entriesOnce(id).firstOrNull { it.id == c.id }?.let { e -> mails.firstOrNull { it.id == e.sourceId && it.text.isNotBlank() && FolderPapers.ready(it, mails) } } }.distinctBy { it.id }
        if (todo.isEmpty()) { note(KINDS); return }
        try {
            val m = model(); val system = FolderRead.entries(language)
            for (mail in todo) {
                // A long paper is asked in parts, and its first one says what it is for.
                val batch = FolderRead.batches(listOf(mail), m.room).first()
                val got = FolderRead.parsed(m.ask(system, FolderRead.input(f.shown, batch, zone, emptyMap(), "")), batch, zone) ?: continue
                val said = BillSubs.read(got.map { it.copy(sourceId = mail.id, source = FolderEntry.MAIL) }, mail.id, mail.sender)
                writing.withLock {
                    if (dao.one(id)?.state != Folder.KEPT) return
                    dao.updateEntries(dao.entriesOnce(id).filter { it.sourceId == mail.id && !it.gone }.mapNotNull { e -> FolderBill.of(e)?.takeIf { it.sub.kind.isEmpty() }?.let { i ->
                        e.copy(plan = FolderBill.write(i.copy(sub = if (e.fix.isEmpty() && !e.confirmed) said.merged(i.sub) else i.sub.copy(kind = said.kind)))) } })
                }
            }
            note(KINDS)
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) { note(tries + 1) }
    }

    /**
     * The person's answer to Compare for the bill of step [entry]: [same] joins it to the case that it was compared with, else it stays a case of
     * its own, unless an older bill has its number too: that one is asked about next. A late bill and the direct debit that may have paid it are asked about without a word on their steps, so [other] names the second
     * one: the debit joins the bill, or the bill keeps that it was not that. Gives the steps that changed as they were, for Undo with [undo], none when it was not asked about.
     */
    suspend fun joinBill(id: Long, entry: Long, same: Boolean, other: Long = 0): List<FolderEntry> = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entry && !it.gone } ?: return@withLock emptyList()
        val info = FolderBill.of(old) ?: return@withLock emptyList()
        if (info.join != BillJoin.ASK) {
            val two = listOf(old, dao.entriesOnce(id).firstOrNull { it.id == other && !it.gone } ?: return@withLock emptyList()).mapNotNull { e -> FolderBill.of(e)?.let { e to it } }
            val groups = FolderState(dao.mailsOnce(id), dao.entriesOnce(id).map(BillVendor::free), zone).groups; val (here, there) = two.map { t -> groups.firstOrNull { g -> g.all.any { it.id == t.first.id } } }.let { it.first() to it.getOrNull(1) }
            if (here != null && there != null && here !== there && twins(id, entry, other)) {
                // Two paid bills that may be one: the later is a paper of the earlier, or both stay and nobody asks again.
                val last = dao.entriesOnce(id).first { it.id == here.head.id }; val i = here.head.info
                dao.updateEntries(listOf(last.copy(plan = FolderBill.write(if (same) BillSections.joined(i.copy(join = BillJoin.SAME, into = there.head.id, ask = 0, rule = 0), there.head.info) else i.copy(join = BillJoin.NEW, into = 0, ask = there.head.id, rule = BillJoin.TWICE))))); followed(id)
                return@withLock listOf(last)
            }
            val (debit, d) = two.singleOrNull { it.second.paper in BillPaper.settled } ?: return@withLock emptyList(); val (bill, b) = two.firstOrNull { it.first.id != debit.id } ?: return@withLock emptyList()
            dao.updateEntries(listOf(if (same) debit.copy(plan = FolderBill.write(d.copy(join = BillJoin.SAME, into = bill.id, ask = 0, rule = 0).let { BillSections.joined(it, b) }))
                else bill.copy(plan = FolderBill.write(b.copy(apart = true))))); followed(id)
            return@withLock listOf(if (same) debit else bill)
        }
        val all = dao.entriesOnce(id).map(BillVendor::free); val head = all.firstOrNull { it.id == info.ask && !it.gone }?.let(FolderBill::of)
        val groups = BillJoin.groups(FolderState(dao.mailsOnce(id), all, zone).bills)
        val told = info.copy(refused = (info.refused + BillJoin.accounts(info.ask, groups)).distinct()); val more = if (same) null else BillJoin.next(entry, told, info.ask, groups)
        val into = groups.firstOrNull { g -> g.all.any { it.id == info.ask } }; val receipt = into?.items?.singleOrNull()?.takeIf { same && BillJoin.lowers(it.info) && !BillJoin.lowers(info) && BillJoin.less(it.info, info) }
        if (receipt != null) {
            // What is for a part came before its bill, so the bill stays the one to pay and the paper is with it.
            val paid = all.first { it.id == receipt.id }; val now = dao.entriesOnce(id).filter { it.id == entry || it.id == paid.id }; val word = groups.first { g -> g.all.any { it.id == entry } }.told.firstOrNull { BillJoin.of(it, receipt) }
            dao.updateEntries(now.map { e -> e.copy(plan = FolderBill.write(if (e.id == entry) BillSections.joined(info.copy(join = BillJoin.NEW, ask = 0, rule = 0, parts = info.parts.filter { it.at != word?.at }), receipt.info) else receipt.info.copy(join = BillJoin.NEW, into = 0, ask = 0, part = entry))) }); followed(id)
            return@withLock now
        }
        val got = if (same && head != null && into != null) BillSections.joined(BillJoin.joined(info, into, 0).let { if (it.join == BillJoin.SAME) it.copy(into = info.ask) else it }, head)
            else if (more != null) told.copy(ask = more.head, rule = more.rule) else told.copy(join = BillJoin.NEW, ask = if (info.rule == BillJoin.SETTLES) info.ask else 0)
        // The person told the part while its paper was asking, so the paper takes the place of the word.
        val word = if (got.part == 0L) null else into!!.told.firstOrNull { BillJoin.of(it, BillJoin.Item(entry, info, old.at)) }
        val held = if (word == null) emptyList() else dao.entriesOnce(id).filter { e -> into!!.all.any { it.id == e.id } && FolderBill.of(e)?.parts.orEmpty().any { it.at == word.at } }
        dao.updateEntries(held.map { e -> val i = FolderBill.of(e)!!; e.copy(plan = FolderBill.write(i.copy(parts = i.parts.filter { it.at != word!!.at }))) } + old.copy(plan = FolderBill.write(got))); followed(id)
        held + old
    }

    /**
     * Gives each bill of Your bills that has no section one, oldest first: that of an earlier bill of the same payee that the person moved,
     * else what the decision model says of the facts on its paper. With no answer nothing is kept, and the page draws the reading rules'
     * section until one comes.
     */
    internal suspend fun sectionBills(id: Long) {
        for (first in dao.entriesOnce(id).filter { !it.gone && (FolderBill.of(it) ?: BillSide.of(it))?.section?.isEmpty() == true }.sortedWith(compareBy({ it.at }, { it.id }))) {
            if (dao.one(id)?.state != Folder.KEPT) return
            // An invoice that the person sent has one for the lock alone, as it may be of a treatment.
            val info = FolderBill.of(first) ?: BillSide.of(first) ?: continue; val out = BillSide.of(first) != null
            val entries = dao.entriesOnce(id)
            val earlier = entries.filter { !it.gone && it.id != first.id && (it.at < first.at || it.at == first.at && it.id < first.id) }.sortedWith(compareBy({ it.at }, { it.id })).mapNotNull(FolderBill::of)
            val mails = dao.mailsOnce(id)
            val facts = BillSections.facts(info.payee, mails.firstOrNull { it.id == first.sourceId }?.let { FolderPapers.speaker(it, mails).text }.orEmpty())
            val pick = BillSections.follow(info.payee, earlier) ?: BillSections.pick(section(facts)) ?: continue
            val owed = if (out) info.creditor else if (info.creditor.isEmpty()) BillVisit.creditor(facts, creditor(facts)) else info.creditor
            writing.withLock {
                // Not when the person moved it while the model was asked.
                val now = dao.entriesOnce(id).firstOrNull { it.id == first.id }?.takeIf { !it.gone } ?: return@withLock
                val kept = (FolderBill.of(now) ?: BillSide.of(now))?.takeIf { it.section.isEmpty() }?.copy(section = pick.section, how = pick.how, creditor = owed) ?: return@withLock
                dao.updateEntries(listOf(now.copy(plan = FolderBill.write(kept), words = if (BillSide.of(now) != null) BillSide.words(kept) else now.words)))
            }
        }
        writing.withLock { followed(id) }
    }

    /** What the person's answer about a sender changed, for [undoAnswer]: the [mails] as they were, and the senders that the next look goes through [again]. */
    data class Answered(val mails: List<FolderMail>, val again: List<MailSenderSaid> = emptyList())

    /**
     * The person's answer for the [mails] of one sender that may be bills. After a yes the next look fetches the other mails of that sender
     * and judges those that were left out again, with this answer as an example. A no is kept with the mails alone and shuts nobody out, see
     * [BillLook].
     */
    suspend fun answerBills(id: Long, mails: Set<Long>, bill: Boolean): Answered {
        val who = dao.mailsOnce(id).filter { it.id in mails }.map { it.sender.lowercase() }.toSet()
        val old = decide(id, mails, bill)
        return Answered(old, if (bill) senderAgain(id, who) else emptyList())
    }
    /** Undo of [answerBills]. What was judged again meanwhile stays judged. */
    suspend fun undoAnswer(id: Long, a: Answered) {
        undo(id, mails = a.mails)
        writing.withLock { val now = billHeads.senders(id).map { it.sender }.toSet(); billHeads.putSenders(a.again.filter { it.sender in now }.map { it.copy(chance = 1.0) }) }
    }

    /** Lets the next look go through the mails of [senders] in each mailbox once more. Nothing of a judged mail is kept, so it asks the mailbox for them. */
    private suspend fun senderAgain(id: Long, senders: Set<String>): List<MailSenderSaid> = writing.withLock {
        // The span counts as not looked through, so that the work goes on also when the app ends before the look.
        val spans = billHeads.spans(id); spans.forEach { billHeads.putSpan(it.copy(open = true)) }
        spans.flatMap { s -> senders.filter { it.isNotBlank() }.map { MailSenderSaid(id, BillLook.again(s.boxId, it), BillLook.AGAIN) } }.also { billHeads.putSenders(it) }
    }

    /** The person says that [found] of the mailbox [box] is a bill: it is put in, and the other mails of its sender are judged again. */
    suspend fun addBillMail(id: Long, box: String, found: Full): AddMailResult { val r = addMail(id, box, found); senderAgain(id, setOf(found.header.from.lowercase())); return r }

    /**
     * The person fills in what could not be read of the bill of step [entry]: its [amount] with its [currency] or that alone, its last [day], or that there is
     * no day. The bill says that it was typed. Or they answer a doubt: which [account] is right, that it is [owed] and has to be paid, or that the money is [taken] by itself, or that there is [nothing] to pay, so that it is no bill. What counts for the other bills of the company goes there too, see [BillVendor]. Gives the step as it was, for Undo, or null when there is no such bill.
     */
    suspend fun fillBill(id: Long, entry: Long, amount: String = "", currency: String = "", day: java.time.LocalDate? = null, noDay: Boolean = false,
        account: String = "", owed: Boolean = false, taken: Boolean = false, nothing: Boolean = false): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entry && !it.gone } ?: return@withLock null
        var info = FolderBill.of(BillVendor.free(old)) ?: return@withLock null
        if (amount.isNotBlank()) info = info.copy(amount = BillMail.normalizeAmount(amount) ?: return@withLock null, currency = currency.trim().uppercase(), check = false, why = "", typed = (info.typed + FolderBill.AMOUNT).distinct()).let { FolderBill.own(it, FolderBill.AMOUNT) }
        else if (currency.isNotBlank()) info = info.copy(currency = currency.trim().uppercase(), typed = (info.typed + FolderBill.CURRENCY).distinct())
        // An old bill of which they say that it has to be paid is not paid yet, and that is asked no more.
        if (owed && (info.why == FolderBill.PAID || entry in FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).unknownBills)) info = info.copy(owed = true)
        if (account.isNotEmpty() || owed) { val m = dao.mailsOnce(id).firstOrNull { it.id == old.sourceId }; info = FolderBill.answered(info, m?.text.orEmpty(), m?.let(FolderBill::codes).orEmpty(), account) }
        if (taken) info = BillVendor.with(info, BillVendor.TAKEN).copy(told = BillVendor.TAKEN, alone = false)
        if (day != null || noDay) info = FolderBill.own(info, FolderBill.DAY, FolderBill.NO_DAY)
        if (day != null) info = info.copy(due = "$day", counted = false, noDay = false, typed = (info.typed + FolderBill.DAY).distinct())
        else if (noDay) info = info.copy(due = "", counted = false, noDay = true, alone = false, typed = info.typed - FolderBill.DAY)
        info = info.copy(looked = true)
        // The word of an old version that it is paid finds its bill by these words.
        val told = currency.isNotBlank() && amount.isBlank() && FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).paidWords(old).isNotEmpty()
        val new = old.copy(plan = FolderBill.write(info), words = if (told) old.words else FolderBill.pay(info), due = info.due)
        dao.updateEntries(listOf(if (nothing) BillVendor.told(new, BillVendor.NOTHING).copy(fixedAt = clock(), confirmed = false) else new)); settled(id)
        old
    }

    /** The person says that they paid [amount] of the bill of step [entry], so the rest stays open. Gives its step as it was, for Undo with [undo], or null when that is no part of what is left. */
    suspend fun partBill(id: Long, entry: Long, amount: String): FolderEntry? = writing.withLock {
        val at = clock(); val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val sum = BillMail.normalizeAmount(amount)?.takeIf { BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, day).firstOrNull { it.id == entry }?.let { c -> BillsPage.part(c, it) } == true } ?: return@withLock null
        val old = dao.entriesOnce(id).firstOrNull { it.id == entry && !it.gone } ?: return@withLock null; val info = FolderBill.of(old) ?: return@withLock null
        dao.updateEntries(listOf(old.copy(plan = FolderBill.write(info.copy(parts = info.parts + FolderBill.Part(sum, "$day", at)))))); settled(id)
        old
    }
    /**
     * Persists the person's answer to "Do you pay all of this bill?" (or a correction from Who pays).
     * [mode] is [FolderBill.SHARE_ALL], [FolderBill.SHARE_PART], or [FolderBill.SHARE_NONE].
     * Never guesses a share or subtracts across currencies. Gives the step as it was, for Undo with [undo].
     */
    suspend fun answerShare(id: Long, entry: Long, mode: String, amount: String = "", currency: String = ""): FolderEntry? = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entry && !it.gone } ?: return@withLock null
        val info = FolderBill.of(old) ?: return@withLock null
        if (info.isRefundCase) return@withLock null
        val cur = currency.trim().uppercase().ifEmpty { info.currency.trim().uppercase() }
        val whole = info.wholeBill
        val wholeCents = BillTotals.cents(whole)
        val next = when (mode) {
            FolderBill.SHARE_ALL -> {
                if (whole.isEmpty()) return@withLock null
                info.copy(
                    totalAmount = info.totalAmount.ifEmpty { whole },
                    ownerShare = whole,
                    ownerShareCurrency = cur,
                    insurerInvolved = true,
                    shareStated = true,
                    shareSource = FolderBill.SHARE_PERSON,
                )
            }
            FolderBill.SHARE_NONE -> {
                info.copy(
                    totalAmount = info.totalAmount.ifEmpty { whole },
                    ownerShare = "0.00",
                    ownerShareCurrency = cur,
                    insurerInvolved = true,
                    shareStated = true,
                    shareSource = FolderBill.SHARE_PERSON,
                )
            }
            FolderBill.SHARE_PART -> {
                val normalized = BillMail.normalizeAmount(amount) ?: return@withLock null
                val shareCents = BillTotals.cents(normalized) ?: return@withLock null
                if (shareCents < 0L || (wholeCents != null && shareCents > wholeCents)) return@withLock null
                info.copy(
                    totalAmount = info.totalAmount.ifEmpty { whole },
                    ownerShare = normalized,
                    ownerShareCurrency = cur,
                    insurerInvolved = true,
                    shareStated = true,
                    shareSource = FolderBill.SHARE_PERSON,
                )
            }
            else -> return@withLock null
        }
        dao.updateEntries(listOf(old.copy(plan = FolderBill.write(next), words = FolderBill.pay(next))))
        settled(id)
        old
    }
    /** Marks a full-pay-then-refund bill as refunded (or back to waiting). Gives the step as it was, for Undo with [undo]. */
    suspend fun refundReceived(id: Long, entry: Long, received: Boolean = true): FolderEntry? = writing.withLock {
        val at = clock(); val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val all = dao.entriesOnce(id).filter { !it.gone }
        val group = BillJoin.groups(all.mapNotNull { e -> FolderBill.of(e)?.let { e to it } })
            .firstOrNull { g -> g.all.any { it.id == entry } }
        val targetId = group?.all?.lastOrNull { it.info.isRefundCase }?.id ?: entry
        val old = all.firstOrNull { it.id == targetId } ?: return@withLock null
        val info = FolderBill.of(old) ?: return@withLock null
        if (!info.isRefundCase) return@withLock null
        val nextState = when {
            received -> FolderBill.REFUND_RECEIVED
            info.refundExpected.isNotEmpty() -> FolderBill.REFUND_EXPECTED
            else -> FolderBill.REFUND_UNSTATED
        }
        val next = info.copy(refundState = nextState, refundReceivedDay = if (received) "$day" else "")
        dao.updateEntries(listOf(old.copy(plan = FolderBill.write(next), words = FolderBill.pay(next))))
        settled(id)
        old
    }
    /** The person takes back what they said they paid of the bill of step [entry]. Gives the steps as they were, for Undo with [undo]. */
    suspend fun partBack(id: Long, entry: Long, /** Only the last part of this sum, or all without one. */ amount: String = ""): List<FolderEntry> = writing.withLock {
        val all = dao.entriesOnce(id); val own = BillJoin.groups(all.filter { !it.gone }.mapNotNull { e -> FolderBill.of(e)?.let { e to it } }).firstOrNull { g -> g.all.any { it.id == entry } }?.all.orEmpty().filter { it.info.parts.isNotEmpty() }
        val sum = BillTotals.cents(amount); val last = own.flatMap { x -> x.info.parts.filter { BillTotals.cents(it.amount) == sum }.map { x.id to it } }.maxByOrNull { it.second.at }
        val ids = if (amount.isEmpty()) own.map { it.id }.toSet() else setOfNotNull(last?.first)
        all.filter { it.id in ids }.also { old -> dao.updateEntries(old.map { e -> val i = FolderBill.of(e)!!; e.copy(plan = FolderBill.write(i.copy(parts = if (amount.isEmpty()) emptyList() else i.parts - last!!.second))) }); settled(id) }
    }

    /** The other open bills of Your bills that ask what the person answered for one of the same company, and those that do not any more, see [BillVendor.follow]. In the lock. */
    private suspend fun followed(id: Long) {
        if (dao.one(id)?.kind != Folder.BILLS) return
        val all = dao.entriesOnce(id); if (all.none { e -> FolderBill.of(e)?.let { it.follows.isNotEmpty() || BillVendor.answer(it).isNotEmpty() } == true }) return
        BillVendor.follow(dao.mailsOnce(id), all, zone, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()).takeIf { it.isNotEmpty() }?.let { dao.updateEntries(it) }
    }
    /** The other bills that have the answer about the bill [entry], see [BillVendor.others], or null when it counts for no other. */
    suspend fun others(id: Long, entry: Long): List<String>? = BillVendor.others(dao.entriesOnce(id), entry, Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate())
    /** The person takes back their answer on the bill of step [entry], also one that they gave for another bill of its company. Gives the entries as they were, for Undo with [undo]. */
    suspend fun takeBack(id: Long, entry: Long): List<FolderEntry> {
        val old = writing.withLock {
            if (dao.one(id)?.state != Folder.KEPT) return emptyList()
            val all = dao.entriesOnce(id); val new = BillVendor.back(all, entry).ifEmpty { return emptyList() }
            dao.updateEntries(new); settled(id); all.filter { o -> new.any { it.id == o.id } }
        }
        if (old.any(::wasNoBill)) joinBills(id, byModel = false)
        return old
    }
    private fun wasNoBill(e: FolderEntry) = FolderBill.of(e)?.let { it.told == BillVendor.NO_BILL || it.follows == BillVendor.NO_BILL } == true

    /** The person says that the bills of [steps] are paid. Nobody knows since when, unless the word about the bill of its mail has the day, see [FolderState.asked]. Gives the entries that say so, for [untell]. */
    suspend fun oldPaid(id: Long, steps: Set<Long>): List<Long> = writing.withLock {
        if (dao.one(id)?.state != Folder.KEPT) return@withLock emptyList()
        val at = clock(); val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone); val open = state.stepCards.filter { it.id in steps && it.who == "person" && FolderBill.of(it) != null }
        fun day(e: FolderEntry) = state.asked[e.id]?.let { d -> BillMail.paidOf(d)?.takeIf { !it.undated }?.day?.ifEmpty { "${Instant.ofEpochMilli(d.at).atZone(zone).toLocalDate()}" } }.orEmpty()
        dao.insertEntries(open.map { e -> FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at, plan = BillMail.writePaid(day(e).let { BillMail.PaidProof(day = it, undated = it.isEmpty(), step = e.id) })) })
            .also { settled(id) }
    }

    /**
     * The person said on the [day], before the paper of step [entry] came here, that its bill is paid. A reminder that came after that day still asks,
     * see [FolderState.paidBefore]. Gives the entry that says so, for [untell], or null when the bill is not here.
     */
    suspend fun paidOn(id: Long, entry: Long, day: java.time.LocalDate): Long? = writing.withLock {
        val e = dao.entriesOnce(id).firstOrNull { it.id == entry && !it.gone && FolderBill.of(it) != null }?.takeIf { dao.one(id)?.state == Folder.KEPT } ?: return@withLock null
        val now = clock(); val at = maxOf(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), e.at + 1)
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -now, at = at, fix = FolderEntry.MINE, fixedAt = now,
            plan = BillMail.writePaid(BillMail.PaidProof(day = "$day", step = e.id))))).single().also { settled(id) }
    }
    /** True when the page asks whether the paid bill of step [entry] is that of step [other] once more. */
    private suspend fun twins(id: Long, entry: Long, other: Long): Boolean {
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        return BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today), zone, today).any { c -> c.compare?.let { it.rule == BillJoin.TWICE && it.step == entry && it.there.step == other } == true }
    }
    /** The entries of [all] that are the papers of the bill of step [entry]. */
    private fun whole(all: List<FolderEntry>, entry: Long): List<FolderEntry> {
        val own = BillJoin.groups(all.filter { !it.gone }.mapNotNull { e -> FolderBill.of(e)?.let { e to it } }).firstOrNull { g -> g.all.any { it.id == entry } }?.all.orEmpty().map { it.id }.toSet()
        return all.filter { it.id in own }
    }
    /** The person says that what stands on step [entry] is no bill, open or paid: it leaves the bills and the sums with all its papers, and so does what comes once more of it, see [BillVendor.NO_BILL]. The mails and papers stay. Gives the entries as they were, for Undo with [undo]. */
    suspend fun notBill(id: Long, entry: Long): List<FolderEntry> = writing.withLock {
        if (dao.one(id)?.state != Folder.KEPT) return@withLock emptyList()
        val all = dao.entriesOnce(id); val own = whole(all, entry).ifEmpty { return@withLock emptyList() }; val at = clock()
        val out = own.map { BillVendor.told(it, BillVendor.NO_BILL).copy(fixedAt = at, confirmed = false) }
        val ids = own.map { it.id }.toSet(); val freed = left(all, ids).associateBy { it.id }
        dao.updateEntries(out + freed.values + BillVendor.besides(all.map { freed[it.id] ?: it }, ids, zone)); settled(id)
        val now = dao.entriesOnce(id).associateBy { it.id }
        all.filter { now[it.id] != it }
    }
    /** The person gives the bill of step [entry] the [name] that it is shown by, with all its papers. The one that was read, or a blank one, takes theirs away. Gives the entries as they were, for Undo with [undo]. */
    suspend fun nameBill(id: Long, entry: Long, name: String): List<FolderEntry> = writing.withLock {
        if (dao.one(id)?.state != Folder.KEPT) return@withLock emptyList()
        val all = dao.entriesOnce(id); val own = whole(all, entry); val state = FolderState(dao.mailsOnce(id), all, zone); val typed = MailText.header(name).trim()
        val read = own.mapNotNull(FolderBill::of).map { FolderBill.who(it.creditor.ifEmpty { it.payee }) }.firstOrNull { it.isNotEmpty() }
        val said = if (typed == read) "" else typed
        val old = own.filter { FolderBill.of(it)!!.named != said }
        // The word of an old version that it is paid finds its bill by these words.
        dao.updateEntries(old.map { e -> val i = FolderBill.of(e)!!.copy(named = said); e.copy(plan = FolderBill.write(i), words = if (state.paidWords(e).isEmpty()) FolderBill.pay(i) else e.words) }); followed(id)
        old
    }

    /** The person moves the bill of step [entry] to [section], with all its papers. Gives their steps as they were, for Undo, none when there is no such bill. Later bills of that payee follow it. */
    suspend fun moveBill(id: Long, entry: Long, section: String): List<FolderEntry> = writing.withLock {
        val all = dao.entriesOnce(id)
        val old = whole(all, entry).filter { BillSections.all.any { s -> s.key == section } }
        dao.updateEntries(old.map { it.copy(plan = FolderBill.write(FolderBill.of(it)!!.copy(section = section, how = BillSections.PERSON))) }); followed(id)
        old
    }

    /**
     * The person says that the bill of step [entry], of which nobody knew whether it is paid, is not paid yet: it is open with its day again.
     * Gives the step as it was, for Undo with [undo], or null when nothing was kept.
     */
    suspend fun notPaidYet(id: Long, entry: Long): FolderEntry? = writing.withLock {
        if (dao.one(id)?.state != Folder.KEPT) return@withLock null
        val entries = dao.entriesOnce(id)
        if (entry !in FolderState(dao.mailsOnce(id), entries, zone).unknownBills) return@withLock null
        owe(entries, entry).also { followed(id) }
    }
    private suspend fun owe(entries: List<FolderEntry>, entry: Long): FolderEntry? {
        val old = entries.firstOrNull { it.id == entry && !it.gone } ?: return null
        val free = BillVendor.free(old); val info = FolderBill.of(free) ?: return null
        // Whether it is paid is answered by that.
        val open = if (info.why == FolderBill.PAID || info.noPay == FolderBill.PAID) info.copy(check = false, why = "", noPay = "") else info
        dao.updateEntries(listOf(free.copy(plan = FolderBill.write(FolderBill.own(open.copy(owed = true), FolderBill.OWED)))))
        return old
    }
    /**
     * "Not paid after all" for the bill [c], of which [done] says that it is paid. A word about the bill of its mail stays, because it may be
     * about another one. The bill keeps that it is not paid, so that no later look says otherwise, see [sideBills]. A copy of the bill that has a word of its own loses it too. Gives the entries as they were, for Undo with [undo].
     */
    suspend fun unpaid(id: Long, c: BillCase, done: FolderEntry): List<FolderEntry> {
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone); val word = c.papers.firstNotNullOfOrNull { state.asked[it.step] }
        val all = state.bills.firstOrNull { it.first.id == c.id }?.let { state.paidWords(it.first) }.orEmpty().map { it.id } + done.id
        val old = all.distinct().filter { it != word?.id }.flatMap { takeOut(id, it) }
        return old + listOfNotNull(writing.withLock { if (dao.one(id)?.state != Folder.KEPT) null else owe(dao.entriesOnce(id), c.id).also { followed(id) } })
    }

    /**
     * Reads the words of papers and mails of a health folder once for medicines and diagnoses. [phone] holds, by paper, the phone's own
     * reading of a picture whose words the server read, so that the numbers of its medicines are read twice.
     */
    internal suspend fun healthRead(id: Long, onlyIds: Set<Long>? = null, phone: Map<Long, String> = emptyMap()) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT && it.kind == Folder.HEALTH } ?: return
        val told = FolderTold.of(f)
        val todo = dao.mailsOnce(id).filter { it.place == FolderMail.IN && it.text.isNotBlank() && it.readAt > 0L && FolderPapers.terms(it) && !HealthHub.isSavedExplanation(it) && it.id !in told.health && (onlyIds == null || it.id in onlyIds) }.sortedBy { it.at }
        if (todo.isEmpty()) return
        val m = try { model() } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        for (p in todo) {
            if (dao.one(id)?.state != Folder.KEPT) return
            val added = Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
            val system = HealthRead.instructions(language)
            val input = HealthRead.input(p.text)
            val got = try {
                HealthCheck.of(p.text, m.ask(system, input), added) ?: HealthCheck.of(p.text, m.ask(system, input), added)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            writing.withLock {
                if (dao.one(id)?.state != Folder.KEPT) return@withLock
                // The words may have gone to another row of the file, or be new ones by now. Then it is read again, or was.
                val rows = dao.mailsOnce(id)
                val home = (rows.firstOrNull { it.id == p.id && it.text == p.text } ?: rows.firstOrNull { it.isPaper && it.file != 0L && it.file == p.file && it.text == p.text })?.id ?: return@withLock
                if (home in FolderTold.of(dao.one(id) ?: return@withLock).health) return@withLock
                val existing = dao.entriesOnce(id)
                val renewed = LinkedHashMap<Long, FolderEntry>(); val met = HashSet<Long>()
                /** The entries that a first reading gave for [news]. Each takes the new values while the person has not touched it. */
                fun known(news: List<FolderEntry>): List<FolderEntry?> = HealthAgain.known(existing, news).also { olds ->
                    news.zip(olds).forEach { (new, old) -> if (old != null && met.add(old.id)) HealthAgain.renewed(old, new)?.let { renewed[old.id] = it } }
                }
                val again = existing.any { it.source == FolderEntry.MAIL && it.sourceId == home }
                fun unknown(news: List<FolderEntry>): List<FolderEntry> = known(news).let { olds -> news.filterIndexed { i, _ -> olds[i] == null && (!again || HealthAgain.first(news, i) == i) } }
                val dateStr = got.date?.toString().orEmpty()
                val diags = got.diagnoses.map { d ->
                    val plan = HealthOrders.encodeDiagnosis(DiagnosisInfo(
                        code = d.code, certainty = d.certainty, side = d.side,
                        chronic = if (d.chronic) "letter" else "", chronic_quote = if (d.chronic) d.chronicQuote else "",
                        date = dateStr,
                    ))
                    FolderEntry(folderId = id, kind = "diagnosis", value = d.words, words = d.translation, quote = d.quote,
                        source = FolderEntry.MAIL, sourceId = home, at = p.at, doubt = FolderEntry.AWAITS, plan = plan)
                }
                val diagIds = ArrayList(known(diags).map { it?.id ?: 0L }); val newDiags = diags.filterIndexed { i, _ -> diagIds[i] == 0L }
                if (newDiags.isNotEmpty()) {
                    val ids = dao.insertEntries(newDiags)
                    // A duplicate quote inside one answer is rare; each diagnosis kept its own place by its index.
                    var cursor = 0
                    got.diagnoses.forEachIndexed { i, _ -> if (diagIds[i] == 0L) diagIds[i] = ids[cursor++] }
                }
                val newFindings = unknown(got.findings.map { fn ->
                    FolderEntry(folderId = id, kind = "finding", value = fn.words, words = fn.translation, quote = fn.quote,
                        source = FolderEntry.MAIL, sourceId = home, at = p.at, doubt = FolderEntry.AWAITS,
                        plan = HealthOrders.encodeFinding(FindingInfo(side = fn.side, area = fn.area, date = dateStr, paper_kind = got.paperKind)))
                })
                val newCare = unknown(got.careSteps.map { cs ->
                    val isSafety = cs.kind == "safety_net"
                    val dueStr = if (isSafety) "" else cs.due?.toString().orEmpty()
                    FolderEntry(
                        folderId = id,
                        kind = if (isSafety) "safety_net" else "care_step",
                        label = cs.kind,
                        value = cs.words,
                        words = cs.translation,
                        who = if (isSafety) "" else "person",
                        due = dueStr,
                        quote = cs.quote,
                        source = FolderEntry.MAIL,
                        sourceId = home,
                        at = p.at,
                        doubt = FolderEntry.AWAITS,
                        plan = HealthOrders.encodeCareStep(CareStepInfo(kind = cs.kind, due = dueStr, duration_quote = cs.durationQuote, date = dateStr, paper_kind = got.paperKind)),
                    )
                })
                val newRefs = unknown(got.referrals.map { ref ->
                    FolderEntry(folderId = id, kind = "person", label = "referral", value = ref.kind, words = ref.reason, quote = ref.quote,
                        source = FolderEntry.MAIL, sourceId = home, at = p.at, confirmed = true, plan = HealthPeople.encode(HealthPeople.PersonInfo(code = ref.code)))
                })
                val linkDay = got.date?.toString() ?: Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate().toString()
                val newMeds = unknown(HealthPhoto.medicines(got, id, home, p.at, phone[p.id]) { med -> med.links.mapNotNull { idx -> diagIds.getOrNull(idx)?.takeIf { it > 0L } }.map { MedLink(it, "letter", linkDay) } })
                if (renewed.isNotEmpty()) dao.updateEntries(renewed.values.toList())
                if (newMeds.isNotEmpty()) dao.insertEntries(newMeds)
                if (newFindings.isNotEmpty()) dao.insertEntries(newFindings)
                if (newCare.isNotEmpty()) dao.insertEntries(newCare)
                if (newRefs.isNotEmpty()) dao.insertEntries(newRefs)
                val cur = dao.one(id) ?: return@withLock
                val t = FolderTold.of(cur)
                dao.setTold(id, FolderTold.write(t.copy(health = (t.health + home).distinct())))
                settled(id)
            }
        }
    }

    /** An order page reads each mail with OrderRead, its fixed request and no tools, then writes its sentences from the entries as any folder. */
    private suspend fun readOrder(id: Long, todo: List<FolderMail>, first: Map<Long, app.caboose.shop.FirstReading>, progress: suspend (Int, Int) -> Unit) {
        if (todo.isNotEmpty()) {
            progress(0, todo.size)
            val fetched = Held(accounts()).use { held -> todo.map { m -> whole(m, held, false) } }
            val texts = fetched.associate { (m, _) -> m.id to m }
            writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id in texts }.map { texts.getValue(it.id) }) }
            val m = model(); val zone = zone
            val entries = ArrayList<FolderEntry>(); val readIds = ArrayList<Long>()
            var judged = 0; var refused = 0
            for ((i, mail) in todo.withIndex()) {
                if (dao.one(id)?.state != Folder.KEPT) return
                val cur = texts.getValue(mail.id)
                readIds += cur.id
                if (cur.isPaper) {
                    val pages = if (cur.file != 0L) pdfPages(cur.file) else emptyList()
                    val invoices = if (pages.isNotEmpty()) app.caboose.shop.RidePdf.splitPages(pages) else app.caboose.shop.RidePdf.splitText(cur.text)
                    for (inv in invoices) {
                        if (inv.invoiceNumber.isEmpty() && inv.amountCents == null) continue
                        entries += FolderEntry(
                            folderId = id,
                            kind = "invoice",
                            label = "tax",
                            value = inv.invoiceNumber.ifEmpty { inv.role.name.lowercase() },
                            words = inv.vatRate,
                            quote = inv.invoiceNumber.ifEmpty { inv.issuer }.ifEmpty { "Invoice" },
                            source = FolderEntry.MAIL,
                            sourceId = cur.id,
                            at = cur.at,
                            plan = app.caboose.shop.RidePdf.encode(inv),
                        )
                        if (inv.tourId.isNotEmpty()) {
                            entries += FolderEntry(
                                folderId = id,
                                kind = "number",
                                label = "tour",
                                value = inv.tourId,
                                quote = inv.tourId,
                                source = FolderEntry.MAIL,
                                sourceId = cur.id,
                                at = cur.at,
                            )
                        }
                    }
                    val existingRoutes = dao.entriesOnce(id).filter { !it.gone && it.kind == "route" }
                    entries += app.caboose.shop.RidePdf.routeEntries(invoices, existingRoutes + entries, id, cur.id, cur.at)
                    progress(i + 1, todo.size)
                    continue
                }
                val sent = Instant.ofEpochMilli(cur.at).atZone(zone).toLocalDateTime().toString().take(16)
                val view = app.caboose.shop.ShopGate.view(cur.subject, cur.sender, cur.senderName, cur.text)
                val input = app.caboose.shop.OrderRead.input(view.sender, sent, cur.text, view.subject)
                // The first reading of this mail asked the same when its text is the same. A text that the first look saw cut short is read again, whole.
                val kept = first[mail.id]?.takeIf { it.input == input }?.answer
                val raw = if (kept != null) "" else m.ask(app.caboose.shop.OrderRead.ASK, input) ?: m.ask(app.caboose.shop.OrderRead.ASK, input)
                if (raw != null) {
                    val o = kept ?: runCatching {
                        val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
                        if (from < 0 || to < from) null else kotlinx.serialization.json.Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject
                    }.getOrNull()
                    if (o != null) {
                        val carrierChecked = !cur.failed && isCheckedCarrier(id, cur.sender, cur.text)
                        val got = app.caboose.shop.OrderRead.accept(cur.text, view.sender, sent, o, id, cur.id, cur.at, carrierChecked)
                        judged++; if (got.rejected) refused++
                        entries += got.entries
                        if (got.mark.isNotEmpty()) entries += FolderEntry(folderId = id, kind = app.caboose.shop.Spend.KIND, value = got.mark, quote = got.mark, source = FolderEntry.MAIL, sourceId = cur.id, at = cur.at)
                    }
                }
                progress(i + 1, todo.size)
            }
            // A page whose every mail is no order (a booking of travel or an event) leaves Your shopping. Its mails stay where they are.
            if (judged > 0 && refused == judged && dao.one(id)?.state == Folder.KEPT) { dao.setState(id, Folder.REMOVED); return }
            writing.withLock {
                if (entries.isNotEmpty()) dao.insertEntries(entries)
                dao.updateMails(dao.mailsOnce(id).filter { it.id in readIds }.map { it.copy(readAt = clock()) })
                if (entries.isNotEmpty()) dao.setSaid(id, "") else if (dao.one(id)?.said.isNullOrEmpty()) dao.setSaid(id, Folder.NONE)
            }
            orderRead(id)
        } else if (dao.one(id)?.said.isNullOrEmpty()) dao.setSaid(id, Folder.NONE)
    }

    /**
     * The search cuts long mails short, so each one is fetched once more, with the names of the files that came with it. When that fails, the
     * copy of the search stays.
     */
    private fun whole(m: FolderMail, held: Held, bills: Boolean): Pair<FolderMail, List<String>> = runCatching { if (m.isPaper) null else held.of(m.account)?.get(m.box, m.uid) }.getOrNull()
        ?.takeIf { it.header.messageId == m.messageId }?.let { f -> relayed(m, f).let { r -> r.copy(text = MailText.clean(f.parsed.text).let { if (bills) BillMail.withLinks(it, f.parsed.named, r.sender) else it },hosts = hosts(f), data = f.parsed.data, look = f.parsed.look) } to FolderPapers.attached(f.files).ifEmpty { f.parsed.attachments.map { MailText.header(it.name) } } } ?: (m to emptyList())

    /** [m] from the original sender, when a relay brought it and an older version kept the relay's alias. */
    private fun relayed(m: FolderMail, f: Full): FolderMail = if (m.sender != f.header.from) m else
        accounts().firstOrNull { it.id == m.account }?.let { relayed(it, f) }?.let { (s, n) -> m.copy(sender = s, senderName = MailText.header(n)) } ?: m

    /** A step that a later mail asks for again in other words keeps the words that the page showed, when the decision model says it is the same. */
    private suspend fun again(l: List<FolderEntry>, had: List<FolderEntry>): List<FolderEntry> {
        val before = FolderState.again(l, had).toMap().ifEmpty { return l }
        return l.map { e -> before[e]?.takeIf { same(it.words, e.words) == true }?.let { e.copy(words = it.words) } ?: e }
    }

    private class Asked(val answers: Map<String, Boolean>, val cancel: CancellationException? = null)
    private fun movedLive(entries: List<FolderEntry>, mails: List<FolderMail>): List<FolderEntry> {
        val out = mails.filter { it.place != FolderMail.IN || (it.part != 0L && mails.none { p -> p.id == it.part && p.place == FolderMail.IN }) }.map { it.id }.toSet()
        return entries.filter { it.source != FolderEntry.MAIL || it.sourceId !in out }
    }
    private fun movedPairs(entries: List<FolderEntry>, mails: List<FolderMail>): List<Pair<FolderEntry, FolderEntry>> {
        val live = movedLive(entries, mails).filter { it.sure && (it.kind == "appointment" || it.kind == "deadline") }
        val current = live.filter { it.id > 0 && it.current }
        val fresh = live.filter { it.id < 0 }
        val all = current + fresh
        val out = ArrayList<Pair<FolderEntry, FolderEntry>>()
        for (a in all) for (b in all) {
            if (b.kind != a.kind || b.at <= a.at) continue
            if (a.id > 0 && b.id > 0) continue
            if (a.kind == "appointment" && FolderCheck.date(a.value)?.let { it < Instant.ofEpochMilli(b.at).atZone(zone).toLocalDate() } == true) continue
            if (FolderState.equalMoved(a, b)) continue
            out += a to b
        }
        return out
    }
    /** Asks the moved question for live pairs without a kept answer. Answers stay keyed by entry ids, and cancellation keeps what already came. */
    private suspend fun askMoved(id: Long, entries: List<FolderEntry>, mails: List<FolderMail>): Asked {
        val kept = dao.one(id)?.let { FolderTold.of(it).movedSame }.orEmpty()
        val out = LinkedHashMap<String, Boolean>()
        for ((a, b) in movedPairs(entries, mails)) {
            val k = FolderState.pairKey(a.id, b.id)
            if (k in kept || k in out) continue
            val yes = try { moved(a, b) } catch (e: CancellationException) { return Asked(out, e) }
            if (yes != null) out[k] = yes
        }
        return Asked(out)
    }
    private fun remapPairKey(key: String, remap: Map<Long, Long>): String? {
        val p = key.split(':'); if (p.size != 2) return null
        val a = p[0].toLongOrNull() ?: return null; val b = p[1].toLongOrNull() ?: return null
        if (a < 0 && a !in remap) return null; if (b < 0 && b !in remap) return null
        return FolderState.pairKey(remap[a] ?: a, remap[b] ?: b)
    }
    /** Puts back the old paper kind of every old picture looked at again in the folder; the person's kind stays against later looks. */
    suspend fun undoOldLook(id: Long): Int = writing.withLock {
        val n = dao.undoOldLook(id)
        if (n > 0) settled(id)
        n
    }

    /** Entries that hold now, with links to entries whose mail is out cleared as the page shows them. */
    internal suspend fun liveEntries(id: Long): List<FolderEntry> {
        val mails = dao.mailsOnce(id)
        val told = dao.one(id)?.let { FolderTold.of(it) }
        val settled = FolderPapers.counted(mails, FolderState.settle(dao.entriesOnce(id), mails, zone, FolderState.answered(told?.movedSame.orEmpty()))).filter { !it.gone }
        val ids = settled.map { it.id }.toSet()
        return settled.map { if (it.replacedBy != null && it.replacedBy !in ids) it.copy(replacedBy = null) else it }
    }

    /** Keeps new answers by entry pair ids; an answer already kept is never changed. */
    private suspend fun mergeMoved(id: Long, answers: Map<String, Boolean>, remap: Map<Long, Long> = emptyMap()) {
        if (answers.isEmpty()) return
        val f = dao.one(id) ?: return
        val told = FolderTold.of(f); var m = told.movedSame
        for ((k, yes) in answers) {
            val rk = remapPairKey(k, remap) ?: continue
            if (rk !in m) m = m + (rk to yes)
        }
        if (m != told.movedSame) dao.setTold(id, FolderTold.write(told.copy(movedSame = m)))
    }

    /**
     * Forgets the kept answers of the entries [changed], so a changed or dropped entry is asked again at the next read. That two steps are one
     * task is asked only once, and holds also when the person words it anew.
     */
    private suspend fun dropMoved(id: Long, changed: Set<Long>) {
        if (changed.isEmpty()) return
        val ids = changed - dao.entriesOnce(id).filter { it.kind == "step" }.map { it.id }.toSet()
        val f = dao.one(id) ?: return
        val told = FolderTold.of(f)
        val m = told.movedSame.filterKeys { k ->
            val p = k.split(':'); p.size == 2 && p[0].toLongOrNull() !in ids && p[1].toLongOrNull() !in ids
        }
        if (m.size != told.movedSame.size) dao.setTold(id, FolderTold.write(told.copy(movedSame = m)))
    }

    /** Gives the calendar mails that an earlier version read the day of their event, see [Invites.late]. */
    private suspend fun invited(id: Long): Boolean {
        val f = dao.one(id) ?: return false; if (f.kind == Folder.BILLS || f.isPeople || isOrder(id)) return false
        val (add, drop) = Invites.late(dao.mailsOnce(id), dao.entriesOnce(id), zone); if (add.isEmpty()) return false
        if (drop.isNotEmpty()) dao.dropEntries(drop); dao.insertEntries(add); return true
    }

    /**
     * Opens the steps that a step had replaced only for being newer, see [FolderState.misplaced], and gives those that are open now. The
     * sentences go only when the page shows other steps or another headline after it.
     */
    private suspend fun relink(id: Long): List<FolderEntry> {
        val old = dao.entriesOnce(id)
        val right = FolderState.misplaced(old, dao.mailsOnce(id), zone, FolderState.answered(dao.one(id)?.let { FolderTold.of(it).movedSame }.orEmpty()))
        link(id, old, right)
        return right.filter { it.who == "person" && it.current && FolderBill.of(it) == null }
    }
    private suspend fun link(id: Long, old: List<FolderEntry>, changed: List<FolderEntry>) {
        if (changed.isEmpty()) return
        val mails = dao.mailsOnce(id); val right = changed.associateBy { it.id }
        dao.updateEntries(changed)
        fun seen(l: List<FolderEntry>) = FolderState(mails, l, zone).let { s -> s.stepCards.map { it.id } to s.next?.let { Triple(it.words, it.by, it.yours) } }
        if (seen(old) != seen(old.map { right[it.id] ?: it })) dao.setSaid(id, "")
    }
    /** An earlier version put two folders together and kept nowhere that two steps are one. When the step that hid both no longer does, it is asked once more. */
    private suspend fun retwin(id: Long, freed: List<FolderEntry>) {
        val answers = LinkedHashMap<String, Boolean>()
        for ((i, a) in freed.withIndex()) for (b in freed.drop(i + 1)) same(a.words, b.words)?.let { answers[FolderState.pairKey(a.id, b.id)] = it }
        if (true !in answers.values) return
        writing.withLock {
            if (dao.one(id)?.state != Folder.KEPT) return@withLock
            mergeMoved(id, answers)
            val ids = freed.map { it.id }.toSet(); val now = dao.entriesOnce(id); val by = now.associateBy { it.id }
            val kept = FolderTold.of(dao.one(id) ?: return@withLock).movedSame
            link(id, now, FolderState.settle(now, dao.mailsOnce(id), zone, FolderState.answered(kept)).filter { it.id in ids && it.replacedBy != by.getValue(it.id).replacedBy }.map { by.getValue(it.id).copy(replacedBy = it.replacedBy) })
        }
    }

    /** Brings marks and replacements in line with all entries, and takes back the sentences, which may say what no longer holds. */
    internal suspend fun settled(id: Long) {
        gather(id); followed(id)
        val old = dao.entriesOnce(id).associateBy { it.id }
        val entries = old.values.toList()
        val told = dao.one(id)?.let { FolderTold.of(it) }
        val ids = old.keys
        val mails = dao.mailsOnce(id)
        val mailIds = mails.map { it.id }.toSet()
        val moved = told?.movedSame?.filterKeys { k ->
            val p = k.split(':'); p.size == 2 && p[0].toLongOrNull() in ids && p[1].toLongOrNull() in ids
        }.orEmpty()
        val answeredRead = told?.answeredRead?.filter { k ->
            val p = k.split(':'); p.size == 2 && p[0].toLongOrNull() in ids && p[1].toLongOrNull() in mailIds
        }.orEmpty()
        if (told != null && (moved != told.movedSame || answeredRead != told.answeredRead)) dao.setTold(id, FolderTold.write(told.copy(movedSame = moved, answeredRead = answeredRead)))
        val updated = FolderState.settle(entries, mails, zone, FolderState.answered(moved)).filter { it != old[it.id] }
        dao.updateEntries(updated)
        dao.setSaid(id, "")
    }

    /** The person picked one side of a Compare of two terms: the other term goes, and the chosen one stays. */
    suspend fun chooseTerm(id: Long, keep: Long, drop: Long) = writing.withLock {
        val now = clock()
        dao.updateEntries(dao.entriesOnce(id).filter { it.kind == TermFact.KIND && it.id in setOf(keep, drop) }.map {
            if (it.id == drop) it.copy(fix = FolderEntry.GONE, fixedAt = now, confirmed = false) else it.copy(confirmed = true)
        })
        settled(id)
    }

    /** The person keeps both sides of a Compare. */
    suspend fun keepBothTerms(id: Long, a: Long, b: Long) = writing.withLock {
        dao.updateEntries(dao.entriesOnce(id).filter { it.kind == TermFact.KIND && it.id in setOf(a, b) }.map { it.copy(confirmed = true) })
        settled(id)
    }

    /**
     * Puts the words and the facts of each paper onto one row that is in the folder, see [FolderPapers.handOff] and [FolderPapers.facts]. Also
     * for a folder where an earlier version left them on a row that is out. True when something changed.
     */
    private suspend fun gather(id: Long): Boolean {
        val mails = dao.mailsOnce(id); val hand = FolderPapers.handOff(mails)
        val changed = mails.zip(hand.rows).filter { (old, new) -> old != new }.map { it.second }
        if (changed.isNotEmpty()) { dao.updateMails(changed); handTold(id, hand.handed) }
        val facts = FolderPapers.facts(dao.entriesOnce(id), hand.rows)
        if (facts.dropped.isNotEmpty()) dao.dropEntries(facts.dropped)
        if (facts.moved.isNotEmpty()) dao.updateEntries(facts.moved)
        return changed.isNotEmpty() || facts.moved.isNotEmpty() || facts.dropped.isNotEmpty()
    }
    private suspend fun handTold(id: Long, handed: Map<Long, Long>) {
        if (handed.isEmpty()) return
        val old = FolderTold.of(dao.one(id) ?: return); val next = handedTold(old, handed)
        if (next != old) dao.setTold(id, FolderTold.write(next))
    }
    /** What was read of the words goes with them: a row counts as read for health exactly when the row that gave it the words did. */
    private fun handedTold(t: FolderTold, handed: Map<Long, Long>): FolderTold {
        var x = t
        for ((a, b) in handed) {
            if (a in t.health != b in x.health) x = x.copy(health = if (a in t.health) x.health + b else x.health - b)
            if (a in t.covered && b !in x.covered) x = x.copy(covered = (x.covered + b).distinct())
            if (a in t.numbersRead && b !in x.numbersRead) x = x.copy(numbersRead = x.numbersRead + b)
            if (x.cancels.any { it.mail == a || it.ticket == a }) x = x.copy(cancels = x.cancels.map { it.copy(mail = if (it.mail == a) b else it.mail, ticket = if (it.ticket == a) b else it.ticket) })
        }
        return x
    }

    /** Asks the terms reader to read one source again after a failed read. */
    suspend fun retryTerms(id: Long, mailId: Long) {
        writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id == mailId }.map { it.copy(termsAt = 0, termsWhy = "") }) }
        termsRead(id, setOf(mailId))
        cancelRead(id)
        hintRead(id)
    }

    /**
     * The person asks to read a mail or paper again, since it gave no bill: its entries go, and it is read from its own words as a new one.
     * Its place in the folder stays. A mail that is still being read does nothing.
     */
    suspend fun readAgain(id: Long, mailId: Long) = writing.withLock {
        val mail = dao.mailsOnce(id).firstOrNull { it.id == mailId && it.readAt > 0 && it.place == FolderMail.IN && it.why != FolderMail.READING } ?: return@withLock
        val entries = dao.entriesOnce(id)
        // Its attached paper already gave the bill: reading the mail body again would make a second bill.
        val paperBill = !mail.isPaper && dao.mailsOnce(id).any { p -> p.part == mailId && entries.any { e -> e.source == FolderEntry.MAIL && e.sourceId == p.id && !e.gone && (FolderBill.of(e) != null || BillSide.of(e) != null) } }
        if (paperBill) return@withLock
        val mine = entries.filter { it.source == FolderEntry.MAIL && it.sourceId == mailId && (it.fix.isEmpty() || it.fix == FolderEntry.GONE) }
        if (mine.isNotEmpty()) dao.dropEntries(mine.map { it.id })
        dao.updateMails(listOf(mail.copy(readAt = 0, why = "")))
        settled(id)
    }

    /** The person looked at a doubtful entry and it is right. */
    suspend fun confirm(id: Long, entry: Long): Was = writing.withLock {
        if (dao.one(id) == null) return@withLock Was(emptyList(), emptyList())
        val entries = dao.entriesOnce(id)
        val e = entries.firstOrNull { it.id == entry } ?: return@withLock Was(emptyList(), emptyList()); var added = emptyList<Long>()
        if (e.doubt == FolderEntry.ASKS && (e.kind == "appointment" || e.kind == "deadline")) {
            FolderState(dao.mailsOnce(id), entries, zone).against(e, FolderTold.of(dao.one(id)!!).movedSame)?.let { held ->
                mergeMoved(id, mapOf(FolderState.pairKey(e.id, held.id) to true))
            }
        }
        dao.confirm(entry)
        if (e.kind == Leg.KIND) {
            val l = Leg.of(e)
            if (l != null && l.notCovered && l.coverQuote.isNotBlank()) {
                val part = CoverPart(e.value, l.from.name.ifEmpty { l.from.code }, l.to.name.ifEmpty { l.to.code })
                val has = dao.entriesOnce(id).any { x -> x.kind == "step" && x.label == "cover" && CoverPart.of(x.plan)?.let { p -> p.start == part.start && p.from == part.from && p.to == part.to } == true }
                if (!has) added = dao.insertEntries(listOf(FolderEntry(folderId = e.folderId, kind = "step", label = "cover", words = l.coverStep(e.value), quote = l.coverQuote,
                    source = e.source, sourceId = e.sourceId, at = e.at, who = "person", plan = part.text())))
            }
        }
        settled(id)
        Was(listOf(e), added)
    }

    /**
     * The person's language is not the one the sentences on top were written in, so they are asked for again at the next look. The words
     * of the entries and the names stay: the person has seen them and may have put them right, and a step is known again by its words.
     */
    suspend fun unsay() = writing.withLock { dao.allOnce().filter { it.said.isNotEmpty() && it.said != Folder.NONE }.forEach { dao.setSaid(it.id, "") } }

    /** Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand. */
    suspend fun say(id: Long) {
        val folder = dao.one(id) ?: return
        if (folder.kind == Folder.HEALTH) { dao.setSaid(id, Folder.NONE); return }
        val name = folder.shown
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, owed = dao.one(id)?.let { FolderTold.of(it).owed })
        val state = state(); if (state.timeline.none { it.current }) { if (isOrder(id)) dao.setSaid(id, Folder.NONE); return }
        // What comes next on a journey changes with the hour, so the app says it.
        if (state.trip != null) { dao.setSaid(id, Folder.NONE); return }
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        // A bill is drawn by the app: a model's sentence could promise an answer that no bill brings.
        if (dao.one(id)?.let { FolderBill.drawn(it, state) } == true) { dao.setSaid(id, Folder.NONE); return }
        val m = model(); val facts = state.facts(name, today)
        val said = state.taken(m.ask(FolderRead.say(language), facts)) ?: state.taken(m.ask(FolderRead.say(language), facts)) ?: Folder.NONE
        // The person may have corrected something meanwhile. Then it is asked again.
        writing.withLock { if (state().facts(name, today) == facts) dao.setSaid(id, said) }
    }


    // MARK: Practice search and its page

    private val pageStore: app.caboose.shop.ShopStore
        get() = robots ?: error("No practice page store")

    /** Finds up to three practices from web results through a model request with no tools. */
    suspend fun findPractice(name: String, town: String?, language: String = this.language): List<HealthRead.PracticeHit> =
        findPractice(name, town, language) { q, lang -> app.caboose.agent.WebSearch.hits(q, lang) }

    internal suspend fun findPractice(name: String, town: String?, language: String, search: suspend (String, String) -> List<app.caboose.agent.Builtins.Hit>): List<HealthRead.PracticeHit> {
        val query = listOf(name.trim(), town.orEmpty().trim()).filter { it.isNotEmpty() }.joinToString(" ")
        if (query.isEmpty()) return emptyList()
        val hits = search(query, language)
        val results = HealthPage.searchText(hits)
        val system = HealthRead.practicePick(language)
        val input = HealthRead.practiceInput(results)
        val m = model()
        var got = HealthCheck.practice(results, m.ask(system, input))
        if (got.isEmpty()) got = HealthCheck.practice(results, m.ask(system, input))
        return got
    }

    /** Reads the site's first page only for its links, asks which one is the news page, and returns that page's title and address. */
    suspend fun previewPractice(hit: HealthRead.PracticeHit, language: String = this.language, now: Long = clock()): HealthPage.Preview {
        val m = model()
        return HealthPage.preview(hit, { system, input -> m.ask(system, input) }, language, pageStore, now)
    }

    /** Saves a practice's name, phone and page fields in its person entry. */
    suspend fun savePracticeInfo(id: Long, name: String, info: PracticeInfo): FolderEntry? = writing.withLock {
        val old = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
        val now = clock(); val plan = HealthOrders.encodePractice(info)
        if (old != null) {
            val e = old.copy(words = "", value = name.trim(), plan = plan, fix = FolderEntry.MINE, fixedAt = now, was = old.value)
            dao.updateEntries(listOf(e)); settled(id); old
        } else {
            val row = FolderEntry(folderId = id, kind = "person", label = "practice", words = "", value = name.trim(), quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = plan)
            val ins = dao.insertEntries(listOf(row)).single(); settled(id); row.copy(id = ins)
        }
    }

    /** Reads a practice's page politely once when due, or when the person confirmed it. Sends only a changed page to the server. */
    suspend fun readPracticePage(id: Long, force: Boolean = false, language: String = this.language, region: String = HealthOrders.region(), nowMs: Long = clock()): String {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT && it.kind == Folder.HEALTH } ?: return ""
        val p = FolderPapers.counted(dao.mailsOnce(id), dao.entriesOnce(id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } ?: return ""
        val info = HealthOrders.parsePractice(p)
        if (info.page.isBlank() || !HealthPage.due(info, nowMs, zone, force)) return ""
        val got = HealthPage.fetch(info.page, info, pageStore, nowMs, conditional = info.etag.isNotBlank() || info.modified.isNotBlank())
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        if (got.fault.isNotEmpty()) {
            writing.withLock {
                val cur = dao.entriesOnce(id).firstOrNull { it.id == p.id } ?: return@withLock
                val ci = HealthOrders.parsePractice(cur)
                val since = if (ci.fault == got.fault && ci.faultSince > 0) ci.faultSince else nowMs
                dao.updateEntries(listOf(cur.copy(plan = HealthOrders.encodePractice(ci.copy(fault = got.fault, faultSince = since)))))
                settled(id)
            }
            return got.fault
        }
        if (got.status == 304) {
            writing.withLock {
                val cur = dao.entriesOnce(id).firstOrNull { it.id == p.id } ?: return@withLock
                val ci = HealthOrders.parsePractice(cur)
                dao.updateEntries(listOf(cur.copy(plan = HealthOrders.encodePractice(ci.copy(
                    checked = nowMs, fault = "", faultSince = 0,
                    etag = got.etag.ifBlank { ci.etag }, modified = got.modified.ifBlank { ci.modified },
                    minute = HealthPage.minute(ci),
                )))))
            }
            return ""
        }
        val doc = HealthPage.readHtml(got.body, got.url)
        val text = doc.text.ifBlank { got.body.trim() }
        if (text.isBlank()) return HealthPage.ANSWERED
        val system = HealthRead.pageRead(today.toString(), language)
        val input = HealthRead.pageInput(text)
        val m = model()
        var read = HealthCheck.page(text, m.ask(system, input), today)
        if (read.notices.isEmpty() && read.order.ways.isEmpty() && read.order.quote.isEmpty() && read.orderMail.isEmpty() && read.phone.isEmpty()) {
            read = HealthCheck.page(text, m.ask(system, input), today)
        }
        writing.withLock {
            val cur = dao.one(id) ?: return@withLock
            if (cur.state != Folder.KEPT) return@withLock
            val all = dao.entriesOnce(id)
            val curP = all.firstOrNull { it.id == p.id } ?: return@withLock
            val pi = HealthOrders.parsePractice(curP)
            val existing = all.filter { it.kind == "notice" }
            val adds = ArrayList<FolderEntry>()
            for (n in read.notices) {
                val same = existing.any { e ->
                    val oi = HealthOrders.parseNotice(e)
                    oi.kind == n.kind && oi.from == n.from && oi.to == n.to && oi.doctor == n.doctor && (n.kind != "offer" || oi.kind == "offer" && e.quote == n.quote)
                }
                if (same) continue
                adds += FolderEntry(folderId = id, kind = "notice", label = n.kind, words = n.quote, value = n.text, quote = n.quote,
                    source = FolderEntry.ADDED, sourceId = 0, at = nowMs, fix = FolderEntry.MINE, fixedAt = nowMs,
                    plan = HealthOrders.encodeNotice(NoticeInfo(kind = n.kind, from = n.from, to = n.to, doctor = n.doctor, seen = today.toString())))
            }
            val fillPhone = pi.phone.isBlank() && read.phone.isNotBlank()
            val np = pi.copy(
                phone = if (fillPhone) read.phone else pi.phone,
                phoneFromPage = pi.phoneFromPage || fillPhone,
                title = doc.title.ifBlank { pi.title },
                ways = read.order.ways, way_quote = read.order.quote, mail = read.orderMail,
                checked = nowMs, fault = "", faultSince = 0,
                etag = got.etag.ifBlank { pi.etag }, modified = got.modified.ifBlank { pi.modified },
                minute = HealthPage.minute(pi),
            )
            if (adds.isNotEmpty()) dao.insertEntries(adds)
            dao.updateEntries(listOf(curP.copy(plan = HealthOrders.encodePractice(np))))
            tighten(id, region)
            settled(id)
        }
        return ""
    }

    /** A page never moves an order day later: remember the earliest Order by a closure moved it to. */
    private suspend fun tighten(id: Long, region: String) {
        val all = dao.entriesOnce(id)
        val closed = HealthOrders.closed(all)
        if (closed.isEmpty()) return
        var changed: List<FolderEntry> = emptyList()
        for (e in all) {
            if (e.kind != "medicine" || e.gone || e.confirmed.not() && e.doubt.isNotEmpty()) continue
            val info = HealthOrders.parseInfo(e)
            if (info.stage == "collect") continue
            val out = HealthOrders.runsOut(info) ?: continue
            val needs = info.needs.trim().toIntOrNull() ?: 5
            val with = HealthOrders.orderBy(out, needs, region, closed)
            val without = HealthOrders.orderBy(out, needs, region)
            if (with >= without) continue
            val oldEarliest = FolderCheck.date(info.earliest)
            if (oldEarliest == null || with < oldEarliest) {
                changed += e.copy(plan = HealthOrders.encodeInfo(info.copy(earliest = with.toString())))
            }
        }
        if (changed.isNotEmpty()) dao.updateEntries(changed)
    }

    /** A practice's offer becomes a folder step due in seven days. */
    suspend fun remindOffer(id: Long, notice: FolderEntry, today: LocalDate = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()): FolderEntry {
        val n = HealthOrders.parseNotice(notice)
        val raw = notice.value.substringBefore(':').trim().ifBlank { "the offer" }.lowercase()
        val topic = if (raw.length > 4 && raw.endsWith("s") && !raw.endsWith("ss")) raw.dropLast(1) else raw
        val title = HealthWords.offerStep(topic)
        return addTyped(id, FolderEntry(kind = "step", words = title, due = today.plusDays(7).toString(), quote = notice.quote, source = FolderEntry.ADDED, sourceId = 0, at = clock()))
    }


    /**
     * Moves the chosen [mails] and [entries] from folder [from] to [to], as the person asked. A mail leaves a copy out in its old folder, with the rest
     * of its thread, and goes in in the new one with its papers and the entries that came with it. Returns what is needed for Undo, or null when
     * there is nothing to move or the health lock keeps it where it is.
     */
    suspend fun move(from: Long, mails: Collection<Long> = emptyList(), entries: Collection<Long> = emptyList(), to: Long, createdTo: Boolean = false): FolderMoveReceipt? = writing.withLock {
        if (from == to) return@withLock null
        val oldFrom = dao.one(from)?.takeIf { it.state != Folder.REMOVED } ?: return@withLock null
        val oldTo = dao.one(to)?.takeIf { it.state != Folder.REMOVED } ?: return@withLock null
        // A health paper stays behind the lock: nothing of Your health goes to another folder.
        if (oldFrom.kind == Folder.HEALTH && oldTo.kind != Folder.HEALTH || oldFrom.isPeople || oldTo.isPeople) return@withLock null
        val fromMails = dao.mailsOnce(from); val toMails = dao.mailsOnce(to)
        val fromEntries = dao.entriesOnce(from); val toEntries = dao.entriesOnce(to)
        val files = dao.allFiles(); val fromFiles = files.filter { it.folderId == from }; val toFiles = files.filter { it.folderId == to }
        val byId = fromMails.associateBy { it.id }
        val explicitMails = LinkedHashSet<Long>(); val explicitPapers = LinkedHashSet<Long>(); val directEntries = LinkedHashSet<Long>()
        for (id in mails) {
            val m = byId[id] ?: continue
            if (m.isPaper) {
                if (m.added) explicitPapers += id else byId[m.part]?.let { explicitMails += it.id } ?: run { explicitPapers += id }
            } else explicitMails += id
        }
        for (id in entries) {
            val e = fromEntries.firstOrNull { it.id == id } ?: continue
            if (e.source == FolderEntry.MAIL) {
                val m = byId[e.sourceId]
                if (m == null) { directEntries += id; continue }
                if (m.isPaper) { if (m.added) explicitPapers += m.id else byId[m.part]?.let { explicitMails += it.id } ?: run { explicitPapers += m.id } }
                else explicitMails += m.id
            } else directEntries += id
        }
        if (explicitMails.isEmpty() && explicitPapers.isEmpty() && directEntries.isEmpty()) return@withLock null
        // The rest of the thread goes out of the old folder with a moved mail.
        val threadIds = explicitMails.flatMap { m -> FolderFit.ids(byId.getValue(m)) }.toSet()
        val thread = LinkedHashSet<Long>(explicitMails)
        var grew = true
        while (grew) {
            grew = false
            for (m in fromMails) if (!m.isPaper && m.id !in thread && FolderFit.ids(m).any { it in threadIds }) { thread += m.id; grew = true }
        }
        // Papers that came with a moved mail move with it; papers put in by hand move themselves.
        val movedPapers = LinkedHashSet<Long>(explicitPapers)
        for (m in fromMails) if (m.isPaper && m.part != 0L && m.part in explicitMails) movedPapers += m.id
        val movedMails = explicitMails
        val movedEntriesAll = LinkedHashSet<Long>(directEntries)
        for (e in fromEntries) if (e.source == FolderEntry.MAIL && (e.sourceId in movedMails || e.sourceId in movedPapers)) movedEntriesAll += e.id
        if (movedMails.isEmpty() && movedPapers.isEmpty() && directEntries.isEmpty()) return@withLock null
        // What the person closed goes with its booking.
        movedEntriesAll += Closing.along(fromEntries, movedEntriesAll)
        val now = clock()
        val nextId = (dao.allMails().maxOfOrNull { it.id } ?: 0L) + 1
        var newMailId = maxOf(nextId, (dao.allMails().maxOfOrNull { it.id } ?: 0L))
        fun freshId(): Long = ++newMailId
        // Old side: moved mails and the rest of their thread are out, decided by the person.
        // If a waiting representative leaves, promote one grouped sibling so it is never orphaned.
        val leaving = fromMails.filter { !it.isPaper && it.id in thread && it.place == FolderMail.WAITS && it.why.isNotEmpty() }
            .mapNotNull { m -> FolderFit.sender(m.sender).takeIf { it.isNotEmpty() }?.let { it to m.why } }.toSet()
        val rawOutMails = fromMails.map { m ->
            when {
                !m.isPaper && m.id in thread -> m.copy(place = FolderMail.OUT, byPerson = true, why = "", number = m.number)
                m.isPaper && m.part != 0L && m.part in thread -> m.copy(place = FolderMail.OUT, byPerson = true, why = "")
                else -> m
            }
        }
        val promoted = leaving.mapNotNull { (sender, why) ->
            if (rawOutMails.any { it.place == FolderMail.WAITS && it.why == why && FolderFit.sender(it.sender) == sender }) null
            else rawOutMails.filter { !it.byPerson && it.place == FolderMail.OUT && it.why == "${FolderFit.GROUPED}$why" && FolderFit.sender(it.sender) == sender }
                .minWithOrNull(compareBy({ it.at }, { it.id }))?.id?.let { it to why }
        }.toMap()
        val outMails = if (promoted.isEmpty()) rawOutMails else rawOutMails.map { m -> promoted[m.id]?.let { m.copy(place = FolderMail.WAITS, why = it) } ?: m }
        val outHand = FolderPapers.handOff(outMails)
        // The facts of a paper go with it, so a copy that stays keeps the words and is not read for them once more.
        val stays = outHand.handed.values.toSet()
        val outRows = outHand.rows.map { if (it.id in stays && it.text.isNotBlank() && it.readAt == 0L) it.copy(readAt = now) else it }
        val newCopies = ArrayList<FolderMail>()
        val idMap = HashMap<Long, Long>()
        for (id in movedMails) {
            val m = byId.getValue(id)
            val existing = toMails.firstOrNull { !it.isPaper && it.place == FolderMail.IN && FolderFit.same(it) == FolderFit.same(m) }
            val toId = existing?.id ?: freshId()
            idMap[id] = toId
            if (existing == null) newCopies += m.copy(id = toId, folderId = to, place = FolderMail.IN, byPerson = true, why = "")
        }
        // Move papers of a moved mail, or a paper put in by hand, to the new folder. Their mail's new number is their `part`.
        val outPapers = ArrayList<FolderMail>(); val movedPaperIdMap = HashMap<Long, Long>()
        fun there(p: FolderMail) = if (p.added) toMails.firstOrNull { it.isPaper && it.added && FolderFit.same(it) == FolderFit.same(p) }
            else toMails.firstOrNull { it.isPaper && !it.added && it.messageId.isNotEmpty() && it.messageId == p.messageId }
        for (pid in movedPapers) {
            val p = byId[pid] ?: continue
            val existing = there(p)
            if (existing != null) { movedPaperIdMap[pid] = existing.id; continue }
            val newPart = when {
                p.part == 0L -> 0L
                idMap.containsKey(p.part) -> idMap.getValue(p.part)
                p.part in movedMails -> idMap.getValue(p.part)
                else -> 0L
            }
            // A copy takes the words of its file along, unless the row that has them goes too. The facts stay with the row that they stand on.
            val voice = FolderPapers.speaker(p, fromMails)
            val moved = (if (voice.id in movedPapers && there(voice) == null) p else FolderPapers.worded(p, fromMails, now)).copy(folderId = to, place = FolderMail.IN, byPerson = true, why = "", part = if (newPart == 0L) 0L else newPart)
            newCopies += moved
            outPapers += moved
            movedPaperIdMap[pid] = pid
        }
        // Entries leave the old folder with their mail or paper, with every correction and struck value as it was.
        val movedEntries = fromEntries.filter { it.id in movedEntriesAll || (it.source == FolderEntry.MAIL && (it.sourceId in movedMails || it.sourceId in movedPapers)) }
            .map { e -> e.copy(folderId = to, sourceId = if (e.source == FolderEntry.MAIL) idMap[e.sourceId] ?: movedPaperIdMap[e.sourceId] ?: e.sourceId else e.sourceId) }
        val movedEntryIds = movedEntries.map { it.id }.toSet()
        val oldEntries = fromEntries.filter { it.id !in movedEntryIds }
        // What a Later moved with a step follows its key to the new folder. A receipt moved out of a trip is not offered again.
        val fromTold = FolderTold.of(oldFrom); val toTold = FolderTold.of(oldTo)
        val keysToMove = fromTold.moved.filterKeys { k -> k.split(':').any { it in movedEntryIds.map(Long::toString) } }
        val fromIsTrip = FolderState(fromMails, fromEntries, zone).trip != null
        val movedReceiptKeys = if (fromIsTrip) movedMails.mapNotNull { byId[it] }.flatMap { m ->
            listOfNotNull(FolderExpenses.receiptKey(m), m.messageId.takeIf { it.isNotEmpty() })
        } else emptyList()
        val newFromTold = handedTold(fromTold.copy(moved = fromTold.moved - keysToMove.keys,
            notReceipts = (fromTold.notReceipts + movedReceiptKeys).distinct().takeLast(60)), outHand.handed)
        // What was settled about a cancelled ticket goes along when the mail and the ticket both do.
        fun newRow(row: Long) = idMap[row] ?: movedPaperIdMap[row]
        val cancels = fromTold.cancels.mapNotNull { c -> newRow(c.mail)?.let { m -> (if (c.ticket == 0L) 0L else newRow(c.ticket))?.let { c.copy(mail = m, ticket = it) } } }
        val newToTold = toTold.copy(moved = toTold.moved + keysToMove, cancels = (toTold.cancels + cancels).distinct(),
            numbersRead = (toTold.numbersRead + fromTold.numbersRead.mapNotNull(::newRow)).distinct())
        // A file belongs to one folder. It goes with its papers, and when one of the same file stays, the other folder gets a copy of its own.
        val goes = newCopies.filter { it.isPaper && it.file != 0L }; val going = goes.map { it.id }.toSet()
        val stay = outRows.filter { it.isPaper && it.file != 0L && it.id !in going }.groupBy { it.file }
        val movedFiles = ArrayList<FolderFile>(); val copies = HashMap<Long, Long>()
        for ((id, rows) in goes.groupBy { it.file }) {
            val f = files.firstOrNull { it.id == id }?.takeIf { it.folderId != to } ?: continue; val home = FolderPapers.home(rows.first())
            if (f.folderId == from && id !in stay) movedFiles += f.copy(folderId = to, mailId = home) else copied(f, to, home).takeIf { it != 0L }?.let { copies[id] = it }
        }
        for (f in fromFiles) {
            val rows = stay[f.id]
            if (rows != null) rows.firstOrNull { it.place == FolderMail.IN }?.let(FolderPapers::home)?.takeIf { it != f.mailId }?.let { movedFiles += f.copy(mailId = it) }
            // A ticket of an earlier version, which no paper names yet.
            else if (f.mailId in movedMails && goes.none { it.file == f.id }) movedFiles += f.copy(folderId = to, mailId = idMap.getValue(f.mailId))
        }
        // Write it all: old mails updated in place, new copies inserted, papers moved with their row id kept when possible.
        val updates = outRows.filter { it != fromMails.first { o -> o.id == it.id } }
        if (updates.isNotEmpty()) dao.updateMails(updates)
        // Insert copies of mails. For papers we keep the same row id by removing from old via update? A row keeps one folderId.
        val mailCopies = newCopies.filter { !it.isPaper }
        if (mailCopies.isNotEmpty()) dao.insertMails(mailCopies)
        // Papers of a moved mail or put in by hand: move by updating the row (same id) to the new folder; if a target copy exists we leave the old row out.
        val paperMoves = newCopies.filter { it.isPaper && it.part != 0L || it.added }.map { it.copy(file = copies[it.file] ?: it.file) }
        for (p in paperMoves) {
            val oldRow = fromMails.firstOrNull { it.id == p.id }
            if (oldRow != null && movedPaperIdMap[p.id] == p.id) dao.updateMails(listOf(p.copy(id = p.id)))
        }
        // A paper row whose mail was copied needs its part updated to the new mail id, done above in newCopies copy.
        if (movedEntries.isNotEmpty()) dao.updateEntries(movedEntries)
        if (movedFiles.isNotEmpty()) dao.updateFiles(movedFiles)
        if (newFromTold != fromTold) dao.setTold(from, FolderTold.write(newFromTold))
        if (newToTold != toTold) dao.setTold(to, FolderTold.write(newToTold))
        dao.setSaid(from, ""); dao.setSaid(to, "")
        FolderMoveReceipt(
            from = from, to = to, fromName = oldFrom.shown, toName = oldTo.shown,
            oldFrom = oldFrom, oldTo = oldTo,
            oldFromMails = fromMails, oldToMails = toMails,
            oldFromEntries = fromEntries, oldToEntries = toEntries,
            oldFromFiles = fromFiles, oldToFiles = toFiles, createdTo = createdTo,
            out = outRows.filter { it.place == FolderMail.OUT && byId.getValue(it.id).place != FolderMail.OUT }.map { it.id }.toSet(),
        )
    }

    /** Moves some items into a new folder, named from what was picked unless [name] says otherwise. */
    suspend fun moveNew(from: Long, mails: List<Long> = emptyList(), entries: List<Long> = emptyList(), name: String? = null): FolderMoveReceipt? {
        val f = dao.one(from) ?: return null
        val pickedMails = dao.mailsOnce(from).filter { it.id in mails }
        val pickedEntries = dao.entriesOnce(from).filter { it.id in entries }
        val base = name?.let(FolderName::normalized)?.takeIf { it.isNotEmpty() } ?: FolderName.of(pickedMails, pickedEntries)
        val others = dao.allOnce().map { it.shown } + dao.allOnce().map { it.name }
        var title = base; var n = 2
        while (FolderName.problem(title, others) != null) title = FolderName.normalized("$base ${n++}")
        val to = empty(title)
        val r = move(from, mails, entries, to, createdTo = true)
        if (r == null) dao.drop(to)
        return r
    }


    /**
     * Puts folders [keep] and [other] together into [keep], keeping one copy of a shared mail and both steps that the decision model says are
     * one. Reminders are off only if both were off, and the name the person gave wins; otherwise the older folder's. Returns the change for
     * Undo, or null when they cannot be put together.
     */
    suspend fun join(keep: Long, other: Long, name: String? = null): FolderMoveReceipt? = writing.withLock {
        if (keep == other) return@withLock null
        val k = dao.one(keep)?.takeIf { it.state != Folder.REMOVED } ?: return@withLock null
        val o = dao.one(other)?.takeIf { it.state != Folder.REMOVED } ?: return@withLock null
        if (k.apart || o.apart) return@withLock null
        if (isOrder(keep) || isOrder(other) || isShopping(keep) || isShopping(other)) return@withLock null
        val keepMails = dao.mailsOnce(keep); val otherMails = dao.mailsOnce(other)
        val keepEntries = dao.entriesOnce(keep); val otherEntries = dao.entriesOnce(other)
        val keepFiles = dao.allFiles().filter { it.folderId == keep }; val otherFiles = dao.allFiles().filter { it.folderId == other }
        var nextMail = (dao.allMails().maxOfOrNull { it.id } ?: 0L) + 1
        var nextEntry = (dao.allEntries().maxOfOrNull { it.id } ?: 0L) + 1
        val files = dao.allFiles().associateBy { it.id }
        val mergedMails = keepMails.toMutableList()
        val mailMap = HashMap<Long, Long>()
        val fileMap = HashMap<Long, Long>()
        /** The mails with a file that could not be copied, which are fetched with their files again. */
        val lost = HashSet<Long>()
        // Mails first, then papers, so that a paper knows its mail's new number.
        for (pass in 0..1) for (m in otherMails) {
            if ((if (pass == 0) m.isPaper else !m.isPaper)) continue
            val phase = if (pass == 0) !m.isPaper else m.isPaper; if (!phase) continue
            val twin = mergedMails.firstOrNull { FolderFit.same(it) == FolderFit.same(m) }
            if (twin != null) {
                mailMap[m.id] = twin.id
                if (twin.place != FolderMail.IN && m.place == FolderMail.IN) {
                    val i = mergedMails.indexOfFirst { it.id == twin.id }
                    mergedMails[i] = twin.copy(place = FolderMail.IN, byPerson = true, why = "")
                }
            } else {
                val id = nextMail++
                val part = if (m.isPaper && m.part != 0L) mailMap[m.part] ?: m.part else m.part
                val row = m.copy(id = id, folderId = keep, part = part)
                // The folder that is left goes, so each file is copied into the one that stays, once.
                val fileId = if (m.file == 0L) 0L else fileMap.getOrPut(m.file) { files[m.file]?.let { copied(it, keep, FolderPapers.home(row)) } ?: 0L }
                if (m.file != 0L && fileId == 0L && m.place == FolderMail.IN) lost += part
                mergedMails += row.copy(file = fileId)
                mailMap[m.id] = id
            }
        }
        for (i in mergedMails.indices) if (!mergedMails[i].isPaper && mergedMails[i].id in lost) mergedMails[i] = mergedMails[i].copy(filesAt = 0)
        val entryMap = HashMap<Long, Long>()
        val copiedFromOther = HashSet<Long>()
        val mergedEntries = keepEntries.toMutableList()
        for (e in otherEntries) {
            val id = nextEntry++
            entryMap[e.id] = id; copiedFromOther += id
            val sourceId = if (e.source == FolderEntry.MAIL) mailMap[e.sourceId] ?: e.sourceId else e.sourceId
            mergedEntries += e.copy(id = id, folderId = keep, sourceId = sourceId)
        }
        for (i in mergedEntries.indices) {
            val rb = mergedEntries[i].replacedBy ?: continue
            entryMap[rb]?.let { mergedEntries[i] = mergedEntries[i].copy(replacedBy = it) }
        }
        for (i in mergedEntries.indices) if (mergedEntries[i].id in copiedFromOther) mergedEntries[i] = FolderBill.renumbered(BillMail.renumbered(Closing.renumbered(mergedEntries[i], entryMap), entryMap, mailMap), entryMap)
        // What the decision model says are two steps of one task stay once, with both sources kept.
        val kt = FolderTold.of(k); val ot = FolderTold.of(o)
        fun remapKey(key: String): String = key.split(':').mapIndexed { i, p -> if (i > 0) p.toLongOrNull()?.let { entryMap[it]?.toString() } ?: p else p }.joinToString(":")
        fun remapMap(m: Map<String, String>) = m.mapKeys { remapKey(it.key) }
        val keepIds = keepEntries.map { it.id }.toSet()
        val otherIds = otherEntries.map { it.id }.toSet()
        fun pair(key: String): Pair<Long, Long>? { val p = key.split(':'); if (p.size != 2) return null; val a = p[0].toLongOrNull() ?: return null; val b = p[1].toLongOrNull() ?: return null; return a to b }
        fun remapPair(key: String): String? { val p = pair(key) ?: return null; val a = entryMap[p.first] ?: return null; val b = entryMap[p.second] ?: return null; return FolderState.pairKey(a, b) }
        val mergedMoved = LinkedHashMap<String, Boolean>()
        for ((key, yes) in kt.movedSame) pair(key)?.let { (a, b) -> if (a in keepIds && b in keepIds) mergedMoved[key] = yes }
        for ((key, yes) in ot.movedSame) pair(key)?.let { (a, b) -> if (a in otherIds && b in otherIds) remapPair(key)?.let { mergedMoved.putIfAbsent(it, yes) } }
        val keepStepIds = keepEntries.filter { it.kind == "step" && !it.gone }.map { it.id }
        val crossTwin = ArrayList<Pair<Long, Long>>()
        val sameCache = HashMap<Pair<String, String>, Boolean>()
        for (id in copiedFromOther) {
            val b = mergedEntries.firstOrNull { it.id == id && it.kind == "step" && !it.gone } ?: continue
            for (aid in keepStepIds) {
                val a = mergedEntries.firstOrNull { it.id == aid } ?: continue
                if (a.who != b.who) continue
                val key = a.words to b.words
                val yes = sameCache.getOrPut(key) { same(a.words, b.words) == true }
                if (yes) { crossTwin += aid to id; mergedMoved[FolderState.pairKey(aid, id)] = true }
            }
        }
        val movedCache = HashMap(mergedMoved)
        var settled = FolderState.settle(mergedEntries, mergedMails, zone, FolderState.answered(movedCache))
        for ((aid, bid) in crossTwin) {
            val ai = settled.indexOfFirst { it.id == aid }; val bi = settled.indexOfFirst { it.id == bid }
            if (ai >= 0 && bi >= 0 && settled[ai].replacedBy == null && settled[bi].replacedBy == null) {
                settled = settled.toMutableList().also { it[bi] = settled[bi].copy(replacedBy = aid) }
            }
        }
        settled = FolderBill.toTwins(settled)
        val finalIds = settled.map { it.id }.toSet()
        val finalMoved = movedCache.filterKeys { key -> pair(key)?.let { (a, b) -> a in finalIds && b in finalIds } == true }
        // What the folders know: reminders off only if both were off.
        val mergedTold = FolderTold(
            off = kt.off && ot.off,
            day = maxOf(kt.day, ot.day),
            said = remapMap(ot.said) + kt.said,
            moved = remapMap(ot.moved) + kt.moved,
            movedSame = finalMoved,
            out = (kt.out + ot.out).distinct(),
            draft = kt.draft ?: ot.draft?.let { d -> d.copy(mail = mailMap[d.mail] ?: d.mail) },
            replies = (kt.replies + ot.replies.map { r -> r.copy(step = entryMap[r.step] ?: r.step, mail = mailMap[r.mail] ?: r.mail) }).distinct(),
            more = maxOf(kt.more, ot.more),
            receipts = (kt.receipts + ot.receipts).distinctBy { it.key },
            notReceipts = (kt.notReceipts + ot.notReceipts).distinct(),
            health = (kt.health + ot.health.mapNotNull { mailMap[it] }).distinct(),
            apart = (kt.apart + ot.apart).distinct(),
            numbersRead = (kt.numbersRead + ot.numbersRead.mapNotNull { mailMap[it] }).distinct(), sellerRead = kt.sellerRead,
            answeredRead = (kt.answeredRead + ot.answeredRead.mapNotNull { k ->
                val p = k.split(':'); if (p.size != 2) return@mapNotNull null
                val s = entryMap[p[0].toLongOrNull()] ?: return@mapNotNull null
                val m = mailMap[p[1].toLongOrNull()] ?: return@mapNotNull null
                "$s:$m"
            }).distinct(),
            cancels = (kt.cancels + ot.cancels.map { c -> c.copy(mail = mailMap[c.mail] ?: c.mail, ticket = mailMap[c.ticket] ?: c.ticket) }).distinctBy { Triple(it.mail, it.not, it.ticket.takeIf { _ -> it.not }) },
        )
        val finalName = name?.let(FolderName::normalized)?.takeIf { it.isNotEmpty() } ?: FolderJoin.name(k, o)
        val given = if (finalName == k.name) "" else finalName
        val newKeep = k.copy(given = given, state = if (k.state == Folder.KEPT || o.state == Folder.KEPT) Folder.KEPT else Folder.CLOSED,
            said = "", told = FolderTold.write(mergedTold))
        if (mergedMails.size > keepMails.size) dao.insertMails(mergedMails.filter { it.id !in keepMails.map { m -> m.id }.toSet() })
        if (settled.size > keepEntries.size) dao.insertEntries(settled.filter { it.id !in keepEntries.map { e -> e.id }.toSet() })
        dao.updateEntries(settled.filter { s -> keepEntries.any { it.id == s.id && it != s } })
        dao.updateMails(mergedMails.filter { m -> keepMails.any { it.id == m.id && it != m } })
        dao.updateFolder(newKeep)
        dao.updateFolder(o.copy(state = Folder.REMOVED))
        FolderMoveReceipt(from = keep, to = other, fromName = k.shown, toName = newKeep.shown, oldFrom = k, oldTo = o,
            oldFromMails = keepMails, oldToMails = otherMails, oldFromEntries = keepEntries, oldToEntries = otherEntries,
            oldFromFiles = keepFiles, oldToFiles = otherFiles, removedTo = true)
    }


    /** Reads one folder or all open folders again and proposes the changes Tidy up can make. */
    suspend fun tidy(id: Long, all: Boolean = false, progress: suspend (Int, Int) -> Unit = { _, _ -> }, today: LocalDate = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()): List<TidyProposal> {
        val folders = dao.allOnce().filter { it.state == Folder.KEPT || (it.state == Folder.CLOSED && it.id == id && !all) }
        val excluded = folders.filter { isOrder(it.id) || isShopping(it.id) }.map { it.id }.toSet()
        val tfs = folders.map { TidyFolder(it, dao.mailsOnce(it.id), dao.entriesOnce(it.id)) }
        progress(0, folders.size)
        val asks = TidyAsks(
            belongs = { f, m -> belongs(FolderRead.BELONGS, FolderTidy.belongsState(f, m, zone)) },
            sameMatter = { a, b -> sameMatter(FolderRead.SAME_MATTER, FolderTidy.sameMatterState(a, b)) },
            sameMatterGroups = { f, a, b -> sameMatter(FolderRead.SAME_MATTER, FolderTidy.sameMatterGroupsState(f, a, b)) },
            receipt = { f, m ->
                val trip = FolderState(f.mails, f.entries, zone).trip
                if (trip == null) null else {
                    val win = FolderExpenses.receiptWindow(trip, today) ?: (today to today)
                    receipt(FolderRead.RECEIPT, FolderExpenses.receiptAsk(m, trip, win, zone))
                }
            },
        )
        val out = FolderTidy.propose(tfs, focus = if (all) null else id, today = today, nowMs = clock(), zone = zone, asks = asks, excluded = excluded)
        progress(folders.size, folders.size)
        return out
    }

    /** Makes the ticked proposals, and keeps the rest as the person said, so they are not proposed again. */
    suspend fun tidyMake(proposals: List<TidyProposal>, ticked: Set<String>): TidyReceipt {
        val oldFolders = dao.allOnce(); val oldMails = dao.allMails(); val oldEntries = dao.allEntries(); val oldFiles = dao.allFiles()
        suspend fun current(id: Long) = dao.one(id)?.let { TidyFolder(it, dao.mailsOnce(id), dao.entriesOnce(id)) }
        // A row whose folder changed since it was read is left, before any change of this run touches it.
        val valid = HashSet<String>()
        for (p in proposals) if (p.key in ticked) {
            val nowMark = when (p.verb) {
                TidyVerb.MOVE -> { val a = current(p.folderId); val b = current(p.toId); if (a == null || b == null) null else FolderTidy.marks(a, b) }
                TidyVerb.PUT_TOGETHER -> { val a = current(p.folderId); val b = current(p.otherId); if (a == null || b == null) null else FolderTidy.marks(a, b) }
                else -> current(p.folderId)?.let { FolderTidy.mark(it) }
            }
            if (nowMark != null && nowMark == p.mark) valid += p.key
        }
        var made = 0; var skipped = 0; var kept = 0
        val applied = ArrayList<TidyVerb>()
        for (p in proposals) {
            if (p.key !in ticked) {
                kept++
                when (p.verb) {
                    TidyVerb.MOVE, TidyVerb.TAKE_OUT -> dao.mailsOnce(p.folderId).firstOrNull { it.id == p.mailId }?.let { m ->
                        dao.updateMails(listOf(m.copy(place = FolderMail.IN, byPerson = true, why = "")))
                        dao.setSaid(p.folderId, "")
                    }
                    TidyVerb.PUT_TOGETHER -> {
                        for (fid in listOf(p.folderId, p.otherId)) dao.one(fid)?.let { f ->
                            val t = FolderTold.of(f); val k = FolderJoin.apartKey(p.folderId, p.otherId)
                            if (k !in t.apart) dao.setTold(fid, FolderTold.write(t.copy(apart = (t.apart + k).distinct())))
                        }
                    }
                    TidyVerb.SPLIT -> dao.one(p.folderId)?.let { f ->
                        dao.setTold(p.folderId, FolderTold.write(FolderTold.of(f).copy(splitSkip = p.numbers.joinToString(","))))
                    }
                    TidyVerb.CLOSE -> dao.one(p.folderId)?.let { f ->
                        current(p.folderId)?.let { tf -> dao.setTold(p.folderId, FolderTold.write(FolderTold.of(f).copy(closeSkip = FolderTidy.closeMarker(tf)))) }
                    }
                }
                continue
            }
            if (p.key !in valid) { skipped++; continue }
            val ok = when (p.verb) {
                TidyVerb.MOVE -> move(p.folderId, listOf(p.mailId), emptyList(), p.toId) != null
                TidyVerb.TAKE_OUT -> { decide(p.folderId, p.mailId, false); true }
                TidyVerb.PUT_TOGETHER -> join(p.folderId, p.otherId) != null
                TidyVerb.SPLIT -> {
                    val f = current(p.folderId)
                    val second = f?.mails?.filter { !it.isPaper && it.place == FolderMail.IN && it.number == p.numbers.getOrNull(1) }.orEmpty()
                    moveNew(p.folderId, second.map { it.id }, emptyList(), FolderName.of(second)) != null
                }
                TidyVerb.CLOSE -> { dao.setState(p.folderId, Folder.CLOSED); true }
            }
            if (ok) { made++; applied += p.verb } else skipped++
        }
        return TidyReceipt(oldFolders, oldMails, oldEntries, oldFiles, made, skipped, FolderTidy.doneSummary(applied, kept), kept)
    }

    suspend fun undoMake(r: TidyReceipt) {
        val oldIds = r.oldFolders.map { it.id }.toSet()
        val oldMailIds = r.oldMails.map { it.id }.toSet()
        val oldEntryIds = r.oldEntries.map { it.id }.toSet()
        val oldFileIds = r.oldFiles.map { it.id }.toSet()
        val extraMails = dao.allMails().filter { it.id !in oldMailIds }.map { it.id }
        if (extraMails.isNotEmpty()) dao.dropMails(extraMails)
        val extraEntries = dao.allEntries().filter { it.id !in oldEntryIds }.map { it.id }
        if (extraEntries.isNotEmpty()) dao.dropEntries(extraEntries)
        val extraFiles = dao.allFiles().filter { it.id !in oldFileIds }.map { it.id }
        if (extraFiles.isNotEmpty()) dao.dropFiles(extraFiles)
        dao.updateMails(r.oldMails); dao.updateEntries(r.oldEntries); dao.updateFiles(r.oldFiles)
        r.oldFolders.forEach { dao.updateFolder(it) }
        dao.allOnce().filter { it.id !in oldIds }.forEach { dao.drop(it.id) }
    }

    /**
     * Takes the move [r] back. A card in a chat can be weeks old, so only what the move changed goes back: what came in since stays, and so does
     * what the person changed since. When the other folder was made by the move and goes away, what came in there goes to the one it was moved from.
     */
    suspend fun undoMove(r: FolderMoveReceipt) = writing.withLock {
        if (r.removedTo) return@withLock undoJoin(r)
        val from = dao.one(r.from) ?: return@withLock; val to = dao.one(r.to)
        val oldMails = r.oldFromMails + r.oldToMails; val hadMails = oldMails.associateBy { it.id }; val hadEntries = (r.oldFromEntries + r.oldToEntries).associateBy { it.id }
        fun sameMail(a: FolderMail, b: FolderMail) = a.isPaper == b.isPaper && (if (a.isPaper) a.subject == b.subject && a.at == b.at && a.messageId == b.messageId else FolderFit.same(a) == FolderFit.same(b))
        val mails = dao.mailsOnce(r.from) + dao.mailsOnce(r.to); val entries = dao.entriesOnce(r.from) + dao.entriesOnce(r.to)
        // The copies that the move made go, and the rows that it took out or along are as before. What was read from them since stays read.
        val copies = mails.filter { m -> m.id !in hadMails && m.folderId == r.to && r.oldFromMails.any { sameMail(it, m) } }.associate { m -> m.id to r.oldFromMails.first { sameMail(it, m) }.id }
        val baseMoved = mails.mapNotNull { m -> hadMails[m.id]?.takeIf { it.folderId != m.folderId || m.place == FolderMail.OUT && it.place != FolderMail.OUT && r.out?.contains(m.id) != false } }
        val restoredGroups = baseMoved.filter { !it.isPaper && it.folderId == r.from && it.place == FolderMail.WAITS && it.why.isNotEmpty() }
            .mapNotNull { m -> FolderFit.sender(m.sender).takeIf { it.isNotEmpty() }?.let { it to m.why } }.toSet()
        val demoted = if (restoredGroups.isEmpty()) emptyList() else mails.mapNotNull { m ->
            hadMails[m.id]?.takeIf {
                !m.isPaper && !m.byPerson && m.folderId == r.from && m.place == FolderMail.WAITS && m.why.isNotEmpty() &&
                    !it.byPerson && it.folderId == r.from && it.place == FolderMail.OUT && it.why == "${FolderFit.GROUPED}${m.why}" &&
                    (FolderFit.sender(m.sender) to m.why) in restoredGroups
            }
        }
        val moved = baseMoved + demoted; val files = moved.filter { it.file != 0L && FolderPapers.told(it) }.map { it.file }.toSet()
        // The copy that got the words of a paper that went gives them back.
        val lent = mails.mapNotNull { m -> hadMails[m.id]?.takeIf { o -> m.isPaper && o.file in files && moved.none { it.id == o.id } && FolderPapers.told(m) && !FolderPapers.told(o) }?.let { FolderPapers.emptied(it) } }
        val hand = FolderPapers.putBack(mails, moved)
        val back = hand.rows.map { o -> mails.firstOrNull { copies[it.id] == o.id }?.let { o.copy(readAt = maxOf(o.readAt, it.readAt), filesAt = maxOf(o.filesAt, it.filesAt)) } ?: o } + lent
        if (back.isNotEmpty()) dao.updateMails(back)
        entries.filter { it.id !in hadEntries && it.source == FolderEntry.MAIL && it.sourceId in copies }.map { it.copy(folderId = r.from, sourceId = copies.getValue(it.sourceId)) }.let { if (it.isNotEmpty()) dao.updateEntries(it) }
        if (copies.isNotEmpty()) dao.dropMails(copies.keys.toList())
        entries.mapNotNull { e -> hadEntries[e.id]?.takeIf { it.folderId != e.folderId }?.let { e.copy(folderId = it.folderId, sourceId = it.sourceId) } }.let { if (it.isNotEmpty()) dao.updateEntries(it) }
        // What went with the other folder when the person deleted that is only in the card. A file has to come from the mail again.
        if (to == null) {
            val mailsHere = dao.allMails().map { it.id }.toSet(); val entriesHere = dao.allEntries().map { it.id }.toSet()
            r.oldFromMails.filter { it.id !in mailsHere }.map { it.copy(file = 0) }.let { if (it.isNotEmpty()) dao.insertMails(it) }
            r.oldFromEntries.filter { it.id !in entriesHere }.let { if (it.isNotEmpty()) dao.insertEntries(it) }
        }
        // A paper that was fetched since goes with its mail, and an entry with the paper or mail that it was read from.
        val goes = dao.mailsOnce(r.to).filter { r.createdTo || it.part in copies }.map { it.copy(folderId = r.from, part = copies[it.part] ?: it.part) }
        if (goes.isNotEmpty()) dao.updateMails(goes)
        val inFrom = dao.mailsOnce(r.from).map { it.id }.toSet()
        dao.entriesOnce(r.to).filter { r.createdTo || it.id !in hadEntries && it.source == FolderEntry.MAIL && it.sourceId in inFrom }.map { it.copy(folderId = r.from) }.let { if (it.isNotEmpty()) dao.updateEntries(it) }
        val hadFiles = (r.oldFromFiles + r.oldToFiles).associateBy { it.id }; val rows = dao.mailsOnce(r.from) + dao.mailsOnce(r.to)
        for (f in dao.allFiles().filter { it.folderId == r.from || it.folderId == r.to }) {
            val row = rows.firstOrNull { it.file == f.id } ?: rows.firstOrNull { it.id == f.mailId && it.file == 0L }
            val now = hadFiles[f.id] ?: row?.let { f.copy(folderId = it.folderId) }
            if (now == null) dao.dropFiles(listOf(f.id)) else if (now != f) dao.updateFiles(listOf(now))
        }
        // The name, the state and the trip are not from the move. What it wrote into the rest is taken out again.
        val was = FolderTold.of(r.oldFrom); val fromTold = FolderTold.of(from); val toTold = to?.let(FolderTold::of) ?: FolderTold()
        val receipts = r.oldFromMails.filter { it.id in copies.values }.flatMap { listOf(FolderExpenses.receiptKey(it), it.messageId) }.toSet() - was.notReceipts.toSet()
        val told = handedTold(fromTold, hand.handed).copy(moved = was.moved + toTold.moved.filterKeys { it in was.moved } + fromTold.moved, notReceipts = fromTold.notReceipts.filter { it !in receipts },
            cancels = (was.cancels + fromTold.cancels).distinct(), numbersRead = (was.numbersRead + fromTold.numbersRead).distinct())
        val asWas = dao.entriesOnce(r.from).toSet() == r.oldFromEntries.toSet() && dao.mailsOnce(r.from).toSet() == r.oldFromMails.toSet()
        dao.updateFolder(from.copy(state = if (from.state == Folder.REMOVED) r.oldFrom.state else from.state, said = if (asWas) r.oldFrom.said else "", told = if (told == was) r.oldFrom.told else FolderTold.write(told)))
        if (r.createdTo) dao.drop(r.to) else if (to != null) r.oldTo?.let { o ->
            val before = FolderTold.of(o); val rest = toTold.copy(moved = toTold.moved.filterKeys { it in before.moved || it !in was.moved }, cancels = toTold.cancels.filter { it in before.cancels || it.mail !in copies }, numbersRead = toTold.numbersRead.filter { it !in copies })
            val same = dao.entriesOnce(r.to).toSet() == r.oldToEntries.toSet() && dao.mailsOnce(r.to).toSet() == r.oldToMails.toSet()
            dao.updateFolder(to.copy(said = if (same) o.said else "", told = if (rest == before) o.told else FolderTold.write(rest)))
        }
    }

    /** Puts both folders back as they were before they were put together. This Undo is there for a few seconds only. */
    private suspend fun undoJoin(r: FolderMoveReceipt) {
        // Drop copies that did not exist before the move.
        val hadMails = (r.oldFromMails + r.oldToMails).map { it.id }.toSet()
        val nowFromTo = (dao.mailsOnce(r.from) + dao.mailsOnce(r.to)).map { it.id }.toSet()
        val extra = nowFromTo - hadMails
        if (extra.isNotEmpty()) dao.dropMails(extra.toList())
        val hadEntries = (r.oldFromEntries + r.oldToEntries).map { it.id }.toSet()
        val nowEntries = (dao.entriesOnce(r.from) + dao.entriesOnce(r.to)).map { it.id }.toSet()
        val extraEntries = nowEntries - hadEntries
        if (extraEntries.isNotEmpty()) dao.dropEntries(extraEntries.toList())
        if (r.oldFromMails.isNotEmpty()) dao.updateMails(r.oldFromMails + r.oldToMails)
        if (r.oldFromEntries.isNotEmpty() || r.oldToEntries.isNotEmpty()) dao.updateEntries(r.oldFromEntries + r.oldToEntries)
        val allFiles = dao.allFiles()
        val hadFiles = (r.oldFromFiles + r.oldToFiles).map { it.id }.toSet()
        val extraFiles = allFiles.filter { it.folderId == r.from || it.folderId == r.to }.map { it.id }.filter { it !in hadFiles }
        if (extraFiles.isNotEmpty()) dao.dropFiles(extraFiles)
        val restoreFiles = (r.oldFromFiles + r.oldToFiles).filter { f -> allFiles.any { it.id == f.id } }
        if (restoreFiles.isNotEmpty()) dao.updateFiles(restoreFiles)
        dao.updateFolder(r.oldFrom)
        if (r.createdTo) dao.drop(r.to) else r.oldTo?.let { dao.updateFolder(it) }
    }

    companion object {
        /** How many bills of an earlier version are asked about in one reading, see [sideBills]. */
        private const val OLD_SIDES = 5
        /** How often the bills without a kind are asked about, see [kindsAgain]. */
        internal const val KINDS = 3
        /** Held while something is taken from the tables and written back, never while a mailbox or a model is asked, so a tap counts at once. */
        internal val writing = Mutex()
        suspend fun replace(dao: FolderDao, c: FolderCopy) = writing.withLock {
            val mails = c.mails.groupBy { it.folderId }
            dao.replace(if (c.links) c else FolderCopy(c.folders, c.mails, c.entries.groupBy { it.folderId }.flatMap { (f, l) -> FolderBill.mended(l, mails[f].orEmpty()) }, c.files))
        }
        internal const val BOX = "all"
        /** So many mails of a folder are asked about for the answers to them. */
        private const val THREADS = 20
        private const val TERMS = 4
        private const val PER_TERM = 20
        private const val PER_LOOK = 50
        /** Of all mails with one number of a matter, the newest so many. */
        private const val PER_NUMBER = 200
        /** So many days the mails of any age are looked for, when a mailbox does not answer. */
        internal const val BACK_TRIES = 3
        private const val MOST = 40
        const val LOOK_MS = 300_000L
        internal const val SNIPPET = 500
        /** How much of a mail says what it is about, and how many days before it the sender's other mails are looked for. */
        private const val START = 4_000
        private const val BACK = 180L
        private const val CHAT_LINE = 1_500
        private const val SAID_MOST = 60
        internal val reply = Regex("^(?:(?:re|fwd?|aw|wg|sv|vs|tr|rv|ref|odp|r|i)\\s*(?:\\[\\d+])?:\\s*)+", RegexOption.IGNORE_CASE)
    }
}
