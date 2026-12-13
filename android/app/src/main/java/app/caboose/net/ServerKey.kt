package app.caboose.net

/**
 * A static key for an MCP server and the header it goes in. It is kept in the server row as one string: the bare key
 * for `Authorization: Bearer`, or `Name: key` for any other header. A bearer token has no space, so the two cannot be confused.
 */
data class ServerKey(val header: String, val value: String) {
    override fun toString() = "ServerKey(header=$header)"

    companion object {
        private val name = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        /** Headers the client sets itself, or that would change where or how the request is read. */
        private val reserved = setOf("accept", "content-type", "content-length", "transfer-encoding", "connection", "host", "mcp-session-id", "mcp-protocol-version")

        fun of(stored: String): ServerKey? {
            if (stored.isBlank()) return null
            val i = stored.indexOf(": ")
            return if (i > 0 && name.matches(stored.substring(0, i))) ServerKey(stored.substring(0, i), stored.substring(i + 2))
            else ServerKey("Authorization", "Bearer $stored")
        }

        /** What to store for the two fields of the add screen. */
        fun store(header: String, key: String): String = if (header.isBlank()) key.trim() else "${header.trim().removeSuffix(":")}: ${key.trim()}"

        /** Why the two fields cannot be used, or null. The line never repeats the key. */
        fun problem(header: String, key: String): String? {
            val h = header.trim().removeSuffix(":")
            return when {
                h.isNotEmpty() && !name.matches(h) -> "The name of the header has letters, digits and hyphens, and no spaces."
                h.lowercase() in reserved -> "Caboose sets that header itself. Use another name."
                h.isNotEmpty() && key.isBlank() -> "Enter the key for this header."
                key.trim().any { it.code !in 32..126 } -> "The key has a character that does not belong there. Copy it again."
                else -> null
            }
        }
    }
}
