package app.caboose.net

/** A store build may not link to a page that can take money, so it names these places in words only. */
@Suppress("UNUSED_PARAMETER")
object ServicePages {
    fun limit(key: String): String? = null
    fun credit(service: Service?): String? = null
    /** Where a key is made, when that page sells nothing. */
    fun keys(service: Service): String? = service.plan?.page?.ifBlank { null }
    /** Where ChatGPT shows what its plan was used for. OpenAI asks every app to link to it. */
    fun usage(): String? = "https://chatgpt.com/settings/usage"
}
