package app.caboose.skills

import kotlinx.serialization.json.*

/** Pure rules for the offer line and for reading a draft card out of a recorded tool step. */
object SkillOffer {
    const val MIN_STEPS = 3
    const val MUTE_DAYS = 7L

    /** [steps] are (tool label, status) of one finished answer. Looking through one file is not a way of working, however many pages it took. */
    fun count(steps: List<Pair<String, String>>) = steps.count { it.second == "done" && it.first != SkillTool.NAME && it.first != app.caboose.docs.DocTool.LABEL }

    fun show(steps: List<Pair<String, String>>, errored: Boolean, offerOn: Boolean, mutedUntil: Long, now: Long, alreadyOffered: Boolean): Boolean =
        offerOn && !errored && !alreadyOffered && now >= mutedUntil && count(steps) >= MIN_STEPS && steps.none { it.first == SkillTool.NAME }

    /** Two dismissals in a row mute the offer for a week. */
    fun afterDismiss(inARow: Int, now: Long): Pair<Int, Long> = if (inARow + 1 >= 2) 0 to now + MUTE_DAYS * 86_400_000L else (inARow + 1) to 0L

    /** A draft as the model sent it. Null when the step is not a shown draft. */
    data class Draft(val name: String, val description: String, val body: String, val why: String) {
        val steps get() = body.lines().count { Regex("^\\s*(\\d+[.)]|[-*])\\s").containsMatchIn(it) }.takeIf { it > 0 } ?: body.lines().count { it.isNotBlank() }
    }

    fun draftOf(label: String, args: String, result: String): Draft? {
        if (label != SkillTool.NAME || !result.startsWith("draft shown")) return null
        val o = runCatching { Json.parseToJsonElement(args).jsonObject }.getOrNull() ?: return null
        if (o["op"]?.jsonPrimitive?.contentOrNull != "draft") return null
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        return Draft(s("name").trim(), s("description").trim(), s("body"), s("why").trim())
    }

    private val loadedHead = Regex("^\\[skill (\\S+) v(\\d+)")
    /** Name and version of a skill a step loaded, or null. */
    fun loadedOf(label: String, result: String): Pair<String, Int>? =
        if (label != SkillTool.NAME) null else loadedHead.find(result)?.let { it.groupValues[1] to it.groupValues[2].toInt() }
}
