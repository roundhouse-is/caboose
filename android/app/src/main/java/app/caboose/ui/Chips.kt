package app.caboose.ui

/**
 * The exact strings of an answer that a tap copies, and what a held one offers. The model marks them as inline code, see
 * docs/design/tap-to-copy.md. No Compose here, so all of it can be tested.
 */
internal object Chips {
    enum class Row(val label: String) { Copy("Copy"), Call("Call"), Map("Open in Maps"), Mail("Write an email"), Calendar("Add to calendar"), Search("Search the web"), Ask("Ask about this"), Select("Select text") }

    /** What the phone's own detector found the words of a chip to be. Only these get a row; the rest are named and searched. */
    enum class Kind(val key: String, val label: String, val row: Row?) {
        Phone("phone", "Phone number", Row.Call), Address("address", "Address", Row.Map), Email("email", "Email address", Row.Mail),
        Date("date", "Date", Row.Calendar), Flight("flight", "Flight number", null);
        companion object { fun of(key: String): Kind? = entries.firstOrNull { it.key == key } }
    }

    /** The words a tap copies. A link is never a chip, and blank marks are none. */
    fun of(line: String): List<String> = parseInline(line).mapNotNull { r -> r.text.trim().takeIf { r.code && r.url == null && it.isNotEmpty() } }

    /** [app]: an app on the phone can do the row of [kind]. [search]: the chat has a working web search. [ask]: a question can be asked here. */
    fun rows(kind: Kind?, app: Boolean, search: Boolean, ask: Boolean): List<Row> =
        listOfNotNull(Row.Copy, kind?.row?.takeIf { app }, Row.Search.takeIf { search }, Row.Ask.takeIf { ask }, Row.Select)

    /** Sent with a chip as the part, so the model knows it is the one of this chat. */
    const val SEARCH = "Search the web for this"

    fun copied(chip: String) = "Copied $chip"
    fun copy(chip: String) = "Copy $chip"
    fun more(chip: String) = "More for $chip"
}
