package app.caboose.net

import app.caboose.data.Opened
import app.caboose.data.words
import app.caboose.net.ServiceFault.Companion.KEPT
import app.caboose.net.ServiceFault.Why
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What ChatGPT means by an error: https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery.md. The code counts
 * before the number. A body without one, such as `{"detail": ...}`, comes before a request was let in, and there only the number counts.
 */
object ChatGptFault {
    private const val OWN = "subscription_sharing_"

    fun signedOut(server: String, said: String = "") = ServiceFault(Why.SignedOut, server, "Sign in to ChatGPT again. Your chats are safe.$KEPT", 401, said)
    fun shut(server: String) = ServiceFault(Why.Later, server, SHUT + KEPT, 503, "")
    /** The accounts are there and do not open now, see [ChatGptAccounts.shut]. */
    val SHUT = Opened.NotNow.words("sign-in for ChatGPT", "").orEmpty()
    fun planOff(server: String) = ServiceFault(Why.PlanOff, server, "You are signed in, but Caboose may not use your plan yet. Continue with ChatGPT and allow it there, or use another server.$KEPT", 403, "")
    fun later(server: String, code: Int, said: String = "") = ServiceFault(Why.Later, server, "You are still signed in. Try again in a moment.$KEPT", code, said)

    /** [status] is 0 for an error inside an answer that had begun. [request] is the id under which OpenAI can find it. */
    fun of(server: String, status: Int, error: JsonElement?, said: String, request: String? = null): RhException {
        val e = error as? JsonObject
        fun text(k: String) = (e?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val code = text("code"); val param = text("param")
        val quote = said.trim().take(300).let { if (it.isEmpty() || it.startsWith("{") || it.startsWith("<")) "" else " It said: $it" + if (it.last() in ".!?") "" else "." }
        val id = request?.takeIf { it.isNotBlank() && it.length < 80 }?.let { " Request: $it." }.orEmpty()
        fun fault(why: Why, message: String) = ServiceFault(why, server, message, if (status > 0) status else if (why == Why.Usage || why == Why.Busy) 429 else 403, said)
        fun refused(message: String) = fault(Why.Refused, "$message$quote$id$KEPT")
        return when {
            code == OWN + "usage_limit_exceeded" -> fault(Why.Usage, "This can be the limit of your plan, or the one that is set for Caboose. ChatGPT shows which it is. Caboose does not know when it starts again.$KEPT")
            code == OWN + "user_not_eligible" -> fault(Why.NotCovered, "ChatGPT does not allow this account or workspace to be used in other apps. OpenAI names the Plus and Pro plans for it.$KEPT")
            code == OWN + "usage_unavailable" || code == OWN + "user_unavailable" -> later(server, 503, said)
            code == OWN + "unsupported_capability" -> {
                // The part is named by its place in the request or by its kind.
                val photo = "image" in "$param $said".lowercase()
                RhException(if (param == "model") NO_MODEL else "ChatGPT does not take a part of this message${if (param.isBlank()) "" else " ($param)"}.$quote$id", 400, if (photo) "image input is not supported: $said" else said)
            }
            code == "model_not_found" -> RhException(NO_MODEL, 404, said)
            code.startsWith(OWN) && code != OWN + "invalid_user" || code.startsWith("chatpass_v2_") -> refused("ChatGPT did not allow this request. Trying again does not help. A newer version of Caboose may.")
            code == OWN + "invalid_user" || status == 401 -> fault(Why.Refused, "ChatGPT could not check your account. Try again in a moment. If it stays like this, sign out in Settings and sign in again.$quote$id$KEPT")
            status == 403 -> refused("ChatGPT does not allow this here.")
            status == 503 -> later(server, 503, said)
            code == "rate_limit_exceeded" || status == 429 -> fault(Why.Busy, "ChatGPT takes no more for a moment. Try again soon.$KEPT")
            else -> RhException(said.takeUnless { it.isBlank() || it.startsWith("{") || it.startsWith("<") } ?: if (status > 0) "ChatGPT error $status" else "ChatGPT reported an error.", CODES[code] ?: status, said)
        }
    }
    private const val NO_MODEL = "Your ChatGPT account does not have this model now. Pick another one in Settings, Models."
    /** The number that an error inside an answer would have had. */
    private val CODES = mapOf("context_length_exceeded" to 400, "invalid_prompt" to 400, "server_error" to 500)
}
