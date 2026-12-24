package app.caboose.data

import kotlinx.serialization.json.Json

/**
 * One secret in the preferences: the sealed text as it is on the disk, and what it says. One that did not open says nothing, has the reason in
 * [shut], and its text is written back as it is, so that a bad moment of the Keystore costs nobody a key.
 */
internal class Kept private constructor(val sealed: String, val plain: String, val shut: Opened?) {
    /** What to keep now that the settings say [now]. Blank removes the secret, unless [shut] says that it is blank only because it did not open. */
    fun next(now: String, shut: Opened?, box: SecretBox): Kept = when {
        now.isEmpty() -> if (shut == null) None else this
        now == plain -> this
        else -> Kept(box.seal(now), now, null)
    }
    fun again(box: SecretBox): Kept = if (shut == Opened.NotNow) open(sealed, box) else this

    companion object {
        val None = Kept("", "", null)
        fun open(sealed: String, box: SecretBox): Kept =
            if (sealed.isEmpty()) None else when (val o = runCatching { box.read(sealed) }.getOrDefault(Opened.NotNow)) {
                is Opened.Text -> Kept(sealed, o.plain, null)
                else -> Kept(sealed, "", o)
            }
    }
}

/**
 * The logins of all search services are one sealed text. While it does not open, a login that the person enters goes into a second one on the
 * next line, and the first stays. Once both open, the later line wins and the next change makes them one again.
 */
internal class KeptLogins private constructor(private val parts: List<Kept>) {
    val sealed: String = parts.joinToString("\n") { it.sealed }
    val shut: Opened? = parts.mapNotNull { it.shut }.let { l -> l.firstOrNull { it == Opened.NotNow } ?: l.firstOrNull() }
    val logins: Map<String, SearchLogin> = parts.map { SearchLogin.read(it.plain) }.reduceOrNull { old, new -> SearchLogin.over(old, new) }.orEmpty()

    fun next(now: Map<String, SearchLogin>, shut: Opened?, box: SecretBox): KeptLogins {
        if (now == logins && shut == this.shut) return this
        val wait = if (shut == null) emptyList() else parts.filter { it.shut == Opened.NotNow }
        return KeptLogins(wait + listOf(Kept.None.next(SearchLogin.write(now), null, box)).filter { it.sealed.isNotEmpty() })
    }
    fun again(box: SecretBox): KeptLogins = if (shut == Opened.NotNow) KeptLogins(parts.map { it.again(box) }) else this

    companion object { fun open(sealed: String, box: SecretBox) = KeptLogins(sealed.split("\n").filter { it.isNotEmpty() }.map { Kept.open(it, box) }) }
}

/** What to say about a secret that did not open, null when it did. [what]: "passphrase". [then]: what the person can do once it never opens again. */
fun Opened?.words(what: String, then: String): String? = when (this) {
    Opened.NotNow -> "This phone cannot open the saved $what right now. Nothing is lost, and Caboose tries again by itself."
    Opened.Gone -> "This phone can no longer open the saved $what. $then"
    else -> null
}

fun Settings.passWords(): String? = passShut.words("passphrase", "Set a new one. Older backups still open with the old one.")
fun Settings.memWords(): String? = memShut.words("key for Nowledge Mem", "Paste it again.")
fun Settings.searchWords(): String? = searchShut.words("keys for web search", "Enter them again.")

/** A request that was not sent, because its key or sign-in is there and does not open now. The message says so. */
class KeyShut(message: String) : app.caboose.net.RhException(message)

/** A sealed record: what is in it, or why it did not open. Both null: there is none. */
class Held<out T>(val value: T?, val shut: Opened? = null)
inline fun <reified T> SecretBox.held(sealed: String?, json: Json): Held<T> = when (val o = sealed?.let { runCatching { read(it) }.getOrDefault(Opened.NotNow) }) {
    null -> Held(null)
    is Opened.Text -> runCatching { Held(json.decodeFromString<T>(o.plain)) }.getOrDefault(Held(null, Opened.Gone))
    else -> Held(null, o)
}
