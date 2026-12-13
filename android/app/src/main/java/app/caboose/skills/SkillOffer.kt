package app.caboose.skills

import app.caboose.agent.MoreTools
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.docs.DocSearch
import kotlinx.serialization.json.*

/** Pure rules for the offer line and for reading a draft card out of a recorded tool step. */
object SkillOffer {
    const val MUTE_DAYS = 7L
    /** An answer that just ended. Opening an older chat is not the moment to ask about it. */
    private const val FRESH_MS = 10 * 60_000L

    /** What the steps of an answer say about saving it. [Unsure]: it hangs on tools of added servers, and nothing says whether those did something or looked something up. */
    enum class Worth { No, Likely, Unsure }

    /** They leave something open or put it on the screen, or they look things up, whatever they are allowed to touch. There is no way of working in them. */
    private val aside = setOf("maps.open", "phone.open", "image.generate", "clip.make", "research", "Nowledge Mem/search", "Nowledge Mem/save")

    /** The steps that worked. Loading a skill or reading through one file is not a way of working. */
    fun count(steps: List<ToolStep>) = steps.count { it.status == "done" && it.name != SkillTool.NAME && it.name != app.caboose.docs.DocTool.LABEL && it.name != MoreTools.LABEL }

    /** The kinds of work in [steps]. Finding, drafting and sending one mail is one kind, and so is all that was done on one web page. */
    private fun kinds(steps: List<ToolStep>) = steps.filter { it.status == "done" && (it.risk == "phone" || it.risk == "remote") && it.name !in aside && ToolNames.server(it.name) == null }.map { it.name.substringBefore('.') }.toSet()

    /** [before]: the person asked for much the same in an earlier chat. Looking things up is never worth it, however many steps it took. */
    fun worth(steps: List<ToolStep>, before: Boolean): Worth {
        val did = kinds(steps).size; val server = steps.filter { it.status == "done" && ToolNames.server(it.name) != null }.map { it.name }.toSet().size
        return when {
            did >= 2 || (did == 1 && before && count(steps) >= 2) -> Worth.Likely
            did + server >= 2 || (server == 1 && before && count(steps) >= 2) -> Worth.Unsure
            else -> Worth.No
        }
    }

    const val AGAIN = "Is this a kind of task that the same person is likely to want done again another time, in the same way but with other details?"
    const val CHANGED = "Did these steps create, change or send something, rather than only look something up?"
    /** [again] and [changed] are the chances a decision model gave for [AGAIN] and [CHANGED], null without an answer. It can always say no, and its yes is needed where the steps do not tell. */
    fun agreed(w: Worth, again: Double?, changed: Double?): Boolean = when (w) {
        Worth.No -> false
        Worth.Likely -> again == null || again >= 0.5
        Worth.Unsure -> again != null && changed != null && again >= 0.5 && changed >= 0.5
    }

    /** Two requests for much the same. Numbers do not count, so last week's report and this week's are one. */
    fun alike(a: String, b: String): Boolean {
        fun words(s: String) = DocSearch.terms(s).filter { t -> t.any { !it.isDigit() } }.toSet()
        val x = words(a); val y = words(b); val both = (x intersect y).size
        return both >= 3 && both * 10 >= (x union y).size * 6
    }

    /** Whether to think about an offer at all, before anything is read or asked. */
    fun open(steps: List<ToolStep>, errored: Boolean, offerOn: Boolean, mutedUntil: Long, now: Long, endedAt: Long, alreadyOffered: Boolean): Boolean =
        offerOn && !errored && !alreadyOffered && now >= mutedUntil && now - endedAt < FRESH_MS && steps.none { it.name == SkillTool.NAME } && worth(steps, before = true) != Worth.No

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
