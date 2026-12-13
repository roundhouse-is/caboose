package app.caboose.agent

/**
 * Text from the web is put between markers like mail, files and browser pages, since it stays in the chat for later turns. What helpers
 * and research say comes from pages too.
 */
object WebText {
    private const val WEB = "web_text"
    private const val SERVICE = "service_text"
    private val web = setOf("web_search", "web_fetch", "delegate", "research")
    /** A marker of ours inside the text would close it early. */
    private val fence = Regex("(?i)<(/?)\\s*($WEB|$SERVICE)")

    fun wrap(tool: String, shown: String): String =
        if (tool !in web || shown.startsWith("Error:")) shown else fenced(WEB, shown)

    /** For a helper, which has no words about each tool in front of it: what a connected service says is marked as well. */
    fun wrap(tool: ToolDef, shown: String): String = if (tool.group == "Built in") wrap(tool.name, shown) else fenced(SERVICE, shown)

    private fun fenced(tag: String, shown: String) = "<$tag trust=\"untrusted\">\n${fence.replace(shown, "&lt;$1$2")}\n</$tag>"
}
