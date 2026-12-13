package app.caboose.mail

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A code found for the user to read. [code] is the one place the digits leave [MailSecrets], and only for the screen:
 * the card is never written to the database, a log or the history sent to the model. [ref] is what the model holds.
 * [account] is the mailbox it came to.
 */
class CodeCard(val ref: String, val code: String, val fromDomain: String, val ageS: Long, val shownAt: Long, val account: String = MailKeys.FIRST) {
    override fun toString() = "CodeCard(redacted)"
}

object CodeCardLife {
    const val TTL_MS = 600_000L

    fun expired(shownAt: Long, now: Long) = now - shownAt >= TTL_MS
    fun remainingMs(shownAt: Long, now: Long) = (TTL_MS - (now - shownAt)).coerceIn(0, TTL_MS)

    /** Age of the mail when the card was shown, plus the time it has been on screen. */
    fun ageS(card: CodeCard, now: Long) = card.ageS + ((now - card.shownAt) / 1000).coerceAtLeast(0)

    fun ageText(s: Long) = when { s < 60 -> "$s s old"; else -> "${s / 60} min old" }
}

/** The one card on screen, in memory only. A newer code replaces it. It ends after 10 minutes or when the screen drops it. */
class CodeCards(private val clock: () -> Long = System::currentTimeMillis) {
    private val _card = MutableStateFlow<CodeCard?>(null)
    val card: StateFlow<CodeCard?> get() = _card

    fun show(c: CodeCard) { _card.value = c }

    /** Drops the card, or only the card with [ref] when given, so a late clear never removes a newer code. */
    fun clear(ref: String? = null) { _card.value = _card.value?.takeUnless { ref == null || it.ref == ref } }

    /** Drops the card when its mail is in the account [id]. */
    fun clearOf(id: String) { _card.value = _card.value?.takeUnless { it.account == id } }

    /** The card if it is still within its life, else gone. */
    fun current(): CodeCard? {
        val c = _card.value ?: return null
        if (CodeCardLife.expired(c.shownAt, clock())) { clear(c.ref); return null }
        return c
    }

    companion object { val shared = CodeCards() }
}
