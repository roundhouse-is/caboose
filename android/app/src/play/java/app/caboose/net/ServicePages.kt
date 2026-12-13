package app.caboose.net

/** A store build may not link to a page that can take money, so it names these places in words only. */
@Suppress("UNUSED_PARAMETER")
object ServicePages {
    fun limit(key: String): String? = null
    fun credit(service: Service?): String? = null
    /** Where a key is made, when that page sells nothing. */
    fun keys(service: Service): String? = service.plan?.page?.ifBlank { null }
}
