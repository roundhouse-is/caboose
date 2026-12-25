package app.caboose.ui

import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import app.caboose.data.Memory
import app.caboose.data.Message
import kotlinx.serialization.json.Json

/** What the side panel shows about a chat, read from the stored messages. Pure, so it is tested without a device. */
object PanelLogic {
    const val STEPS = "Steps"
    const val MEMORY = "About me"
    const val FILES = "Files"
    val tabs = listOf(STEPS, MEMORY, FILES)

    private val json = Json { ignoreUnknownKeys = true }

    /** The tool calls of one reply. [id] is the message id, 0 for the reply still being written. */
    data class Turn(val id: Long, val steps: List<ToolStep>)

    fun turns(messages: List<Message>, live: List<ToolStep> = emptyList()): List<Turn> =
        messages.mapNotNull { m -> m.toolJson?.let { decode(it) }?.takeIf { it.isNotEmpty() }?.let { Turn(m.id, it) } } +
            if (live.isEmpty()) emptyList() else listOf(Turn(0, live))

    private fun decode(j: String) = runCatching { json.decodeFromString<List<ToolStep>>(j) }.getOrNull().orEmpty().filter { it.name.isNotEmpty() }

    /** Some servers number their calls from zero in every reply, so the id alone does not name a step. */
    fun key(s: ToolStep) = s.id + ":" + s.name + ":" + s.args.hashCode()

    /** The turn that holds the picked step, or the newest one. Two turns with the same call resolve to the newer. */
    fun turnOf(turns: List<Turn>, key: String): Int =
        turns.indexOfLast { t -> t.steps.any { key(it) == key } }.takeIf { key.isNotEmpty() && it >= 0 } ?: turns.lastIndex

    /** [written]: facts saved in this chat, with the memory behind each or null when it was forgotten since. [used]: local memories it was given or looked up. [remote]: lines Nowledge Mem returned. */
    data class MemoryUse(val written: List<Pair<String, Memory?>>, val used: List<Memory>, val remote: List<String>) {
        val isEmpty get() = written.isEmpty() && used.isEmpty() && remote.isEmpty()
    }

    fun memoryUse(messages: List<Message>, live: List<ToolStep>, memories: List<Memory>, sys: String): MemoryUse {
        val written = messages.filter { it.kind == "memory" }.map { it.content }.distinct().map { t -> t to memories.firstOrNull { it.text == t } }
        val steps = turns(messages, live).flatMap { it.steps }.filter { it.status == "done" }
        fun lines(tool: String) = steps.filter { it.name == tool }.flatMap { it.result.lines() }.filter { it.startsWith("- ") }.map { it.drop(2).trim() }.distinct()
        val found = lines(LOCAL_SEARCH).toSet()
        val given = sys.lines().filter { it.startsWith("- ") }.map { it.drop(2).trim() }.toSet()
        val mine = written.mapNotNull { it.second?.id }.toSet()
        val used = memories.filter { it.id !in mine && (it.text in found || it.text.take(PROMPT_CAP).trim() in given) }
        return MemoryUse(written, used, lines(MEM_SEARCH))
    }

    /** A file of this chat. [path] is null for a text file, whose words travel inside the message; [doc] names them on the phone. */
    data class ChatFile(val key: String, val name: String, val kind: String, val path: String?, val text: String = "", val from: String, val doc: String = "", /** All that the message holds of it, by which a private one is known when it is not on the phone. */ val said: String = "")

    fun files(messages: List<Message>): List<ChatFile> = messages.flatMap { m ->
        val from = if (m.role == "user") "You" else "Caboose"
        val media = m.mediaPath?.takeIf { it.startsWith("/") }
        buildList {
            if (m.kind == "image") (listOfNotNull(media) + Tiles.paths(m.tiles)).forEachIndexed { i, path ->
                add(ChatFile("m${m.id}.$i", m.content.lineSequence().first().take(60).ifBlank { "Photo" }, "Image", path, from = from))
            }
            if (m.kind == "audio" && media != null) add(ChatFile("m${m.id}", m.content.lineSequence().first().take(60).ifBlank { "Clip" }, "Audio", media, from = "Caboose"))
            val refs = app.caboose.docs.DocMessage.refs(m.content); val bodies = app.caboose.docs.DocMessage.bodies(m.content)
            docs(m.content).forEachIndexed { i, (name, body) -> val id = refs.getOrNull(i)?.id.orEmpty(); add(ChatFile("d${m.id}.$i", name, "Text", null, body, from, id, bodies[id].orEmpty())) }
        }
    }.reversed()

    private val doc = Regex("""\[attached: ([^\]\n]*)]\n```\n(.*?)\n```(?=\n\n\[attached: |$)""", RegexOption.DOT_MATCHES_ALL)

    /** The attached text files of a message, as [withDocs] wrote them. */
    fun docs(content: String): List<Pair<String, String>> = app.caboose.docs.DocMessage.sent(content).ifEmpty { older(content) }
    private fun older(content: String) =
        doc.findAll(content).map { it.groupValues[1].substringBefore(", cut") to it.groupValues[2] }.toList()

    private const val LOCAL_SEARCH = "memory.search"
    private const val MEM_SEARCH = "Nowledge Mem/search"
    /** The frozen prompt cuts each memory to this length. */
    private const val PROMPT_CAP = 200
}

/** Where the panel goes and whether it is open. */
object PanelRules {
    fun widthDp(c: SizeClass) = if (c == SizeClass.Expanded) 352 else 320

    /** Beside the thread only when the thread keeps a readable width, otherwise over it as a sheet. At Medium that is 720 dp. */
    fun docks(win: Win): Boolean {
        if (win.size == SizeClass.Compact) return false
        val thread = win.widthDp - Adaptive.navDp(win.size) - widthDp(win.size)
        return thread >= Adaptive.DETAIL_MIN_DP * (if (win.bigFont) 3 else 2) / 2
    }

    /** [chosen] is what the user last did with a docked panel, null until then. A short window starts closed: it has little room to read in. */
    fun shown(win: Win, chosen: Boolean?, hasMessages: Boolean): Boolean = docks(win) && (chosen ?: (hasMessages && !win.short))
}
