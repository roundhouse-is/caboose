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
    private val other = setOf("quota", "limit", "credit", "credits", "rate", "plan", "billing", "budget", "model", "models", "scope", "scopes", "permission", "permissions", "role", "region", "country")
    /** A code made of these alone says no more than 403 does. */
    private val empty = setOf("error", "response", "forbidden", "unauthorized", "permission", "access", "denied", "not", "allowed", "request", "invalid", "api", "http", "failed", "fail")

    private fun parts(s: String) = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
    private fun about(p: List<String>) = p.any { it in key } && p.none { it in other }

    fun named(body: String): Boolean {
        val whole = runCatching { Json.parseToJsonElement(body) }.getOrNull().let { (it as? JsonArray)?.firstOrNull() ?: it } as? JsonObject
            ?: return body.length <= 300 && !body.trimStart().startsWith("<") && about(parts(body))
        val why = whole["error"] ?: whole["detail"]
        val all = listOf(whole, why as? JsonObject).filterNotNull().flatMap { o -> listOf(o) + (o["details"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
        fun texts(vararg names: String) = all.flatMap { o -> names.mapNotNull { n -> (o[n] as? JsonPrimitive)?.takeIf { it.isString }?.content } }
        val (codes, words) = texts("error", "code", "type", "status", "reason").partition { s -> s.none { it.isWhitespace() } }
        val telling = codes.map(::parts).filter { p -> p.any { it !in empty } }
        return if (telling.isNotEmpty()) telling.any(::about) else about(parts((words + texts("message", "msg", "detail", "description", "error_description")).joinToString(" ").take(600)))
    }
}
