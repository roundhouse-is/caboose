package app.caboose.computer

/** Answers the cards of works. Which one was answered is on the disk before the computer hears it, so an app that ends in between does not count anew. */
class CardAnswers(private val keep: ComputerKeep, private val computer: ComputerId, private val now: () -> Long, private val call: suspend (ComputerCall) -> ComputerCallResult?) {
    /** [byItself] is the yes of auto mode or "always". Null when that may not answer this card any more: then nothing was sent, and the person is asked. */
    suspend fun answer(work: ComputerId, ok: ComputerId, yes: Boolean, byItself: Boolean): ComputerCallResult? {
        var may = true
        keep.change(computer, work, now()) { w ->
            may = !byItself || WorkRules.byItself(w.cards, ok)
            if (!may || w.cards.any { it.ok == ok }) w else w.copy(cards = w.cards + AnsweredCard(ok, byItself))
        }
        return if (may) call(ComputerCall.Allow(ComputerAllow(work, ok, yes, rule = byItself))) else null
    }
}
