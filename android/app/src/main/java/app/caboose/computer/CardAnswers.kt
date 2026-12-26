package app.caboose.computer

/** Answers the cards of works. Which one was answered is on the disk before the computer hears it, so an app that ends in between does not count anew. */
class CardAnswers(private val works: KeptWorks, private val now: () -> Long, private val call: suspend (ComputerCall) -> ComputerCallResult?) {
    /** The last answer went out. When nothing came back to it, nobody knows whether it counts. */
    @Volatile var sent = false; private set

    /** [list] is what the person has read of the files, null when only the card was shown. [byItself] is the yes of auto mode or "always". Null when that may not answer this card any more: then nothing was sent, and the person is asked. */
    suspend fun answer(work: ComputerId, card: ComputerOkCard, list: CardList?, yes: Boolean, byItself: Boolean): ComputerCallResult? {
        val ok = list?.ok ?: card.ok
        var may = true
        works.change(work, now()) { w ->
            may = !byItself || WorkRules.byItself(w.cards, ok)
            if (!may || w.cards.any { it.ok == ok }) w else w.copy(cards = w.cards + AnsweredCard(ok, byItself))
        }
        sent = may
        return if (may) call(ComputerCall.Allow(ComputerAllow(work, ok, yes, rule = byItself))) else null
    }
}

/**
 * The yes of auto mode to the steps of one job at the computer. A job of the timetable starts like one that was asked for in a chat. [auto] is read
 * once, as the job starts, and not when the entry of the timetable was made.
 */
class JobYes(auto: () -> Boolean, private val answers: CardAnswers) {
    private val auto = auto()
    /** The last yes went out, and nothing came back. */
    var lost = false; private set
    /** Null when only a person may say yes to [card]: then it waits, also when nobody is there, and the phone tells them. */
    suspend fun to(work: ComputerId, card: ComputerOkCard): ComputerCallResult? {
        lost = false
        if (!auto || !WorkRules.byRule(card)) return null
        // The computer sees more than the card says, such as a control of a kind that it does not know, or the mouse.
        return answers.answer(work, card, null, yes = true, byItself = true).also { lost = it == null && answers.sent }.takeUnless { (it as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.NotAllowed }
    }
    /** Who said yes to a command, null when it needs a tap. The real terminal of the computer always does. */
    fun command(on: ComputerRunsOn, tapped: Boolean): ComputerSaidYes? = if (tapped) ComputerSaidYes.Person else ComputerSaidYes.Rule.takeIf { auto && on == ComputerRunsOn.SmallComputer }
}
