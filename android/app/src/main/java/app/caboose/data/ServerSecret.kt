package app.caboose.data

/**
 * The key column of an MCP server row. A key is stored sealed under a marker, so a row written before sealing, which is plain, still
 * reads. [read] tells one that cannot be opened now from one that never can (restored on another phone).
 */
class ServerSecret(private val box: SecretBox = VaultBox) {
    fun seal(key: String): String = if (key.isBlank() || key.startsWith(MARK)) key else MARK + box.keep(key)
    fun open(stored: String): String = (read(stored) as? Opened.Text)?.plain.orEmpty()
    fun read(stored: String): Opened = if (stored.startsWith(MARK)) runCatching { box.read(stored.removePrefix(MARK)) }.getOrDefault(Opened.NotNow) else Opened.Text(stored)
    /** The key for a request. A service must not be asked without one that is there and did not open: it would read as a sign-in that ended. */
    fun need(stored: String): String = when (val o = read(stored)) {
        is Opened.Text -> o.plain
        else -> throw KeyShut(o.words("key of this service", "Remove the service, then add it again with its key.").orEmpty())
    }

    companion object { private const val MARK = "sealed:" }
}
