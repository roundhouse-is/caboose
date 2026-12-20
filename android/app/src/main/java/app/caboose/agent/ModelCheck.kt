package app.caboose.agent

import kotlinx.serialization.Serializable

/**
 * What one tap measured about a model, with requests of its own. A measurement beats what the list says and what a pool alias promises;
 * it never ranks models by name or size.
 */
@Serializable
data class ModelCheck(
    val at: Long = 0,
    /** yes: a streamed call, text: the call came as text, refused: the tool request was refused, unknown: ran out of room, no: it did not call the tool. */
    val tools: String = NO,
    val json: Boolean = false,
    /** yes, refused, server-no: the list said it does not read photos, unknown: ran out of room, no: it gave no answer about the photo. */
    val photo: String = NO,
    /** Defaults to 0 so stored checks written before this field are recognized as stale and ignored. */
    val version: Int = 0,
    /** True when the JSON probe ended by length with nothing to judge. */
    val jsonUnknown: Boolean = false,
    /** yes: stayed quiet on a greeting with a tool offered, no: called a tool unasked, unknown: could not tell. */
    val restraint: String = UNKNOWN,
) {
    /** False for measurements written by an older probe that must be ignored and re-run. */
    val isCurrent: Boolean get() = version >= CURRENT_VERSION
    val toolsKnown: Boolean get() = tools != UNKNOWN
    val photoKnown: Boolean get() = photo != UNKNOWN
    /** Whether tools can work with this model, natively or in words. */
    val toolsWork: Boolean get() = tools == YES || tools == TEXT
    /** True when the model can call tools but called one on a plain greeting. */
    val unrestrained: Boolean get() = toolsWork && restraint == NO
    val vision: Tri get() = when (photo) {
        YES -> Tri.Yes
        UNKNOWN -> Tri.Unknown
        else -> Tri.No
    }

    fun toolLine(): String = when (tools) {
        YES -> if (restraint == NO) "Uses tools: yes, but calls them when not asked" else "Uses tools: yes"
        TEXT -> if (restraint == NO) "Uses tools: yes, writes calls as text, calls them when not asked" else "Uses tools: yes, it writes calls as text"
        REFUSED -> "Uses tools: no, it refused the tool request"
        UNKNOWN -> "Uses tools: could not tell, it ran out of room"
        else -> "Uses tools: no, it did not call the tool"
    }

    fun photoLine(): String = when (photo) {
        YES -> "Reads photos: yes"
        REFUSED -> "Reads photos: no, it refused the photo"
        SERVER_NO -> "Reads photos: no, the server says it does not"
        UNKNOWN -> "Reads photos: could not tell, it ran out of room"
        else -> "Reads photos: no, it did not answer about the photo"
    }

    fun jsonLine(): String = when {
        json -> "Answers in JSON: yes"
        jsonUnknown -> "Answers in JSON: could not tell, it ran out of room"
        else -> "Answers in JSON: no"
    }

    /** The three plain lines, in the order that the screen shows them. */
    fun lines(): List<String> = listOf(toolLine(), photoLine(), jsonLine())

    /** One sentence for app_status and the self-help cards. */
    fun summary(): String = lines().joinToString("; ") { it.replaceFirstChar { c -> c.lowercase() } } + "."

    companion object {
        const val CURRENT_VERSION = 3
        const val YES = "yes"
        const val TEXT = "text"
        const val REFUSED = "refused"
        const val NO = "no"
        const val SERVER_NO = "server-no"
        const val UNKNOWN = "unknown"
    }
}
