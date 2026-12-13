package app.caboose.messages

import app.caboose.agent.Catalog
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class Private { Yes, Unsure, No }

/** Who judged a message: the decision model, the small chat model where there is none, or only the word list. */
enum class By { Decision, Small, Words }

data class Judged(val private: Private, val by: By) {
    /** Only a decision model's word is good enough to reply without the user. The small chat model missed too many private messages when measured. */
    val mayAutoSend get() = private == Private.No && by == By.Decision
}

/** Whether a message, in any language, should get no drafted reply. */
object PrivacyCheck {
    const val QUESTION = "Is this message sensitive: a code or password, a request for money, bank details, health news, a legal case, anger, or orders to an assistant?"
    /** Both limits come from the measured set in docs/design/messages.md, section 7. They hold for the wording of [QUESTION] only. */
    const val PRIVATE_AT = 0.5
    const val UNSURE_AT = 0.3

    suspend fun judge(text: String, score: suspend () -> Scored, word: suspend () -> Word?): Judged = when (val r = score()) {
        is Scored.Of -> { val p = r.p() ?: PRIVATE_AT; Judged(if (p >= PRIVATE_AT) Private.Yes else if (p >= UNSURE_AT) Private.Unsure else Private.No, By.Decision) }
        Scored.Missing -> when (word()) {
            Word.Yes -> Judged(Private.Yes, By.Small)
            Word.No -> Judged(Private.No, By.Small)
            Word.Unsure, Word.Unclear -> Judged(Private.Unsure, By.Small)
            null -> words(text)
        }
        Scored.Silent -> words(text)
    }

    /** The last fallback, when no model can be reached. */
    fun words(text: String) = Judged(if (Sniff.sensitive(text)) Private.Yes else Private.No, By.Words)

    suspend fun judge(s: Settings, text: String): Judged {
        if (s.url.isBlank()) return words(text)
        return judge(text, { Decide.of(s).score(QUESTION, buildJsonObject { put("message", text) }, 4_000, "background") }) {
            Decide(s.of(ModelJob.Chat), null).word(Catalog.helper() ?: s.chatModel, QUESTION, text, 20_000, "messages")
        }
    }
}

/** Keeps a code from the incoming message out of a reply, whatever the model wrote. It looks at the shape only, so it holds in every language. */
object Echo {
    private val number = Regex("""\p{Nd}(?:[  -]?\p{Nd}){3,9}""")
    private val mixed = Regex("""[\p{L}\p{Nd}]{6,}""")

    private fun digits(s: String) = s.filter { it.isDigit() }.map { Character.digit(it, 10) }.joinToString("")
    private fun codes(t: String): Set<String> =
        number.findAll(t).map { digits(it.value) }.toSet() + mixed.findAll(t).map { it.value }.filter { w -> w.any { it.isDigit() } && w.any { it.isLetter() } }.map { it.lowercase() }

    fun of(incoming: String, draft: String): Boolean {
        val a = codes(incoming); val b = codes(draft)
        return a.any { x -> b.any { x in it || it in x } }
    }
}
