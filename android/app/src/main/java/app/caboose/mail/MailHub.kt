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
import kotlinx.coroutines.withContext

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
            listHeader = p.headers.containsKey("list-id") || p.headers.containsKey("list-unsubscribe"),
        )
        return Full(h, p.header("to"), p)
    }
}

/** A live IMAP and SMTP backend for one account. Each call opens a session and closes it: nothing relies on a long connection. */
class ImapBackend(address: String, private val account: () -> MailAccount) : MailBackend {
    constructor(a: MailAccount) : this(a.address, { a })

    override val own = address.lowercase()

    /** For an OAuth account this refreshes the access token when it is about to end. */
    private fun open() = ImapClient.open(account())

    private fun folderName(c: ImapClient, folder: String) = if (folder == "all") c.special("\\All", "INBOX") else "INBOX"

    override fun list(folder: String, criteria: String, limit: Int): List<Full> = open().use { c ->
        c.examine(folderName(c, folder))
        val uids = c.search(criteria).takeLast(limit)
        c.fetch(uids, "", "<0.$PARTIAL>").map { MailParse.full(it) }.sortedByDescending { it.header.uid }
    }

    override fun get(folder: String, uid: Long): Full? = open().use { c ->
        c.examine(folderName(c, folder))
        c.fetch(listOf(uid), "", "<0.$FULL>").firstOrNull()?.let { MailParse.full(it) }
    }

    override fun saveDraft(raw: ByteArray) = open().use { c -> c.append(c.special("\\Drafts", "Drafts"), raw) }

    override fun send(to: List<String>, raw: ByteArray) {
        val a = account()
        val s = SmtpClient.open(a.smtpHost, a.smtpPort, a.smtpStarttls)
        try { s.send("localhost", a.username, a.secret, a.address, to, raw, a.kind == AccountKind.imap_oauth) } catch (e: Exception) { throw Faults.classify(e) } finally { s.close() }
    }

    override fun replies(messageId: String): List<Header> = open().use { c ->
        c.examine("INBOX")
        val uids = c.search(ImapSearch.replies(messageId)).takeLast(20)
        c.fetch(uids, "HEADER.FIELDS (FROM SUBJECT DATE MESSAGE-ID IN-REPLY-TO REFERENCES)").map { MailParse.full(it).header }
    }

    companion object { const val PARTIAL = 30_000; const val FULL = 400_000 }
}

/** The mail connection for the app: one core, the backend for the connected account, and the checks the UI and the worker share. */
object MailHub {
    @Volatile private var core: MailCore? = null

    fun get(ctx: Context): MailCore = core ?: synchronized(this) {
        core ?: MailCore(MailAuthStore(ctx.applicationContext), MailStore(ctx.applicationContext)).also { core = it }
    }

    fun backend(ctx: Context): MailBackend {
        val core = get(ctx)
        val a = core.account() ?: throw MailException(Fault.PasswordRefused, "Mail is not connected.")
        val tokens = tokens(ctx)
        return ImapBackend(a.address) { tokens.fresh() }
    }

    fun tokens(ctx: Context) = MailTokens(get(ctx))

    /** The tools join the tool block only while an account can work and the models allow it. Offline never removes them. */
    fun offered(ctx: Context): Boolean = get(ctx).account() != null && Caps.of(Catalog.models, Prefs.get(ctx).value).email

    /** Logs in and counts the inbox. Throws a classified [MailException] and writes no state. */
    suspend fun verify(acct: MailAccount): Int = withContext(Dispatchers.IO) {
        try { ImapClient.open(acct).use { it.examine("INBOX").exists } }
        catch (e: Exception) { throw Faults.classify(e) }
    }

    /** Checks the stored account and records the state. */
    suspend fun check(ctx: Context): Int {
        val core = get(ctx)
        core.auth.get() ?: throw MailException(Fault.PasswordRefused, "Mail is not connected.")
        core.setState(MailState.Checking, System.currentTimeMillis())
        return try {
            verify(withContext(Dispatchers.IO) { tokens(ctx).fresh() }).also { n -> core.store.update { it.copy(state = MailState.write(MailState.Connected), checkedAt = System.currentTimeMillis(), inbox = n, backoffMin = 0, nextAt = 0, faultNotified = "") } }
        } catch (e: MailException) { core.setState(MailState.of(e.fault), System.currentTimeMillis()); throw e }
    }

    fun ops(ctx: Context): MailOps {
        val c = get(ctx)
        return MailOps({ backend(ctx) }, c.store, openMailApp = { uri, done ->
            app.caboose.surfaces.PhoneStart.open(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse(uri)), "open the email draft", done)
        }, judge = { GatewayJudge(ctx) }, onCode = { CodeCards.shared.show(it) })
    }

    fun address(ctx: Context): String = get(ctx).auth.get()?.address.orEmpty()
}

/** Where a magic link from the mail may open: in the browser lane, over https, on the site it is already on. Any other host asks. */
object MailLinks {
    suspend fun resolve(ctx: Context, url: String): String {
        if (!url.startsWith(MailSecrets.PREFIX)) return url
        val link = try { MailSecrets.shared.take(url.removePrefix(MailSecrets.PREFIX)) } catch (e: MailSecretException) { throw RhException(e.message.orEmpty()) }
        return when (MagicLink.decide(link, app.caboose.browser.Browser.currentHost())) {
            MagicLink.Verdict.Refused -> throw RhException("That link is not https, so Caboose will not open it.")
            MagicLink.Verdict.Open -> link
            MagicLink.Verdict.Ask -> {
                val host = MagicLink.hostOf(link)
                val r = Approvals.ask(ctx, "Mail link", "A link in your mail goes to $host, which is not the site you are on. Open it?")
                if (r != app.caboose.agent.Answer.Yes) throw RhException(r.told)
                link
            }
        }
    }
}
