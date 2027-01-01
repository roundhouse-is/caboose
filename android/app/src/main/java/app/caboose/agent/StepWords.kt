package app.caboose.agent

import app.caboose.computer.JobArgs
import app.caboose.shop.ShopTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URI

/**
 * What one step of an answer did, in a sentence. The iPhone app has the same table, and `step-words.json` holds the cases of both.
 *
 * A tool, or a tool and the kind of its call, has lines to try in turn. "Added|Add" at the start is the word for a step that is done and
 * the one for any other. "{x}" is a value of the call, and a line counts only when all of them are there. A part in "[...]" is left out
 * when its value is missing, and a line made only of such parts needs one of them. A tool with no line that fits says nothing more than
 * its name does.
 */
object StepWords {
    private const val SERVER = "Used|Use a tool of a server you added"
    private const val OTHER = "Used|Use a tool"
    private const val SPAN = "[ from {from}][ to {to}]"

    private val table: Map<String, List<String>> = mapOf(
        "web_search" to listOf("Searched|Search the web for \"{query}\"[ near {place}]"),
        "web_fetch" to listOf("Looked|Look for \"{search}\" on {url}", "Read|Read a page on {url}[, parts {parts}]"),
        "code_run" to listOf("Ran|Run a program on \"{file}\""),
        "not_for_me" to listOf("Marked|Mark {name} as not for you"),
        "not_for_me:again" to listOf("Allowed|Allow {name} in suggestions again"),
        "memory_save" to listOf("Remembered|Remember \"{text}\""),
        "memory_search" to listOf("Looked|Look for \"{query}\" in About me"),
        "image_generate" to listOf("Drew|Draw {count_n} pictures of \"{prompt}\"", "Drew|Draw \"{prompt}\""),
        "calendar_add" to listOf("Prepared|Prepare {events} for the calendar"),
        "calendar_change" to listOf("Prepared|Prepare a change in the calendar"),
        "calendar_read" to listOf("Looked|Look for \"{words}\" in the calendar$SPAN", "Looked|Look at the calendar$SPAN"),
        "alarm_set" to listOf("Alarm for {clock}[, \"{label}\"]"),
        "timer_set" to listOf("Timer of {length}[, \"{label}\"]"),
        "reminder_add" to listOf("Reminder \"{title}\"[ for {due}]"),
        "message_draft" to listOf("Drafted|Draft a text to {to}[: \"{body}\"]"),
        "open_url" to listOf("Offered|Offer a link to {url}"),
        "research" to listOf("Looked|Look into \"{question}\""),
        "clip_make" to listOf("Made|Make a clip of \"{text}\""),
        "read_out" to listOf("Read|Read out {source}"),
        "document_read" to listOf("Looked|Look for \"{search}\" in \"{file}\"[, pages {pages}]", "Looked|Look for \"{search}\"[ on pages {pages}]", "Read|Read \"{file}\"[, pages {pages}]", "Read|Read pages {pages}"),
        "document_write" to listOf("Wrote|Write \"{name}\""),
        "bill_read" to listOf("Read|Read \"{file}\""),
        "letter_read" to listOf("Read|Read \"{attachment}\""),
        "contacts_read" to listOf("Looked|Look for \"{query}\" in your contacts"),
        "location_read" to listOf("Checked|Check how far it is[ from {from}] to {to}"),
        "maps_open" to listOf("Opened|Open the way to {to}[ {by}]", "Opened|Open a search for \"{search}\" near you"),
        "trip_follow" to listOf("Followed|Follow the way to {to}"),
        "trip_follow:stop" to listOf("Stopped|Stop following the trip"),
        "weather" to listOf("Checked|Check the weather in {place}"),
        "set_up_from_link" to listOf("Read|Read the page on {url}"),
        "watch" to listOf("Drafted|Draft a watch for \"{title}\"", "Drafted|Draft a watch for {url}", "Drafted|Draft a watch for \"{query}\""),
        "skill" to listOf("Used|Use the skill \"{name}\""),
        "email_search" to listOf("Searched|Search mail[ for \"{text}\"][ with \"{subject}\" in the subject][ from {from}][ to {to}][ after {after}][ before {before}][, only unread{unread}][, only with an attachment{has_attachment}]"),
        "email_read" to listOf("Opened|Open \"{attachment}\" from {id}", "Opened|Open \"{attachment}\" from a mail", "Read|Read {id}"),
        "email_verification_code" to listOf("Looked|Look for a sign-in code from {sender_hint}"),
        "email_draft" to listOf("Drafted|Draft \"{subject}\" to {to}"),
        "email_send" to listOf("Sent|Send \"{subject}\" to {to}"),
        "email_watch:add" to listOf("Added|Add the mail rule \"{rule}\"", "Added|Add a mail rule"),
        "email_watch:list" to listOf("Looked|Look at your mail rules"),
        "email_watch:remove" to listOf("Removed|Remove a mail rule"),
        "folder:read" to listOf("Searched|Search the mails of \"{name}\" for \"{search}\"", "Searched|Search the mails of the folder for \"{search}\"", "Read|Read the folder \"{name}\"", "Looked|Look into your folders"),
        "folder:note" to listOf("Noted|Note \"{words}\"[ in \"{name}\"]"),
        "folder:add" to listOf("Added|Add {mail} to \"{name}\"", "Added|Add {mail} to the folder", "Added|Add \"{paper}\" to \"{name}\"", "Added|Add \"{paper}\" to the folder", "Added|Add a mail or a paper to the folder"),
        "folder:change" to listOf("Changed|Change \"{entry}\" to \"{words}\"", "Changed|Change an entry to \"{words}\"", "Changed|Change an entry of the folder"),
        "folder:remove" to listOf("Took|Take {mail} out of the folder", "Took|Take \"{entry}\" out of the folder", "Took|Take something out of the folder"),
        "folder:move" to listOf("Moved|Move {mail} to \"{to}\"", "Moved|Move \"{entry}\" to \"{to}\"", "Moved|Move something to \"{to}\""),
        "folder:move new" to listOf("Moved|Move {mail} to a new folder", "Moved|Move \"{entry}\" to a new folder", "Moved|Move something to a new folder"),
        "folder:move none" to listOf("Took|Take {mail} out of every folder", "Took|Take \"{entry}\" out of every folder", "Took|Take something out of every folder"),
        "folder:tidy" to listOf("Read|Read all open folders again{all}", "Read|Read the folder \"{name}\" again", "Read|Read the folder again"),
        // It only shows an offer, and the person makes the folder with a tap.
        "folder:start" to listOf("Looked|Look for mails for a folder \"{name}\"", "Looked|Look for mails for a new folder"),
        "folder:plan" to listOf("Planned|Plan a day of \"{name}\"", "Planned|Plan a day of the trip"),
        "folder:undo" to listOf("Took|Take back the last change"),
        "folder:doctor" to listOf("Saved|Save a doctor in your health folder"),
        "shop:watch" to listOf("Drafted|Draft a price watch for \"{name}\"", "Drafted|Draft a price watch for a page on {link}", "Drafted|Draft a price watch"),
        "shop:check" to listOf("Checked|Check a listing on {link}", "Checked|Check a listing"),
        "shop:ideas" to listOf("Gathered|Gather gift ideas for {for}", "Gathered|Gather gift ideas"),
        "shop:track" to listOf("Changed|Change the parcel number of \"{order}\"", "Changed|Change a parcel number"),
        "doctors" to listOf("Looked|Look for {kind}[ near {place}]"),
        "computer_files" to listOf("Looked|Look for \"{find}\" in {folder} on your computer", "Looked|Look into {folder} on your computer", "Looked|Look at the folders of your computer"),
        "computer_job:smaller" to listOf("Made|Make photos smaller on your computer"),
        "computer_job:turn" to listOf("Turned|Turn photos on your computer"),
        "computer_job:jpeg" to listOf("Turned|Turn photos into JPEG on your computer"),
        "computer_job:png" to listOf("Turned|Turn photos into PNG on your computer"),
        "computer_job:join" to listOf("Joined|Join PDFs on your computer"),
        "computer_job:split" to listOf("Split|Split a PDF on your computer"),
        "computer_job:zip" to listOf("Packed|Pack files on your computer"),
        "computer_job:unzip" to listOf("Unpacked|Unpack a zip on your computer"),
        "computer_job:put" to listOf("Put|Put files into {folder} on your computer"),
        "computer_sort" to listOf("Sorted|Sort {folder} on your computer by {by}"),
        "computer_website:open" to listOf("Opened|Open {address} on your computer"),
        "computer_website:look" to listOf("Read|Read the page on your computer"),
        "computer_website:follow" to listOf("Opened|Open a link on your computer"),
        "computer_website:back" to listOf("Went|Go back a page on your computer"),
        "computer_website:close" to listOf("Closed|Close the page on your computer"),
        "computer_act:type" to listOf("Typed|Type \"{text}\" on the page"),
        "computer_act:choose" to listOf("Chose|Choose \"{text}\" on the page"),
        "computer_act:tick" to listOf("Ticked|Tick something on the page"),
        "computer_act:secret" to listOf("Asked|Ask you for a password or a code"),
        "computer_act:press" to listOf("Pressed|Press something on the page"),
        "messages_read" to listOf("Read|Read the chat with {chat}"),
        "messages_draft" to listOf("Drafted|Draft a reply to {chat}"),
        "browser_open" to listOf("Opened|Open {url}"),
        "nowledge_mem__search" to listOf("Looked|Look for \"{query}\" in Nowledge Mem"),
        "nowledge_mem__save" to listOf("Saved|Save \"{content}\" to Nowledge Mem"),
        "chats_search" to listOf("Looked|Look for \"{words}\" in past chats$SPAN", "Looked|Look at past chats$SPAN"),
    )

    /** Calls that change or make something, and that can end well without doing it: the tool then says in words why not. */
    private val changes = setOf("folder:note", "folder:add", "folder:change", "folder:remove", "folder:move", "folder:move new", "folder:move none", "folder:undo", "folder:doctor",
        "shop:watch", "shop:ideas", "shop:track", "trip_follow", "trip_follow:stop", "computer_sort", "computer_act:press") +
        listOf("smaller", "turn", "jpeg", "png", "join", "split", "zip", "unzip", "put").map { "computer_job:$it" }

    /** Tools whose name says it all, or whose values are only for the model: a place on a page, the name of a tool, a setting. */
    private val silent = setOf("device_info", "delegate", "ui_show", "more_tools", "app_status", "app_change", "browser_read", "browser_click", "browser_type", "screen")

    /** Labels that are not the tool's name with dots. */
    private val labels = mapOf("phone.open" to "open_url", ShopTool.LABEL to ShopTool.NAME, app.caboose.watch.WatchTool.LABEL to app.caboose.watch.WatchTool.NAME, "Find a doctor" to "doctors", MoreTools.LABEL to MoreTools.NAME,
        "Nowledge Mem/search" to "nowledge_mem__search", "Nowledge Mem/save" to "nowledge_mem__save", "App change" to "app_change")

    /** The name of a tool by its label, as a saved step has it. */
    internal fun name(tool: String) = labels[tool] ?: tool.replace('.', '_').takeIf { n -> '/' !in tool && (n in silent || n in table || table.keys.any { it.startsWith("$n:") }) } ?: tool
    fun known(tool: String): Boolean = name(tool).let { n -> n in silent || n in table || table.keys.any { it.startsWith("$n:") } }

    /** [names] gives the words for ids, see [IdWords]. [acted]: the call did what it was made for, see [ToolStep.acted]. When nobody knows, the step claims neither and shows what was asked for. */
    fun say(tool: String, args: String, done: Boolean, names: Map<String, String> = emptyMap(), acted: Boolean? = null): String {
        val name = name(tool)
        if (!known(tool)) return verb(if ('/' in tool || "__" in tool) SERVER else OTHER, done) + "."
        if (name in silent) return ""
        val a = runCatching { Json.parseToJsonElement(args).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            .let { a -> (a["folder"] as? JsonPrimitive)?.takeIf { name.startsWith("computer_") && it.isString }?.let { JsonObject(a + ("folder" to JsonPrimitive(JobArgs.shown(it.content)))) } ?: a }
        val key = "$name:${kind(name, a)}".takeIf { it in table } ?: name
        if (done && acted == null && key in changes) return IdWords.plain(ToolNames.args(if (name.startsWith("computer_")) a.toString() else args), names, values = true)
        val line = table[key].orEmpty().firstNotNullOfOrNull { fill(it, name, a, names) } ?: return ""
        return if (done && acted == false && (key in changes || key == "memory_save")) "Asked to " + verb(line, false).replaceFirstChar(Char::lowercaseChar) else verb(line, done)
    }

    private val stop = setOf("stop", "end", "cancel")
    private fun plain(a: JsonObject, key: String) = (a[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun kind(name: String, a: JsonObject): String = when (name) {
        "not_for_me" -> if (plain(a, "again").lowercase() in setOf("yes", "true")) "again" else ""
        "trip_follow" -> if (plain(a, "to").lowercase() in stop) "stop" else ""
        "folder" -> plain(a, "action") + plain(a, "to").lowercase().let { if (plain(a, "action") == "move" && it in setOf("new", "none")) " $it" else "" }
        "computer_job", "computer_website", "computer_act" -> plain(a, "do")
        else -> plain(a, "action")
    }

    private val both = Regex("^(\\w+)\\|(\\w+)")
    private fun verb(line: String, done: Boolean) = both.replace(line) { it.groupValues[if (done) 1 else 2] }

    private val part = Regex("\\[([^\\]]*)]")
    private val slot = Regex("\\{(\\w+)\\}")
    private fun fill(line: String, name: String, a: JsonObject, names: Map<String, String>): String? {
        val must = part.replace(line, "")
        if (slot.findAll(must).any { value(name, it.groupValues[1], a, names) == null }) return null
        val some = part.findAll(line).any { p -> slot.findAll(p.value).all { value(name, it.groupValues[1], a, names) != null } }
        if (!some && !slot.containsMatchIn(must) && part.containsMatchIn(line)) return null
        // The values are put in once, so that one with braces or brackets of its own stays as it is.
        return Regex("\\[([^\\]]*)]|\\{\\w+\\}").replace(line) { m ->
            fun put(s: String): String? { var gone = false; val t = slot.replace(s) { value(name, it.groupValues[1], a, names) ?: "".also { gone = true } }; return t.takeUnless { gone } }
            put(if (m.value.startsWith("[")) m.groupValues[1] else m.value).orEmpty()
        }
    }

    /** An entry, a folder or a mail of a folder. Only the folder tool is given one, and not in its words: "B12" in a search is a word. */
    private val id = Regex("[efm]\\d{1,9}", RegexOption.IGNORE_CASE)
    private val idKeys = setOf("name", "entry", "to")
    private val ways = mapOf("walk" to "on foot", "bike" to "by bike", "transit" to "by public transport", "drive" to "by car")

    /** A value of the call for a person, or null when it is missing or only the model can read it. */
    private fun value(tool: String, key: String, a: JsonObject, names: Map<String, String>): String? {
        val v = a[key]
        return when (key) {
            "clock" -> { val h = number(a["hour_n"]) ?: return null; "%02d:%02d".format(java.util.Locale.ROOT, h, number(a["minute_n"]) ?: 0) }
            "length" -> number(a["seconds_n"])?.takeIf { it > 0 }?.let { ToolNames.duration(it) + if (ToolNames.duration(it).startsWith("1 ")) "" else "s" }
            "count_n" -> number(v)?.takeIf { it > 1 }?.toString()
            "events" -> (list(v) ?: listOfNotNull(words(a["title"], names))).takeIf { it.isNotEmpty() }?.joinToString(", ") { "\"$it\"" }
            "rule" -> words((v as? JsonObject)?.get("label"), names)
            "id", "mail" -> plain(a, key).split(',').mapNotNull { names[it.trim().lowercase()] }.takeIf { it.isNotEmpty() }?.let { l -> (if (l.size == 1) "the mail " else "the mails ") + l.joinToString(", ") { "\"$it\"" } }
            "by" -> plain(a, key).lowercase().let { if (tool == "computer_sort") it.ifEmpty { null } else ways[it] }
            "attachment" -> words(v, names)?.takeUnless { it.all(Char::isDigit) }
            "source" -> words(v, names)?.takeUnless { it.startsWith("$") || it == "answer" }
            // A switch, which a model may also send as text.
            "unread", "has_attachment", "all" -> "".takeIf { plain(a, key).lowercase().let { it == "true" || key == "all" && it == "yes" } }
            // An id that has no name yet is still an id.
            in idKeys -> words(v, names)?.takeUnless { tool == "folder" && id.matches(it) }
            else -> if (v is JsonArray) list(v)?.takeIf { it.isNotEmpty() }?.joinToString(", ") else words(v, names)
        }
    }
    private fun number(v: JsonElement?) = (v as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull()?.toInt() }
    private fun list(v: JsonElement?): List<String>? = (v as? JsonArray)?.mapNotNull { words((it as? JsonObject)?.get("title") ?: it, emptyMap()) }

    private fun words(v: JsonElement?, names: Map<String, String>): String? {
        val p = v as? JsonPrimitive ?: return null
        if (!p.isString) return if (p.booleanOrNull == true) "" else if (p.booleanOrNull == false) null else p.contentOrNull
        val t = p.content.replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.startsWith("mailref:")) return null
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) return if (' ' in t) null else host(t)
        val said = IdWords.plain(t, names)
        if (IdWords.any(t) && said in setOf("the mail", "The mail")) return null
        return ToolNames.time(said).let { if (it.length > 160) it.take(160) + "…" else it }
    }
    /** The site of an address. A number, a name without a dot or a name of the home network is a server, not a site. */
    private fun host(url: String): String? = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")?.lowercase()
        ?.takeIf { h -> '.' in h && ':' !in h && h.substringAfterLast('.').any(Char::isLetter) && h.substringAfterLast('.') !in setOf("local", "lan", "internal", "localhost") }
}
