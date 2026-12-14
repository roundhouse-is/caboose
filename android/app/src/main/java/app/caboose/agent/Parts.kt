package app.caboose.agent

import app.caboose.mail.MailTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.util.concurrent.ConcurrentHashMap

/**
 * One part of a job, as the person sees it. [name] is the model's. [line] is written by the app, so that text from a page cannot pose
 * as the app: what it does now, what it read, or why it failed. [said] is what it told the chat.
 */
@Serializable
data class Part(
    val name: String, val state: String = WAITING, val line: String = "", val said: String = "",
    /** For [Parts.stop] while the part runs. Never saved. */
    @Transient val key: String = "",
) {
    val ended get() = state != WAITING && state != WORKING

    companion object {
        const val WAITING = "waiting"
        const val WORKING = "working"
        const val DONE = "done"
        const val FAILED = "failed"
        const val STOPPED = "stopped"
    }
}

/** The words of the list. The screen, the notice and Live say the same. */
object PartWords {
    private fun List<Part>.of(state: String) = count { it.state == state }
    /** Whether the step still goes on. When it was cut off, a part that had not ended never will. */
    private fun open(s: ToolStep) = s.status == "running"

    fun title(s: ToolStep) = "${s.parts.size} parts"

    /** Beside the title of the list. */
    fun count(s: ToolStep): String {
        val p = s.parts; val rest = listOf(Part.FAILED to "failed", Part.STOPPED to "stopped").mapNotNull { (st, word) -> p.of(st).takeIf { it > 0 }?.let { "$it $word" } }
        val done = if (open(s)) "${p.of(Part.DONE)} of ${p.size} done" else "${p.of(Part.DONE)} done"
        return (listOf(done) + rest).joinToString(", ")
    }

    /** The one line that is left of the list. */
    fun folded(s: ToolStep): String {
        val p = s.parts
        if (p.all { it.state == Part.DONE }) return "${p.size} parts done"
        val cut = p.count { !it.ended } + p.of(Part.STOPPED)
        return listOfNotNull("${p.size} parts", p.of(Part.FAILED).takeIf { it > 0 }?.let { "$it failed" }, cut.takeIf { it > 0 }?.let { "$it stopped" }).joinToString(", ")
    }

    fun line(p: Part, open: Boolean): String = when (p.state) {
        Part.WAITING -> if (open) "Waiting" else "Stopped"
        Part.WORKING -> if (open) p.line.ifBlank { "Thinking" } else "Stopped"
        Part.DONE -> if (p.line.isBlank()) "Done" else "Done. ${p.line}"
        Part.FAILED -> if (p.line.isBlank()) "Failed" else "Failed. ${p.line}"
        else -> "Stopped by you"
    }

    /** For the notice and for Live: "1 of 3 parts done". Null when no list is at work. It has no name in it, which can be private. */
    fun quiet(steps: List<ToolStep>): String? = steps.lastOrNull { open(it) && it.parts.isNotEmpty() }?.parts?.let { p -> "${p.of(Part.DONE)} of ${p.size} parts done" }

    /** What a screen reader hears when [now] follows [was]: the start once, then each part that ends. */
    fun heard(was: List<Part>, now: List<Part>): String =
        if (was.isEmpty()) "Working on ${now.size} parts" else now.filterIndexed { i, p -> p.ended && was.getOrNull(i)?.ended != true }.joinToString(". ") { "${it.name}: ${line(it, true)}" }
}

/** A task as the model writes it: a short name, a colon, and what the part has to know. */
object PartTask {
    const val NAME = 40
    private val colon = Regex("[:：]")

    /** The names of one list. A word that several parts begin with, such as "City:", says nothing, so these show how they go on. */
    fun names(tasks: List<String>): List<String> = tasks.map(::name).let { l -> l.mapIndexed { i, n -> if (l.count { it == n } > 1) start(tasks[i]) else n } }

    fun name(task: String): String {
        val one = flat(task)
        val head = colon.find(one)?.let { one.substring(0, it.range.first).trim() }.orEmpty()
        return if (head.isNotEmpty() && head.length <= NAME) head else start(task)
    }

    private fun flat(task: String) = task.trim().replace(Regex("\\s+"), " ")
    private fun start(task: String): String {
        val one = flat(task)
        if (one.length <= NAME) return one
        return one.take(NAME).let { if (' ' in it) it.substringBeforeLast(' ') else it }.trimEnd(',', '.', ';', ':') + "…"
    }
}

/** The list of one job. Parts run side by side, so every change goes through here, and [show] sees them in order. */
class PartBoard(names: List<String>, private val show: suspend (List<Part>) -> Unit) {
    private val run = java.lang.Long.toString(System.nanoTime(), 36)
    private val lock = Mutex()
    @Volatile var parts: List<Part> = names.mapIndexed { i, n -> Part(n, key = "$run-$i") }; private set

    suspend fun start() = lock.withLock { show(parts) }
    /** What has ended stays as it ended. */
    suspend fun set(i: Int, change: (Part) -> Part) = lock.withLock {
        if (!parts[i].ended) { parts = parts.mapIndexed { n, p -> if (n == i) change(p) else p }; show(parts) }
    }
}

/** The parts that can be stopped now. */
object Parts {
    private val running = ConcurrentHashMap<String, Job>()

    /** The person stops one part. The others and the answer go on. */
    fun stop(key: String) { running[key]?.cancel(CancellationException("The user stopped this part.")) }

    /** Runs [block] until it ends, or until [stop]: then null. When the answer itself is stopped, this is cancelled like any other work. */
    suspend fun <R : Any> stoppable(key: String, block: suspend CoroutineScope.() -> R): R? = coroutineScope {
        val work = async(block = block)
        running[key] = work
        try { work.await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null } finally { running.remove(key) }
    }
}

/**
 * What a part may call. It reads and never changes anything. Every tool of the app stands in one of the two sets, and a test fails for
 * one that does not. A tool of a connected service comes along when that service marks it as reading only.
 */
object PartTools {
    val open = listOf("web_search", "web_fetch", "memory_search", MemTools.SEARCH, "calendar_read", PastChats.NAME, "email_search", "email_read", "skill", "code_run")
    /** They act, spend, ask, need the screen, or say something that is not kept: where the person is, or a code. */
    val closed = setOf("memory_save", MemTools.SAVE, "image_generate", ClipTool.NAME, "device_info", "calendar_add", "reminder_add", "alarm_set", "timer_set", "message_draft", "open_url", "location_read", "trip_follow", "maps_open",
        "document_read", "document_write", "bill_read", "delegate", "research", "ui_show", "screen", "email_verification_code", "email_draft", "email_send", "email_watch", "folder") + app.caboose.browser.BrowserTools.names

    /**
     * From [offered], which is what the turn itself was offered: a scheduled run has only the tools its draft showed, and its parts get
     * no other. Only what is allowed without a question is there, as [perm] and [on] say. The skill tool is the one that cannot draft.
     * Tools of services are those that the chat [carries], because there can be hundreds.
     */
    fun of(offered: List<ToolDef>, perm: (ToolDef) -> String, on: (ToolDef) -> Boolean, carries: Set<String> = emptySet()): List<ToolDef> {
        val free = offered.filter { perm(it) == "auto" && on(it) }
        return open.mapNotNull { n -> free.firstOrNull { it.name == n && it.reads == null } }.map { if (it.name == "skill") app.caboose.skills.SkillRuntime.helperDef else it } +
            free.filter { it.reads == true && it.name in carries }
    }
}

/** What a part has read, for its line on the screen. Only the app's own words, the host of an address and the name of a service. */
class PartReads {
    private var pages = 0; private var mails = 0; private var searched = false; private var refused = false
    private val places = LinkedHashSet<String>()

    fun now(d: ToolDef, host: String?): String = when {
        d.reads != null -> "Reading from ${d.group}"
        d.name == "web_search" -> "Searching the web"
        d.name == "web_fetch" -> "Reading ${host ?: "a web page"}"
        d.name == "calendar_read" -> "Reading your calendar"
        d.name == PastChats.NAME -> "Looking in past chats"
        d.name == "memory_search" || d.name == MemTools.SEARCH -> "Searching memory"
        d.name in MailTools.names -> "Reading your mail"
        d.name == "code_run" -> "Running code"
        else -> "Reading a skill"
    }

    /** [d] answered [out]. */
    fun did(d: ToolDef, out: String = "") {
        when {
            d.reads != null -> places += d.group
            d.name == "web_search" -> if (out.startsWith(SearchRefused.SAYS)) refused = true else searched = true
            d.name == "web_fetch" -> pages++
            d.name == "calendar_read" -> places += "your calendar"
            d.name == PastChats.NAME -> places += "past chats"
            d.name == "memory_search" || d.name == MemTools.SEARCH -> places += "memory"
            d.name == "email_read" -> mails++
            d.name == "email_search" -> places += "your mail"
        }
    }

    fun line(): String {
        fun n(c: Int, word: String) = if (c == 0) null else if (c == 1) "1 $word" else "$c ${word}s"
        val l = listOfNotNull(n(pages, "page"), n(mails, "mail")) + places.filter { it != "your mail" || mails == 0 }
        return when { l.isNotEmpty() -> "Read " + if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " and " + l.last(); searched -> "Searched the web"; refused -> "The web search did not work"; else -> "" }
    }
}
