package app.caboose.folders

import app.caboose.mail.*
import app.caboose.net.RhException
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

    private suspend fun look(criteria: List<String>, most: Int): List<FolderMail> {
        val pick = MailRoute.readable(accounts(), "", "Read and search") { it.read }
        return Fan.out(pick.use) { l -> l.open().let { b -> criteria.flatMap { c -> b.list(BOX, c, most).map { row(l, BOX, it) } } } }.got.flatMap { it.second }
    }

    private fun same(l: List<FolderMail>) = l.distinctBy { it.messageId.ifBlank { "${it.account}:${it.uid}" } }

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
        val first = same(look(terms.map { ImapSearch.build(text = it) }, PER_TERM)).sortedByDescending { it.at }.take(MOST)
        if (first.isEmpty()) return null
        progress(if (first.size == 1) "Looking at 1 mail" else "Looking at ${first.size} mails")
        var all = sort(name, first)
        val start = FolderFit.start(all); val others = others()
        if (start != null) {
            val since = Instant.ofEpochMilli(all.filter { it.fits == "yes" }.minOf { it.at }).atZone(zone).toLocalDate().minusDays(7).toString()
            val wide = start.numbers.map { ImapSearch.build(text = it) } + start.senders.map { ImapSearch.build(from = it, after = since) }
            val more = same(all + look(wide, PER_TERM)).drop(all.size)
            // Only those that no number and no thread places are asked about.
            val placed = FolderFit.settle(all + more, start, others).associateBy { it.account to it.uid }
            val (ask, rest) = more.partition { m -> placed[m.account to m.uid]?.why == FolderFit.UNSURE }
            all = all + rest + if (ask.isEmpty()) ask else sort(name, ask)
        }
        val mails = (if (start == null) all.map { it.copy(place = FolderMail.WAITS, why = FolderFit.UNSURE) } else FolderFit.settle(all, start, others)).filterNot { FolderFit.stray(it, start) }
        if (mails.isEmpty()) return null
        val id = dao.insert(Folder(name = name, createdAt = clock(), checkedAt = clock()))
        dao.insertMails(mails.sortedBy { it.at }.map { it.copy(folderId = id) })
        return id
    }

    /** The person's yes to the card. [ticked] are the mails that belong. */
    suspend fun keep(id: Long, ticked: Set<Long>) {
        if (dao.one(id)?.state != Folder.OFFER) return
        dao.updateMails(dao.mailsOnce(id).map { m ->
            when { m.id in ticked -> m.copy(place = FolderMail.IN, why = "", byPerson = true); m.place == FolderMail.IN -> m.copy(place = FolderMail.OUT, byPerson = true); else -> m }
        })
        dao.setState(id, Folder.KEPT)
    }

    /** The person's word on a mail that waits. The rest of its thread, and for a yes the mails of its sender, follow by the rules. */
    suspend fun decide(id: Long, mail: Long, belongs: Boolean) {
        val all = dao.mailsOnce(id); val m = all.firstOrNull { it.id == mail } ?: return
        val thread = FolderFit.ids(m).toSet()
        val now = all.map { when {
            it.id == mail -> it.copy(place = if (belongs) FolderMail.IN else FolderMail.OUT, why = "", byPerson = true)
            !belongs && it.place == FolderMail.WAITS && FolderFit.ids(it).any(thread::contains) -> it.copy(place = FolderMail.OUT, byPerson = true)
            else -> it
        } }
        val (waits, rest) = now.partition { it.place == FolderMail.WAITS }
        val key = FolderKey.of(rest)
        val placed = if (belongs) FolderFit.settle(waits, key, others(id)) else waits
        dao.updateMails((rest + placed).filter { n -> all.first { it.id == n.id } != n })
    }

    /** Reads the mails of the folder that were not read yet, oldest first, and then writes the sentences anew. [progress] gets how many of how many are done. */
    suspend fun read(id: Long, progress: suspend (Int, Int) -> Unit = { _, _ -> }) {
        val todo = dao.mailsOnce(id).filter { it.place == FolderMail.IN && it.readAt == 0L }.sortedBy { it.at }
        if (todo.isNotEmpty()) {
            progress(0, todo.size)
            val boxes = accounts().associateBy { it.id }
            val whole = todo.map { m -> whole(m, boxes[m.account]) }
            dao.updateMails(whole.filterIndexed { i, m -> m != todo[i] })
            val m = model(); val system = FolderRead.entries(language); val name = dao.one(id)?.name ?: return
            val batches = whole.groupBy { it.sender }.values.flatMap { FolderRead.batches(it, m.room) }
            // A long mail is in several requests. It counts as read, with all of its entries, once each of them was answered.
            val open = batches.flatten().groupingBy { it.mail.id }.eachCount().toMutableMap(); val found = HashMap<Long, List<FolderEntry>>(); val lost = HashSet<Long>()
            for (batch in batches) {
                val input = FolderRead.input(name, batch, zone)
                val got = FolderRead.parsed(m.ask(system, input), batch, zone) ?: FolderRead.parsed(m.ask(system, input), batch, zone)
                batch.forEach { p -> open[p.mail.id] = open.getValue(p.mail.id) - 1 }
                if (got == null) lost += batch.map { it.mail.id } else got.groupBy { it.sourceId }.forEach { (k, v) -> found[k] = found[k].orEmpty() + v }
                val ready = batch.map { it.mail }.distinctBy { it.id }.filter { open[it.id] == 0 && it.id !in lost }
                dao.insertEntries(ready.flatMap { found[it.id].orEmpty() }); dao.updateMails(ready.map { it.copy(readAt = clock()) })
                settle(id)
                progress(open.count { it.value == 0 }, todo.size)
            }
            if (lost.isNotEmpty()) throw RhException(if (lost.size == 1) "1 mail could not be read." else "${lost.size} mails could not be read.")
        }
        say(id)
    }

    /** The search cuts long mails short, so each one is fetched once more. When that fails, the copy of the search stays. */
    private fun whole(m: FolderMail, l: Linked?): FolderMail = runCatching { l?.takeIf { it.trouble == null }?.open()?.get(m.box, m.uid) }.getOrNull()
        ?.takeIf { it.header.messageId == m.messageId }?.let { f -> m.copy(text = MailText.clean(f.parsed.text), hosts = hosts(f)) } ?: m

    /** Brings marks and replacements in line with all entries, and takes back the sentences, which may say what no longer holds. */
    suspend fun settle(id: Long) {
        val old = dao.entriesOnce(id).associateBy { it.id }
        dao.updateEntries(FolderState.settle(old.values.toList(), dao.mailsOnce(id), zone).filter { it != old[it.id] })
        dao.setSaid(id, "")
    }

    /** The person looked at a doubtful entry and it is right. */
    suspend fun confirm(id: Long, entry: Long) { dao.confirm(entry); settle(id); say(id) }

    /** Asks for the sentences, and once more when they hold something that no entry has. After that the app's own words stand. */
    suspend fun say(id: Long) {
        val name = dao.one(id)?.name ?: return
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        if (state.timeline.none { it.current }) return
        val m = model(); val facts = state.facts(name)
        repeat(2) { state.taken(m.ask(FolderRead.say(language), facts))?.let { dao.setSaid(id, it); return } }
    }

    private companion object {
        const val BOX = "all"
        const val TERMS = 4
        const val PER_TERM = 20
        const val MOST = 40
        const val SNIPPET = 500
    }
}
