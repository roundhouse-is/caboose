package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Decide
import app.caboose.ui.Quote
import app.caboose.ui.splitDocs
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/**
 * What a chat has read that the person did not write. A fact that the model wants to keep may then be from there and not from the person, so
 * it is kept at once only when they said it or asked for it. [from] is in the words of the card, [earlier] what the person wrote before
 * their newest message, newest first, and [before] the answer above that message. Both apps run the cases of `outside.json`.
 */
data class Outside(val from: String, val earlier: String = "", val before: String = "") {
    fun state(message: String): JsonObject = buildJsonObject {
        put("message", message.take(MOST))
        if (earlier.isNotEmpty()) put("earlier", earlier.take(MOST))
        if (before.isNotEmpty()) put("before", before.take(500))
    }

    companion object {
        private const val MOST = 1_500
        const val PHOTO = "a photo"; const val FILE = "a file"; const val FOLDER = "a folder"; const val CALENDAR = "the calendar"; const val CHAT = "another chat"; const val MANY = "what was read in this chat"
        private const val MAIL = "a mail"; private const val PAGE = "the web"

        private val named = mapOf(
            "email_search" to MAIL, "email_read" to MAIL, "email_verification_code" to MAIL,
            "web_search" to PAGE, "web_fetch" to PAGE, "browser_open" to PAGE, "browser_read" to PAGE, "browser_click" to PAGE, "browser_type" to PAGE, "research" to PAGE, "doctors" to PAGE, "shop" to PAGE, "watch" to PAGE, "set_up_from_link" to PAGE,
            "document_read" to FILE, "bill_read" to FILE, "letter_read" to FILE,
            "folder" to FOLDER, "calendar_read" to CALENDAR, "messages_read" to "a message", "chats_search" to CHAT,
        )
        /** What these say is from the app itself or already of the person. A tool that is in neither list may say anything. */
        private val own = setOf("memory_save", "memory_search", MemTools.SEARCH, MemTools.SAVE, "Nowledge Mem/search", "Nowledge Mem/save", "not_for_me", "image_generate", "calendar_add", "calendar_change", "reminder_add",
            "alarm_set", "timer_set", "message_draft", "messages_draft", "email_draft", "email_send", "email_watch", "open_url", "read_out", "clip_make", "ui_show", "more_tools", "skill", "device_info", "location_read",
            "trip_follow", "maps_open", "weather", "contacts_read", "document_write", "app_status", "app_change")

        /** What [tool] reads, by its name or its label, or null when it brings no words of others. */
        fun reads(tool: String): String? = StepWords.name(tool).let { n -> named[n] ?: if (n in own) null else MANY }

        /** [turns] hold what each message and its answer brought, the oldest first. The newest that brought something names it. */
        fun from(turns: List<Set<String>>): String? = turns.lastOrNull { it.isNotEmpty() }?.let { it.singleOrNull() ?: MANY }

        /** [now] are the steps of the answer that is being written. [folder]: the message went out with a folder of the person, [photo]: with a picture that is no message, as what the camera of Live sees. */
        fun of(history: List<Message>, now: List<ToolStep>, folder: Boolean, photo: Boolean = false): Outside? {
            val turns = mutableListOf(mutableSetOf<String>())
            fun add(steps: List<ToolStep>) = steps.filter { it.status == "done" || it.status == "running" }.mapNotNullTo(turns.last()) { reads(it.name) }
            history.forEach { m ->
                if (m.role == "user") {
                    turns += mutableSetOf<String>()
                    if (m.kind == "image") turns.last() += PHOTO
                    if (given.containsMatchIn(m.content) || app.caboose.docs.DocMessage.gone(m.content)) turns.last() += FILE
                } else m.toolJson?.let { j -> runCatching { app.caboose.net.Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }?.let(::add)
            }
            add(now); if (folder) turns.last() += FOLDER; if (photo) turns.last() += PHOTO
            val asked = history.indexOfLast { it.role == "user" }
            return Outside(from(turns) ?: return null,
                history.take(asked.coerceAtLeast(0)).filter { it.role == "user" }.map { typed(splitDocs(it.content).first) }.filter { it.isNotEmpty() }.asReversed().joinToString("\n"),
                history.take(asked.coerceAtLeast(0)).lastOrNull { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }?.content?.trim().orEmpty())
        }
        /** The words of a message without the part of an answer that it is about: the model wrote that, and it may be from a paper. */
        fun typed(message: String) = Quote.split(message).second.trim()
        /** Words that were pasted are those of the person, see [app.caboose.docs.DocText.wrap]. */
        private val given = Regex("<attached_file [^>\\n]*trust=\"untrusted\">")

        private const val HALF = 0.5
        fun saidIt(fact: String) = "Does the user themselves say this about themselves, in `message` or `earlier`, in whatever words or language: \"${fact.take(300)}\"?"
        fun wanted(fact: String) = "The user showed the assistant something, and it says: \"${fact.take(300)}\". Does the user want the assistant to remember, save or keep this, as `message` says, or as they agree to an offer in `before`? A wish to remember all of what they showed counts, and so do few words in any language, such as \"remember\", \"keep this\", \"note my number\" or \"don't forget it\". No when they only ask about it, want a reminder, a reply or a file made of it, or ask to remember something else, such as a thing that they say about themselves."
        /** Both in one, for the chat model where no decision model answers. */
        fun either(fact: String) = "Does the user say this about themselves in `message` or `earlier`, or ask in `message` to remember it or what a photo, file, mail or page says: \"${fact.take(300)}\"? Answer no when they only ask about it."
        fun questions(fact: String): JsonObject = buildJsonObject { put("said", Decide.noul(saidIt(fact))); put("wanted", Decide.noul(wanted(fact))) }
        /** Whether a fact is the person's to keep at once. Null when no decision model said it. */
        fun theirs(said: Double?, wanted: Double?): Boolean? = if (said == null && wanted == null) null else (said ?: 0.0) >= HALF || (wanted ?: 0.0) >= HALF
    }
}

/** A fact that waits for the word of the person, as it is kept in the chat. */
@Serializable
data class MemoryOffer(val text: String, val topic: String = "", val from: String = "", val state: String = OPEN) {
    fun encode(): String = app.caboose.net.Json.encodeToString(this)
    companion object {
        const val KIND = "memory_offer"; const val OPEN = ""; const val NO = "no"
        const val ASK = "Remember this?"; const val YES = "Keep"; const val NOT = "No, thanks"
        /** These hold words of the person too, so the card does not say that they are not. */
        private val mixed = setOf(Outside.FOLDER, Outside.CALENDAR, Outside.CHAT, Outside.MANY)
        fun line(from: String) = if (from in mixed) "From $from" else "From $from, not from you"
        fun of(m: Message): MemoryOffer? = if (m.kind != KIND) null else runCatching { app.caboose.net.Json.decodeFromString<MemoryOffer>(m.content) }.getOrNull()
    }
}
