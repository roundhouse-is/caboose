package app.caboose.agent

import android.content.SharedPreferences
import app.caboose.net.McpTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * What a person reads for a tool. The names and labels in [ToolDef] go to the model and are keys in stored steps, so they
 * stay as they are and only the screen uses these words.
 */
object ToolNames {
    private val plain = mapOf(
        "web.search" to "Search the web", "web.fetch" to "Read a web page", "code.run" to "Run code", "research" to "Research a question",
        "delegate" to "Work on several tasks at once", "memory.save" to "Keep in About me", "memory.search" to "Search About me", PastChats.LABEL to "Look in past chats",
        "image.generate" to "Draw an image", ClipTool.LABEL to "Make an audio clip", ReadOut.LABEL to "Read out a page or file", "document.read" to "Read a file or document", "document.write" to "Write a document", app.caboose.bills.BillTool.LABEL to "Read a bill", app.caboose.letters.LetterTool.LABEL to "Read a letter", "device.info" to "Battery and network", "calendar.add" to "Add to calendar", "calendar.change" to "Change the calendar", "calendar.read" to "Read the calendar", "contacts.read" to "Read contacts",
        "location.read" to "Find where you are", app.caboose.weather.WeatherTool.LABEL to "Weather", app.caboose.skills.SetUpLink.LABEL to "Set up from a link", app.caboose.notforme.NotForMeTool.LABEL to "Not for me", "maps.open" to "Open the maps app", "trip.follow" to "Follow a trip",
        "alarm.set" to "Set an alarm", "reminder.add" to "Set a reminder", "timer.set" to "Start a timer", "message.draft" to "Draft a text", "phone.open" to "Offer a link", "messages.read" to "Read kept chats", "messages.draft" to "Draft a reply",
        "email.search" to "Search mail", "email.read" to "Read an email", "email.verification_code" to "Find a sign-in code",
        "email.draft" to "Draft an email", app.caboose.shop.ShopTool.LABEL to "Help with shopping", app.caboose.shop.ShopTool.NAME to "Help with shopping", app.caboose.watch.WatchTool.LABEL to "Watch a page or topic", app.caboose.watch.WatchTool.NAME to "Watch a page or topic", "email.send" to "Send an email", "email.watch" to "Watch for mail", "folder" to "Use a folder",
        "browser.open" to "Open a page", "browser.read" to "Read the open page", "browser.click" to "Click on the page",
        "browser.type" to "Type on the page", "screen" to "Use another app", "skill" to "Skills", UiShow.LABEL to "Show a card", MoreTools.LABEL to "Get more tools",
        "computer.files" to "Look at your computer", "computer.job" to "Do a job on your computer", "computer.sort" to "Sort a folder on your computer", "computer.website" to "Read a website on your computer", "computer.act" to "Use a website on your computer",
        "app.status" to "Read Caboose's state", "app.change" to "Change an app setting", "app_status" to "Read Caboose's state", "app_change" to "Change an app setting",
        "Nowledge Mem/search" to "Search Nowledge Mem", "Nowledge Mem/save" to "Save to Nowledge Mem",
    )

    /** The titles servers give their tools, by [ToolDef.label]. They are for the screen only and never go into the tool block. */
    private val titles = ConcurrentHashMap<String, String>()
    @Volatile private var kept: SharedPreferences? = null
    /** Brings back the titles of the last run, so an older chat reads the same before its server has answered. */
    fun attach(sp: SharedPreferences) { sp.all.forEach { (k, v) -> if (v is String) titles.putIfAbsent(k, v) }; kept = sp }

    /** [tools] is the whole list of [server], so a title it no longer gives is dropped. */
    fun learn(server: String, tools: List<McpTool>) {
        // One short line: an approval shows it, so it must not be able to push the server's name or the values out of sight.
        val now = tools.associate { "$server/${it.name}" to it.title.replace(Regex("\\s+"), " ").trim().take(60) }.filterValues { it.isNotBlank() }
        val old = titles.filterKeys { it.substringBefore('/') == server }
        if (now == old) return
        (old.keys - now.keys).forEach(titles::remove); titles.putAll(now)
        kept?.edit()?.apply { (old.keys - now.keys).forEach(::remove); now.forEach { (k, v) -> putString(k, v) } }?.apply()
    }

    /** [label] is a [ToolDef.label], or a [ToolDef.name] when the step called a tool that was not on offer. A server's tool has the title its server gives it, else its name in words. */
    fun plain(label: String): String = plain[label] ?: plain[label.replaceFirst('_', '.')] ?: titles[label] ?: when {
        '/' in label -> words(label.substringAfter('/'))
        "__" in label -> words(label.substringAfter("__"))
        else -> label
    }
    /** The added server a tool is on, or null for the app's own. */
    fun server(label: String): String? = label.substringBefore('/').takeIf { '/' in label && label !in plain }
    /** [plain] with the server, for where nothing else says which one. */
    fun full(label: String): String = plain(label) + server(label)?.let { " on $it" }.orEmpty()
    /** "read_wiki_structure" and "readWikiStructure" as "Read wiki structure". */
    private fun words(name: String): String = split(name).replaceFirstChar { it.uppercase() }.ifBlank { name }
    private fun split(name: String) = name.replace(Regex("[_-]+"), " ").replace(Regex("(?<=[a-z0-9])[A-Z](?=[a-z])")) { " " + it.value.lowercase() }.trim()

    /** Arguments of the app's own tools whose names are for the model. The tool block keeps them, so only the screen says it in words. */
    private val said = mapOf("seconds_n" to "length", "hour_n" to "hour", "minute_n" to "minute", "index_n" to "number", "metres_n" to "metres", "count_n" to "pictures")
    private fun arg(k: String, v: JsonElement): Pair<String, String> {
        val p = v as? JsonPrimitive
        return (said[k] ?: split(k)) to (p?.intOrNull?.takeIf { k == "seconds_n" }?.let { duration(it) + if (it in setOf(1, 60, 3600)) "" else "s" } ?: p?.contentOrNull?.let(::time) ?: titles(v) ?: v.toString())
    }

    /** A list of things that have a title, by those titles. */
    private fun titles(v: JsonElement): String? = (v as? kotlinx.serialization.json.JsonArray)?.map { ((it as? JsonObject)?.get("title") as? JsonPrimitive)?.contentOrNull ?: return null }?.joinToString(", ")

    /** What a call that waits for a yes would do: its name on the first line, then one line for each value. */
    fun ask(label: String, a: JsonObject): String = (listOf(full(label)) + given(a).map { (k, v) -> arg(k, v).let { (name, text) -> "$name: ${short(text)}" }.replaceFirstChar { it.uppercase() } }).joinToString("\n")
    private fun short(text: String): String = text.replace(Regex("\\s+"), " ").let { if (it.length > 200) it.take(200) + "…" else it }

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
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    /** "Sat 19 Dec, 19:30" for the local time a model writes, "Sat 19 Dec" for a day. Anything else is shown as it came. */
    fun time(iso: String?): String = iso?.let { runCatching { stamp.format(LocalDateTime.parse(it)) }.recoverCatching { _ -> day.format(LocalDate.parse(it)) }.getOrDefault(it) }.orEmpty()
    /** A call's arguments in words: "title: Dinner with Sam, start: Sat 19 Dec, 19:30". */
    fun args(json: String): String = runCatching {
        given(Json.parseToJsonElement(json).jsonObject).joinToString(", ") { (k, v) -> arg(k, v).let { (name, text) -> "$name: $text" } }
    }.getOrDefault(json).take(160)

    /** The arguments that say something: an empty text, an empty list and a switch left off are what the call does without them. */
    fun given(a: JsonObject): List<Map.Entry<String, JsonElement>> = a.entries.filter { (k, v) ->
        // What the tool does says that already.
        if (k == app.caboose.place.PlaceTools.OWN_WAY) false else when (v) {
            is kotlinx.serialization.json.JsonNull -> false
            is JsonPrimitive -> if (v.isString) v.content.isNotBlank() else v.booleanOrNull != false
            is kotlinx.serialization.json.JsonArray -> v.isNotEmpty()
            is JsonObject -> v.isNotEmpty()
        }
    }

    fun duration(seconds: Int): String = when {
        seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} hour"
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} minute"
        else -> "$seconds second"
    }
}
