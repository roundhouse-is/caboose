package app.caboose.computer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Who answers the next question to a computer. The iPhone app has the same rule, held by `computer/answers.json`. */
sealed interface WhoAnswers {
    /** The question names this [model], and never leaves the choice to the computer: that could be another one by the time it arrives. */
    data class Known(val model: String, /** The question goes at once, and a quiet line says who this is. */ val quietly: NotSeen? = null) : WhoAnswers
    /**
     * This service is on the internet, or nobody knows where, and the person has not said yes to it. No question goes there before that.
     * [mayRefuse]: the computer takes a "Not this one".
     */
    data class NotSeen(val service: ComputerService, val mayRefuse: Boolean) : WhoAnswers
    data object Nobody : WhoAnswers
    /** The computer was not reached since the app started, so nobody here can say. A state is never kept, see [ComputerStore]. */
    data object NotKnown : WhoAnswers

    companion object {
        fun of(known: KnownComputer): WhoAnswers {
            val state = known.state ?: return NotKnown
            val can = ComputerCan.read(state.can)
            if (ComputerCan.Chat !in can) return Nobody
            return when (val by = state.ai.answers) {
                ComputerDoer.Computer -> Known("computer")
                is ComputerDoer.Service -> {
                    val service = state.services.firstOrNull { it.service == by.content.service } ?: return Nobody
                    val model = "service/${service.service}"; val not = NotSeen(service, ComputerCan.Services in can)
                    when {
                        service.service in known.services -> Known(model)
                        // At home it is the person's own, like the computer itself.
                        service.runs == ComputerRuns.ThisComputer || service.runs == ComputerRuns.HomeNetwork -> Known(model, not.takeIf { service.service !in known.told })
                        else -> not
                    }
                }
                ComputerDoer.ThisPhone, ComputerDoer.Nobody -> Nobody
            }
        }

        /** The computer itself or a service at home, so asking costs nothing. */
        fun atHome(known: KnownComputer): Boolean = known.state?.let { s ->
            of(known) is Known && when (val by = s.ai.answers) {
                ComputerDoer.Computer -> true
                is ComputerDoer.Service -> s.services.firstOrNull { it.service == by.content.service }?.runs.let { it == ComputerRuns.ThisComputer || it == ComputerRuns.HomeNetwork }
                else -> false
            }
        } == true

        /** The services that this phone said no to. An earlier computer means something else by the same word, and does not say who added one. */
        fun refused(state: ComputerState?): List<ComputerService> =
            if (state == null || ComputerCan.Services !in ComputerCan.read(state.can)) emptyList() else state.services.filter { !it.used && it.addedAtComputer != null }
    }
}

/** What came of one question, see [ComputerDesk.ask]. */
sealed interface Asked {
    /** All of the answer is here. */
    data object Whole : Asked
    /** It was not sent. The page shows the name first, see [ComputerWords.answers]. */
    data class NotSeen(val by: WhoAnswers.NotSeen) : Asked
    /** It was not sent, because nobody answers there. */
    data object Nobody : Asked
    /**
     * There is no answer, or not all of it. [refusal] is null when the computer did not say why. [had]: somebody may have had the question, so only
     * a person asks again. Without it nobody had it, and it can wait and go out later. [again]: a pause cut it off and nobody goes on with it. Who
     * answered stands at home, so it can go out anew by itself when no word of an answer came.
     */
    data class Not(val said: ComputerDesk.Said, val refusal: Refusal? = null, val had: Boolean = false, val again: Boolean = false) : Asked
    /** Whoever answers there said no in its own words, such as to a chat that is too long. */
    data class Fault(val status: Int, val body: String) : Asked
}

/**
 * One question to a computer, from who answers to the last byte. It keeps one [id] however often it is sent, so nobody answers it twice. Nothing
 * here knows a page: [state] is what the computer said last, [anew] asks it, [send] sends the question, or asks for the rest of its answer
 * when it gets no question.
 */
class ComputerQuestion(
    private val question: JsonObject,
    /** A [AskFor.Task] waits here until the computer can be reached and the person has said yes where that is needed, because nobody looks. */
    private val use: AskFor,
    private val state: () -> KnownComputer?,
    /** Says why it could not when there is still no state. */
    private val anew: suspend () -> ComputerDesk.Said,
    /** Returns when somebody else may answer. False when there is nothing to wait for. */
    private val another: suspend () -> Boolean,
    /** Returns when a line that broke may be there again. False when it takes too long. */
    private val back: suspend (Boolean) -> Boolean,
    private val send: suspend (body: String?, from: Long) -> Sent,
) {
    /** What one try brought, and how it ended. [left] is false when nothing of it can have arrived. */
    data class Sent(val bytes: Long, val said: ComputerDesk.Said, val refusal: Refusal? = null, val fault: Asked.Fault? = null, val left: Boolean = true)

    suspend fun ask(): Asked {
        var away: ComputerDesk.Said = ComputerDesk.Said.NotReached
        if (state()?.state == null) away = anew()
        repeat(TRIES) {
            val model = when (val by = who()) { is WhoAnswers.Known -> by.model; is WhoAnswers.NotSeen -> return Asked.NotSeen(by); WhoAnswers.Nobody -> return Asked.Nobody; WhoAnswers.NotKnown -> return Asked.Not(away) }
            val home = state()?.let(WhoAnswers::atHome) == true
            val first = send(JsonObject(question + ("model" to JsonPrimitive(model))).toString(), 0)
            if (!first.left) return Asked.Not(first.said)
            // The computer has something under this id, or may have it. Only it can say, and it never sends an answer twice.
            val unclear = first.maybe || first.refusal != null && first.bytes == 0L && first.refusal.repeat != Refusal.Repeat.TakeState && first.refusal.repeat != Refusal.Repeat.SendAgain
            var last = first; var got = first.bytes
            if (unclear && use.kept) KeptAnswer.takeUp(got, back) { from ->
                last = send(null, from); got += last.bytes
                KeptAnswer.Piece(last.bytes, if (last.said == ComputerDesk.Said.Done) KeptAnswer.End.Whole else if (last.maybe) KeptAnswer.End.BrokeOff else KeptAnswer.End.Refused(last.refusal))
            }
            if (last.said == ComputerDesk.Said.Done) return Asked.Whole
            last.fault?.let { return it }
            // What it said first says more than that there is nothing to take up.
            val why = first.takeIf { it.refusal != null && it.refusal.repeat != Refusal.Repeat.Wait && last.refusal?.why in OVER } ?: last
            when (last.refusal?.repeat.takeIf { got == 0L }) {
                Refusal.Repeat.TakeState -> anew()
                Refusal.Repeat.SendAgain -> if (why !== last) return Asked.Not(why.said, why.refusal, had = why.refusal?.why == ComputerWhy.Expired)
                else -> return Asked.Not(why.said, why.refusal, had = true, again = home && why.refusal?.why == ComputerWhy.Paused)
            }
        }
        return Asked.Not(ComputerDesk.Said.Failed)
    }
    /** The line broke, for whatever reason, and the computer said nothing. */
    private val Sent.maybe get() = refusal == null && fault == null && (said == ComputerDesk.Said.NotReached || said is ComputerDesk.Said.Later)

    private suspend fun who(): WhoAnswers {
        while (true) {
            val by = state()?.let(WhoAnswers::of) ?: WhoAnswers.NotKnown
            if (by !is WhoAnswers.NotSeen && by != WhoAnswers.NotKnown || use != AskFor.Task || !another()) return by
        }
    }

    private companion object {
        /** A computer that says each time that something changed is asked no more. */ const val TRIES = 3
        val OVER = setOf(ComputerWhy.NotFound, ComputerWhy.Expired)
    }
}
