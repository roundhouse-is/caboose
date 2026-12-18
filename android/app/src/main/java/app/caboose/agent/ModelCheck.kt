package app.caboose.agent

import kotlinx.serialization.Serializable

/**
 * What one tap measured about a model, with requests of its own. A measurement beats what the list says and what a pool alias promises;
 * it never ranks models by name or size.
 */
@Serializable
data class ModelCheck(
    val at: Long = 0,
    /** yes: a streamed call, text: the call came as text, refused: the tool request was refused, no: it did not call the tool. */
    val tools: String = NO,
    val json: Boolean = false,
    /** yes, refused, server-no: the list said it does not read photos, no: it gave no answer about the photo. */
    val photo: String = NO,
) {
    /** Whether tools can work with this model, natively or in words. */
    val toolsWork: Boolean get() = tools == YES || tools == TEXT
    val vision: Tri get() = if (photo == YES) Tri.Yes else Tri.No

    fun toolLine(): String = when (tools) {
        YES -> "Uses tools: yes"
        TEXT -> "Uses tools: yes, it writes calls as text"
        REFUSED -> "Uses tools: no, it refused the tool request"
        else -> "Uses tools: no, it did not call the tool"
    }

    fun photoLine(): String = when (photo) {
        YES -> "Reads photos: yes"
        REFUSED -> "Reads photos: no, it refused the photo"
        SERVER_NO -> "Reads photos: no, the server says it does not"
        else -> "Reads photos: no, it did not answer about the photo"
    }

    fun jsonLine(): String = if (json) "Answers in JSON: yes" else "Answers in JSON: no"

    /** The three plain lines, in the order that the screen shows them. */
    fun lines(): List<String> = listOf(toolLine(), photoLine(), jsonLine())

    /** One sentence for app_status and the self-help cards. */
    fun summary(): String = lines().joinToString("; ") { it.replaceFirstChar { c -> c.lowercase() } } + "."

    companion object {
        const val YES = "yes"
        const val TEXT = "text"
        const val REFUSED = "refused"
        const val NO = "no"
        const val SERVER_NO = "server-no"
    }
}
