package app.caboose.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** The sign-in of OpenRouter and what it says about a key. Its address and paths are in [Service]. */
object OpenRouter {
    val NAME = Service.OpenRouter.name
    /** Spending limits to choose from, in dollars. */
    val LIMITS = listOf(5, 10, 25)
    const val LIMIT = 10
    /** The page a person sees. */
    private val door get() = ServiceBuild.base.let { if (it.isBlank()) "https://openrouter.ai/auth" else "$it/auth" }

    /** The page to sign in on. Without a [callback] it ends with a code to copy, and then it returns no state. */
    fun page(challenge: String, limit: Int, callback: String?, state: String): String = door.toHttpUrl().newBuilder().apply {
        if (callback != null) { addQueryParameter("callback_url", callback); addQueryParameter("state", state) }
        addQueryParameter("code_challenge", challenge); addQueryParameter("code_challenge_method", "S256")
        addQueryParameter("key_label", "Caboose"); addQueryParameter("limit", "$limit")
    }.build().toString()

    /** The code in what a person pasted: the code alone, or the whole address the browser ended on. Null when it holds none. */
    fun pasted(text: String): String? {
        val t = text.trim()
        val code = if ("://" in t) t.toHttpUrlOrNull()?.queryParameter("code").orEmpty() else t
        return code.takeIf { c -> c.length in 8..512 && c.none { it.isWhitespace() } }
    }

    /** Trades the code for a key of the person's own account. */
    suspend fun key(http: OkHttpClient, api: String, code: String, verifier: String): String {
        val body = buildJsonObject { put("code", code); put("code_verifier", verifier); put("code_challenge_method", "S256") }
        val rq = Request.Builder().url("$api/v1/auth/keys").post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return try { http.newBuilder().sameHost().build().newCall(rq).whole { r ->
            if (r.code in 400..499) throw OAuthException("OpenRouter did not take the code. It works once and for ten minutes. Start again.", OAuthException.Kind.InvalidGrant)
            if (!r.isSuccessful) throw OAuthException("OpenRouter has a fault (${r.code}). Try again in a moment.", OAuthException.Kind.Network)
            val text = withContext(Dispatchers.IO) { r.body.string() }
            runCatching { Json.parseToJsonElement(text).jsonObject["key"]!!.jsonPrimitive.content }.getOrNull()?.ifBlank { null } ?: throw OAuthException("OpenRouter sent no key. Start again.")
        } } catch (e: OAuthException) { throw e } catch (e: IOException) { throw OAuthException("Cannot reach OpenRouter. Check the connection and start again.", OAuthException.Kind.Network) }
    }

    /** What OpenRouter says about the key of this app, in dollars. [limit] and [left] are null when there is no limit. */
    data class Account(val limit: Double?, val left: Double?, /** Credit was never bought, so only the free allowance is there. */ val free: Boolean) {
        val spent get() = left != null && left <= 0
        companion object {
            fun of(body: String): Account? = (runCatching { Json.parseToJsonElement(body).jsonObject["data"] }.getOrNull() as? JsonObject)?.let { d ->
                fun n(k: String) = (d[k] as? JsonPrimitive)?.doubleOrNull
                Account(n("limit"), n("limit_remaining"), (d["is_free_tier"] as? JsonPrimitive)?.booleanOrNull == true)
            }
        }
    }

    /** The answer for one key. [account] is null when the service could not say, which is no sign that the key is bad. */
    data class Asked(val signedOut: Boolean, val account: Account?)
    suspend fun account(http: OkHttpClient, api: String, key: String): Asked = if (!ServerKey.fits(key)) Asked(false, null) else try {
        http.newCall(Request.Builder().url("$api/v1/key").header("Authorization", "Bearer $key").build()).whole { r ->
            Asked(r.code == 401, if (r.isSuccessful) Account.of(withContext(Dispatchers.IO) { r.body.string() }) else null)
        }
    } catch (e: IOException) { Asked(false, null) }

    /** "$10", "$8.40". */
    fun dollars(v: Double): String = if (v == Math.rint(v)) "$" + v.toLong() else "$" + String.format(java.util.Locale.ENGLISH, "%.2f", v)
}
