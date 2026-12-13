package app.caboose.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What a person reads for a tool. The names and labels in [ToolDef] go to the model and are keys in stored steps, so they
 * stay as they are and only the screen uses these words.
 */
object ToolNames {
    private val plain = mapOf(
        "web.search" to "Search the web", "web.fetch" to "Read a web page", "code.run" to "Run code", "research" to "Research a question",
        "delegate" to "Work on several tasks at once", "memory.save" to "Save to memory", "memory.search" to "Search memory",
        "image.generate" to "Draw an image", "device.info" to "Battery and network", "calendar.add" to "Add to calendar",
        "alarm.set" to "Set an alarm", "timer.set" to "Start a timer", "message.draft" to "Draft a text", "phone.open" to "Open a link",
        "email.search" to "Search mail", "email.read" to "Read an email", "email.verification_code" to "Find a sign-in code",
        "email.draft" to "Draft an email", "email.send" to "Send an email", "email.watch" to "Watch for mail",
        "browser.open" to "Open a page in the browser", "browser.read" to "Read the open page", "browser.click" to "Click on the page",
        "browser.type" to "Type on the page", "screen" to "Use another app", "skill" to "Skills", UiShow.LABEL to "Show a card", MoreTools.LABEL to "Get more tools",
        "Nowledge Mem/search" to "Search Nowledge Mem", "Nowledge Mem/save" to "Save to Nowledge Mem",
    )

    /** [label] is a [ToolDef.label], or a [ToolDef.name] when the step called a tool that was not on offer. A server's own tool keeps the name its server gave it. */
    fun plain(label: String): String = plain[label] ?: plain[label.replaceFirst('_', '.')] ?: label

    /** The same for a list of what a chat did: several steps in the browser are one thing, a card is part of the answer, and getting a tool is not yet doing anything. */
    fun did(label: String): String = when {
        label == UiShow.LABEL || label == MoreTools.LABEL -> ""
        label.startsWith("browser.") -> "Used the browser"
        label == "screen" -> "Used another app"
        label == "skill" -> "Used a skill"
        '/' in label && label !in plain -> "Used " + label.substringBefore('/')
        else -> plain(label)
    }
    fun known(label: String): Boolean = label in plain

    private val stamp = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)
    /** "Sat 19 Dec, 19:30" for the local time a model writes. Anything else is shown as it came. */
    fun time(iso: String?): String = iso?.let { runCatching { stamp.format(LocalDateTime.parse(it)) }.getOrDefault(it) }.orEmpty()
    /** A call's arguments in words: "title: Dinner with Sam, start: Sat 19 Dec, 19:30". */
    fun args(json: String): String = runCatching {
        Json.parseToJsonElement(json).jsonObject.entries.joinToString(", ") { (k, v) -> "${k.replace('_', ' ')}: " + ((v as? JsonPrimitive)?.contentOrNull?.let(::time) ?: v.toString()) }
    }.getOrDefault(json).take(160)

    fun duration(seconds: Int): String = when {
        seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} hour"
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} minute"
        else -> "$seconds second"
    }
}
