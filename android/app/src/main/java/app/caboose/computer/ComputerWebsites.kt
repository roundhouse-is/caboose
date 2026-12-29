package app.caboose.computer

import app.caboose.net.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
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

    private fun browsers(system: ComputerSystem?) = "Chrome, Edge, Brave" + if (system == ComputerSystem.Linux) ", Chromium or Firefox" else " or Chromium"
    fun noneAt(at: String) = "$at has no browser that Caboose can use."
    /** Firefox works only on Linux. */
    fun worksWith(system: ComputerSystem?) = "It works with ${browsers(system)}."
    /** The same on the page of the websites. */
    fun opensWith(system: ComputerSystem?) = "Caboose opens websites there with ${browsers(system)}."

    private const val UNREAD = "Nothing of the page has been read, so you do not know what it says. "
    /**
     * For the model, where the computer [at] has no browser that works. The fact comes first: asked to say that it read the page on the phone, a model said so without a look.
     * [tried]: this phone looked at the page too and it did not come, so web_fetch is no way for it. [signedIn]: the person signed in to the website
     * at the computer, so web_fetch brings only its public page.
     */
    fun noBrowser(card: Boolean, at: String, tried: Boolean = false, signedIn: Boolean = false) = UNREAD + if (signedIn) "The user signed in to this website, or the one it belongs to, at the computer, and what they have there shows only after that sign-in. web_fetch reads only the public page: use it only for a question about something public, and never answer from it about the user's own things. For their own things, say in one short sentence that the user has to install one of these browsers" + install(card, at)
        else if (tried) "This phone tried to read it too and could not, so do not call web_fetch for it. Say in one short sentence that the user has to install one of these browsers" + install(card, at)
        else "Do not answer yet. Unless the page needs a sign-in, your next step is to call web_fetch with its address, and only what that brings is what the page says. " +
            "If it needs a sign-in, or web_fetch brings nothing, say in one short sentence that the user has to install one of these browsers" + install(card, at)
    private fun install(card: Boolean, at: String) = if (card) ". A card under your answer has a button that shows the links at $at." else " at $at, and can then ask again."

    /** The first line of a page that the phone read in place of the computer [at], where no browser works. [by] is what read it for the phone, empty when it did itself. */
    fun readHere(at: String, by: String) = if (by.isBlank()) "Read on this phone, not at $at, not signed in." else "Read through $by, not on this phone and not at $at, not signed in."

    /** For the model, with that page: what reading cannot do, and what to say then. */
    fun readOnly(card: Boolean, at: String, system: ComputerSystem?) = "${noneAt(at)} ${worksWith(system)} Only the words of the page came, so nothing can be pressed, filled in or signed in to. " +
        "What shows only after a sign-in is not in this text, so it does not answer a question about the user's own things there. If the user wants any of that, say in one short sentence that the user has to install one of these browsers" + install(card, at)

    /** For the model, after the person typed the password on the phone: it is in the field, and only a press sends it. */
    const val FILLED = "The password is filled in and not sent yet. If the page has another empty field, such as a user name, a code or a second password, fill that in first. Then press the button that signs in, with computer_act, and look at the page after it. Do not ask for the same password again."

    /**
     * Whether a page still has the password that the person typed [typed] on the page at [before]: only while it is the same address and the page
     * still has a password field. A page that moved by itself has none of it, and a model told otherwise presses or fills in again for nothing.
     */
    fun stillFilled(typed: Boolean, before: String?, now: String, password: Boolean) = typed && before == now && password

    /** What the card with Try again shows. [ready]: the person signed in again since. */
    data class Face(val title: String, val lines: List<String>, val again: Boolean, val ready: Boolean = false, /** The button that shows the links to browsers at the computer. */ val show: String = "")
    fun face(note: SignInNote, sites: List<ComputerSignIn>?, connected: Boolean, now: Long, zone: ZoneId = ZoneId.systemDefault()): Face {
        val asks = "${note.website} asks for a password."
        return when {
            !connected -> Face(asks, listOf(ComputerWords.notConnected(note.name)), again = false)
            sites?.any { it.host == note.website && it.signedIn > note.signedIn } == true -> Face("You signed in to ${note.website} again.", listOf("Caboose has not looked again yet."), again = true, ready = true)
            else -> Face(asks, listOf("You signed in there ${day(note.signedIn, now, zone)}. Sign in again at ${ComputerWords.name(note.name)}: $WAY"), again = true)
        }
    }

    /** The same card where no browser works there. [said] is what came of the last tap, null before one. */
    fun browserFace(note: SignInNote, said: BrowserLinks.Said?, connected: Boolean): Face {
        val at = ComputerWords.name(note.name); val works = worksWith(note.noBrowser); val none = noneAt(at)
        val show = "Show it on $at"
        return if (!connected) Face(none, listOf(ComputerWords.notConnected(note.name)), again = false) else when (said) {
            null, BrowserLinks.Said.Asking -> Face(none, listOf(works), again = false, show = show)
            BrowserLinks.Said.Shown -> Face("$at shows the links now.", listOf("Install ${browsers(note.noBrowser)} there."), again = true)
            BrowserLinks.Said.There -> Face("A browser is there now.", listOf("Caboose has not looked again yet."), again = true, ready = true)
            is BrowserLinks.Said.Not -> Face(none, listOf(works, said.words), again = false, show = if (said.again) show else "")
        }
    }
}

/**
 * The links to browsers, shown at the computer. Its window comes to the front there, also while somebody types in another program. So only a tap
 * on the card asks for it: it is no tool of the model, and what got no answer is not sent again. Each tap has an id of its own.
 */
object BrowserLinks {
    sealed interface Said {
        data object Asking : Said
        /** The links show there, or come after what somebody there is in the middle of. */
        data object Shown : Said
        /** A browser is there by now, and nothing opened. */
        data object There : Said
        /** [again]: another tap may do it. */
        data class Not(val words: String, val again: Boolean) : Said
    }
    private val all = MutableStateFlow<Map<SignInNote, Said>>(emptyMap())
    /** What came of the last tap on the card of each note, as long as the app runs. */
    val said: StateFlow<Map<SignInNote, Said>> = all

    suspend fun tap(note: SignInNote, desk: ComputerDesk, now: Long) {
        var mine = false
        all.update { m -> mine = m[note] != Said.Asking; m + (note to Said.Asking) }
        if (!mine) return
        var end: Said = Said.Not(ComputerPageWords.FAILED, again = true)
        try { end = read(desk.hear(ComputerCall.ShowBrowsers), ComputerWords.name(note.name), now) } finally { all.update { it + (note to end) } }
    }

    private fun read(heard: ComputerDesk.Heard, at: String, now: Long): Said = when (val r = heard.result) {
        ComputerCallResult.Done -> Said.There
        ComputerCallResult.AtTheComputer -> Said.Shown
        is ComputerCallResult.Fault -> Said.Not(JobWords.why(r.content.why, at), again = r.content.why != ComputerWhy.NotAllowed && r.content.why != ComputerWhy.CallNotKnown)
        else -> Said.Not(ComputerPageWords.said(heard.said, at, now)?.let { "${it.title} ${it.rest}".trim() } ?: ComputerPageWords.FAILED, again = true)
    }
}

/** A website that asked for a password where the phone types nothing, or one that no browser there could open. Its card stands under the answer. */
@Serializable
data class SignInNote(val computer: ComputerId, val name: String, val website: String, /** When the person had signed in there, by the list of that moment. With [noBrowser] when it was asked for. */ val signedIn: Long,
    /** What the computer runs on, where it had no browser that works. */ val noBrowser: ComputerSystem? = null) {
    fun encode() = Json.encodeToString(this)
    companion object {
        const val KIND = "computer_sign_in"
        fun of(text: String): SignInNote? = runCatching { Json.decodeFromString<SignInNote>(text) }.getOrNull()
    }
}
