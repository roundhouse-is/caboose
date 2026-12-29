package app.caboose.computer

import app.caboose.computer.line.LineIs
import app.caboose.computer.line.PairingFault
import app.caboose.computer.line.WhyNot
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What the phone makes of the line to a computer. The iPhone app has the same rules, held by `computer/line.json`. */
object LineRules {
    enum class Trouble { /** The computer has deleted this phone. */ Revoked, NotChecked, Later, NotReached }

    /**
     * Why nobody has to wait any longer for this line, or null as long as it may still come. [failed] is how many times it was lost or not
     * reached since somebody asked: once is too soon to say, because the first try can meet a network that is just coming up.
     */
    fun trouble(line: LineIs, why: WhyNot, failed: Int): Trouble? = when {
        line == LineIs.REVOKED -> Trouble.Revoked
        line != LineIs.WAITING -> null
        // The pauses of the line grow, and asking for it now would cut them short.
        why == WhyNot.TOO_MUCH -> Trouble.Later
        // Somebody took this phone out. Only `hello` on the next line says what that means.
        failed == 0 || why == WhyNot.TAKEN_OUT -> null
        why == WhyNot.OTHER_KEY_OR_CLOCK -> Trouble.NotChecked
        else -> if (failed < 2) null else Trouble.NotReached
    }

    fun fault(trouble: Trouble): IOException = when (trouble) {
        Trouble.Revoked -> ComputerRevoked()
        Trouble.NotChecked -> ComputerNotVerified()
        Trouble.Later -> ComputerTooMuch()
        Trouble.NotReached -> IOException("The computer is not reached.")
    }

    fun why(fault: PairingFault): NotConnected = when (fault) {
        is PairingFault.UpdatePhone -> NotConnected.UpdatePhone
        is PairingFault.NotReached -> NotConnected.NoSuchComputer
        is PairingFault.OtherKey -> NotConnected.NotChecked
        is PairingFault.UsedByAnother -> NotConnected.UsedByAnother
        is PairingFault.CodeOver -> NotConnected.CodeOver
        is PairingFault.BrokeOff -> NotConnected.BrokeOff
        is PairingFault.Stopped -> NotConnected.Lost
        is PairingFault.NotACode, is PairingFault.OtherComputer, is PairingFault.Failed -> NotConnected.Other
    }

    /** With [wait] the computer answers as soon as somebody there has said yes or no, or after [WAIT] seconds. [model] helps that person to see whether the right phone has come. */
    fun hello(wait: Boolean, model: String): String {
        val words = listOfNotNull(if (wait) "wait=$WAIT" else null, plain(model).ifEmpty { null }?.let { "model=${encoded(it)}" })
        return "/caboose/hello" + if (words.isEmpty()) "" else words.joinToString("&", "?")
    }
    const val WAIT = 30

    /** As the computer cleans it too: 40 letters, digits and signs of ASCII. */
    private fun plain(model: String) = model.split(Regex("\\s+")).map { w -> w.filter { it in '!'..'~' } }.filter { it.isNotEmpty() }.joinToString(" ").take(40).trimEnd()
    private fun encoded(plain: String) = plain.map { if (it.isLetterOrDigit() || it in "-._~") "$it" else "%%%02X".format(it.code) }.joinToString("")

    /** What this phone is called, from what Android knows of it. A Pixel names itself. */
    fun model(maker: String, model: String): String = when {
        maker.isEmpty() || maker.equals("Google", ignoreCase = true) && model.isNotEmpty() || model.startsWith(maker, ignoreCase = true) -> model
        else -> "${maker.replaceFirstChar(Char::uppercaseChar)} $model".trim()
    }

    /** What the computer said to a call. A refusal comes without the call around it. Null when it cannot be read, or is about another call. */
    fun answer(ok: Boolean, text: String, id: String): ComputerCallResult? =
        if (ok) ContractReading.read<ComputerAnswered>(text)?.takeIf { it.id == id }?.result
        else Refusal.read(text)?.let { ComputerCallResult.Fault(ComputerFault(it.why, it.seconds, it.until)) }

    /**
     * How long to wait before the same is asked again by itself, or null when a person hears of it. A computer that has not caught up with this
     * phone says a second. A longer time is no hiccup.
     */
    fun waits(why: ComputerWhy, seconds: Int?): Duration? = seconds?.takeIf { why == ComputerWhy.TooMany && it in 1..2 }?.seconds
    /** So many times in a row. */
    const val PATIENCE = 5

    /** The messages in what comes piece by piece. Each stands on one line. */
    class Events(/** A line without an end does not fill the memory. */ private val most: Int = STATE) {
        private val line = ByteArrayOutputStream()
        fun take(piece: ByteArray): List<String> {
            val said = mutableListOf<String>()
            for (b in piece) {
                if (b != '\n'.code.toByte()) { if (line.size() >= most) throw IOException("The message is too long."); line.write(b.toInt()); continue }
                val text = line.toByteArray().decodeToString(); line.reset()
                if (text.startsWith("data:")) text.removePrefix("data:").trim().takeIf { it.isNotEmpty() }?.let(said::add)
            }
            return said
        }
    }

    // The longest answers that the phone takes into its memory, in bytes. Files go another way.

    /** A greeting has less than 1 KB. */
    const val HELLO = 64 shl 10
    /** One message of the live line too. With 100 folders it has 30 KB, and with 25 works that each name 200 files 1 to 3 MB. */
    const val STATE = 4 shl 20
    /** An answer that names one thing at most. The longest has 0.5 KB. */
    const val CALL = 64 shl 10
    /** One that names files. A page of 200 has 80 to 250 KB, and a list may name 500. */
    const val LIST = 8 shl 20
    fun most(call: ComputerCall): Int = when (call) {
        is ComputerCall.Introduce, is ComputerCall.Seen, is ComputerCall.Disconnect, is ComputerCall.PauseForMe, is ComputerCall.Answer, is ComputerCall.UseService, is ComputerCall.AddFolder,
        is ComputerCall.RemoveFolder, is ComputerCall.Open, is ComputerCall.Take, is ComputerCall.TypeInTerminal, is ComputerCall.ResizeTerminal, is ComputerCall.EndTerminal, is ComputerCall.EndJob, ComputerCall.ShowBrowsers -> CALL
        else -> LIST
    }
}
