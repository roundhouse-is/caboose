package app.caboose.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.data.Prefs
import app.caboose.net.RhException
import app.caboose.surfaces.Approvals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

object MailParse {
    /** One fetched message as the model-facing record. The text is cut short by the fetch, not here. */
    fun full(f: Fetched): Full {
        val p = Mime.parse(f.data)
        val (name, addr) = Mime.firstAddress(p.header("from"))
        val date = Mime.dateMs(p.header("date")).takeIf { it > 0 } ?: f.internalMs
        val h = Header(
            uid = f.uid, from = addr, fromName = name.take(80), subject = p.header("subject"), dateMs = date,
            messageId = p.header("message-id"), inReplyTo = p.header("in-reply-to"), references = p.header("references"),
            unread = !f.flags.contains("\\Seen", true), hasAttachment = p.attachments.isNotEmpty() || p.header("content-type").contains("multipart/mixed", true),
            listHeader = p.headers.containsKey("list-id") || p.headers.containsKey("list-unsubscribe"), draft = f.flags.contains("\\Draft", true),
        )
        return Full(h, p.header("to"), p)
    }
}

/** A live IMAP and SMTP backend for one account. A pass keeps one connection; each other call opens and closes its own. */
class ImapBackend(address: String, private val fakeOpen: (() -> ImapClient)? = null, private val account: () -> MailAccount) : MailBackend {
    constructor(a: MailAccount) : this(a.address, null, { a })

    override val own = address.lowercase()

    private fun open() = fakeOpen?.invoke() ?: ImapClient.open(account())

    private fun folderName(c: ImapClient, folder: String) = when (folder) {
        "all" -> c.special("\\All", "INBOX")
        "sent" -> MailPlaces.of(c.folders()).sent ?: throw MailToolException("That message is not in the mailbox any more.")
        else -> "INBOX"
    }

    /** One connection as [MailTalk] uses it. A folder is opened only when it is not open already. */
    private inner class Room(private val c: ImapClient) : MailRoom {
        private val names by lazy { runCatching { MailPlaces.of(c.folders()) }.getOrDefault(MailPlaces(null, null)) }
        private var at = ""
        override val own get() = this@ImapBackend.own
        override fun has(folder: String) = when (folder) { "all" -> names.all != null; "sent" -> names.sent != null; else -> true }
        private fun enter(folder: String) { val n = when (folder) { "all" -> names.all; "sent" -> names.sent; else -> null } ?: "INBOX"; if (n != at) { c.examine(n); at = n } }
        override fun uids(folder: String, criteria: String): List<Long> { enter(folder); return c.search(criteria) }
        override fun fetch(folder: String, uids: List<Long>): List<Full> { enter(folder); return c.fetch(uids, "", "<0.$PARTIAL>").map { MailParse.full(it) } }
        override fun whole(folder: String, uid: Long): Full? { enter(folder); return whole(c, uid) }
        // Gmail keeps a sent mail in all mail with a mark (developers.google.com/workspace/gmail/imap/imap-extensions).
        override fun sent(uids: List<Long>): Set<Long> { val gmail = names.all?.let { it.startsWith("[Gmail]/") || it.startsWith("[Google Mail]/") } == true
            if (!gmail || uids.isEmpty()) return emptySet()
            enter("all"); return try { c.search("UID ${uids.joinToString(",")} X-GM-RAW \"in:sent\"").toSet() } catch (e: MailException) { if (e.fault != Fault.NoSearch) throw e; emptySet() } }
    }
    override fun look(criteria: String, limit: Int, all: Boolean, wider: Wider?): Looked = on { MailTalk.look(Room(it), criteria, limit, all, wider) }
    override fun talk(folder: String, uid: Long): Looked? = on { MailTalk.read(Room(it), folder, uid) }

    override fun answers(ids: List<String>, known: List<String>): List<Placed> = on { MailTalk.answers(Room(it), ids, known) }

    override fun list(folder: String, criteria: String, limit: Int): List<Full> = open().use { c ->
        c.examine(folderName(c, folder))
        val uids = c.search(criteria).takeLast(limit)
        c.fetch(uids, "", "<0.$PARTIAL>").map { MailParse.full(it) }.sortedByDescending { it.header.uid }
    }

    /** The connection of [keepOpen], while there is one. */
    private var kept: ImapClient? = null
    private var holds = false
    override fun keepOpen(): MailBackend = apply { holds = true }
    override fun close() { holds = false; kept?.let { c -> kept = null; runCatching { c.close() } } }
    /** A connection that failed is not used again: the next call signs in anew. */
    private fun <T> on(work: (ImapClient) -> T): T {
        if (!holds) return open().use(work)
        val c = kept ?: open().also { kept = it }
        return try { work(c) } catch (e: Throwable) { kept = null; runCatching { c.close() }; throw e }
    }

    fun heads(criteria: String, known: (Long) -> Set<Long>, plan: ReadPlan, pause: () -> Unit, step: (List<Full>, Int) -> Boolean): SpanResult = open().use { c ->
        val at = c.examine(folderName(c, "all")).uidValidity
        val had = known(at); val uids = c.search(criteria).filter { it !in had }.sortedDescending()
        MailSpan.steps(uids, plan, ReadPlan.MAX_BATCH, pause, { b -> c.fetch(b, MailSpan.HEADS).map { MailParse.full(it) } }, { _, got, left -> step(got, left) }, at)
    }

    fun bodies(uids: List<Long>, uidValidity: Long, plan: ReadPlan, pause: () -> Unit, step: (List<Long>, List<Full>) -> Boolean): SpanResult = open().use { c ->
        val at = c.examine(folderName(c, "all")).uidValidity
        if (at != uidValidity) return@use SpanResult(at, uids.size, stopped = true)
        MailSpan.steps(uids, plan, ReadPlan.BODY_BATCH, pause, { b -> c.fetch(b, "", "<0.$PARTIAL>").map { MailParse.full(it) } }, { b, got, _ -> step(b, got) }, at)
    }

    override fun get(folder: String, uid: Long): Full? = on { c ->
        c.examine(folderName(c, folder))
        whole(c, uid)
    }
    private fun whole(c: ImapClient, uid: Long): Full? =
        c.fetch(listOf(uid), "", "<0.$FULL>").firstOrNull()?.let { MailParse.full(it) }?.let { m -> Full(m.header, m.to, m.parsed, runCatching { c.files(uid) }.getOrDefault(emptyList())) }

    override fun found(criteria: String, dates: Boolean): MailsFound = on { c ->
        val name = folderName(c, "all"); c.examine(name)
        val uids = c.search(criteria).sortedDescending(); val at = if (dates) c.arrivals(uids) else emptyMap()
        MailsFound(uids.map { it to (at[it] ?: 0L) }, name == "INBOX")
    }

    override fun heads(uids: List<Long>): List<Full> = on { c ->
        c.examine(folderName(c, "all"))
        c.heads(uids).map { (f, files) -> MailParse.full(f).let { Full(it.header, it.to, it.parsed, files) } }
    }

    override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = on { c ->
        c.examine(folderName(c, folder))
        val f = pick(c.files(uid))
        to.outputStream().buffered().use { out -> c.save(uid, f.section, out, MailFiles.MAX_SENT, alive) }
    }

    override fun saveDraft(raw: ByteArray) = open().use { c -> c.append(c.special("\\Drafts", "Drafts"), raw) }

    override fun send(to: List<String>, raw: ByteArray) {
        val a = account()
        val s = SmtpClient.open(a)
        try { s.send("localhost", a.username, a.secret, a.address, to, raw, a.kind == AccountKind.imap_oauth) } catch (e: Exception) { throw Faults.classify(e) } finally { s.close() }
    }

    fun runPass(criteria: List<String>, limit: Int, cursor: ReadPlan.Cursor?, since: String, plan: ReadPlan, readListHeaders: Boolean = false, onStep: (List<Full>, ReadPlan.Cursor) -> Unit): ReadResult {
        if (criteria.isEmpty()) return ReadResult(emptyList(), cursor ?: ReadPlan.start(since, 0, emptyList()))
        return open().use { c ->
            var failed: Throwable? = null
            var timedOut = false
            var more = false
            val out = ArrayList<Full>()
            var current = cursor
            try {
                val all = c.examine(folderName(c, "all"))
                // A kept cursor with the same UIDVALIDITY resumes its UIDs without searching again.
                val resumed = cursor != null && cursor.uidValidity == all.uidValidity && cursor.pending.isNotEmpty()
                val uids = if (resumed) cursor!!.pending else c.search(ImapSearch.orCriteria(criteria)).also { more = it.size > limit }.sortedDescending().take(limit)
                if (current == null || !resumed) current = ReadPlan.start(since, all.uidValidity, uids)
                var pending = uids
                while (pending.isNotEmpty()) {
                    val batch = plan.next(pending)
                    try {
                        // Headers first: the person's own sent mail is dropped before any body is fetched. A list header is left out
                        // in shared folder passes; only the order search asks for those mails too, where the model decides.
                        val headers = c.fetch(batch, "HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID IN-REPLY-TO REFERENCES LIST-ID LIST-UNSUBSCRIBE AUTHENTICATION-RESULTS CONTENT-TYPE)", "").map { MailParse.full(it) }
                        val keep = headers.filter { !it.header.from.equals(own, true) && (readListHeaders || !it.header.listHeader) }.map { it.header.uid }
                        val dropped = batch - keep.toSet()
                        if (dropped.isNotEmpty()) {
                            current = ReadPlan.done(current!!, dropped)
                            onStep(emptyList(), current!!)
                        }
                        for (chunk in keep.chunked(ReadPlan.BODY_BATCH)) {
                            val full = c.fetch(chunk, "", "<0.$PARTIAL>").map { MailParse.full(it) }
                            out += full
                            current = ReadPlan.done(current!!, chunk)
                            plan.onGood()
                            onStep(full, current!!)
                        }
                    } catch (e: java.net.SocketTimeoutException) {
                        plan.onSlow()
                        throw e
                    }
                    pending = pending.drop(batch.size)
                }
            } catch (e: Exception) {
                failed = e
                timedOut = e is java.net.SocketTimeoutException
            }
            ReadResult(out, current ?: ReadPlan.start(since, 0, emptyList()), failed, timedOut, more)
        }
    }

    override fun mark(): String = open().use { c -> c.examine(folderName(c, "all")).let { if (it.uidNext == 0L) "" else "${it.uidValidity}:${it.uidNext}" } }

    override fun replies(messageId: String): List<Header> = open().use { c ->
        c.examine("INBOX")
        val uids = c.search(ImapSearch.replies(messageId)).takeLast(20)
        c.fetch(uids, "HEADER.FIELDS (FROM SUBJECT DATE MESSAGE-ID IN-REPLY-TO REFERENCES)").map { MailParse.full(it).header }
    }

    companion object { const val PARTIAL = 30_000; const val FULL = 400_000 }
}

/** The mail connection for the app: the accounts, the backend for each, and the checks the UI and the worker share. */
object MailHub {
    @Volatile private var accounts: MailAccounts? = null

    fun accounts(ctx: Context): MailAccounts = accounts ?: synchronized(this) {
        accounts ?: MailAccounts(ctx.applicationContext).also { accounts = it }
    }

    fun backend(core: MailCore): MailBackend {
        if (!core.ready()) throw MailException(Fault.NotConnected, "Mail is not connected.")
        if (core.auth.who() == null) throw core.door.shut()
        return ImapBackend(core.address, { core.door.open() }) { MailTokens(core).fresh() }
    }

    fun linked(core: MailCore) = Linked(core.id, core.address, core.store, when {
        core.ready() -> null
        core.state() == MailState.Disabled -> MailRoute.SWITCHED_OFF
        else -> MailRoute.NEEDS_SIGN_IN
    }) { backend(core) }.also { it.provider = core.auth.who()?.provider ?: "Other" }

    /** Gives a mailbox without a server in a test. */
    @Volatile internal var linkFor: ((MailCore) -> Linked)? = null
    fun linkedAll(ctx: Context) = accounts(ctx).all.map { linkFor?.invoke(it) ?: linked(it) }

    /** What the accounts that work allow. Offline never removes a tool, and an account that fails takes none from the others. */
    fun tools(ctx: Context) = if (offered(ctx)) MailTools.offered(accounts(ctx).ready().map { it.store.value }).let { l -> if (l.any { it.name == "email_search" }) l + app.caboose.folders.FolderTool.def else l } else emptyList()

    /** The tools join the tool block only while an account can work and the models allow it. */
    fun offered(ctx: Context): Boolean = accounts(ctx).ready().isNotEmpty() && Caps.of(Catalog.models, Prefs.get(ctx).value).email

    /** Logs in and counts the inbox. Throws a classified [MailException] and writes no state. */
    suspend fun verify(acct: MailAccount): Int = withContext(Dispatchers.IO) {
        try { ImapClient.open(acct).use { it.examine("INBOX").exists }.also { SmtpClient.look(acct) } }
        catch (e: Exception) { throw Faults.classify(e) }
    }

    /**
     * Checks a stored account and records the state. With [tap] the person asked for it, so it does not wait for its turn. [works] runs after a
     * good one. A check that has begun runs to its end, also when the page is left: "Checking" is never what stays. A mailbox that is off is not
     * checked, and one that was switched off, removed or signed in to again meanwhile keeps what the person did.
     */
    suspend fun check(core: MailCore, tap: Boolean = true, works: () -> Unit = {}): Int = withContext(Dispatchers.IO + NonCancellable) {
        val began = core.epoch; val before = core.store.value.state
        if (!core.result(began) { it.copy(state = MailState.write(MailState.Checking), checkedAt = core.now()) }) throw MailException(Fault.NotConnected, "Mail is not connected.")
        try {
            val n = try { core.door.open(tap).use { it.examine("INBOX").exists }.also { core.auth.get()?.let(SmtpClient::look) } } catch (e: Exception) { throw Faults.classify(e) }
            if (core.result(began) { it.copy(state = MailState.write(MailState.Connected), checkedAt = core.now(), inbox = n, backoffMin = 0, nextAt = 0, faultNotified = "", cert = null) }) works()
            n
        } catch (e: MailException) {
            if (e.fault.passing) core.result(began) { it.copy(state = before) } else core.fault(e, began)
            throw e
        }
    }

    private val recheck = Mutex()

    /**
     * Tries the stored sign-in of each mailbox that an older version marked, one after another. The old mark counts as the first no. It goes away
     * only with a result, so whatever stops this half way leaves the rest for the next time. At the [start] of the app the same goes for every
     * mailbox that waits for another try. One that was refused twice is left to the person. True when there was one.
     */
    internal suspend fun recheck(all: List<MailCore>, start: Boolean = false): Boolean = recheck.withLock {
        // Looked at one by one: the person may switch one off while another has its turn.
        all.count { c ->
            val old = c.doubtful()
            if (!old && !(start && c.waits())) return@count false
            if (old) c.result { it.copy(refusals = 1, refusedAt = 0) }
            runCatching { check(c, tap = false) }; true
        } > 0
    }

    /** At the [start] of the app and before the mail job, so that a mailbox works again without a tap. */
    suspend fun recheck(ctx: Context, start: Boolean = false) { if (recheck(accounts(ctx).all, start)) sync(ctx) }

    /** Brings the job and the open connections in line with the accounts and their switches. Call after any change to either. */
    fun sync(ctx: Context) {
        job(ctx); MailIdle.apply(ctx); app.caboose.folders.FolderWatch.wake(ctx)
    }

    /** One job serves the rules of a mailbox, the open folders and the parcels that wait. A mailbox that may be read is enough for the parcels. */
    fun job(ctx: Context) {
        if (accounts(ctx).ready().any { it.store.value.run { watch || read } }) MailWatch.schedule(ctx) else MailWatch.cancel(ctx)
    }

    fun remove(ctx: Context, id: String) { accounts(ctx).remove(id); MailFiles.forget(); MailNotif.forget(ctx, id); sync(ctx) }

    fun ops(ctx: Context): MailOps =
        MailOps({ linkedAll(ctx) }, openMailApp = { uri, done ->
            app.caboose.surfaces.PhoneStart.open(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse(uri)), "open the email draft", done)
        }, judge = { GatewayJudge(ctx) }, onCode = { CodeCards.shared.show(it) })

    /** See [MailGate.pin]. */
    fun pin(ctx: Context, tool: String, a: JsonObject): JsonObject = MailGate.pin(tool, a) { linkedAll(ctx) }

    /** True when auto mode may not grant this pinned call. */
    fun mustAsk(ctx: Context, tool: String, a: JsonObject): Boolean =
        MailGate.forced(tool, a, accounts(ctx).find(a["account"]?.jsonPrimitive?.contentOrNull.orEmpty())?.store?.value?.askMailRecipients ?: true)

    fun summary(ctx: Context, label: String, a: JsonObject) = MailGate.summary(label, a, others = accounts(ctx).all.size > 1)
}

/** Where a magic link from the mail may open: in the browser lane, over https, on the site it is already on. Any other host asks. */
object MailLinks {
    /** [here]: the host of the open page, or blank. [ask] puts the question about another site, which [auto] mode answers. */
    suspend fun resolve(url: String, here: String, auto: Boolean, ask: suspend (String) -> Boolean): String {
        if (!url.startsWith(MailSecrets.PREFIX)) return url
        val link = try { MailSecrets.shared.take(url.removePrefix(MailSecrets.PREFIX)) } catch (e: MailSecretException) { throw RhException(e.message.orEmpty()) }
        return when (MagicLink.decide(link, here)) {
            MagicLink.Verdict.Refused -> throw RhException("That link is not https, so Caboose will not open it.")
            MagicLink.Verdict.Open -> link
            MagicLink.Verdict.Ask -> if (auto || ask(MagicLink.hostOf(link))) link else throw RhException(app.caboose.agent.Answer.No.told)
        }
    }
}
