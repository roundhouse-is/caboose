package app.caboose.computer

import app.caboose.net.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The websites that the person signed in to at the computer. It knows when that was and when a page asked for a password, and not whether a
 * website still knows them, so no word says that. The iPhone app says the same, held by `computer/websites.json`.
 */
object ComputerWebsites {
    const val TITLE = "Websites"
    const val NONE = "No websites yet"
    const val NONE_HOW = "Sign in to a website at the computer, and Caboose can look there as you."
    const val ADD = "Add websites at the computer."
    // The label of the app there, word for word.
    private const val WAY = "open Caboose there, then this phone, then Add a website."
    const val ADD_HOW = "Open Caboose there, then this phone, then Add a website."
    const val AGAIN_HOW = "$ADD_HOW Signing in again works the same way."

    data class Line(val host: String, val signedIn: String, val asks: String)

    /** The row on the page of the computer. */
    fun row(sites: List<ComputerSignIn>): String {
        val asked = sites.count { it.asksAgain != null }
        return when {
            sites.isEmpty() -> "None yet"
            asked == 0 -> "${sites.size}"
            sites.size == 1 -> "1, it asked for a password"
            else -> "${sites.size}, ${if (asked == 1) "one" else "$asked"} asked for a password"
        }
    }

    /** Those that asked for a password are first. */
    fun lines(sites: List<ComputerSignIn>, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        sites.sortedWith(compareByDescending<ComputerSignIn> { it.asksAgain ?: 0L }.thenByDescending { it.signedIn }).map { s ->
            Line(s.host, "You signed in there ${day(s.signedIn, now, zone)}." + if (s.onlyLooking == true) " Caboose only looks there." else "",
                s.asksAgain?.let { "It asked for a password ${day(it, now, zone)}. If Caboose does not get in there, sign in again at the computer." }.orEmpty())
        }

    /** For the eye: a name stays whole on its line, and goes on to the next one whole. Only a name longer than a line breaks. A hyphen is no place for a break. */
    fun whole(text: String) = text.replace("-", "-\u2060")

    /** Words for the eye, and how large they are, as a part of their size. */
    data class Fit(val text: String, val scale: Float)
    /** Where this size is enough for a name to stay on one line, it does not break. */
    const val NEAR = 0.8f
    /** Large text gets no smaller than this for a name. */
    const val LEAST = 0.5f
    /**
     * Words with the name of a website, on lines as wide as [room]. A name that is a little wider gets all of them smaller, and one that is much wider
     * breaks after a dot. Where a part of it is wider still, all gets smaller until that part fits. Only a part that is too wide at [LEAST] breaks
     * inside. [width] measures words in full size.
     */
    fun fitted(text: String, room: Float, width: (String) -> Float): Fit {
        val words = text.split(' '); val names = words.filter { '.' in it.trim('.') }.toSet()
        // A little less than the room, as a smaller size is rounded.
        fun scale(wide: Float) = if (room <= 0 || wide <= room) 1f else room / wide * 0.98f
        val one = scale(names.maxOfOrNull(width) ?: 0f); val breaks = one < NEAR
        val shown = words.joinToString(" ") { if (it !in names) it else if (breaks && width(it) > room) parts(it).joinToString("\u200B", transform = ::whole) else whole(it) }
        return Fit(shown, if (breaks) scale(names.filter { width(it) > room }.flatMap(::parts).maxOf(width)).coerceAtLeast(LEAST) else one)
    }
    private fun parts(name: String) = name.split(Regex("(?<=\\.)")).filter { it.isNotEmpty() }

    private fun form(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
    /** As in "You signed in there on Monday". */
    fun day(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        fun date(t: Long): LocalDate = Instant.ofEpochSecond(t).atZone(zone).toLocalDate()
        val then = date(at); val today = date(now); val days = ChronoUnit.DAYS.between(then, today)
        return when {
            days <= 0 -> "today"
            days == 1L -> "yesterday"
            days < 7 -> "on ${then.format(form("EEEE"))}"
            then.year == today.year -> "on ${then.format(form("d MMMM"))}"
            else -> "on ${then.format(form("d MMMM yyyy"))}"
        }
    }

    /** The sign-in that a page belongs to: its own website, or the one above it. */
    fun at(address: String, sites: List<ComputerSignIn>?): ComputerSignIn? = sites?.filter { isAt(address, it.host) }?.maxByOrNull { it.host.removePrefix("www.").length }
    fun isAt(address: String, website: String): Boolean {
        val host = JobWords.website(address).lowercase(); val site = website.removePrefix("www.").lowercase()
        return host == site || host.endsWith(".$site")
    }

    /** What the person can do about a password on a page. */
    enum class May { Type, /** The card with Try again is under the answer. */ Card, /** Nobody sees a card: only the words. */ Words }
    /** For the model, with the page that asks. */
    fun told(may: May, signedIn: Long, at: String, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        "The user signed in there ${day(signedIn, now, zone)}, and now the page asks for a password. " + when (may) {
            May.Type -> "Ask for it with computer_act and do=secret, and for a user name in the chat."
            May.Card -> "Caboose cannot type it there. A card under your answer says how to sign in again and has a button to try again. Say in one short sentence that you could not see it. Do not ask for the password."
            May.Words -> "Caboose cannot type it there. Say in one short sentence that the user has to sign in again at $at: $WAY Do not ask for the password."
        }

    /** For the model, after the person typed the password on the phone: it is in the field, and only a press sends it. */
    const val FILLED = "The password is filled in and not sent yet. If the page has another empty field, such as a user name, a code or a second password, fill that in first. Then press the button that signs in, with computer_act, and look at the page after it. Do not ask for the same password again."

    /** What the card with Try again shows. [ready]: the person signed in again since. */
    data class Face(val title: String, val lines: List<String>, val again: Boolean, val ready: Boolean = false)
    fun face(note: SignInNote, sites: List<ComputerSignIn>?, connected: Boolean, now: Long, zone: ZoneId = ZoneId.systemDefault()): Face {
        val asks = "${note.website} asks for a password."
        return when {
            !connected -> Face(asks, listOf(ComputerWords.notConnected(note.name)), again = false)
            sites?.any { it.host == note.website && it.signedIn > note.signedIn } == true -> Face("You signed in to ${note.website} again.", listOf("Caboose has not looked again yet."), again = true, ready = true)
            else -> Face(asks, listOf("You signed in there ${day(note.signedIn, now, zone)}. Sign in again at ${ComputerWords.name(note.name)}: $WAY"), again = true)
        }
    }
}

/** A website that asked for a password where the phone types nothing. Its card stands under the answer. */
@Serializable
data class SignInNote(val computer: ComputerId, val name: String, val website: String, /** When the person had signed in there, by the list of that moment. */ val signedIn: Long) {
    fun encode() = Json.encodeToString(this)
    companion object {
        const val KIND = "computer_sign_in"
        fun of(text: String): SignInNote? = runCatching { Json.decodeFromString<SignInNote>(text) }.getOrNull()
    }
}
