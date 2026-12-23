package app.caboose.agent

import app.caboose.bills.BillNote
import app.caboose.data.Message
import app.caboose.letters.LetterNote

/** One short line in the tail that tells the model which paper card stands above the newest message. No sender, amount or account. */
object PaperTail {
    const val LETTER = "A letter card is above this message."
    const val BILL = "A bill card is above this message."

    fun line(history: List<Message>, offered: Boolean = true): String {
        if (!offered) return ""
        val user = history.lastOrNull { it.role == "user" } ?: return ""
        val card = history.filter { it.id < user.id }.lastOrNull { m ->
            m.kind == LetterNote.KIND && LetterNote.of(m) != null || m.kind == BillNote.KIND && BillNote.of(m) != null
        } ?: return ""
        return if (card.kind == LetterNote.KIND) LETTER else BILL
    }
}
