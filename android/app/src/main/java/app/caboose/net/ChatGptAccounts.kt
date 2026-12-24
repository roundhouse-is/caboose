package app.caboose.net

import android.annotation.SuppressLint
import android.content.Context
import app.caboose.data.Late
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.held
import app.caboose.data.keep
import app.caboose.mail.Kv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.UUID

/**
 * One registration of Caboose with a ChatGPT account: the id that OpenAI issued and who signed in with it. It outlives the tokens, so that the
 * next sign-in is the same one. Two of them may have the same email, for two workspaces. [server] is the row of Settings that uses it.
 */
@Serializable
data class ChatGptAccount(
    val client: String, val subject: String, val email: String = "", val server: String = "",
    val idToken: String = "", val access: String = "", val refresh: String = "", val scopes: Set<String> = emptySet(),
    val expiresAt: Long = 0, /** OpenAI wants no new token before. 0 when it did not say. */ val refreshFrom: Long = 0, val savedAt: Long = 0,
    /** Signing out has begun. Nothing is sent any more, and the token is only there to be ended. */ val leaving: Boolean = false,
    /** OpenAI does not know the issued id any more, so the next sign-in has to be a new registration. */ val gone: Boolean = false,
) {
    val signedIn get() = !leaving && (access.isNotEmpty() || refresh.isNotEmpty())
    /** Signed in is not yet allowed to use the plan. */
    val mayChat get() = signedIn && ChatGpt.PLAN_SCOPE in scopes
    fun without() = copy(idToken = "", access = "", refresh = "", scopes = emptySet(), expiresAt = 0, refreshFrom = 0, leaving = false)
    override fun toString() = "ChatGptAccount(redacted)"
}

/** A sign-in that waits for the browser. Sealed, so it ends well when Android closed the app meanwhile. [client] is empty for a first registration. */
@Serializable
data class PendingChatGpt(val state: String, val nonce: String, val verifier: String, val port: Int, val client: String, val server: String, val at: Long) {
    override fun toString() = "PendingChatGpt(redacted)"
}

/** Written to the disk before it returns: a token that was replaced is worthless, so the new one may not be lost with the process. */
class SureKv(ctx: Context, file: String) : Kv {
    private val sp = ctx.getSharedPreferences(file, Context.MODE_PRIVATE)
    override fun get(k: String) = sp.getString(k, null)
    @SuppressLint("ApplySharedPref") override fun put(k: String, v: String) { sp.edit().putString(k, v).commit() }
    @SuppressLint("ApplySharedPref") override fun remove(k: String) { sp.edit().remove(k).commit() }
    override fun keys(): Set<String> = sp.all.keys.toSet()
}

/**
 * The ChatGPT accounts of this phone and their tokens. [lost] is told the id of a server whose sign-in ended at OpenAI. Tokens are renewed by
 * one caller at a time, and never by the coroutine of a message: Stop would otherwise throw away a token that was just replaced.
 */
class ChatGptAccounts(private val kv: Kv, private val box: SecretBox = VaultBox, private val now: () -> Long = System::currentTimeMillis, private val pauses: List<Long> = listOf(1_000, 4_000), private val lost: (String) -> Unit = {}) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    /** There are accounts that do not open now. */
    @Volatile var shut = false
        private set
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<ChatGptAccount>> = _all

    // One that cannot be opened is left alone.
    private fun load(): List<ChatGptAccount> {
        val rows = kv.keys().filter { it.startsWith(ROW) }.map { box.held<ChatGptAccount>(kv.get(it), Json) }
        shut = rows.any { it.shut == Opened.NotNow }
        return rows.mapNotNull { it.value }.sortedBy { it.client }
    }
    /** Takes the accounts that did not open before. One that was signed in to meanwhile is newer, and so is what a server uses now. */
    @Synchronized fun reopen() {
        late.again()
        if (!shut) return
        val now = _all.value
        val more = load().filter { o -> now.none { it.client == o.client } }.map { o -> if (now.any { it.server == o.server }) o.copy(server = "") else o }
        _all.value = (now + more).sortedBy { it.client }
    }
    private val late = Late<ChatGptAccount> { key, a -> kv.put(key, box.keep(Json.encodeToString(a))) }
    private fun save(a: ChatGptAccount) { late.put(ROW + a.client, a); show(a) }
    /** [save] for what OpenAI changed. */
    private fun renew(a: ChatGptAccount) { late.renew(ROW + a.client, a); show(a) }
    private fun show(a: ChatGptAccount) { _all.value = (_all.value.filter { it.client != a.client } + a).sortedBy { it.client } }
    private fun drop(client: String) { late.drop(ROW + client); kv.remove(ROW + client); _all.value = _all.value.filter { it.client != client } }

    fun of(server: String): ChatGptAccount? = _all.value.firstOrNull { it.server == server && server.isNotEmpty() }
    fun by(client: String): ChatGptAccount? = _all.value.firstOrNull { it.client == client }

    /** Names this phone to OpenAI, the same for every account and sign-in. It is no secret and says nothing about anybody. A new phone gets its own, so it is in no backup. */
    @Synchronized fun host(): String = kv.get(HOST) ?: "urn:uuid:${UUID.randomUUID()}".also { kv.put(HOST, it) }

    var pending: PendingChatGpt?
        get() = kv.get(PENDING)?.let { runCatching { Json.decodeFromString<PendingChatGpt>(box.open(it)) }.getOrNull() }?.takeIf { now() - it.at in 0..PendingStore.TTL_MS }
        set(v) = if (v == null) kv.remove(PENDING) else kv.put(PENDING, box.keep(Json.encodeToString(v)))

    /** The id of a first registration whose code was not taken. The next attempt goes on with it. */
    var issued: String
        get() = kv.get(ISSUED)?.let { runCatching { box.open(it) }.getOrNull() }.orEmpty()
        set(v) = if (v.isEmpty()) kv.remove(ISSUED) else kv.put(ISSUED, box.keep(v))

    /** True once, for the first account that may use its plan. */
    @Synchronized fun firstTime(): Boolean = (kv.get(WELCOMED) == null).also { if (it) kv.put(WELCOMED, "1") }

    /** Trades the code of [p] for tokens and keeps them when everything about them is right. [client] is the issued id. */
    suspend fun take(p: PendingChatGpt, code: String, client: String): ChatGptAccount {
        val known = by(client)
        val t = try { ChatGpt.exchange(client, code, p.verifier, callback(p.port)) } catch (e: ChatGpt.Refused) {
            // OpenAI wants the next try to use the issued id. It belongs to one account and workspace, so after a second no it is let go.
            if (known == null) issued = if (e.code == "invalid_grant" && p.client.isEmpty()) client else ""
            throw OAuthException(if (e.status >= 500) "ChatGPT has a fault. Try again in a moment." else "ChatGPT did not take the sign-in. The reason can be the plan: this needs ChatGPT Plus or Pro, and the free plan does not work. If you have one of them, start again.",
                if (e.code == "invalid_grant") OAuthException.Kind.InvalidGrant else OAuthException.Kind.Protocol, ChatGpt.fine(e.code, e.status))
        } catch (e: IOException) { throw OAuthException("Cannot reach ChatGPT. Check the connection and start again.", OAuthException.Kind.Network) }
        val keys = try { ChatGpt.signingKeys() } catch (e: IOException) { throw OAuthException("Cannot reach ChatGPT. Check the connection and start again.", OAuthException.Kind.Network) }
        val who = IdToken.check(t.id, keys, ChatGpt.issuer, client, p.nonce, now())
        if (known != null && known.subject != who.subject) throw OAuthException("This is another ChatGPT account than before. Sign in with the same one, or choose Use another account.")
        return turn.withLock {
            val a = ChatGptAccount(client, who.subject, who.email, p.server.ifEmpty { by(client)?.server.orEmpty() }, t.id, t.access, t.refresh, t.scopes.orEmpty().let { if (t.access.isEmpty()) it - ChatGpt.PLAN_SCOPE else it }, now() + t.seconds * 1000, t.refreshFrom, now())
            save(a); issued = ""
            a
        }
    }

    /** [client] now answers for [server]. Another account that did is kept, without a server. */
    fun bind(client: String, server: String) {
        _all.value.filter { it.server == server && it.client != client }.forEach { save(it.copy(server = "")) }
        by(client)?.takeIf { it.server != server }?.let { save(it.copy(server = server)) }
    }

    /** The token for a request, renewed shortly before it ends. */
    suspend fun token(server: String): String {
        val a = ready(server)
        if (!due(a)) return a.access
        return alone { ready(server).let { if (due(it)) renewed(it, server) else it.access } }
    }

    /** After OpenAI refused the token [used]: another one, or null when there is none to try. It throws when the sign-in has ended. */
    suspend fun other(server: String, used: String): String? = alone {
        val a = ready(server)
        if (a.access != used) a.access else if (now() < a.refreshFrom) null else renewed(a, server, must = true).takeIf { it != used }
    }

    private fun ready(server: String): ChatGptAccount {
        reopen()
        if (shut && of(server) == null) throw ChatGptFault.shut(server)
        val a = of(server)?.takeIf { it.signedIn } ?: throw ChatGptFault.signedOut(server)
        return if (a.mayChat) a else throw ChatGptFault.planOff(server)
    }
    private fun due(a: ChatGptAccount) = now() >= a.expiresAt - EARLY_MS && (now() >= a.refreshFrom || now() >= a.expiresAt - LAST_MS)
    private suspend fun <T> alone(f: suspend () -> T): T = scope.async { runCatching { turn.withLock { f() } } }.await().getOrThrow()

    private suspend fun renewed(a: ChatGptAccount, server: String, must: Boolean = false): String {
        val t = try { ChatGpt.refresh(a.client, a.refresh) } catch (e: ChatGpt.Refused) {
            if (e.code in ENDED || e.code == NO_CLIENT || a.refresh.isEmpty()) {
                // The ID token stays: it only says which account to offer next time.
                renew(a.copy(access = "", refresh = "", scopes = emptySet(), expiresAt = 0, gone = e.code == NO_CLIENT)); lost(server)
                throw ChatGptFault.signedOut(server)
            }
            // Anything else may pass, and says nothing about the sign-in.
            if (!must && now() < a.expiresAt) return a.access
            throw ChatGptFault.later(server, e.status)
        } catch (e: IOException) { if (!must && now() < a.expiresAt) return a.access; throw Unreachable(e, ChatGpt.NAME, server) }
        val n = a.copy(access = t.access, refresh = t.refresh.ifEmpty { a.refresh }, scopes = t.scopes ?: a.scopes, expiresAt = now() + t.seconds * 1000, refreshFrom = t.refreshFrom, savedAt = now())
        renew(n)
        return if (n.mayChat) n.access else throw ChatGptFault.planOff(server)
    }

    /**
     * Signs [client] out: no request goes out from now on, the sign-in is ended at OpenAI and the tokens are deleted. The registration stays
     * for the next time unless [forget]. False when OpenAI did not confirm it.
     */
    suspend fun leave(client: String, forget: Boolean): Boolean {
        val was = by(client) ?: return true
        if (was.refresh.isEmpty()) { if (forget) drop(client) else save(was.without()); return true }
        save(was.copy(leaving = true, server = if (forget) "" else was.server))
        return alone {
            val a = by(client) ?: return@alone true
            var done = false
            for (i in 0..pauses.size) {
                try { done = ChatGpt.revoke(client, a.refresh); break } catch (_: IOException) { pauses.getOrNull(i)?.let { delay(it) } }
            }
            if (forget) drop(client) else save(a.without())
            done
        }
    }

    /** Ends what a process that was killed had begun. */
    fun sweep(told: (Boolean) -> Unit) { _all.value.filter { it.leaving }.forEach { a -> scope.launch { told(leave(a.client, forget = a.server.isEmpty())) } } }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "chatgpt_auth"
        private const val ROW = "a:"
        private const val HOST = "host"
        private const val PENDING = "pending"
        private const val ISSUED = "issued"
        private const val WELCOMED = "welcomed"
        private const val EARLY_MS = 5 * 60_000L
        private const val LAST_MS = 30_000L
        private const val NO_CLIENT = "invalid_client"
        /** The words for a refresh token that is worth nothing any more. */
        private val ENDED = setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")
        fun callback(port: Int) = "http://127.0.0.1:$port${ChatGpt.PATH}"

        /** The accounts of this phone, set at the start of the app. */
        @Volatile lateinit var here: ChatGptAccounts
        fun attach(ctx: Context, lost: (String) -> Unit) { here = ChatGptAccounts(SureKv(ctx.applicationContext, FILE), lost = lost) }
    }
}
