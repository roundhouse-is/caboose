package app.caboose.agent

import android.content.Context
import app.caboose.data.*
import app.caboose.mem.MemHub
import app.caboose.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Keeps each turn small and the prompt prefix byte-stable, from what we learned about KV-cache reuse:
 *  - the system prompt is written once per chat and stored, never rebuilt (no clock, no live memory list in it)
 *  - the tool set is a pure function of the chat's own user messages, only ever grows, and keeps a fixed order
 *  - history is append-only; nothing slides. The chat is compacted once, late, into a summary
 *  - anything volatile (the time, memories that match this message) rides at the tail of the last user message
 */
class ContextEngine(private val ctx: Context) {
    private val dao = AppDb.get(ctx).dao()
    private val prefs = Prefs.get(ctx)

    // ---- system prompt -------------------------------------------------------------------------

    private fun template(tier: Tier): String = when (tier) {
        Tier.Minimal -> "You are Caboose, a phone assistant. Be brief and plain. Use a tool only when it helps, and say an action is done only if a tool result says so. Save lasting facts about the user with memory_save."
        else -> "You are Caboose, a personal assistant on the user's Android phone, connected to their Roundhouse. " +
            "Answer first and keep it short unless asked for more. Plain words, no filler, no emoji.\n" +
            "You have tools. Use them when they help; never say an action is done unless a tool result says so. " +
            "Phone actions (calendar, alarms, messages) open the system app and the user confirms there. " +
            "When you learn a lasting fact or preference about the user, call memory_save with one short sentence. Do not save passing details."
    }

    private suspend fun freeze(b: Budget): String {
        val s = prefs.value
        val now = ZonedDateTime.now()
        // With Mem on, its Working Memory is written once here and the local list is left out. If Mem is down, local memory is used.
        val bundle = MemHub.bundle(s)
        val mem = if (bundle != null) emptyList() else dao.memoriesOnce().take(b.memories).sortedBy { it.id }
        return buildString {
            append(template(b.tier)).append('\n')
            append("Chat started ").append(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH))).append(" (").append(now.zone.id).append(").\n")
            if (s.instructions.isNotBlank()) append("\nUser instructions:\n").append(s.instructions.trim()).append('\n')
            if (bundle != null) append("\nWorking memory from the user's Nowledge Mem:\n").append(bundle.trim()).append('\n')
            if (mem.isNotEmpty()) {
                append("\nKnown about the user:\n")
                mem.forEach { append("- ").append(it.text.take(200)).append('\n') }
            }
        }.trimEnd()
    }

    /** The system message: the frozen text, plus the summary once the chat has been compacted. */
    suspend fun system(convId: String, b: Budget): String {
        val c = dao.conversation(convId)
        val frozen = if (c != null && c.sys.isNotBlank()) c.sys else freeze(b).also { f -> if (c != null) dao.upsert(c.copy(sys = f)) }
        val summary = c?.summary.orEmpty()
        return if (summary.isBlank()) frozen else "$frozen\n\nEarlier in this chat:\n$summary"
    }

    // ---- tools ---------------------------------------------------------------------------------

    /** See [planTools] at top level; [extra] are tool names a sensor verdict added earlier in this chat. */
    fun planTools(all: List<ToolDef>, userTexts: List<String>, b: Budget, extra: Set<String> = emptySet()): List<ToolDef> =
        app.caboose.agent.planTools(all, userTexts, b, extra)

    // ---- tail ----------------------------------------------------------------------------------

    /** The volatile bits for this one message. Never written into the system prompt. */
    suspend fun tail(userText: String, system: String): String {
        val s = prefs.value
        return if (MemHub.active(s)) buildTail(userText, system, MemHub.matches(s, userText), ZonedDateTime.now(), ranked = true)
        else buildTail(userText, system, dao.memoriesOnce().map { it.text }, ZonedDateTime.now())
    }

    fun withTail(msg: JsonObject, tail: String): JsonObject = app.caboose.agent.withTail(msg, tail)

    // ---- compaction ----------------------------------------------------------------------------

    /** Summarise everything but the last few messages into the chat's rolling summary. Runs on a small model, in the background lane. */
    suspend fun compact(convId: String, b: Budget) = lock.withLock {
        val c = dao.conversation(convId) ?: return
        val msgs = dao.messagesOnce(convId).filter { it.id > c.summaryUpTo && (it.role == "user" || it.role == "assistant") && it.kind != "error" }
        if (msgs.size <= b.keepLast + 2) return
        val cut = msgs.dropLast(b.keepLast)
        val transcript = cut.joinToString("\n") { (if (it.role == "user") "User: " else "Assistant: ") + it.content.take(1_200) }
        val ask = "Update the running summary of this conversation in at most ${b.summaryWords} words. Keep facts, decisions, names, numbers, open tasks and the user's preferences. No preamble.\n\n" +
            (if (c.summary.isNotBlank()) "Summary so far:\n${c.summary}\n\n" else "") + "New messages:\n$transcript"
        val s = prefs.value
        val sb = StringBuilder()
        Rh(s).chat(Catalog.small(s.chatModel), JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", ask) })), null, "$convId-sum", intent = "background", maxTokens = 700) { if (it is ChatEvent.Delta) sb.append(it.text) }
        val text = sb.toString().trim()
        if (text.isNotBlank()) dao.conversation(convId)?.let { dao.upsert(it.copy(summary = text, summaryUpTo = cut.last().id)) }
    }

    companion object {
        private val lock = Mutex()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val core = mapOf(
            Tier.Minimal to listOf("web_search", "code_run", "memory_save"),
            Tier.Compact to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search"),
            Tier.Full to listOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search"),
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
        )

        private fun words(s: String) = Regex("[a-z0-9]{4,}").findAll(s.lowercase()).map { it.value }.toSet()

        /**
         * Which tools this chat carries. Pure in (the user's messages so far, the tool list, the budget):
         * the same chat always yields the same set in the same order, and a later message can only add to it.
         * That keeps the tool block, which sits at the head of the prompt, from changing between turns.
         */
        fun plan(all: List<ToolDef>, userTexts: List<String>, b: Budget): List<ToolDef> {
            val text = userTexts.joinToString("\n")
            val want = linkedSetOf<String>().apply { addAll(core.getValue(b.tier)); intents.forEach { (n, re) -> if (re.containsMatchIn(text)) add(n) } }
            val builtin = all.filter { it.group == "Built in" }
            val chosen = builtin.filter { it.name in want }.toMutableList()
            val remote = all.filter { it.group != "Built in" }.sortedBy { it.name }
            if (remote.isNotEmpty()) {
                val tw = words(text)
                remote.map { t -> t to (words(t.name.replace('_', ' ') + " " + t.label + " " + t.description).count { it in tw } + if (t.group.lowercase() in text.lowercase()) 3 else 0) }
                    .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<ToolDef, Int>> { it.second }.thenBy { it.first.name })
                    .forEach { (t, _) -> if (chosen.size < b.maxTools) chosen += t }
            }
            // Core tools win over intent extras when the cap bites, and the final order never changes.
            val order = builtin.map { it.name } + remote.map { it.name }
            val capped = if (chosen.size > b.maxTools) core.getValue(b.tier).mapNotNull { n -> chosen.firstOrNull { it.name == n } } + chosen.filter { it.name !in core.getValue(b.tier) } else chosen
            return capped.take(b.maxTools).sortedBy { order.indexOf(it.name) }
        }
    }
}
