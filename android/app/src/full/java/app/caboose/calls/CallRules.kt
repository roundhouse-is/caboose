package app.caboose.calls

import app.caboose.messages.Apps
import app.caboose.messages.MsgApp
import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.ZonedDateTime
import kotlin.math.abs

enum class CallApp(val word: String) { Phone("phone"), WhatsApp("WhatsApp") }
enum class CallKind { Missed, Ignore, Unrecognised }

/** What a notification says about itself. It holds no name, number or text, so it may be logged in a debug build. */
data class CallSignals(
    val pkg: String,
    val category: String? = null,
    val channelId: String? = null,
    /** Android's call type extra, from Android 12. 1 is incoming, 2 ongoing, 3 screening. */
    val callType: Int? = null,
    val flags: Int = 0,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val hasPerson: Boolean = false,
    val hasTel: Boolean = false,
)

/** Who a missed call names. Read only after [MissedCalls.classify] says Missed. */
data class CallWho(val title: String = "", val text: String = "", val people: List<String> = emptyList(), val tel: String? = null)

@Serializable
data class CallPerson(val id: String, val name: String, val number: String = "", val followUp: Boolean = true)

/**
 * Decides whether a notification is a missed call. Every assumption about what phone apps post is in this class:
 * the source packages, the category, the channel id and the fields that can hold the name.
 */
class MissedCalls(private val dialerPkg: String?) {
    fun source(pkg: String): CallApp? = when {
        pkg == dialerPkg || pkg == TELECOM -> CallApp.Phone
        Apps.of(pkg) == MsgApp.WhatsApp -> CallApp.WhatsApp
        else -> null
    }

    /** Never by title words, which change with the language. */
    fun classify(s: CallSignals): CallKind = when {
        source(s.pkg) == null || s.ongoing || s.groupSummary -> CallKind.Ignore
        s.category == MISSED || s.channelId?.contains("missed", ignoreCase = true) == true -> CallKind.Missed
        s.category == CALL -> CallKind.Ignore
        s.pkg == dialerPkg -> CallKind.Unrecognised
        else -> CallKind.Ignore
    }

    /** The whole name must match. A number in the notification must match too, when the person has one. */
    fun match(who: CallWho, people: List<CallPerson>): CallPerson? = people.firstOrNull { p ->
        p.followUp && (listOf(who.title, who.text) + who.people).any { sameName(it, p.name) } &&
            (who.tel == null || p.number.isBlank() || sameNumber(who.tel, p.number))
    }

    /** Where a picked name was found, for the debug line: a field, "part" for a longer text that holds it, or "none". */
    fun place(who: CallWho, people: List<CallPerson>): String = when {
        people.any { sameName(who.title, it.name) } -> "title"
        people.any { sameName(who.text, it.name) } -> "text"
        people.any { p -> who.people.any { sameName(it, p.name) } } -> "people"
        people.any { p -> (listOf(who.title, who.text) + who.people).any { it.contains(p.name.trim(), ignoreCase = true) } } -> "part"
        else -> "none"
    }

    companion object {
        /** Android's own service posts the notice when the phone app does not. */
        const val TELECOM = "com.android.server.telecom"
        const val MISSED = "missed_call"
        const val CALL = "call"

        /** Phone apps wrap names in invisible direction marks, which are not part of the name. */
        private fun clean(s: String) = s.filter { Character.getType(it) != Character.FORMAT.toInt() }.trim()
        fun sameName(a: String, b: String) = clean(a).let { it.isNotEmpty() && it.equals(clean(b), ignoreCase = true) }

        /** Two numbers with a country code must be equal. Otherwise the local part decides, and it needs 7 digits. */
        fun sameNumber(a: String, b: String): Boolean {
            val x = CallLinks.clean(decode(a)); val y = CallLinks.clean(b)
            if (x.isEmpty() || y.isEmpty()) return false
            if (x == y) return true
            if (x.startsWith("+") && y.startsWith("+")) return false
            val p = x.trimStart('+', '0'); val q = y.trimStart('+', '0')
            return minOf(p.length, q.length) >= 7 && (p.endsWith(q) || q.endsWith(p))
        }
        private fun decode(s: String) = runCatching { URLDecoder.decode(s.removePrefix("tel:").replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

        /** A channel id can hold a phone number in some apps, so long digit runs are cut before it is logged or stored. */
        fun safeId(id: String?): String = id?.replace(Regex("\\d{5,}"), "#")?.take(60) ?: "none"

        /** The debug-build line. It takes the place of the name as a word, never the name. */
        fun line(s: CallSignals, kind: CallKind, place: String): String =
            "pkg=${s.pkg} cat=${safeId(s.category)} ch=${safeId(s.channelId)} type=${s.callType ?: "none"} flags=0x${s.flags.toString(16)} " +
                "ongoing=${s.ongoing} summary=${s.groupSummary} person=${s.hasPerson} tel=${s.hasTel} -> $kind picked=$place"
    }
}

/** Tells a new missed call from a notification posted again. In memory only. */
class CallSightings {
    private val seen = object : LinkedHashMap<String, Long>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > 64 }

    /** [whenMs] is the time on the notification. Phone apps post old entries again when a new call comes, and refresh one within seconds. */
    fun isNew(key: String, whenMs: Long, now: Long): Boolean {
        val t = if (whenMs in 1..now) whenMs else now
        val before = seen.put(key, t)
        return now - t <= STALE_MS && (before == null || abs(t - before) > SAME_MS)
    }
    private companion object { const val STALE_MS = 10 * 60_000L; const val SAME_MS = 10_000L }
}

enum class DropReason { Cleared, Folded }

sealed interface Step {
    data class Wait(val until: Long) : Step
    data class Card(val count: Int) : Step
    data class Drop(val reason: DropReason) : Step
}

object FollowUp {
    const val HOLD_MS = 2 * 60_000L
    const val CARD_MS = 4 * 3_600_000L

    /** [firstAt] is the first missed call of the hold, [count] how many came since. */
    fun step(firstAt: Long, count: Int, now: Long, originalGone: Boolean, wroteSince: Boolean, exactAlarms: Boolean): Step = when {
        originalGone -> Step.Drop(DropReason.Cleared)
        wroteSince -> Step.Drop(DropReason.Folded)
        exactAlarms && now < firstAt + HOLD_MS -> Step.Wait(firstAt + HOLD_MS)
        else -> Step.Card(count)
    }

    fun title(name: String, count: Int) = if (count > 1) "You missed $name, $count calls" else "You missed $name"
}

/** Links for the user's own apps. The number is always the stored one, never one from a notification. */
object CallLinks {
    fun clean(number: String) = number.trim().let { n -> (if (n.startsWith("+")) "+" else "") + n.filter { it in '0'..'9' } }
    fun sms(number: String) = "smsto:" + clean(number)
    fun dial(number: String) = "tel:" + clean(number)
    /** Null without a country code, which WhatsApp needs. */
    fun whatsApp(number: String, text: String): String? = clean(number).takeIf { it.startsWith("+") && it.length > 1 }
        ?.let { "https://wa.me/${it.drop(1)}?text=" + URLEncoder.encode(text, "UTF-8").replace("+", "%20") }
}

object Templates {
    /** Chip label to full text. The first one is the draft on the card. */
    val all = listOf("Can I ring you back later?", "What did you need?", "I will call you tonight.").map { it to "Sorry, I missed your call. $it" }
    val first = all.first().second
}

object RemindAt {
    /** Label and time. After 19:00 the last choice moves to the next morning. */
    fun choices(now: ZonedDateTime): List<Pair<String, ZonedDateTime>> {
        val tonight = now.toLocalDate().atTime(19, 0).atZone(now.zone)
        return listOf(
            "30 min" to now.plusMinutes(30), "1 hour" to now.plusHours(1),
            if (now.isBefore(tonight)) "Tonight 19:00" to tonight else "Tomorrow 09:00" to now.toLocalDate().plusDays(1).atTime(9, 0).atZone(now.zone),
        )
    }
}

enum class CallsLabel(val word: String) {
    Off("Off"), NeedsAccess("Needs access"), PickPeople("No one added"), Paused("Paused"), Fault("Cannot read calls"), NotConfirmed("Not tried yet"), Watching("On");

    companion object {
        const val FAULT_AFTER = 3

        /** [seen] is true once the phone app's notice was recognised. Until then nothing claims to work. */
        fun of(on: Boolean, granted: Boolean, watched: Int, paused: Boolean, seen: Boolean, odd: Int): CallsLabel = when {
            !on -> Off
            !granted -> NeedsAccess
            watched == 0 -> PickPeople
            paused -> Paused
            seen -> Watching
            odd >= FAULT_AFTER -> Fault
            else -> NotConfirmed
        }
    }
}

object CallsCopy {
    fun state(l: CallsLabel, watched: Int, until: String): String = when (l) {
        CallsLabel.Off -> "Off. Caboose is not looking at calls."
        CallsLabel.NeedsAccess -> "Caboose has no access to notifications, so it does not notice calls."
        CallsLabel.PickPeople -> "On, but no one is added yet. Caboose ignores every call."
        CallsLabel.Paused -> "Paused until $until. No cards."
        CallsLabel.Fault -> "Caboose cannot read the notices of your phone app, so it does not notice calls."
        CallsLabel.NotConfirmed -> "On for ${people(watched)}. No missed call has been seen on this phone yet, so it is not certain that this works here."
        CallsLabel.Watching -> "On for ${people(watched)}. Everyone else is ignored."
    }
    private fun people(n: Int) = if (n == 1) "1 person" else "$n people"

    /** Why no card came so far, or that one did. [hiddenToday] calls were missed calls whose caller Android kept back. */
    fun proof(seen: Boolean, matched: Boolean, hiddenToday: Int): String? = when {
        !seen || matched -> null
        hiddenToday > 0 -> null
        else -> "None of them was from someone on your list."
    }

    fun evidence(app: String, lastSeen: String?) =
        if (lastSeen == null) "$app: no missed call seen yet." else "$app: last missed call seen $lastSeen."
}
