package app.caboose.mail

import android.content.Context
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.keep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The OAuth clients offered when an account is added: ids and no secret. Blank means the one built into the app. An account keeps its own copy. */
@Serializable
data class MailClients(val google: String = "", val microsoft: String = "", val tenant: String = "") {
    fun of(p: OAuthProvider) = if (p == OAuthProvider.Google) google else microsoft
    fun with(p: OAuthProvider, id: String) = if (p == OAuthProvider.Google) copy(google = id) else copy(microsoft = id)
}

/** Where each account keeps its records. The first account has the names of the version that held one mailbox, so an update moves nothing. */
internal object MailKeys {
    const val FIRST = "1"
    fun auth(id: String) = if (id == FIRST) "account" else "account.$id"
    fun state(id: String) = if (id == FIRST) "prefs" else "prefs.$id"

    /** The account a sealed record belongs to, or null for any other key. */
    fun id(key: String): String? = when {
        key == "account" -> FIRST
        key.startsWith("account.") -> key.removePrefix("account.").takeIf { it.toIntOrNull() != null }
        else -> null
    }
}

/**
 * The mail accounts on this phone, oldest first. The sealed records are the list: there is no second record of it that could disagree.
 * A number is never used twice, so a message id or a notification of a removed account cannot lead into another mailbox.
 */
class MailAccounts(private val auth: Kv, private val state: Kv, private val box: SecretBox = VaultBox, private val secrets: MailSecrets = MailSecrets.shared, private val clock: () -> Long = System::currentTimeMillis, private val connect: (MailAccount) -> ImapClient = { ImapClient.open(it) }, private val tell: (MailCore, MailException) -> Unit = { _, _ -> }) {
    constructor(ctx: Context, box: SecretBox = VaultBox, clock: () -> Long = System::currentTimeMillis, connect: (MailAccount) -> ImapClient = { ImapClient.open(it) }) :
        this(PrefsKv(ctx, MailAuthStore.FILE), PrefsKv(ctx, MailStore.FILE), box, clock = clock, connect = connect, tell = { c, f -> MailNotif.fault(ctx, f.message.orEmpty(), c.id) })

    private val json = Json { ignoreUnknownKeys = true }
    private val _flow = MutableStateFlow(auth.keys().mapNotNull { MailKeys.id(it) }.sortedBy { it.toInt() }.map { open(it) })
    /** Changes when an account is added or removed. What changes inside one is in the flow of its own store. */
    val flow: StateFlow<List<MailCore>> get() = _flow
    val all: List<MailCore> get() = _flow.value

    private val _clients = MutableStateFlow(state.get(CLIENTS)?.let { runCatching { json.decodeFromString<MailClients>(it) }.getOrNull() }
        ?: MailStore(state).value.let { MailClients(it.googleClientId, it.microsoftClientId, it.microsoftTenant) })
    val clients: StateFlow<MailClients> get() = _clients
    fun setClients(c: MailClients) { state.put(CLIENTS, json.encodeToString(c)); _clients.value = c }

    private fun open(id: String) = MailCore(MailAuthStore(auth, box, id), MailStore(state, id), secrets, id, clock, connect, tell)

    fun get(id: String): MailCore? = all.firstOrNull { it.id == id }
    /** The account of [address], however it is written. */
    fun find(address: String): MailCore? = Providers.key(address).let { k -> all.firstOrNull { c -> c.address.let { it.isNotEmpty() && Providers.key(it) == k } } }
    fun ready(): List<MailCore> = all.filter { it.ready() }
    /** The address to show beside something of account [id], or null while there is only one account and nothing to tell apart. */
    fun nameOf(id: String): String? = if (all.size < 2) null else get(id)?.address?.ifBlank { null }

    /**
     * Keeps a checked sign-in. With [target] it is a new password or token for that account, whose rules stay.
     * Without, it is a new account, or the one that already has this address.
     */
    @Synchronized fun save(a: MailAccount, target: String, now: Long, clients: MailClients = _clients.value): MailCore {
        val same = find(a.address)
        val core = if (target.isBlank()) same else {
            val t = get(target) ?: throw MailException(Fault.Other, "That mail account was removed.")
            if (same != null && same.id != t.id) throw MailException(Fault.Other, "That address is already added as another account.")
            if (t.address.isNotEmpty() && same == null) throw MailException(Fault.Other, "This sign-in is for another address.")
            t
        }
        if (core != null) { core.reauth(a, now); return core }
        val id = maxOf(state.get(NEXT)?.toIntOrNull() ?: 1, (all.maxOfOrNull { it.id.toInt() } ?: 0) + 1)
        state.put(NEXT, (id + 1).toString())
        val added = open(id.toString())
        added.connect(a, clients)
        _flow.value = all + added
        return added
    }

    /** Removes the credentials, rules, reminders and codes of one account. Nothing of another account, and nothing in the mailbox, is touched. */
    @Synchronized fun remove(id: String) {
        val core = get(id) ?: return
        _flow.value = all - core
        core.remove()
        MailPending(auth, box).drop(id)
        if (all.isNotEmpty()) return
        // With an account left these stay: forgetting an address found in mail would take away a question before a send.
        MailTaint.clear()
        state.remove(CLIENTS); _clients.value = MailClients()
    }

    fun pending() = MailPending(auth, box)

    companion object {
        private const val CLIENTS = "clients"
        private const val NEXT = "next"
    }
}

/** The sign-in in the browser right now, one at a time. Sealed, because it holds the PKCE verifier. */
class MailPending(private val kv: Kv, private val box: SecretBox) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun read() = kv.get(KEY)?.let { runCatching { json.decodeFromString<PendingSignIn>(box.open(it)) }.getOrNull() }

    fun put(p: PendingSignIn) { kv.put(KEY, box.keep(json.encodeToString(p))) }
    fun take(state: String): PendingSignIn? {
        val p = read() ?: return null
        if (!java.security.MessageDigest.isEqual(p.state.toByteArray(), state.toByteArray())) return null
        kv.remove(KEY)
        return p
    }
    /** Forgets a sign-in for account [id]. */
    fun drop(id: String) { if (read()?.account == id) kv.remove(KEY) }

    private companion object { const val KEY = "pending" }
}
