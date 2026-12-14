package app.caboose.net

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The way OpenAI opens a ChatGPT plan to open source apps: https://developers.openai.com/siwc/token-sharing-open-source.md. Caboose uses
 * only what these pages name, and only the client id that OpenAI issues to it at the first sign-in.
 */
object ChatGpt {
    const val NAME = "ChatGPT"
    /** [app.caboose.data.ModelServer.login] of a server that is reached with this sign-in. */
    const val LOGIN = "chatgpt"
    /** Where the first registration starts. It is never kept and never traded for a token. */
    const val NEW_CLIENT = "dynamic_agent_client"
    const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    const val SCOPES = "openid profile email offline_access resource.invoke $PLAN_SCOPE"
    const val RESOURCE = "https://api.openai.com/v1"
    /** The way back. OpenAI lets only the port change later, so this path stays for good. */
    const val PATH = "/auth/callback"
    /**
     * The room for a chat while OpenAI does not say how much a model reads. It is no claim about a model: a request that is too long is
     * refused and not cut, and then the number that is true is learned.
     */
    const val ROOM = 128_000

    val issuer get() = ServiceBuild.base.let { if (it.isBlank()) "https://auth.openai.com" else "$it/chatgpt-auth" }
    private val door get() = "$issuer/api/accounts/authorize"
    private val till get() = "$issuer/api/accounts/oauth/token"
    private val keys get() = "$issuer/.well-known/jwks.json"
    private val about get() = "$issuer/.well-known/openid-configuration"

    /** A token that can be used once must not be sent twice by the client, and never to another address. */
    private val http: OkHttpClient by lazy { Http.fresh.newBuilder().followRedirects(false).retryOnConnectionFailure(false).callTimeout(30, TimeUnit.SECONDS).build() }

    /**
     * The page to sign in on. A new registration has no [client]. [hint] and [email] belong to the account of [client]. [consent] asks for
     * the permission again, only when the person wants that. The address can hold a token, so it is never logged.
     */
    fun page(callback: String, host: String, state: String, nonce: String, challenge: String, client: String? = null, hint: String = "", email: String = "", consent: Boolean = false): String = door.toHttpUrl().newBuilder().apply {
        addQueryParameter("client_id", client ?: NEW_CLIENT)
        if (client == null) addQueryParameter("agent_name_hint", "Caboose")
        addQueryParameter("ext_agent_host_id", host)
        if (client != null && hint.isNotEmpty()) addQueryParameter("id_token_hint", hint)
        if (client != null && email.isNotEmpty()) addQueryParameter("login_hint", email)
        addQueryParameter("response_type", "code"); addQueryParameter("redirect_uri", callback)
        addQueryParameter("scope", SCOPES); addQueryParameter("resource", RESOURCE)
        addQueryParameter("state", state); addQueryParameter("nonce", nonce)
        addQueryParameter("code_challenge_method", "S256"); addQueryParameter("code_challenge", challenge)
        if (consent) addQueryParameter("prompt", "consent")
    }.build().toString()

    /** What the browser brought back. */
    sealed interface Reply {
        data class Code(val code: String, val client: String) : Reply { override fun toString() = "Code(redacted)" }
        data object Denied : Reply
        /** It does not answer this sign-in, or names another client than the one that was asked for. */
        data object Stranger : Reply
        /** OpenAI ended it, or left out what a first registration must have. */
        data class Broken(val error: String, /** The part of the answer that was not there. */ val missing: String = "") : Reply
    }

    /** [target] is the path and query of the request, [client] the issued id that was asked for, null for a first registration. */
    fun reply(target: String, state: String, client: String?): Reply {
        val u = "http://127.0.0.1$target".toHttpUrlOrNull() ?: return Reply.Stranger
        if (state.isEmpty() || !MessageDigest.isEqual(u.queryParameter("state").orEmpty().toByteArray(), state.toByteArray())) return Reply.Stranger
        u.queryParameter("error")?.let { return if (it == "access_denied") Reply.Denied else Reply.Broken(it) }
        val code = u.queryParameter("code").orEmpty(); val issued = u.queryParameter("client_id").orEmpty()
        return when {
            code.isBlank() -> Reply.Broken("", "code")
            client != null -> if (issued.isEmpty() || issued == client) Reply.Code(code, client) else Reply.Stranger
            issued.isBlank() || issued == NEW_CLIENT -> Reply.Broken("", "client id")
            else -> Reply.Code(code, issued)
        }
    }

    const val NEEDS_PLAN = "This needs ChatGPT Plus or Pro. The free plan does not work here."

    /** OpenAI's own word for a refusal, for a screenshot. Only something that looks like such a word is ever shown. */
    fun fine(code: String, status: Int = 0): String = (if (Regex("[a-z][a-z0-9_]{2,59}").matches(code)) "OpenAI's code: $code" else "OpenAI gave no code") + if (status > 0) " ($status)" else ""

    /** What the token endpoint gave. [scopes] is null when it did not say, which means they are as before. */
    class Tokens(val access: String, val refresh: String, val id: String, val seconds: Long, val scopes: Set<String>?, val refreshFrom: Long) { override fun toString() = "Tokens(redacted)" }

    /** Why it gave none. [code] is the word of the server, blank when it had none. */
    class Refused(val code: String, val status: Int) : IOException("refused")

    /** [bare]: an identity without an access token counts too. It is a sign-in that may not use a plan. */
    private suspend fun trade(vararg f: Pair<String, String>, bare: Boolean = false): Tokens {
        val body = FormBody.Builder().apply { f.forEach { (k, v) -> add(k, v) } }.build()
        return http.newCall(Request.Builder().url(till).header("Accept", "application/json").post(body).build()).whole { r ->
            val o = runCatching { Json.parseToJsonElement(withContext(Dispatchers.IO) { r.body.string() }) }.getOrNull() as? JsonObject
            if (r.code != 200) throw Refused(errorCode(o), r.code)
            fun text(k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
            val kind = text("token_type")
            if (text("access_token").isEmpty() && !(bare && text("id_token").isNotEmpty()) || kind.isNotEmpty() && !kind.equals("Bearer", true)) throw Refused("", r.code)
            Tokens(text("access_token"), text("refresh_token"), text("id_token"), text("expires_in").toLongOrNull() ?: 3600, text("scope").ifBlank { null }?.split(' ')?.filter { it.isNotEmpty() }?.toSet(),
                text("earliest_refresh_at").toLongOrNull()?.let { it * 1000 } ?: 0)
        }
    }

    /** `error` is a word in OAuth and an object with a code in the API, and both were seen on their pages. */
    internal fun errorCode(o: JsonObject?): String = when (val e = o?.get("error")) {
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        is JsonObject -> ((e["code"] ?: e["type"]) as? JsonPrimitive)?.contentOrNull.orEmpty()
        else -> (o?.get("code") as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    suspend fun exchange(client: String, code: String, verifier: String, callback: String) =
        trade("grant_type" to "authorization_code", "client_id" to client, "code" to code, "code_verifier" to verifier, "redirect_uri" to callback, "resource" to RESOURCE, bare = true)

    /** Without a scope, so what was granted stays. */
    suspend fun refresh(client: String, token: String) = trade("grant_type" to "refresh_token", "client_id" to client, "refresh_token" to token, "resource" to RESOURCE)

    private suspend fun page(url: String): String = http.newCall(Request.Builder().url(url).build()).whole { r -> if (r.code != 200) throw Refused("", r.code); withContext(Dispatchers.IO) { r.body.string() } }
    suspend fun signingKeys(): String = page(keys)

    /** Ends the sign-in at OpenAI. False when it did not say so. The place for it comes from their own description and has to be on the same host. */
    suspend fun revoke(client: String, token: String): Boolean {
        val at = ((runCatching { Json.parseToJsonElement(page(about)) }.getOrElse { if (it is IOException) throw it else null } as? JsonObject)?.get("revocation_endpoint") as? JsonPrimitive)?.contentOrNull?.toHttpUrlOrNull()
        val home = issuer.toHttpUrl()
        if (at == null || at.host != home.host || at.scheme != home.scheme) return false
        val body = FormBody.Builder().add("token", token).add("token_type_hint", "refresh_token").add("client_id", client).build()
        return http.newCall(Request.Builder().url(at).post(body).build()).whole { if (it.code >= 500) throw Refused("", it.code); it.code == 200 }
    }

    /** The models of the account in the order of OpenAI, without those that are not meant to be shown. Null when [body] is no such list. */
    fun list(body: String): SavedList? {
        val rows = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("models") as? JsonArray ?: return null
        val shown = rows.filter { ((it as? JsonObject)?.get("visibility") as? JsonPrimitive)?.contentOrNull == "list" }
        // This way serves chats and takes tools, whatever a name looks like.
        val models = if (shown.isEmpty()) emptyList() else parseModels(buildJsonObject { put("models", JsonArray(shown)) }.toString()).map { it.copy(modality = ModelJob.Chat.kind, tools = it.tools ?: true, ctx = if (it.ctx > 0) it.ctx else ROOM) }
        return SavedList(models, ListState.Full, roundhouse = false, ordered = true)
    }
}
