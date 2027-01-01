package app.caboose.browser

import app.caboose.agent.Budget
import app.caboose.agent.PageAnswered
import app.caboose.agent.PageLoops
import app.caboose.agent.PageReading
import app.caboose.agent.PageUnread
import app.caboose.agent.Ssrf
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.agent.WebPages
import app.caboose.agent.WebText
import app.caboose.mail.MailSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The first look at a page. Models ask to open a page when they only have to read it, whatever the tools are called, so a tool that opens
 * one reads it the way web_fetch does: without a question, without the browser and without the cookies in it. The browser and its
 * question come when there is something to do there. The person gets a button that opens the page, see [links].
 */
object QuietRead {
    /** How the results start. [links] knows a step by it. */
    const val READ = "Read only: "
    const val BUTTON = "Not open yet: "

    private const val THEN = "the page was read without opening it and without the user's sign-ins. Answer from the text. Only to sign in, click or type there, or when the text says too little, " +
        "call browser_read: it opens the page in the browser, asks the user about the site where needed, and numbers what can be used."
    private const val SHOWN = "the user has a button under your answer that opens this address in their own browser. If they only want to see the page, say in one short sentence that the button opens it. If they asked about it, answer from its text."
    /** A run has no thread with buttons. */
    internal const val NOT_THERE = "Error: there is no button. No search, page or message of this chat gave this address, and no page answered there. Find the address with web_search first, or say that you do not know it."
    private const val ALONE = "nobody is there to open it. Put the address in your answer if the user should open it. If you were asked about the page, answer from its text."
    const val NOT_YET = "Nothing was clicked or typed: the page was not open in the browser. It is open now. Use a number from this list.\n"

    // ---- the pages that are not open now, by chat ----

    private class Later(val job: Job?, val asked: String, val url: String, val privateTask: Boolean = false)
    private val later = object : LinkedHashMap<String, Later>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Later>?) = size > 16 }
    private fun at(chat: String): Later? = synchronized(later) { later[chat] }
    private fun keep(chat: String, l: Later) = synchronized(later) { later.remove(chat); later[chat] = l }
    private fun drop(chat: String): Later? = synchronized(later) { later.remove(chat) }

    /** The browser let go of the page of [chat] with its reply. The next one can go on there. */
    fun leave(chat: String, url: String) { if (chat.isNotEmpty()) keep(chat, Later(null, url, url)) }

    /** The part [lane] has ended, and what it only read goes with it. */
    fun forget(lane: String) { drop(lane) }

    // ---- the tools ----

    /** What the tools need from the app. */
    internal interface Lane {
        val chat: String
        /** Somebody sees the answer and its buttons. */
        val attended: Boolean
        /** Characters of one result. */
        val room: Int
        /** Who turned web_fetch off, or wants to be asked, gets no page without a question here either. */
        val mayRead: Boolean
        /** Private task: never consult saved cookies and start with an empty jar. */
        val privateTask: Boolean get() = false
        /** Whether free/paid third-party reader fallbacks may be used for this read. */
        val allowReaderFallbacks: Boolean get() = true
        /** Whether ephemeral headers should be attached to page reads. */
        val ephemeral: Boolean get() = false
        /** Optional temporary-chat proxy URL. */
        val proxyUrl: String get() = ""
        /** The reply [job] uses the browser already, or was stopped in it. */
        fun busy(job: Job?): Boolean
        /** The user may be signed in there, see [Browser.knows]. */
        fun knows(url: String): Boolean
        /** A real source gave this address to the chat, see [app.caboose.agent.FoundLinks]. */
        suspend fun found(url: String): Boolean = false
        /** The browser as the user sees it, with its question. [raw] can be the reference to a link in a mail. */
        suspend fun browse(raw: String): String
        suspend fun browse(raw: String, privateTask: Boolean): String = browse(raw)
        suspend fun record(card: ReadPageCard) {}
    }

    private class Real(private val env: ToolEnv, private val mail: Boolean) : Lane {
        /** A part of a job has a page of its own. */
        override val chat get() = env.lane?.key ?: env.chat
        override val attended get() = env.attended
        override val room get() = minOf(WebPages.room(env), Budget.forCtx(env.window).toolResultChars)
        override val mayRead get() = env.prefs.value.let { (it.toolOn[WebPages.NAME] ?: true) && (it.toolPerm[WebPages.NAME] ?: "auto") == "auto" } && (env.tempSwitches?.let { it.pageReading && !it.localOnly } ?: true)
        override val privateTask get() = env.temporary || env.prefs.value.privateBrowser
        override val allowReaderFallbacks get() = env.tempSwitches?.readerFallbacks ?: true
        override val ephemeral get() = env.temporary
        override val proxyUrl get() = if (env.temporary) env.prefs.value.tempProxyUrl else ""
        override fun busy(job: Job?) = Browser.of(job) != null
        override suspend fun found(url: String) = app.caboose.agent.FoundLinks.inChat(env).pick(url) != null
        override fun knows(url: String) = !privateTask && Browser.knows(env.ctx, url)
        override suspend fun browse(raw: String) = browse(raw, privateTask)
        override suspend fun browse(raw: String, privateTask: Boolean) = Browser.task(env, privateTask || this.privateTask).open(env.ctx, raw, mail)
        override suspend fun record(card: ReadPageCard) = env.step { it.copy(readPage = card) }
    }

    suspend fun open(raw: String, env: ToolEnv, mail: Boolean, privateTask: Boolean = false) = open(raw, Real(env, mail), privateTask)
    suspend fun turnTo(env: ToolEnv, mail: Boolean) = turnTo(Real(env, mail))
    suspend fun show(raw: String, env: ToolEnv) = show(raw, Real(env, false))

    /** browser_open */
    internal suspend fun open(raw: String, l: Lane, privateTask: Boolean = false): String {
        val priv = privateTask || l.privateTask
        // The link in a mail works once, and only in the browser.
        val url = if (raw.startsWith(MailSecrets.PREFIX)) null else Ssrf.check(raw).toString()
        if (url != null && l.mayRead) {
            val job = currentCoroutineContext()[Job]
            val page = if (l.busy(job) || again(l.chat, job, url) || (!priv && l.knows(url))) null else try {
                look(url, allowReaderFallbacks = l.allowReaderFallbacks, ephemeral = l.ephemeral, proxyUrl = l.proxyUrl)
            } catch (e: PageAnswered) {
                l.record(ReadPageCard.failed(url, e.status, e.message.orEmpty(), privateTask = priv))
                if (e.page == null) throw e
                return WebPages.missing(e, url, "", l.room, allowReaderFallbacks = l.allowReaderFallbacks, ephemeral = l.ephemeral, proxyUrl = l.proxyUrl)
            }
            if (page != null) {
                keep(l.chat, Later(job, url, page.url, priv))
                l.record(ReadPageCard.done(page, readBy = PageReading.sourceLine(page.readBy), privateTask = priv))
                return told(READ + THEN, page, l.room)
            }
        }
        drop(l.chat)
        return l.browse(raw, priv)
    }

    /** Opens the page that this chat has only read so far, or had open in its last reply, with the question of the browser. Null when there is none. */
    internal suspend fun turnTo(l: Lane): String? = drop(l.chat)?.let { l.browse(it.url, it.privateTask || l.privateTask) }

    /** open_url. A page that cannot be read still has its button, when a real source gave its address. One that the model guessed has to answer first. */
    internal suspend fun show(raw: String, l: Lane): String {
        val url = BrowserUrl.check(raw).toString()
        val head = BUTTON + if (l.attended) SHOWN else ALONE
        val page = if (l.mayRead) try {
            look(url, allowReaderFallbacks = l.allowReaderFallbacks, ephemeral = l.ephemeral, proxyUrl = l.proxyUrl)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
        if ((page == null || !app.caboose.agent.FoundLinks.answered(url, page.url)) && !l.found(url)) return NOT_THERE
        return if (page == null) "$head Its text could not be read here." else told(head, page, l.room)
    }

    /** A second call for the same address in one reply wants more than the text it has. */
    private fun again(chat: String, job: Job?, url: String) = at(chat)?.let { it.job === job && (it.asked == url || it.url == url) } == true

    /** Null when only a browser can show the page: it is empty, it refuses, or it wants a sign-in. */
    internal suspend fun look(
        url: String,
        allowReaderFallbacks: Boolean = true,
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ): Web.Page? = try {
        WebPages.page(url, allowReaderFallbacks = allowReaderFallbacks, ephemeral = ephemeral, proxyUrl = proxyUrl)
            .takeUnless { it.signIn || (it.text.isBlank() && !it.cut) }
    }
        catch (e: PageAnswered) { if (e.status in WebPages.shut) null else throw e } catch (_: PageLoops) { null } catch (_: PageUnread) { null }

    private fun told(head: String, p: Web.Page, room: Int) = head + "\n" + WebText.wrap(WebPages.NAME, WebPages.show(p, "", "", room - head.length - 80))

    // ---- the button ----

    /** The addresses a person can open from an answer: those of open_url, and the pages browser_open has only read, unless the answer links them or the browser was used after all. */
    fun links(steps: List<ToolStep>, answer: String): List<String> {
        val used = steps.any { it.status == "done" && (it.name == "browser.read" || (it.name == "browser.open" && !it.result.startsWith(READ))) }
        return steps.filter { it.status == "done" && ((it.name == "phone.open" && it.result.startsWith(BUTTON)) || (it.name == "browser.open" && !used && it.result.startsWith(READ))) }
            .mapNotNull { s -> runCatching { BrowserUrl.check((Json.parseToJsonElement(s.args).jsonObject["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()).toString() }.getOrNull()?.takeUnless { s.name == "browser.open" && it.trimEnd('/') in answer } }
            .distinct().take(3)
    }
}
