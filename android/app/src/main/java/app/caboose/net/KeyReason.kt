package app.caboose.net

import kotlinx.serialization.json.*
import java.util.Locale

/**
 * Whether a server that said 403 means the key: some answer so, and not with 401, when they do not know it. What the answer has for a
 * program decides, and its words only when that names nothing. The iPhone has the same in `KeyReason`, the cases are in server-faults.json.
 */
object KeyReason {
    private val key = setOf("key", "apikey", "token", "credential", "credentials", "authentication", "unauthenticated")
    /** Then the key is known, and something else is not allowed. */
    private val other = setOf("quota", "limit", "credit", "credits", "rate", "plan", "billing", "budget", "model", "models", "scope", "scopes", "permission", "permissions", "role", "service")
    /** The same, about where the request came from. It counts in the words too when a code names the key. */
    private val place = setOf("ip", "address", "referrer", "referer", "network", "location", "region", "country", "blocked", "restricted", "restriction", "restrictions")
    /** A code made of these alone says no more than 403 does. */
    private val empty = setOf("error", "response", "forbidden", "unauthorized", "permission", "access", "denied", "not", "allowed", "request", "invalid", "api", "http", "failed", "fail")

    private fun parts(s: String) = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
    private fun about(p: List<String>) = p.any { it in key } && p.none { it in other || it in place }

    /** The codes of an answer that say something, and its words. */
    private fun read(body: String): Pair<List<List<String>>, List<String>> {
        val whole = runCatching { Json.parseToJsonElement(body) }.getOrNull().let { (it as? JsonArray)?.firstOrNull() ?: it } as? JsonObject
            ?: return emptyList<List<String>>() to if (body.length <= 300 && !body.trimStart().startsWith("<")) parts(body) else emptyList()
        val why = whole["error"] ?: whole["detail"]
        val all = listOf(whole, why as? JsonObject).filterNotNull().flatMap { o -> listOf(o) + (o["details"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
        fun texts(vararg names: String) = all.flatMap { o -> names.mapNotNull { n -> (o[n] as? JsonPrimitive)?.takeIf { it.isString }?.content } }
        val (codes, words) = texts("error", "code", "type", "status", "reason").partition { s -> s.none { it.isWhitespace() } }
        return codes.map(::parts).filter { p -> p.any { it !in empty } } to parts((words + texts("message", "msg", "detail", "description", "error_description")).joinToString(" ").take(600))
    }

    fun named(body: String): Boolean = read(body).let { (codes, words) -> if (codes.isEmpty()) about(words) else codes.any(::about) && words.none { it in place } }
    /** It says no to the place, the network or the app that asks. */
    fun placed(body: String): Boolean = read(body).let { (codes, words) -> (codes.flatten() + words).any { it in place } }
}

/** The reason a server gave. */
object Reason {
    /** A text, an object with a message, or the list of them that FastAPI servers send. */
    fun text(e: JsonElement): String = when (e) {
        is JsonArray -> e.joinToString(" ", transform = ::text)
        is JsonObject -> ((e["message"] ?: e["msg"]) as? JsonPrimitive)?.contentOrNull?.let(::inner) ?: e.toString()
        is JsonPrimitive -> e.contentOrNull?.let(::inner) ?: e.toString()
    }
    /** The part of an answer that holds the reason, null when it has none for a program. */
    fun error(body: String): JsonElement? = runCatching { Json.parseToJsonElement(body).jsonObject.let { it["error"] ?: it["detail"] } }.getOrNull()
    fun of(body: String): String = error(body)?.let(::text) ?: body.take(200)

    /** LM Studio wraps the whole answer of its engine in a sentence. What the engine said is the reason. */
    private fun inner(said: String): String = said.indexOf("{\"error\"").takeIf { it > 0 }
        ?.let { at -> (runCatching { Json.parseToJsonElement(said.substring(at)) }.getOrNull() as? JsonObject)?.get("error")?.let(::text) } ?: said

    /** True for a page or an object that stands where the reason should be. */
    fun machine(msg: String) = msg.isBlank() || Regex("""^\s*([{<]|\[\s*[\[{"])""").containsMatchIn(msg)
    fun quote(msg: String) = if (machine(msg)) "" else " It said: $msg"
}
