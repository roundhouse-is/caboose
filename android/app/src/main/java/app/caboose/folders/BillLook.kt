package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate

/** How far Your bills is in one mailbox: [judged] of about [of] mails of the span, back to the time [back], or through all of it when that is null. */
data class BoxReach(val boxId: String, val judged: Int, val of: Int, val back: Long?, val whole: Boolean)

/**
 * One look through the mailboxes of Your bills, see "How the look works" in docs/architecture/folders.md. It goes over the whole span: first the
 * headers of all mails, then the model says from which senders bills come, then only the mails of those are fetched and judged one by one.
 * Once the span is done, every new mail is judged by itself. Every step is kept, so a look that breaks off goes on where it was. A mailbox
 * counts as checked only when nothing of its span is left.
 */
internal class BillLook(private val w: FolderWork, private val f: Folder, private val at: Long, private val today: LocalDate, private val progress: (Int, Int) -> Unit) {
    private val heads = w.billHeads
    private val writing = FolderWork.writing
    /** The server is away: nothing is decided, and what is left waits for the next look. */
    @Volatile private var silent = false
    private val errors = java.util.concurrent.ConcurrentHashMap<String, Exception>()

    private suspend fun kept() = w.dao.one(f.id)?.takeIf { it.state == Folder.KEPT }
    /** True while the look may go on in [box]: the person may close the folder or switch the mailbox off meanwhile, and a mailbox that wants a sign-in shuts. */
    private suspend fun goes(box: String) = kept()?.boxIds()?.contains(box) == true && w.accounts().firstOrNull { it.id == box }.let { it != null && it.trouble == null && it.store.value.read }

    suspend fun run(): List<String> {
        val boxes = f.boxIds(); val allowed = w.accounts().filter { it.id in boxes }
        if (allowed.isEmpty()) return emptyList()
        val pick = MailRoute.readable(allowed, "", "Read and search") { it.read }
        val job = currentCoroutineContext()[Job]
        fun alive() { if (job?.isActive == false) throw CancellationException("The look was ended.") }
        all(pick.use) { l -> headers(l, ::alive) }
        all(pick.use.filter { !errors.containsKey(it.id) }) { l -> asked(l, ::alive) }
        senders()
        if (!silent) all(pick.use.filter { !errors.containsKey(it.id) }) { l -> mails(l, ::alive) }
        val open = pick.use.filter { !finish(it) }
        writing.withLock { dropSenders(pick.use.map { it.id }) }
        if (open.isEmpty() && pick.out.isEmpty() && kept() != null) w.dao.setChecked(f.id, at)
        w.silent += errors.filterValues { (it as? app.caboose.mail.MailException)?.fault != app.caboose.mail.Fault.NoSearch }.keys
        if (errors.size == pick.use.size && errors.isNotEmpty()) throw errors.values.singleOrNull()?.let { if (it is MailToolException) it else Faults.classify(it) }
            ?: MailToolException(pick.use.joinToString(". ") { "${it.name}: ${why(errors.getValue(it.id))}" } + ".")
        return pick.out.map { "${it.name} needs you to sign in again." } + pick.use.filter { errors.containsKey(it.id) }.map { l -> errors.getValue(l.id).let { e -> if (late(e)) "${l.name} did not answer in time." else if (e is MailToolException) "${l.name}: ${e.message}" else "${l.name} could not be reached." } }
    }

    /** Once a span is done its senders go. One that also wrote to a mailbox with an open span stays until that one is done, and one to look at again in one of the mailboxes [use] until that was done. */
    private suspend fun dropSenders(use: List<String>) {
        val (open, done) = heads.spans(f.id).partition { it.doneAt == 0L }
        if (done.isEmpty()) return
        val boxes = open.map { it.boxId }
        val needed = heads.heads(f.id).filter { !it.done && it.boxId in boxes }.mapTo(HashSet()) { it.sender.lowercase() }
        heads.senders(f.id).filter { it.sender !in needed && !(it.chance >= AGAIN && use.any { l -> it.sender.startsWith(again(l, "")) }) }.map { it.sender }.chunked(500).forEach { heads.dropSenders(f.id, it) }
    }

    private fun why(e: Exception) = (if (e is MailToolException) e.message else Faults.classify(e).message).orEmpty().trimEnd('.')
    private fun late(e: Exception) = e is java.net.SocketTimeoutException

    /** [work] for each mailbox beside the others. An error of one is noted and keeps none of the others from their work. */
    private suspend fun all(l: List<Linked>, work: (Linked) -> SpanResult?) {
        if (l.isEmpty()) return
        Fan.out(l) { box ->
            try { work(box)?.error?.let { if (it is CancellationException) throw it else errors[box.id] = it as? Exception ?: RuntimeException(it) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { errors[box.id] = e }
        }
        currentCoroutineContext()[Job]?.let { if (!it.isActive) throw CancellationException("The look was ended.") }
    }

    /** The days that [span] covers: all of the chosen span until it was finished once, then what came since. A search goes by whole days in the time of the mail server. */
    private fun since(span: MailBoxSpan?): String =
        if (span == null || span.doneAt == 0L) FolderTold.of(f).billsSince.ifBlank { BillMail.sinceDate(today).toString() }
        else Instant.ofEpochMilli(span.doneAt).atZone(w.zone).toLocalDate().minusDays(2).toString()

    /** The mails that need no judgement any more. What an earlier version left out is judged once more, while the span was not finished yet. */
    private fun decided(m: FolderMail, first: Boolean) = !(first && m.place == FolderMail.OUT && !m.byPerson && m.fits == "no" && m.subject.isEmpty() && m.text.isEmpty())

    private fun plan(l: Linked): ReadPlan = ReadPlan(runBlocking { w.cursors?.one(f.id, l.id) }?.takeIf { it.causeOrNull() == ReadCause.SLOW }?.let { ReadPlan.MAX_BATCH shr it.failures.coerceIn(0, 3) } ?: ReadPlan.MAX_BATCH)

    private fun headers(l: Linked, alive: () -> Unit): SpanResult {
        val before = runBlocking { heads.spans(f.id).firstOrNull { it.boxId == l.id } }
        val first = before == null || before.doneAt == 0L
        val known = runBlocking { w.dao.mailsOnce(f.id) }.filter { !it.isPaper && decided(it, first) }.mapTo(HashSet()) { FolderFit.same(it) }
        var validity = before?.uidValidity ?: 0; val done = before?.doneAt ?: 0; var moved = before?.moved ?: 0
        fun put(left: Int) = runBlocking { writing.withLock { if (kept() != null) heads.putSpan(MailBoxSpan(f.id, l.id, validity, done, true, left, moved)) } }
        return MailSpan.heads(l.open(), ImapSearch.build(after = since(before)), { now ->
            alive()
            // The mailbox numbers its mails anew. What was judged is known by its Message-ID.
            if (now != validity) { runBlocking { heads.dropHeads(f.id, l.id) }; if (validity != 0L) moved++; validity = now; put(0); if (moved >= RESTLESS) throw MailToolException(MOVED) }
            put(0)
            runBlocking { heads.heads(f.id) }.filter { it.boxId == l.id }.mapTo(HashSet()) { it.uid }
        }, plan(l), w.pause) { got, left ->
            alive()
            val rows = got.map { x ->
                val h = x.header; val check = x.parsed.header("authentication-results")
                val row = MailHead(f.id, l.id, h.uid, h.from, MailText.header(h.fromName), MailText.header(h.subject), h.dateMs, h.listHeader)
                // The person's own mails are no bills, and one that is not from whom it names is never one, as before.
                if (h.from.equals(l.address, true) || FolderFit.failed(check) || h.messageId.ifBlank { "${l.id}:${h.uid}:${h.dateMs}" } in known) row.bare() else row
            }
            val go = runBlocking { writing.withLock { goes(l.id).also { if (it) heads.putHeads(rows) } } }
            if (go) { put(left); if (first) say() }
            go
        }
    }

    /**
     * Opens the mails of the senders that the person called senders of bills once more, those that are in the folder or were answered by the
     * person left aside. No words of a judged mail are kept, so the mailbox is asked for them.
     */
    private fun asked(l: Linked, alive: () -> Unit): SpanResult? {
        val start = again(l.id, ""); var last: SpanResult? = null
        for (s in runBlocking { heads.senders(f.id) }.filter { it.chance >= AGAIN && it.sender.startsWith(start) }) {
            val who = s.sender.removePrefix(start); val span = runBlocking { heads.spans(f.id).firstOrNull { it.boxId == l.id } } ?: return null
            last = MailSpan.heads(l.open(), ImapSearch.build(from = who, after = FolderTold.of(f).billsSince.ifBlank { BillMail.sinceDate(today).toString() }), { now ->
                if (now != span.uidValidity) throw MailToolException(MOVED)
                emptySet()
            }, plan(l), w.pause) { got, _ ->
                alive()
                runBlocking { writing.withLock { goes(l.id).also { go -> if (go) {
                    val rows = w.dao.mailsOnce(f.id).filter { !it.isPaper }; val old = rows.associateBy { FolderFit.same(it) }
                    val open = got.filter { x -> x.header.from.equals(who, true) && !FolderFit.failed(x.parsed.header("authentication-results")) }
                        .map { x -> x to old[x.header.messageId.ifBlank { "${l.id}:${x.header.uid}:${x.header.dateMs}" }] }.filter { (_, m) -> m == null || !decided(m, true) }
                    w.dao.dropMails(open.mapNotNull { it.second?.id })
                    heads.putHeads(open.map { (x, _) -> x.header.let { MailHead(f.id, l.id, it.uid, it.from, MailText.header(it.fromName), MailText.header(it.subject), it.dateMs, it.listHeader) } })
                } } } }
            }
            if (last.error != null || last.stopped) return last
            // The sender by itself counts as one that sends bills, so its mails are read and not asked about.
            runBlocking { writing.withLock { if (kept() != null) heads.putSenders(listOf(s.copy(chance = 1.0), MailSenderSaid(f.id, who, 1.0))) } }
        }
        return last
    }

    /**
     * True when the server answers a question that it has no reason to refuse. Asked after one that got no answer, so that a mail which the
     * server always refuses does not look like a server that is away.
     */
    private suspend fun answers(): Boolean = (w.billMail(BillMail.HARMLESS) != null).also { if (!it) silent = true }

    /** One sender of the span and those of its mails whose subject the model did not see yet. */
    private class Asked(val sender: String, val all: List<MailHead>) { val rest = BillMail.subjects(all).toMutableList(); var tries = 0 }

    /**
     * Asks about the senders of the mails of an unfinished span, the newest first. A sender is asked about until bills may come from there or
     * all its different subjects were shown. A question without an answer is asked again in halves, so a slow server gets fewer senders at a time.
     */
    private suspend fun senders() {
        val on = heads.spans(f.id).filter { it.doneAt == 0L && goes(it.boxId) }.map { it.boxId }; val said = heads.senders(f.id).associate { it.sender to it.chance }
        val queue = ArrayDeque(heads.heads(f.id).filter { it.boxId in on && it.open(said[it.sender.lowercase()]) && !it.asked }.groupBy { it.sender.lowercase() }
            .filter { (s, _) -> (said[s] ?: 0.0) < BillMail.SENDER_MAYBE }.map { (s, l) -> Asked(s, l) }.filter { it.rest.isNotEmpty() }.sortedByDescending { x -> x.all.maxOf { it.at } })
        var size = BillMail.SENDERS_AT_ONCE; var most = size; var good = 0; val failed = HashSet<Int>()
        suspend fun keep(x: Asked, chance: Double) = writing.withLock { if (kept() != null) heads.putSenders(listOf(MailSenderSaid(f.id, x.sender, chance))) }
        while (queue.isNotEmpty()) {
            if (kept() == null) return
            val batch = List(minOf(size, queue.size)) { queue.removeFirst() }; val shown = batch.map { BillMail.someOf(it.rest) }
            val got = w.billSenders(batch.zip(shown) { x, l -> BillMail.senderFacts(x.all, l.map { it.first }) })
            if (got == null) {
                good = 0
                if (batch.size > 1) { queue.addAll(0, batch); if (!failed.add(batch.size)) most = batch.size / 2; size = batch.size / 2; continue }
                if (!answers()) return
                val x = batch.single()
                // It gets no answer whatever is asked beside it, so its mails are looked at.
                if (++x.tries == TRIES) keep(x, UNSURE) else queue.addLast(x)
                continue
            }
            if (++good == 2) { size = minOf(most, size * 2); good = 0 }
            batch.forEachIndexed { i, x ->
                // No readable answer about one of them is no reason to leave its mails out.
                val chance = got.getOrNull(i) ?: UNSURE
                keep(x, chance)
                if (chance >= BillMail.SENDER_MAYBE) return@forEachIndexed
                writing.withLock { if (kept() != null) shown[i].flatMap { it.second }.groupBy { it.boxId }.forEach { (box, l) -> l.map { it.uid }.chunked(500).forEach { heads.asked(f.id, box, it) } } }
                x.rest -= shown[i].toSet()
                if (x.rest.isNotEmpty()) queue.addLast(x)
            }
        }
    }

    /** What is still to be judged in the mailbox [box], the newest first. */
    private suspend fun left(box: String): List<MailHead> {
        val said = heads.senders(f.id).associate { it.sender to it.chance }
        return heads.heads(f.id).filter { it.boxId == box && it.open(said[it.sender.lowercase()]) }.sortedByDescending { it.uid }
    }

    private fun mails(l: Linked, alive: () -> Unit): SpanResult? {
        val span = runBlocking { heads.spans(f.id).firstOrNull { it.boxId == l.id }.takeIf { goes(l.id) } } ?: return null
        val todo = runBlocking { left(l.id) }; val first = span.doneAt == 0L
        /** Keeps the judged [placed] and that the mails [done] need nothing more. False when the look may not go on here. */
        fun keep(placed: List<FolderMail>, done: List<Long>): Boolean = runBlocking { writing.withLock {
            if (!goes(l.id)) return@withLock false
            val old = w.dao.mailsOnce(f.id).filter { !it.isPaper }.associateBy { FolderFit.same(it) }
            val (again, new) = placed.distinctBy { FolderFit.same(it) }.partition { FolderFit.same(it) in old }
            if (new.isNotEmpty()) w.dao.insertMails(new)
            w.dao.updateMails(again.mapNotNull { m -> old.getValue(FolderFit.same(m)).takeIf { !decided(it, first) }?.let { m.copy(id = it.id) } })
            heads.judged(f.id, l.id, done); true
        } }.also { if (first) say() }
        /** Those that got no answer from a server that is there. They are asked about once more at the end. */
        var later = emptyList<Pair<FolderMail, Full>>()
        val got = MailSpan.bodies(l.open(), todo.map { it.uid }, span.uidValidity, plan(l), w.pause) { uids, got ->
            alive()
            val placed = ArrayList<FolderMail>(); val done = (uids - got.map { it.header.uid }.toSet()).toMutableList()
            for (x in got) {
                val m = w.row(l, FolderWork.BOX, x).let { it.copy(folderId = f.id, foundAt = at, text = BillMail.withLinks(it.text, x.parsed.named, it.sender)) }
                val row = runBlocking { judge(m, x) } ?: if (runBlocking { answers() }) { later = later + (m to x); continue } else break
                placed += row; done += x.header.uid
            }
            keep(placed, done) && !silent
        }
        if (todo.isNotEmpty() && got.uidValidity != span.uidValidity) return SpanResult(got.uidValidity, todo.size, MailToolException(MOVED))
        for (n in 2..TRIES) later = later.filter { (m, x) ->
            alive()
            val row = if (silent) null else runBlocking { judge(m, x) } ?: m.takeIf { runBlocking { answers() } && n == TRIES }?.let(::unsure)
            row == null || !keep(listOf(row), listOf(x.header.uid))
        }
        return got
    }

    private fun unsure(m: FolderMail) = m.copy(place = FolderMail.WAITS, why = FolderFit.UNSURE, fits = "unsure")

    /** [m] with its place: in with a bill or a payment note, waiting for the person when the model is not sure, and bare when it is something else. Null without an answer. */
    private suspend fun judge(m: FolderMail, x: Full): FolderMail? {
        fun bare() = m.copy(place = FolderMail.OUT, fits = "no", sender = "", senderName = "", subject = "", text = "", hosts = "", refs = "", number = "", data = "", look = "")
        if (m.own || m.failed || MailText.suspicious(m.subject, m.text)) return bare()
        val said = told()
        val files = x.files.map { it.name }.ifEmpty { x.parsed.attachments.map { it.name } }
        val odds = w.billMail(BillMail.mailFacts(m, files, BillMail.examples(said), FolderWork.SNIPPET))?.ifEmpty { null } ?: return null
        val eff = BillMail.effectiveSender(m).first
        // What the model is sure of counts. Where it is not, the person's last word on this sender answers, so nothing is asked twice.
        val word = said.filter { it.byPerson && BillMail.effectiveSender(it).first.equals(eff, true) }.maxByOrNull { it.at }?.place
        return when (BillMail.triage(odds)) {
            BillMail.TRIAGE_BILL, BillMail.TRIAGE_PAID -> m.copy(place = FolderMail.IN, fits = "yes")
            BillMail.TRIAGE_OTHER -> bare()
            else -> when (word) {
                FolderMail.IN -> m.copy(place = FolderMail.IN, fits = "unsure")
                FolderMail.OUT -> bare()
                else -> if (BillMail.shouldAsk(odds, BillsPage.amount(m) != null)) unsure(m) else bare()
            }
        }
    }
    /** The mails that the person put a word on, read once for each mail that is judged, since they may answer while the look goes on. */
    private suspend fun told() = w.dao.mailsOnce(f.id).filter { it.byPerson && !it.isPaper }

    /** Notes how far [l] came. True when its span is done. */
    private suspend fun finish(l: Linked): Boolean {
        val span = heads.spans(f.id).firstOrNull { it.boxId == l.id }; val error = errors[l.id]; val rest = left(l.id).size
        val done = error == null && !silent && span != null && span.left == 0 && rest == 0 && goes(l.id)
        writing.withLock { if (kept() != null) { if (done) { heads.putSpan(span!!.copy(doneAt = at, open = false, moved = 0)); heads.close(f.id, l.id) } else if (span == null) heads.putSpan(MailBoxSpan(f.id, l.id)) } }
        val cause = when { error != null -> if (late(error)) ReadCause.SLOW else ReadLine.causeOf(Faults.classify(error).fault); silent -> ReadCause.SERVER; else -> null }
        w.cursors?.let { c ->
            val now = w.clock(); val old = c.one(f.id, l.id)
            val state = if (cause == null) ReadRetry.afterGood() else ReadRetry.afterFailure(ReadRetry.TryState(old?.causeOrNull(), old?.failures ?: 0, 0), cause, now)
            c.put(MailCursor.of(f.id, l.id, ReadPlan.Cursor(since(span), span?.uidValidity ?: 0), state.cause, if (cause == null) 0 else ReadRetry.nextAt(state, now) ?: 0, state.failures))
        }
        return done
    }

    private fun say() { val (n, of) = runBlocking { far(heads, f.id) }; if (of > 0) progress(n, of) }

    companion object {
        /** The mark of a sender that a look has to go through once more, kept for each mailbox under [again]. */
        const val AGAIN = 2.0
        fun again(box: String, sender: String) = "$box\n$sender"
        /** How often the model is asked about one mail or one sender before it counts as unsure. */
        private const val TRIES = 3
        private const val UNSURE = 0.5
        /** So many times numbered anew without a finished span between, and the headers are not fetched again until the numbers stay. */
        private const val RESTLESS = 2
        private const val MOVED = "It gives its mails new numbers at every sign-in, so Caboose could not go through them."

        /**
         * How far the look is in each mailbox of [folder]. A mail of a sender that sends no bills is judged with its header. All mails that are
         * newer than the oldest day given are judged, or the whole span is.
         */
        suspend fun reach(heads: MailHeadDao, folder: Long): List<BoxReach> {
            val said = heads.senders(folder).associate { it.sender to it.chance }; val all = heads.heads(folder).groupBy { it.boxId }
            return heads.spans(folder).map { s ->
                val l = all[s.boxId].orEmpty(); val open = l.filter { it.open(said[it.sender.lowercase()]) }
                BoxReach(s.boxId, l.size - open.size, l.size + s.left, open.maxOfOrNull { it.at } ?: if (s.left > 0) l.minOfOrNull { it.at } else null, s.finished)
            }
        }
        suspend fun far(heads: MailHeadDao, folder: Long): Pair<Int, Int> = reach(heads, folder).let { l -> l.sumOf { it.judged } to l.sumOf { it.of } }
    }
}
