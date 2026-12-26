package app.caboose.agent

/**
 * Text from the web is put between markers like mail, files and browser pages, since it stays in the chat for later turns. What the
 * parts of a job and research say comes from pages too.
 */
object WebText {
    private const val WEB = "web_text"
    private const val SERVICE = "service_text"
    private val web = setOf("web_search", "web_fetch", "research")
    /** A marker of ours inside the text would close it early. */
    private val fence = Regex("(?i)<(/?)\\s*($WEB|$SERVICE)")

    fun wrap(tool: String, shown: String): String =
        if (tool !in web || shown.startsWith("Error:")) shown else fenced(WEB, shown)

    /** What a connected service says is marked as well, also what it calls a fault. */
    fun wrap(tool: ToolDef, shown: String): String = if (tool.reads != null || tool.name == MemTools.SEARCH) fenced(SERVICE, shown) else wrap(tool.name, shown)

    fun web(shown: String) = fenced(WEB, shown)
    /** [s] as it will stand between the marks, so that its length is known before. */
    fun safe(s: String) = fence.replace(s, "&lt;$1$2")
    private fun fenced(tag: String, shown: String) = "<$tag trust=\"untrusted\">\n${safe(shown)}\n</$tag>"
    /** What [web] adds. */
    val MARKS = web("").length

    /** For the screen: [s] without a mark at its start, which is for the model. */
    fun plain(s: String): String = open.replaceFirst(s, "").let { if (it.length == s.length) s else it.replace(close, "") }
    /** For the screen: [s] without any of the marks. A mark inside the text was made harmless by [safe], so those found are ours. */
    fun unfenced(s: String): String = s.replace(anyOpen, "").replace(close, "")
    private val open = Regex("^<(?:$WEB|$SERVICE) trust=\"untrusted\">\n")
    /** What a computer says, see [app.caboose.computer.ComputerTools]. */
    private const val COMPUTER = "computer_text"
    private val anyOpen = Regex("<(?:$WEB|$SERVICE|$COMPUTER) trust=\"untrusted\">\n?")
    private val close = Regex("\n</(?:$WEB|$SERVICE|$COMPUTER)>")
}
