package app.caboose.agent

import kotlinx.serialization.json.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val core = mapOf(
    Tier.Minimal to listOf("web_search", "code_run", "memory_save", UiShow.NAME),
    Tier.Compact to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", UiShow.NAME, "skill"),
    Tier.Full to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", UiShow.NAME, "skill"),
)
private val intents = listOf(
    "image_generate" to Regex("\\b(draw|drawing|image|picture|illustrat|render|logo|sketch|paint|wallpaper)", RegexOption.IGNORE_CASE),
    "calendar_add" to Regex("\\b(calendar|meeting|appointment|event|invite|schedule)", RegexOption.IGNORE_CASE),
    "alarm_set" to Regex("\\b(alarm|wake me|wake up)", RegexOption.IGNORE_CASE),
    "timer_set" to Regex("\\b(timer|countdown|in \\d+ ?(min|sec|hour))", RegexOption.IGNORE_CASE),
    "message_draft" to Regex("\\b(text|sms|message|whatsapp|tell (him|her|them|\\w+) )", RegexOption.IGNORE_CASE),
    "open_url" to Regex("(\\bopen\\b|\\blaunch\\b|https?://|\\bwebsite\\b)", RegexOption.IGNORE_CASE),
    "device_info" to Regex("\\b(battery|charging|wi-?fi|network|connection)", RegexOption.IGNORE_CASE),
    // Research and URL intent. Trigger words are listed in docs/architecture/research-and-subagents.md.
    "web_fetch" to Regex("(https?://|\\bwww\\.|\\b(this|that|the) (page|link|article|site|url)\\b)", RegexOption.IGNORE_CASE),
    "delegate" to Regex("\\b(delegate|in parallel|sub-?agents?|helpers?|at the same time|independently)\\b", RegexOption.IGNORE_CASE),
    "research" to Regex("\\b(research|investigate|deep dive|look into|literature|citations?|cite|sources|write-?up|report on|compare)\\b", RegexOption.IGNORE_CASE),
    // Browser lane: pages that need a login, clicks or forms.
    "browser_open" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|fill (in|out)|click (on|the)|web ?site)\\b", RegexOption.IGNORE_CASE),
    "browser_read" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in)\\b", RegexOption.IGNORE_CASE),
    "browser_click" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|click (on|the))\\b", RegexOption.IGNORE_CASE),
    "browser_type" to Regex("\\b(browse|browser|log ?in to|sign ?in to|log me in|sign me in|fill (in|out))\\b", RegexOption.IGNORE_CASE),
    "skill" to Regex("\\b(skills?|save this as|remember how|procedure|workflow)\\b", RegexOption.IGNORE_CASE),
    // Mail. Only present in the registry while an account is connected, so these words add nothing otherwise.
    "email_search" to Regex("\\b(e-?mails?|inbox|mailbox|gmail|unread|newsletters?|mail from)\\b", RegexOption.IGNORE_CASE),
    "email_read" to Regex("\\b(e-?mails?|inbox|mailbox|gmail|unread|newsletters?|mail from)\\b", RegexOption.IGNORE_CASE),
    "email_verification_code" to Regex("\\b(verification|one-?time|otp|2fa|passcode|security code|magic link|log ?in to|sign ?in to|log me in|sign me in|e-?mail(ed)? (me )?(a |the )?(code|link))\\b", RegexOption.IGNORE_CASE),
    "email_draft" to Regex("\\b(e-?mail|write to|reply to|draft (a |an )?(reply|message|mail))\\b", RegexOption.IGNORE_CASE),
    "email_send" to Regex("\\b(send (an? |the )?(e-?mail|mail|reply)|e-?mail (him|her|them|\\w+) |reply to)\\b", RegexOption.IGNORE_CASE),
    "email_watch" to Regex("\\b(tell me when|let me know when|notify me when|remind me if|no reply|hasn.t replied|watch (for )?(my )?(e-?mail|mail|inbox)|when .{1,30} (writes|e-?mails|replies))\\b", RegexOption.IGNORE_CASE),
) + app.caboose.automation.ScreenLane.intents

private fun words(s: String) = Regex("[a-z0-9]{4,}").findAll(s.lowercase()).map { it.value }.toSet()

private fun remoteScore(t: ToolDef, text: String, tw: Set<String>) =
    words(t.name.replace('_', ' ') + " " + t.label + " " + t.description).count { it in tw } + if (t.group.lowercase() in text.lowercase()) 3 else 0

/** Names of the tools one message asks for beyond the core set: intent words first, then remote keyword overlap by score. */
fun ruleHits(all: List<ToolDef>, text: String): List<String> {
    val builtin = all.filter { it.group == "Built in" || it.group == "Browser" || it.group == "Email" }.map { it.name }.toSet()
    val tw = words(text)
    val intent = intents.filter { (n, re) -> n in builtin && re.containsMatchIn(text) }.map { it.first }
    val remote = all.filter { it.group != "Built in" && it.group != "Browser" && it.group != "Email" }.map { t -> t to remoteScore(t, text, tw) }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<ToolDef, Int>> { it.second }.thenBy { it.first.name }).map { it.first.name }
    return intent + remote
}

/**
 * Which tools this chat carries. Pure in (the user's messages so far, the tool list, the budget, [extra]).
 * Tools are ranked by when they first became relevant: core, then [extra] (the sensor's earlier additions),
 * then each user message's hits in order. The cap keeps the head of that ranking, so a later message can
 * only add and can never push out a tool already carried. The result is returned in registry order, so the
 * tool block, at the head of the prompt, does not change between turns.
 */
fun planTools(all: List<ToolDef>, userTexts: List<String>, b: Budget, extra: Set<String> = emptySet()): List<ToolDef> {
    val present = all.map { it.name }.toSet()
    val ranked = linkedSetOf<String>()
    val base = core.getValue(b.tier).filter { it in present }
    // Where the cap leaves no room for it, skill takes the last core slot, but only for a first message that asks for it, so the choice stays fixed for the chat.
    val skillFirst = "skill" in present && "skill" !in base && b.maxTools <= base.size && userTexts.firstOrNull()?.let { "skill" in ruleHits(all, it) } == true
    if (skillFirst) { base.dropLast(1).forEach { ranked += it }; ranked += "skill"; ranked += base.last() } else base.forEach { ranked += it }
    extra.filter { it in present }.forEach { ranked += it }
    userTexts.forEach { t -> ruleHits(all, t).forEach { ranked += it } }
    val keep = ranked.take(b.maxTools).toSet()
    return all.filter { it.name in keep }
}

private val clock = Regex("\\b(today|tonight|tomorrow|yesterday|now|current|currently|time|date|day|week|weekend|morning|evening|remind|alarm|timer|schedule|deadline|later|soon|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\\d+ ?(am|pm|min|sec|hour))\\b", RegexOption.IGNORE_CASE)

/** The volatile suffix for one user message: the time when the message is time-related, up to three memories it mentions. */
fun buildTail(userText: String, system: String, memories: List<String>, now: ZonedDateTime, ranked: Boolean = false, skillHint: String = ""): String {
    val parts = mutableListOf<String>()
    if (clock.containsMatchIn(userText)) parts += "Now: " + now.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)) + " " + now.zone.id
    val tw = words(userText)
    if (tw.isNotEmpty() || ranked) {
        // [ranked] memories came from a search that already matched them to this message.
        val hits = memories.filter { it !in system && (ranked || words(it).any { w -> w in tw }) }.take(3)
        if (hits.isNotEmpty()) parts += "Also known: " + hits.joinToString("; ") { it.take(160) }
    }
    val bg = if (parts.isEmpty()) "" else "\n\n[Background, do not mention unless asked. ${parts.joinToString(" ")}]"
    return if (skillHint.isEmpty()) bg else "$bg\n\n$skillHint"
}

/** Appends [tail] to the first text part (or the plain string) of a user message; everything else is untouched. */
fun withTail(msg: JsonObject, tail: String): JsonObject {
    if (tail.isEmpty()) return msg
    return buildJsonObject {
        msg.forEach { (k, v) ->
            if (k != "content") put(k, v)
            else when (v) {
                is JsonPrimitive -> put("content", v.content + tail)
                is JsonArray -> {
                    var done = false
                    put("content", JsonArray(v.map { p ->
                        val o = p.jsonObject
                        if (!done && o["type"]?.jsonPrimitive?.contentOrNull == "text") { done = true; buildJsonObject { put("type", "text"); put("text", o["text"]!!.jsonPrimitive.content + tail) } } else p
                    }))
                }
                else -> put(k, v)
            }
        }
    }
}

/** Head and tail are kept with a fixed marker, so a capped result is the same bytes every time it is replayed. */
fun capResult(r: String, max: Int): String =
    if (r.length <= max) r else r.take(max * 2 / 3) + "\n…[${r.length - max} characters left out]…\n" + r.takeLast(max / 3)
