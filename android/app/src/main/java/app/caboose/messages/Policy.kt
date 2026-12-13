package app.caboose.messages

import kotlinx.serialization.Serializable
import java.security.MessageDigest

enum class MsgApp { WhatsApp, Sms }

@Serializable
data class Quiet(val fromHour: Int = 22, val toHour: Int = 7)

/** Auto-send is off for every contact until the user turns it on and writes an instruction. */
@Serializable
data class AutoSend(
    val on: Boolean = false,
    val instruction: String = "",
    val dailyCap: Int = 3,
    val undoSecs: Int = 30,
    val quiet: Quiet? = Quiet(),
    /** Epoch ms the switch was turned on; drafts only for the first 24 hours. */
    val enabledAt: Long = 0,
    /** Day (yyyy-MM-dd) until which the contact is paused after two undos in a row. */
    val pausedDay: String = "",
)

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
    val draft: Boolean = true,
    /** How replies to this person should sound, in the user's words. */
    val style: String = "",
    val auto: AutoSend = AutoSend(),
) {
    /** Blank until a message came. The old single id belongs to the one app the person had then. */
    fun conv(app: MsgApp): String = ids[app] ?: if (apps.size == 1) convId else ""
    fun bind(app: MsgApp, id: String) = copy(convId = "", ids = apps.associateWith(::conv).filterValues { it.isNotBlank() } + if (id.isBlank()) emptyMap() else mapOf(app to id))
    fun with(app: MsgApp, id: String) = bind(app, id).copy(apps = apps + app)
}

enum class RuleAction { Draft, TellMe }

/** A rule is one sender, an optional keyword, and one action. A rule never sends. */
@Serializable
data class Rule(val id: String, val contactId: String, val keyword: String = "", val action: RuleAction = RuleAction.Draft, val paused: Boolean = false)

enum class Decision { Ask, Notify, SendAfterUndo, Drop }

/** What the gateway said about one message. [ok] is false for any error, timeout or unparsable answer. */
data class Verdict(
    val ok: Boolean,
    val needsReply: Boolean = false,
    val sensitive: Boolean = false,
    /** The contact's instruction clearly covers this message. */
    val covered: Boolean = false,
    val confidence: Double = 0.0,
    val draft: String = "",
)

/** Counters the gate reads. All come from the store; none from the message. */
data class Counters(
    val contactToday: Int = 0,
    val globalToday: Int = 0,
    val lastAutoAt: Long = 0,
    /** Arrival times (ms) of the newest incoming messages from this contact, newest last. */
    val recentArrivals: List<Long> = emptyList(),
    val repliedToThis: Boolean = false,
)

object Limits {
    const val GLOBAL_DAILY = 20
    const val GAP_MS = 2 * 60_000L
    const val COOLING_MS = 24 * 3_600_000L
    const val MAX_DRAFT = 500
    const val MAX_RULES = 20
    const val MIN_CONFIDENCE = 0.7
    const val INSTRUCTION_MAX = 280
    const val STYLE_MAX = 160
    const val CALLS_PER_MINUTE = 6
    const val CHECKS_PER_MINUTE = 30
}

/** The permission gate. Pure, client-owned, and it only ever fails toward [Decision.Ask]. */
object Gate {
    fun inQuiet(q: Quiet?, hour: Int): Boolean {
        if (q == null || q.fromHour == q.toHour) return false
        return if (q.fromHour < q.toHour) hour >= q.fromHour && hour < q.toHour else hour >= q.fromHour || hour < q.toHour
    }

    /** True when the contact may be auto-sent to at all, before looking at the message. */
    fun autoEligible(c: Contact, app: MsgApp, today: String, now: Long): Boolean {
        val a = c.auto
        return a.on && a.instruction.isNotBlank() && !c.group && app != MsgApp.Sms &&
            a.pausedDay != today && a.enabledAt > 0 && now - a.enabledAt >= Limits.COOLING_MS
    }

    fun decide(
        c: Contact, app: MsgApp, v: Verdict?, ctr: Counters, now: Long, hour: Int, today: String,
        judged: Boolean, replyAvailable: Boolean, paused: Boolean = false,
    ): Decision {
        if (paused) return Decision.Drop
        if (v == null || !v.ok || v.confidence < Limits.MIN_CONFIDENCE) return Decision.Ask
        if (v.sensitive) return Decision.Ask
        if (!v.needsReply) return Decision.Notify
        // No decision model looked at it, so it waits for the user.
        if (!judged) return Decision.Ask
        if (!autoEligible(c, app, today, now)) return Decision.Ask
        val a = c.auto
        if (!v.covered || !replyAvailable || v.draft.isBlank() || v.draft.length > Limits.MAX_DRAFT) return Decision.Ask
        if (inQuiet(a.quiet, hour)) return Decision.Ask
        if (ctr.contactToday >= a.dailyCap.coerceIn(1, 10) || ctr.globalToday >= Limits.GLOBAL_DAILY) return Decision.Ask
        if (ctr.lastAutoAt > 0 && now - ctr.lastAutoAt < Limits.GAP_MS) return Decision.Ask
        if (ctr.repliedToThis) return Decision.Ask
        if (looksLikeBot(ctr.recentArrivals)) return Decision.Ask
        return Decision.SendAfterUndo
    }

    /** The last 3 incoming messages came in under a minute. */
    fun looksLikeBot(arrivals: List<Long>): Boolean = arrivals.size >= 3 && arrivals.last() - arrivals[arrivals.size - 3] < 60_000

    /** Two undos in a row pause the contact until tomorrow. */
    fun afterUndo(streak: Int): Pair<Int, Boolean> = (streak + 1).let { it to (it >= 2) }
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

object Rules {
    /** Rules for this contact that match the text. A paused rule never matches. */
    fun matching(rules: List<Rule>, contactId: String, text: String): List<Rule> =
        rules.filter { it.contactId == contactId && !it.paused && (it.keyword.isBlank() || text.contains(it.keyword.trim(), ignoreCase = true)) }

    fun hasAny(rules: List<Rule>, contactId: String) = rules.any { it.contactId == contactId && !it.paused }

    /** What to do on arrival. With no rules the contact's own "draft" switch decides; with rules, only a Draft match drafts. */
    fun action(c: Contact, rules: List<Rule>, text: String): RuleAction? {
        if (c.group) return null
        val hits = matching(rules, c.id, text)
        if (hits.any { it.action == RuleAction.Draft }) return RuleAction.Draft
        if (hits.any { it.action == RuleAction.TellMe }) return RuleAction.TellMe
        return if (!hasAny(rules, c.id) && c.draft) RuleAction.Draft else null
    }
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

/** The undo countdown for one auto-send. Nothing sends until [Tick.Fire], and a cancel is final. */
class UndoWindow(private val startedAt: Long, private val windowMs: Long) {
    enum class Tick { Wait, Fire, Cancelled }
    private var cancelled = false
    fun cancel() { cancelled = true }
    fun tick(now: Long): Tick = when {
        cancelled -> Tick.Cancelled
        now - startedAt >= windowMs -> Tick.Fire
        else -> Tick.Wait
    }
    fun remainingSecs(now: Long) = ((startedAt + windowMs - now + 999) / 1000).coerceAtLeast(0)
}

/** Why a send is allowed. There is no way to send without one of these. */
sealed interface Consent {
    /** The user tapped Send, or typed in the reply field. */
    data object UserTap : Consent
    /** The undo window ran out uncancelled, and the gate still says send. */
    data class UndoElapsed(val window: UndoWindow, val stillSend: Decision) : Consent
}

class Outbox(private val fire: (String) -> Boolean) {
    fun send(text: String, consent: Consent, now: Long): Boolean {
        val ok = when (consent) {
            Consent.UserTap -> true
            is Consent.UndoElapsed -> consent.stillSend == Decision.SendAfterUndo && consent.window.tick(now) == UndoWindow.Tick.Fire
        }
        return ok && text.isNotBlank() && fire(text.take(Limits.MAX_DRAFT))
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
