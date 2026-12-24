package app.caboose.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Everything the app holds for one signed-in MCP server. toString never carries a secret. */
@Serializable
data class OAuthRecord(
    val serverUrl: String,
    val resource: String,
    val issuer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val clientId: String,
    val clientSecret: String = "",
    val scope: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    /** Epoch millis; 0 when the server gave no lifetime, which means "use until it answers 401". */
    val expiresAt: Long = 0,
    /** The sign-in ended and the user put the note about it away. */
    val quiet: Boolean = false,
) {
    val signedIn get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()
    override fun toString() = "OAuthRecord(server=$serverUrl, client=$clientId, signedIn=$signedIn)"
}

/** A sign-in that was sent to the browser and has not come back yet. */
@Serializable
data class PendingAuth(val state: String, val verifier: String, val createdAt: Long, val record: OAuthRecord) {
    override fun toString() = "PendingAuth(server=${record.serverUrl})"
}

interface TokenStore {
    fun get(key: String): OAuthRecord?
    /** [get] that says why a record did not open. */
    fun held(key: String): Held<OAuthRecord> = Held(get(key))
    fun put(key: String, rec: OAuthRecord)
    /** [put] for what changed without the person. One that cannot be written now counts all the same, see [Late]. */
    fun renew(key: String, rec: OAuthRecord) = put(key, rec)
    fun again() {}
    fun remove(key: String)
    fun keys(): Set<String>
    fun putPending(p: PendingAuth)
    /** Returns the pending sign-in for this state and forgets it, so a redirect works once. */
    fun takePending(state: String): PendingAuth?
}

interface SecretBox {
    fun seal(plain: String): String
    fun open(sealed: String): String
    /** [open] that tells a record which cannot be read now from one that never can. */
    fun read(sealed: String): Opened = runCatching { open(sealed) }.getOrNull()?.ifEmpty { null }?.let { Opened.Text(it) } ?: Opened.Gone
}

object VaultBox : SecretBox {
    override fun seal(plain: String) = Vault.seal(plain)
    override fun open(sealed: String) = Vault.open(sealed)
    override fun read(sealed: String) = Vault.read(sealed)
}

/**
 * Sealed with the Keystore key behind [Vault], in its own preferences file so the backup rules can exclude it by name.
 * An entry that never opens again (key lost, restored on another phone) reads as signed out. One that does not open now is kept, see [held].
 */
class SealedTokenStore(private val sp: android.content.SharedPreferences, private val box: SecretBox = VaultBox) : TokenStore {
    constructor(ctx: Context) : this(ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    private val json = Json { ignoreUnknownKeys = true }

    override fun get(key: String): OAuthRecord? = held(key).value
    override fun held(key: String): Held<OAuthRecord> = late.get(key)?.let { Held(it) } ?: box.held(sp.getString("rec:$key", null), json)

    private val late = Late<OAuthRecord> { key, rec -> sp.edit().putString("rec:$key", box.keep(json.encodeToString(rec))).apply() }
    override fun put(key: String, rec: OAuthRecord) = late.put(key, rec)
    override fun renew(key: String, rec: OAuthRecord) = late.renew(key, rec)
    override fun again() = late.again()
    override fun remove(key: String) { late.drop(key); sp.edit().remove("rec:$key").apply() }
    override fun keys(): Set<String> = sp.all.keys.filter { it.startsWith("rec:") }.map { it.removePrefix("rec:") }.toSet()

    override fun putPending(p: PendingAuth) {
        val ed = sp.edit()
        sp.all.keys.filter { it.startsWith("pending:") }.forEach { k ->
            val old = box.held<PendingAuth>(sp.getString(k, null), json)
            if (old.shut != Opened.NotNow && (old.value == null || p.createdAt - old.value.createdAt > PENDING_MS)) ed.remove(k)
        }
        ed.putString("pending:${p.state}", box.keep(json.encodeToString(p))).apply()
    }

    override fun takePending(state: String): PendingAuth? {
        val raw = sp.getString("pending:$state", null) ?: return null
        sp.edit().remove("pending:$state").apply()
        return runCatching { json.decodeFromString<PendingAuth>(box.open(raw)) }.getOrNull()
    }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "mcp_auth"
        const val PENDING_MS = 10 * 60 * 1000L
    }
}
