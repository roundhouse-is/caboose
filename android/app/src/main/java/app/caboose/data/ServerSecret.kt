package app.caboose.data

/**
 * The key column of an MCP server row. A key is stored sealed under a marker, so a row written before sealing, which is plain, still
 * reads. One that cannot be opened (restored on another phone) reads as no key.
 */
class ServerSecret(private val box: SecretBox = VaultBox) {
    fun seal(key: String): String = if (key.isBlank() || key.startsWith(MARK)) key else MARK + box.seal(key)
    fun open(stored: String): String = if (stored.startsWith(MARK)) box.open(stored.removePrefix(MARK)) else stored

    companion object { private const val MARK = "sealed:" }
}
