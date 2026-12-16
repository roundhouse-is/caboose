package app.caboose.net

import java.security.MessageDigest

/** Pages of a service where a person can also pay. Null in a store build, which may not link to one. */
object ServicePages {
    /** Where the spending limit of one OpenRouter key is changed. The page is named by the hash of the key, as OpenRouter documents it, and only its owner can open it. */
    fun limit(key: String): String? = if (key.isBlank()) null else "https://openrouter.ai/keys/" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    fun credit(service: Service?): String? = when (service?.id) { "openrouter" -> "https://openrouter.ai/settings/credits"; "mammouth" -> MAMMOUTH; else -> null }
    /** Where a key is made. */
    fun keys(service: Service): String? = when (service.id) { "mammouth" -> MAMMOUTH; "opencode-go" -> OPENCODE; else -> service.plan?.page?.ifBlank { null } }
    private const val MAMMOUTH = "https://mammouth.ai/app/account/settings/api"
    /** Its Account menu has the keys. The Console also sells the plan. */
    private const val OPENCODE = "https://opencode.ai/console"
    /** Where ChatGPT shows what its plan was used for. OpenAI asks every app to link to it. */
    fun usage(): String? = "https://chatgpt.com/settings/usage"
}
