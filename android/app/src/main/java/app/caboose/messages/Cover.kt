package app.caboose.messages

import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Whether what the user wrote for auto-send covers a message. The drafting model says so as well, but when measured it called
 * nearly everything covered, so its word alone never sends. Without a clear answer the draft waits for a tap.
 */
object Cover {
    const val ONLY = "Is this message only about the things the rule allows answering?"
    const val OTHER = "Does this message also ask about something else, beside what the rule is about?"
    /** From the measured set in docs/design/messages.md, section 8. They hold for the two wordings above only. */
    const val ONLY_AT = 0.65
    const val OTHER_AT = 0.5

    fun clear(only: Double?, other: Double?) = only != null && other != null && only >= ONLY_AT && other < OTHER_AT

    suspend fun judge(s: Settings, rule: String, text: String): Boolean {
        if (s.url.isBlank() || rule.isBlank()) return false
        val asked = buildJsonObject { put("only", Decide.noul(ONLY)); put("other", Decide.noul(OTHER)) }
        val r = Decide.of(s).scores(asked, buildJsonObject { put("rule", rule); put("message", text) }, 4_000, "background")
        return r is Scored.Of && clear(r.p("only"), r.p("other"))
    }
}
