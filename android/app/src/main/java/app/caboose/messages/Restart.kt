package app.caboose.messages

import app.caboose.net.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * What a button needs when the process that made the draft has ended. It rides in the button's own intent, so the system
 * holds it and drops it with the notification, and nothing is written to storage. The incoming message is left out: it is
 * read again from the messaging app's notification, if that is still up.
 */
@Serializable
data class Kept(val contactId: String, val name: String, val app: MsgApp, val key: String, val draft: String, val undoSecs: Int = 0) {
    fun encode(): String = Json.encodeToString(this)

    fun pending(id: Int, contact: Contact?, found: Original?, now: Long) =
        Pending(id, contact ?: Contact(contactId, name), app, key, found?.reply, null, found?.text.orEmpty(), draft, null, now).also { it.undoSecs = undoSecs }

    companion object {
        fun of(p: Pending) = Kept(p.contact.id, p.contact.name, p.app, p.key, p.draft, p.undoSecs)
        fun decode(s: String?): Kept? = s?.let { runCatching { Json.decodeFromString<Kept>(it) }.getOrNull() }
    }
}

/** The messaging app's own notification, as far as a reply needs it. */
class Original(val reply: android.app.Notification.Action?, val text: String)

/** What a look for that notification found. [Unsure]: the system has not connected Caboose to the notifications yet. */
sealed interface Look {
    class Found(val original: Original) : Look
    data object Gone : Look
    data object Unsure : Look
}

object Restart {
    const val HELD = "Caboose restarted, so it did not send this by itself."

    /**
     * The undo window ran out and the process that checked the message is gone, so nothing is sent without a tap.
     * The draft is offered again, unless the message's notification has gone: then the user has seen it there.
     */
    fun offersAgain(look: Look) = look != Look.Gone

    fun notSent(name: String, app: String, text: String) =
        "Caboose can no longer reply to $name from here. Open $app and paste it: your text is copied." + if (text.isBlank()) "" else "\n\n$text"
}
