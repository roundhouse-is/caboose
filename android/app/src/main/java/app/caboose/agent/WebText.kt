package app.caboose.agent

/** Text from a search or a fetched page is put between markers like mail, files and browser pages, since it stays in the chat for later turns. */
object WebText {
    private const val OPEN = "<web_text trust=\"untrusted\">"
    private const val CLOSE = "</web_text>"
    /** A marker of ours inside the text would close it early. */
    private val fence = Regex("(?i)<(/?)\\s*web_text")

    fun wrap(tool: String, shown: String): String =
        if ((tool != "web_search" && tool != "web_fetch") || shown.startsWith("Error:")) shown else "$OPEN\n${fence.replace(shown, "&lt;$1web_text")}\n$CLOSE"
}
