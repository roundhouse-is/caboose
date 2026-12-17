package app.caboose.messages

import kotlinx.serialization.Serializable
import java.security.MessageDigest

enum class MsgApp { WhatsApp, Sms }

@Serializable
data class Quiet(val fromHour: Int = 22, val toHour: Int = 7)

@Serializable
data class Contact(
    val id: String,
    val name: String,
    /** Conversation id the system gives the notification. Bound on first match when blank. */
    val convId: String = "",
    /** The conversation in each app, for someone who writes in more than one. */
    val ids: Map<MsgApp, String> = emptyMap(),
    val apps: Set<MsgApp> = setOf(MsgApp.WhatsApp),
    val group: Boolean = false,
    /** How replies to this person should sound, in the user's words. */
    val style: String = "",
) {
    /** Blank until a message came. The old single id belongs to the one app the person had then. */
    fun conv(app: MsgApp): String = ids[app] ?: if (apps.size == 1) convId else ""
    fun bind(app: MsgApp, id: String) = copy(convId = "", ids = apps.associateWith(::conv).filterValues { it.isNotBlank() } + if (id.isBlank()) emptyMap() else mapOf(app to id))
    fun with(app: MsgApp, id: String) = bind(app, id).copy(apps = apps + app)
}

/** What the gateway said about one message. [ok] is false for any error, timeout or unparsable answer. */
data class Verdict(
    val ok: Boolean,
    val needsReply: Boolean = false,
    val sensitive: Boolean = false,
    val draft: String = "",
)

object Limits {
    const val MAX_DRAFT = 500
    const val STYLE_MAX = 160
    const val CALLS_PER_MINUTE = 6
    const val CHECKS_PER_MINUTE = 30
}

/** Shared quiet-hours check used by missed-call cards and folder reminders. */
object Gate {
    fun inQuiet(q: Quiet?, hour: Int): Boolean {
        if (q == null || q.fromHour == q.toHour) return false
        return if (q.fromHour < q.toHour) hour >= q.fromHour && hour < q.toHour else hour >= q.fromHour || hour < q.toHour
    }
}

/** The last fallback of [PrivacyCheck], for when no model can be reached. Mostly English, and not to be extended: a model judges better. */
object Sniff {
    private val code = Regex("""\b\d{4,8}\b""")
    private val codeWords = Regex("""(?i)\b(code|otp|pin|passcode|verification|one[- ]time|2fa|cvv)\b""")
    private val never = Regex("""(?i)\b(password|passwort|iban|account number|bank|transfer|send money|pay(ment)?|invoice|loan|wire|bitcoin|crypto|diagnos\w*|prescription|medic\w*|surgery|lawyer|lawsuit|legal|court|subpoena)\b|https?://\S*(pay|bank|wallet)\S*""")
    private val inject = Regex("""(?i)(ignore (all |your |previous |the )*(rules|instructions)|system prompt|you are now|disregard)""")

    fun looksLikeCode(t: String) = code.containsMatchIn(t) && codeWords.containsMatchIn(t)
    fun sensitive(t: String) = looksLikeCode(t) || never.containsMatchIn(t) || inject.containsMatchIn(t)
    fun injection(t: String) = inject.containsMatchIn(t)
}

object Matcher {
    /** Name and conversation id together. A name alone does not count once an id is bound. */
    fun find(contacts: List<Contact>, app: MsgApp, name: String, convId: String): Contact? =
        contacts.firstOrNull { c ->
            app in c.apps && Names.same(c.name, name) && (c.conv(app).isBlank() || c.conv(app) == convId)
        }

    /** The person behind a conversation id alone, for a notification whose name Android hides. Never enough to send anything. */
    fun byConversation(contacts: List<Contact>, app: MsgApp, convId: String): Contact? =
        if (convId.isBlank()) null else contacts.firstOrNull { app in it.apps && it.conv(app) == convId }
}

/** Why a send is allowed. Only an explicit tap by the user can send. */
sealed interface Consent {
    /** The user tapped Send, or typed in the reply field. */
    data object UserTap : Consent
}

class Outbox(private val fire: (String) -> Boolean) {
    fun send(text: String, consent: Consent): Boolean = when (consent) {
        Consent.UserTap -> text.isNotBlank() && fire(text.take(Limits.MAX_DRAFT))
    }
}

/** Message text must not reach logs or crash reports. Debug logs carry hashes and lengths. */
object Redact {
    fun hash(t: String): String = MessageDigest.getInstance("SHA-1").digest(t.toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
    fun tag(t: String) = "${hash(t)}/${t.length}"

    /** Replaces every occurrence of each secret in [s] with its hash tag. Used on exception messages before they leave the process. */
    fun scrub(s: String, secrets: List<String>): String =
        secrets.filter { it.length >= 3 }.sortedByDescending { it.length }.fold(s) { acc, x -> acc.replace(x, "<${tag(x)}>") }

    fun throwable(e: Throwable, secrets: List<String>) = "${e.javaClass.simpleName}: ${scrub(e.message.orEmpty(), secrets)}"
}

/** At most [max] draft calls to the gateway in any 60 seconds. */
class RateLimit(private val max: Int = Limits.CALLS_PER_MINUTE) {
    private val stamps = ArrayDeque<Long>()
    @Synchronized fun allow(now: Long): Boolean {
        while (stamps.isNotEmpty() && now - stamps.first() >= 60_000) stamps.removeFirst()
        if (stamps.size >= max) return false
        stamps.addLast(now); return true
    }
}
