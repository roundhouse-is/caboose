package app.caboose.folders

import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** A model without tools. [room] is how many characters of mail one request may hold. */
class FolderModel(val room: Int, val ask: suspend (system: String, user: String) -> String)

/** Finds the mails of a matter, reads them, and keeps the folder in line with what was read. Free of Android, so the steps can be tested. */
class FolderWork(
    private val dao: FolderDao,
    private val accounts: () -> List<Linked>,
    private val model: () -> FolderModel,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val language: String = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH),
) {
    private fun row(l: Linked, box: String, f: Full): FolderMail {
        val h = f.header; val own = h.from.equals(l.address, true); val check = f.parsed.header("authentication-results")
        return FolderMail(account = l.id, box = box, uid = h.uid, messageId = h.messageId, refs = (h.references + " " + h.inReplyTo).split(Regex("\\s+")).filter { it.isNotBlank() }.distinct().joinToString(" "),
            sender = h.from, senderName = MailText.header(h.fromName), subject = MailText.header(h.subject), at = h.dateMs, text = MailText.clean(f.parsed.text), hosts = hosts(f),
            // A sent mail was never checked. One that came in with the person's own address is like any other.
            own = own && check.isBlank(), newsletter = h.listHeader, failed = FolderFit.failed(check))
    }

    private fun hosts(f: Full) = f.parsed.links.mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.distinct().take(40).joinToString(" ")

    /** What the mailboxes have for [criteria], and why some of them could not say. An exception of a mailbox is always one of the mail package. */
    private suspend fun search(criteria: List<String>, most: Int): Pair<List<FolderMail>, List<String>> {
        val pick = MailRoute.readable(accounts(), "", "Read and search") { it.read }
        val fan = try { Fan.out(pick.use) { l -> l.open().let { b -> criteria.flatMap { c -> b.list(BOX, c, most).map { row(l, BOX, it) } } } } }
            catch (e: CancellationException) { throw e } catch (e: MailToolException) { throw e } catch (e: Exception) { throw Faults.classify(e) }
        return fan.got.flatMap { it.second } to (pick.out.map { "${it.name} needs you to sign in again." } + fan.missed.map { "${it.first.name} could not be reached." })
    }

    private fun same(l: List<FolderMail>) = l.distinctBy { FolderFit.same(it) }

    /** [l] with what the model says about each. A mail that talks to assistants is not shown to it and stays unsure. */
    private suspend fun sort(name: String, l: List<FolderMail>): List<FolderMail> {
        val (ask, rest) = l.partition { !it.own && !it.failed && !MailText.suspicious(it.subject, it.text) }
        val m = model()
        // The start of a mail says what it is about. All senders share a request here: what it says is only a proposal to the rules.
        val per = (m.room / (SNIPPET + 350)).coerceIn(1, 30)
        return rest.map { if (it.own || it.failed) it else it.copy(fits = "unsure") } + ask.chunked(per).flatMap { c ->
            val pieces = c.map { FolderRead.Piece(it, FolderRead.fresh(it.text).take(SNIPPET)) }
            val input = FolderRead.input(name, pieces, zone)
            FolderRead.sorted(m.ask(FolderRead.SORT, input), pieces) ?: FolderRead.sorted(m.ask(FolderRead.SORT, input), pieces) ?: c.map { it.copy(fits = "unsure") }
        }
    }

    private suspend fun others(but: Long = 0) = dao.keptOnce().filter { it.id != but }.map { FolderKey.of(dao.mailsOnce(it.id)) }

    /** Searches the mailbox and keeps what it found as an offer. Null when there is nothing. */
    suspend fun find(name: String, words: List<String>, progress: suspend (String) -> Unit = {}): Long? {
        progress("Searching your mail")
        val terms = words.map { it.trim() }.filter { it.length > 1 }.distinctBy { it.lowercase() }.take(TERMS).ifEmpty { listOf(name) }
        val first = same(search(terms.map { ImapSearch.build(text = it) }, PER_TERM).first).sortedByDescending { it.at }.take(MOST)
        if (first.isEmpty()) return null
        progress(if (first.size == 1) "Looking at 1 mail" else "Looking at ${first.size} mails")
        var all = sort(name, first)
        val start = FolderFit.start(all); val others = others()
        if (start != null) {
            val since = Instant.ofEpochMilli(all.filter { it.fits == "yes" }.minOf { it.at }).atZone(zone).toLocalDate().minusDays(7).toString()
            val wide = start.numbers.map { ImapSearch.build(text = it) } + start.senders.flatMap { listOf(ImapSearch.build(from = it, after = since), ImapSearch.build(to = it, after = since)) }
            val more = same(all + search(wide, PER_TERM).first).drop(all.size)
            all = all + asked(name, more) { FolderFit.settle(all + it, start, others) }
        }
        val mails = (if (start == null) all.map { it.copy(place = FolderMail.WAITS, why = FolderFit.UNSURE) } else FolderFit.settle(all, start, others)).filterNot { FolderFit.stray(it, start) }
        if (mails.isEmpty()) return null
        // Asked for twice, it is the one that is there. A card that nobody answered makes way for the newer one.
        val twins = dao.allOnce().filter { it.state != Folder.REMOVED && FolderFit.twin(mails, dao.mailsOnce(it.id)) }
        twins.filter { it.state != Folder.OFFER }.maxWithOrNull(compareBy({ it.state == Folder.KEPT }, { it.createdAt }))?.let { return it.id }
        twins.forEach { dao.drop(it.id) }
        val id = dao.insert(Folder(name = name, createdAt = clock(), checkedAt = clock()))
        dao.insertMails(mails.sortedBy { it.at }.map { it.copy(folderId = id) })
        return id
    }

    /** [l] with the word of the model on those that nothing else [placed]. */
    private suspend fun asked(name: String, l: List<FolderMail>, placed: (List<FolderMail>) -> List<FolderMail>): List<FolderMail> {
        val at = placed(l).associateBy { FolderFit.same(it) }
        val (ask, rest) = l.partition { at[FolderFit.same(it)]?.why == FolderFit.UNSURE }
        return rest + if (ask.isEmpty()) ask else sort(name, ask)
    }

    /** The folder with this very name, for when no search can be made. */
    suspend fun named(name: String): Long? = dao.allOnce().filter { (it.state == Folder.KEPT || it.state == Folder.CLOSED) && it.name.equals(name.trim(), true) }.maxByOrNull { it.createdAt }?.id

    /** True when the mailbox has not been looked at for [LOOK_MS], or when the person asks for it [now]. Never for a closed folder. */
    suspend fun due(id: Long, now: Boolean = false) = dao.one(id)?.let { it.state == Folder.KEPT && (now || clock() - it.checkedAt !in 0 until LOOK_MS) } == true

    /**
     * Looks for mails that came since the last look and places them by the rules. What fits is in and gets read next, the rest waits.
     * Gives why a mailbox could not be asked, one sentence for each.
     */
    suspend fun look(id: Long): List<String> {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return emptyList(); val at = clock()
        val old = dao.mailsOnce(id); val key = FolderKey.of(old)
        // A search goes by whole days in the time of the mail server.
        val since = Instant.ofEpochMilli(f.checkedAt).atZone(zone).toLocalDate().minusDays(2).toString()
        val words = key.numbers.map { ImapSearch.build(text = it, after = since) } + key.senders.flatMap { listOf(ImapSearch.build(from = it, after = since), ImapSearch.build(to = it, after = since)) }
        val (found, missed) = search(words.ifEmpty { listOf(ImapSearch.build(text = f.name, after = since)) }, PER_LOOK)
        val new = same(old + found).drop(old.size)
        if (new.isNotEmpty()) {
            val others = others(id); fun waits(l: List<FolderMail>) = l.filter { it.place == FolderMail.WAITS && !it.byPerson }
            val came = asked(f.name, new) { FolderFit.settle(waits(old) + it, key, others) }.map { it.copy(folderId = id, foundAt = at) }
            writing.withLock {
                if (dao.one(id)?.state != Folder.KEPT) return emptyList()
                // Read anew: the person may have decided something while the model was asked.
                val all = dao.mailsOnce(id); val still = FolderKey.of(all); val before = waits(all).associateBy { it.id }
                val placed = FolderFit.settle(waits(all) + came, still, others)
                // One that the model called something else stays known by its id alone, so that the next look does not ask again.
                dao.insertMails(placed.filter { it.id == 0L }.mapNotNull { m -> if (!FolderFit.stray(m, still)) m else if (m.fits == "no") m.copy(sender = "", senderName = "", subject = "", text = "", hosts = "", refs = "", number = "") else null })
                dao.updateMails(placed.filter { m -> m.id != 0L && m != before[m.id] })
            }
        }
        // What one mailbox could not say is looked for again from the same day.
        if (missed.isEmpty()) dao.setChecked(id, at)
        return missed
    }

    /** The person's yes to the card. [ticked] are the mails that belong. */
    suspend fun keep(id: Long, ticked: Set<Long>) {
        if (dao.one(id)?.state != Folder.OFFER) return
        dao.updateMails(dao.mailsOnce(id).map { m ->
            when { m.id in ticked -> m.copy(place = FolderMail.IN, why = "", byPerson = true); m.place == FolderMail.IN -> m.copy(place = FolderMail.OUT, byPerson = true); else -> m }
        })
        dao.setState(id, Folder.KEPT)
    }

    /**
     * The person's word on a mail. The rest of its thread, and for a yes the mails of its sender, follow by the rules. A mail that was in the
     * folder goes by itself when other mails of the thread stay. Gives the mails as they were, for [undo].
     */
    suspend fun decide(id: Long, mail: Long, belongs: Boolean): List<FolderMail> = writing.withLock {
        val all = dao.mailsOnce(id); val m = all.firstOrNull { it.id == mail } ?: return emptyList()
        val thread = FolderFit.ids(m).toSet() - FolderKey.of(all.filter { it.id != mail }).ids
        val now = all.map { when {
            it.id == mail -> it.copy(place = if (belongs) FolderMail.IN else FolderMail.OUT, why = "", byPerson = true)
            !belongs && it.place == FolderMail.WAITS && FolderFit.ids(it).any(thread::contains) -> it.copy(place = FolderMail.OUT, byPerson = true)
            else -> it
        } }
        val (waits, rest) = now.partition { it.place == FolderMail.WAITS }
        val key = FolderKey.of(rest)
        val placed = if (belongs) FolderFit.settle(waits, key, others(id)) else waits
        val moved = (rest + placed).filter { n -> all.first { it.id == n.id } != n }
        dao.updateMails(moved)
        // A mail that only waited gave the page nothing that would have to go.
        if (m.place == FolderMail.IN) settled(id)
        moved.map { n -> all.first { it.id == n.id } }
    }

    /** Puts back mails and entries as they were before the person's last word. */
    suspend fun undo(id: Long, mails: List<FolderMail> = emptyList(), entries: List<FolderEntry> = emptyList()) = writing.withLock { dao.updateMails(mails); dao.updateEntries(entries); settled(id) }

    /** The person says what is right, as [e] with other words, value, day or turn. No later reading changes it. Gives the entry as it was. */
    suspend fun correct(id: Long, e: FolderEntry): List<FolderEntry> = fix(id, e.id) { old ->
        e.copy(folderId = old.folderId, kind = old.kind, quote = old.quote, sourceId = old.sourceId, at = old.at, doubt = old.doubt, confirmed = false, fix = FolderEntry.MINE, fixedAt = clock(), was = old.was.ifEmpty { old.value.ifEmpty { old.words } })
    }

    /** The person says that this is not so. */
    suspend fun takeOut(id: Long, entry: Long): List<FolderEntry> = fix(id, entry) { it.copy(fix = FolderEntry.GONE, fixedAt = clock(), confirmed = false) }

    private suspend fun fix(id: Long, entry: Long, to: (FolderEntry) -> FolderEntry): List<FolderEntry> = writing.withLock {
        val old = dao.entriesOnce(id).firstOrNull { it.id == entry } ?: return emptyList()
        dao.updateEntries(listOf(to(old))); settled(id)
        listOf(old)
    }

    /** Reads the mails of the folder that were not read yet, oldest first, and writes the sentences anew when something changed. [progress] gets how many of how many are done. */
    suspend fun read(id: Long, progress: suspend (Int, Int) -> Unit = { _, _ -> }) {
        if (dao.one(id)?.state != Folder.KEPT) return
        val todo = dao.mailsOnce(id).filter { it.place == FolderMail.IN && it.readAt == 0L }.sortedBy { it.at }
        if (todo.isNotEmpty()) {
            progress(0, todo.size)
            val boxes = accounts().associateBy { it.id }
            val whole = todo.map { m -> whole(m, boxes[m.account]) }
            val texts = whole.associateBy { it.id }
            writing.withLock { dao.updateMails(dao.mailsOnce(id).filter { it.id in texts }.map { it.copy(text = texts.getValue(it.id).text, hosts = texts.getValue(it.id).hosts) }) }
            val m = model(); val system = FolderRead.entries(language); val name = dao.one(id)?.name ?: return
            val batches = whole.groupBy { it.sender }.values.flatMap { FolderRead.batches(it, m.room) }
            // A long mail is in several requests. It counts as read, with all of its entries, once each of them was answered.
            val open = batches.flatten().groupingBy { it.mail.id }.eachCount().toMutableMap(); val found = HashMap<Long, List<FolderEntry>>(); val lost = HashSet<Long>()
            for (batch in batches) {
                // Closed or deleted meanwhile.
                if (dao.one(id)?.state != Folder.KEPT) return
                val input = FolderRead.input(name, batch, zone)
                val got = FolderRead.parsed(m.ask(system, input), batch, zone) ?: FolderRead.parsed(m.ask(system, input), batch, zone)
                batch.forEach { p -> open[p.mail.id] = open.getValue(p.mail.id) - 1 }
                if (got == null) lost += batch.map { it.mail.id } else got.groupBy { it.sourceId }.forEach { (k, v) -> found[k] = found[k].orEmpty() + v }
                val ready = batch.map { it.mail.id }.distinct().filter { open[it] == 0 && it !in lost }
                writing.withLock {
                    dao.keepRead(ready.flatMap { found[it].orEmpty() }, dao.mailsOnce(id).filter { it.id in ready }.map { it.copy(readAt = clock()) })
                    settled(id)
                }
                progress(open.count { it.value == 0 }, todo.size)
            }
            if (lost.isNotEmpty()) throw RhException(if (lost.size == 1) "1 mail could not be read." else "${lost.size} mails could not be read.")
        }
        if (dao.one(id)?.said == "") { progress(0, 0); say(id) }
    }

    /** The search cuts long mails short, so each one is fetched once more. When that fails, the copy of the search stays. */
    private fun whole(m: FolderMail, l: Linked?): FolderMail = runCatching { l?.takeIf { it.trouble == null }?.open()?.get(m.box, m.uid) }.getOrNull()
        ?.takeIf { it.header.messageId == m.messageId }?.let { f -> m.copy(text = MailText.clean(f.parsed.text), hosts = hosts(f)) } ?: m

    /** Brings marks and replacements in line with all entries, and takes back the sentences, which may say what no longer holds. */
    private suspend fun settled(id: Long) {
        val old = dao.entriesOnce(id).associateBy { it.id }
        dao.updateEntries(FolderState.settle(old.values.toList(), dao.mailsOnce(id), zone).filter { it != old[it.id] })
        dao.setSaid(id, "")
    }

    /** The person looked at a doubtful entry and it is right. */
    suspend fun confirm(id: Long, entry: Long) = writing.withLock { dao.confirm(entry); settled(id) }

    /** Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand. */
    suspend fun say(id: Long) {
        val name = dao.one(id)?.name ?: return
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val state = state(); if (state.timeline.none { it.current }) return
        val m = model(); val facts = state.facts(name)
        val said = state.taken(m.ask(FolderRead.say(language), facts)) ?: state.taken(m.ask(FolderRead.say(language), facts)) ?: Folder.NONE
        // The person may have corrected something meanwhile. Then it is asked again.
        writing.withLock { if (state().facts(name) == facts) dao.setSaid(id, said) }
    }

    companion object {
        /** Held while something is taken from the tables and written back, never while a mailbox or a model is asked, so a tap counts at once. */
        private val writing = Mutex()
        suspend fun replace(dao: FolderDao, c: FolderCopy) = writing.withLock { dao.replace(c) }
        private const val BOX = "all"
        private const val TERMS = 4
        private const val PER_TERM = 20
        private const val PER_LOOK = 50
        private const val MOST = 40
        const val LOOK_MS = 300_000L
        private const val SNIPPET = 500
    }
}
