package app.caboose.computer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import kotlin.time.Duration

/**
 * The one that answered could not show that it is the computer of the code: a stranger, or a clock that is wrong by more than 5 minutes. The
 * line cannot tell which, and it says nothing about a removal.
 */
class ComputerNotVerified : IOException("The computer is not verified.")
/** The computer has ended the connection for good, so the key of this phone opens nothing any more. */
class ComputerRevoked : IOException("The connection has ended for good.")
/** Too much was sent at once. The line waits and tries again. It says nothing about a removal. */
class ComputerTooMuch : IOException("Too much was sent.")
/** It answered, and that cannot be read. */
class ComputerUnreadable : IOException("The answer cannot be read.")
/** It did not give a file, and said why. */
class ComputerRefused(val refusal: Refusal) : IOException("The computer did not give it.")
/** The line said [why] before anything of a question went out, so nobody can have it. */
class ComputerNeverLeft(val why: IOException) : IOException(why)
/** Whoever answers at the computer said no in its own words, and nothing here reads them. */
class ComputerServiceFault(val status: Int, val body: String) : IOException("Whoever answers there reported a fault.")
/** What the phone wanted to send has more bytes than a computer takes. Nothing was sent. */
class ComputerTooLarge : IOException("That is too large.")

/** What the square on a computer says. Everything after the # is for the [ComputerMeeting] and is not looked into here, but for its number.
 * Before the # stands the way in, `w`. It is looked at first, because a newer way can have another code behind the #. */
object ConnectCode {
    /** The way in that this app knows. The computer counts it up when an older phone cannot follow. A missing one is the first. */
    private const val WAY_IN = 1

    enum class Read { Fits, /** Of a newer Caboose. */ Newer, /** The code of something else. */ Other }

    fun read(text: String): Read {
        val link = text.takeIf { it.length <= 4096 }?.let { t -> runCatching { URI(t.trim()) }.getOrNull() } ?: return Read.Other
        if (link.scheme != "https" || link.rawPath?.trimEnd('/')?.endsWith("/connect") != true) return Read.Other
        val way = link.rawQuery?.split('&').orEmpty().filter { it.substringBefore('=') == "w" }
        if (way.any { it != "w=$WAY_IN" }) return Read.Newer
        val number = link.rawFragment?.substringBefore('&')?.takeIf { it.startsWith("v=") }?.drop(2)?.toIntOrNull() ?: return Read.Other
        return if (number == 1) Read.Fits else if (number > 1) Read.Newer else Read.Other
    }
}

/** Why a pairing came to nothing. */
enum class NotConnected { UsedByAnother, CodeOver, NoSuchComputer, /** See [ComputerNotVerified]. */ NotChecked, SaidNo, /** See [ComputerRevoked]. */ NotLetIn, TooManyTries, UpdatePhone, UpdateComputer, Lost, /** After the words and without a clear answer: somebody else may have been faster. */ BrokeOff, NotKept, Other;
    /** No code helps before one of the two is updated. */
    val newCodeHelps get() = this != UpdatePhone && this != UpdateComputer
}

/**
 * The way from a scanned code to a computer. It takes the key of the computer from the code and breaks off by itself at any other, so nobody
 * is asked here whether it is the right one.
 */
interface ComputerMeeting {
    /** The pairing has gone through when this is [Answer.Met], so the words are never there before. [IOException] when it broke off. */
    suspend fun meet(code: String): Answer

    sealed interface Answer {
        /** [key] is that of this phone, for this computer alone. [computerKey] is the computer's own public key, from the code. [said] returns once somebody there has said yes or no, and null when that cannot be read. */
        class Met(val id: ComputerId, val key: String, val name: String?, val words: List<String>, val computerKey: String? = null, val said: suspend () -> ComputerHello?) : Answer
        data class Not(val why: NotConnected) : Answer
    }
}

/** In place of a camera and of a person at the computer, for a phone that has neither. Only a debug build has one. */
interface ComputerStandIn {
    val code: String
    val noCamera: Boolean
    fun yes()
}

/** One page of connecting, from the code to "Connected" or "Not connected". Nothing is written down before the yes, so what broke off begins anew. */
class ComputerPairing(
    private val store: ComputerStore,
    private val meeting: ComputerMeeting,
    private val line: (ComputerId, String) -> ComputerLine?,
    private val now: () -> Long,
    /** The computer that the person connects again. */
    private val again: ComputerId? = null,
    /** The longest that the computer may take to answer the code, see [ComputerBound]. The yes there takes as long as it takes. */
    private val bound: Duration = ComputerBound.ANSWER,
    /** For what goes on after the page is closed. */
    private val after: (suspend () -> Unit) -> Unit,
) {
    sealed interface Step {
        /** [other]: the camera saw a code, and it is not that of a computer. */
        data class Hold(val other: Boolean = false) : Step
        data object Asking : Step
        /** [replaces] is the name of this same computer when the phone is connected to it already. */
        data class Words(val name: String?, val words: List<String>, val replaces: String?) : Step
        /** [old] is the one that the person wanted to connect again, when this is another one. It is still there, and only the person takes it away. */
        data class Connected(val id: ComputerId, val name: String?, val old: ComputerId? = null) : Step
        data class Not(val why: NotConnected, val name: String? = null) : Step
    }

    private val steps = MutableStateFlow<Step>(Step.Hold())
    val step: StateFlow<Step> = steps

    /** A code works once, so there is no way back to an old one. */
    fun again() { if (steps.value is Step.Not) steps.value = Step.Hold() }

    /** Cancelled when the page is left: then it is over here, and the computer hears of it. */
    suspend fun run(code: String) {
        // The computer would tell the person that another phone has used its code.
        if (steps.value !is Step.Hold || store.isUsed(code)) return
        when (ConnectCode.read(code)) {
            ConnectCode.Read.Other -> { steps.value = Step.Hold(other = true); return }
            ConnectCode.Read.Newer -> { steps.value = Step.Not(NotConnected.UpdatePhone); return }
            ConnectCode.Read.Fits -> {}
        }
        steps.value = Step.Asking
        var open: ComputerMeeting.Answer.Met? = null
        try {
            // Remembered right where it comes: an answer to a page that was just left does not get any further.
            val answer = withContext(Dispatchers.IO) { ComputerBound.within(bound) { meeting.meet(code).also { open = it as? ComputerMeeting.Answer.Met; if (open != null) store.uses(code) } } }
            val met = when (answer) {
                is ComputerMeeting.Answer.Not -> { steps.value = Step.Not(answer.why); return }
                is ComputerMeeting.Answer.Met -> answer
            }
            val name = met.name?.let { ComputerText.clean(it, ComputerText.NAME) }
            fun not(why: NotConnected) { steps.value = Step.Not(why, name) }
            val words = met.words.map { ComputerText.clean(it, WORD) }.filter { it.isNotEmpty() }
            if (words.size != 3 || !RequestId.fits(met.id)) return not(NotConnected.Other)
            val pairing = kept { store.meets(met.id, met.key, typed = false, met.computerKey) } ?: return not(NotConnected.NotKept)
            val old = store.book[met.id]?.takeIf { store.book.met.any { m -> m.pairing == pairing && m.replaces } }
            steps.value = Step.Words(name, words, old?.let { ComputerWords.name(it.name) })
            val hello = met.said() ?: return not(NotConnected.BrokeOff)
            (ContractRules.common(ContractRules.SPEAKS, hello.contract) as? CommonContract.Update)?.let {
                return not(if (it.who == ComputerWhy.UpdatePhone) NotConnected.UpdatePhone else NotConnected.UpdateComputer)
            }
            // The page may be left right now. What is written down is connected, and then the computer is not told otherwise.
            withContext(NonCancellable) {
                val book = kept { store.connected(met.id, pairing, hello, now()) } ?: return@withContext not(NotConnected.NotKept)
                val new = book[met.id]?.takeIf { it.pairing == pairing }
                if (new != null) { open = null; steps.value = Step.Connected(new.id, new.name, again?.takeIf { it != new.id && book[it] != null }) }
                // Only the computer can say no. An answer that this phone does not take, such as one under another name, is a fault.
                else if (hello.computer != met.id || hello.standing != ComputerStanding.Unknown) not(NotConnected.Other)
                else { open = null; not(NotConnected.SaidNo) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val why = when {
                e is AnotherComputer -> NotConnected.Other
                e is ComputerRevoked -> NotConnected.NotLetIn
                steps.value is Step.Words -> NotConnected.BrokeOff
                e is ComputerNotVerified -> NotConnected.NotChecked
                e is ComputerTooMuch -> NotConnected.Other
                else -> NotConnected.Lost
            }
            steps.value = Step.Not(why, open?.name?.let { ComputerText.clean(it, ComputerText.NAME) })
        } finally {
            open?.let(::giveUp)
        }
    }

    private suspend fun <T : Any> kept(f: () -> T): T? = withContext(Dispatchers.IO) { runCatching(f).getOrElse { if (it is AnotherComputer) throw it else null } }

    /** The one of before stays, when there was one. */
    private fun giveUp(met: ComputerMeeting.Answer.Met) {
        runCatching { store.unmet(met.id) }
        after {
            val line = line(met.id, met.key)
            runCatching { ComputerBound.within(minOf(bound, ComputerBound.GOODBYE)) { line?.call(ContractRules.SPEAKS.newest, ComputerCall.Disconnect) } }
            line?.close()
        }
    }

    companion object { /** The longest word that is shown. */ const val WORD = 24 }
}
