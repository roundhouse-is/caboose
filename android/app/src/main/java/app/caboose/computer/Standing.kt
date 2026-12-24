package app.caboose.computer

/** Whether this phone still has the key of a computer. */
enum class KeyIs { There, Gone, /** Not readable now, but maybe a moment later. */ NotNow }

/**
 * How things stand with one computer. It decides the line above the composer, the value in Settings and whether a question goes out.
 * The iPhone app has the same table, held by `computer/standing.json`. Times are seconds since 1970.
 */
sealed interface Standing {
    data object NoNetwork : Standing
    /** [until] is the last moment at which somebody at the computer can put this phone back, null when that is over. */
    data class Removed(val until: Long?) : Standing
    data object VisitOver : Standing
    /** Nobody at the computer has said yes to this phone. */
    data object Waiting : Standing
    /** Caboose was closed there, or taken off the computer for good. */
    data class Off(val uninstalled: Boolean) : Standing
    /** The key of this phone is gone for good. Only a new pairing helps. */
    data object ConnectAgain : Standing
    /** The key does not open just now. */
    data object KeyShut : Standing
    /** Without [until] nobody knows when it goes on. */
    data class Paused(val until: Long?) : Standing
    data class Away(val since: Long) : Standing
    data object NoAi : Standing
    data class GettingReady(val seconds: Int?) : Standing
    data object NoRoom : Standing
    /** Somebody there switched off every AI that could answer this phone. Nothing is broken, and what else the computer does goes on. */
    data object SwitchedOff : Standing
    /** [before] questions come before this one. */
    data class Busy(val before: Int, val seconds: Int?) : Standing
    data object Ready : Standing

    /** What becomes of a question that is asked now. */
    enum class Question {
        GoesOut,
        Waits,
        /** It waits, or goes to the stand-in after the person has said yes to that once. */
        WaitsOrStandIn,
        /** The phone's own AI answers. Without one it waits. */
        OwnAi,
        /** The phone's own AI answers. Without one the question is not sent and not kept, because only a person can bring this computer back. */
        OwnAiOrNone,
    }

    /** What becomes of a question that was kept before it stood like this. */
    enum class Kept { GoesOut, Stays, /** Before what is typed there, and only then it is kept no longer. The person sends it anew. */ BackInTheBox }

    val kept: Kept get() = when (question) {
        Question.GoesOut -> Kept.GoesOut
        Question.Waits, Question.WaitsOrStandIn, Question.OwnAi -> Kept.Stays
        Question.OwnAiOrNone -> Kept.BackInTheBox
    }

    val question: Question get() = when (this) {
        is GettingReady, is Busy, Ready -> Question.GoesOut
        is Off -> if (uninstalled) Question.OwnAiOrNone else Question.Waits
        is Removed, VisitOver, Waiting, ConnectAgain -> Question.OwnAiOrNone
        NoNetwork, KeyShut, is Paused -> Question.Waits
        is Away -> Question.WaitsOrStandIn
        NoAi, NoRoom, SwitchedOff -> Question.OwnAi
    }

    companion object {
        /** The first that fits wins. [turn] is that of the question on the screen, as long as nothing of its answer has come. */
        fun of(computer: KnownComputer, network: Boolean, connected: Boolean, turn: ComputerTurn?, key: KeyIs, now: Long): Standing {
            val here = connected && computer.goodbye == null
            val access = computer.access
            val forAll = computer.state?.computer?.paused
            val forMe = computer.state?.you?.paused == true
            val ends = forAll?.until?.takeIf { it > now }
            // A pause for this phone has no end, so the end of the other one does not bring the answer.
            val paused = Paused(ends.takeUnless { forMe })
            return when {
                !network -> NoNetwork
                access is ComputerStanding.Removed -> Removed(access.content.until.takeIf { it > now })
                access == ComputerStanding.Unknown -> Removed(null)
                access == ComputerStanding.VisitOver -> VisitOver
                access == ComputerStanding.Waiting -> Waiting
                computer.goodbye == KnownComputer.Goodbye.Uninstalled -> Off(uninstalled = true)
                key == KeyIs.Gone -> ConnectAgain
                key == KeyIs.NotNow -> KeyShut
                !here && computer.goodbye != null -> Off(uninstalled = false)
                !here && ends != null -> paused
                !here -> Away(computer.contact)
                forAll != null || forMe -> paused
                else -> inTheWay(computer.state?.ai) ?: turn?.let { Busy(it.place, it.seconds) } ?: Ready
            }
        }

        /** Each kind by its name, so that a new one in the contract does not count as ready. */
        private fun inTheWay(ai: ComputerAi?): Standing? = when (val state = ai?.state) {
            ComputerAiState.NotTurnedOn, ComputerAiState.TooSmall, ComputerAiState.Nobody -> NoAi
            is ComputerAiState.GettingReady -> if (ai.itsOwnIsOff) SwitchedOff else GettingReady(state.content.seconds)
            ComputerAiState.NoRoom -> NoRoom
            ComputerAiState.SwitchedOff -> SwitchedOff
            ComputerAiState.Ready -> if (ai.itsOwnIsOff) SwitchedOff else null
            null -> null
        }

        /** The one that would answer is the computer's own, and somebody there switched it off. */
        private val ComputerAi.itsOwnIsOff get() = computer_switched_off == true && answers == ComputerDoer.Computer
    }
}
