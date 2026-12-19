package app.caboose.folders

import app.caboose.mail.Fault

/** The cause of a mailbox fault, in the words that the status line and the Where to look rows share. */
enum class ReadCause(val wire: String) {
    SLOW("slow"),
    UNREACHABLE("unreachable"),
    NO_INTERNET("no_internet"),
    SIGNED_OUT("signed_out"),
    ASKED_TO_SLOW_DOWN("asked_to_slow_down"),
    CERT("cert"),
    SERVER("server"),
    OTHER("other");

    companion object {
        fun fromWire(wire: String): ReadCause = entries.first { it.wire == wire }
    }
}

/** What the one status line at the top of a folder is about. */
enum class ReadState(val wire: String) {
    ALL_WELL("all_well"),
    READING("reading"),
    NOTHING_FOUND("nothing_found"),
    SOME_FAILING("some_failing"),
    ALL_FAILING_SAME("all_failing_same"),
    ALL_FAILING_DIFFERENT("all_failing_different"),
    RECOVERED("recovered"),
    NONE_ON("none_on");

    companion object {
        fun from(wire: String): ReadState = entries.first { it.wire == wire }
    }
}

/** One status line: at most two short lines of words, one button, and the lamp beside them. */
data class ReadLine(val line: String, val second: String = "", val button: String = "", val lamp: String = "none") {
    companion object {
        /** [iphone] says that iOS decides when the app runs, so no clock time is promised. */
        fun of(state: ReadState, cause: ReadCause? = null, name: String = "Gmail", time: String = "18:40",
                count: Int = 0, of: Int = 0, others: String = "", more: Int = 0, iphone: Boolean = false): ReadLine = when (state) {
            ReadState.ALL_WELL -> ReadLine("Mail checked today at $time")
            ReadState.READING -> ReadLine("Reading your mail: $count of about $of", "What is found shows below as it comes.", lamp = "amber")
            ReadState.NOTHING_FOUND -> ReadLine("No order mails in the last 60 days", "New ones show here when they come.", "Look further back")
            ReadState.RECOVERED -> ReadLine("All read. $count orders found.", lamp = "green")
            ReadState.NONE_ON -> ReadLine("No mailbox is turned on", button = "Where to look")
            ReadState.SOME_FAILING -> causeLine(cause ?: ReadCause.OTHER, name, time, count, iphone, plural = false).let {
                if (others.isBlank()) it else it.copy(second = listOf(it.second, others).filter { s -> s.isNotBlank() }.joinToString(" "))
            }
            ReadState.ALL_FAILING_SAME -> causeLine(cause ?: ReadCause.OTHER, name, time, count, iphone, plural = true)
            ReadState.ALL_FAILING_DIFFERENT -> causeLine(cause ?: ReadCause.OTHER, name, time, count, iphone, plural = false, more = more)
        }

        private fun causeLine(cause: ReadCause, name: String, time: String, count: Int, iphone: Boolean, plural: Boolean, more: Int = 0): ReadLine {
            // "Gmail and 2 more mailboxes" takes the plural verb, as "Your mailboxes" does.
            val many = plural || more > 0
            val who = when { plural -> "Your mailboxes"; more > 0 -> "$name and $more more mailbox" + (if (more == 1) "" else "es"); else -> name }
            val own = when { plural -> "Your mailboxes'"; more > 0 -> "$name's and $more more mailbox" + (if (more == 1) "'s" else "es'"); else -> "$name's" }
            val line = when (cause) {
                ReadCause.SLOW -> "$who ${if (many) "are" else "is"} slow to answer"
                ReadCause.UNREACHABLE -> "$who cannot be reached"
                ReadCause.NO_INTERNET -> "No internet on this phone"
                ReadCause.SIGNED_OUT -> "$who ${if (many) "need" else "needs"} you to sign in again"
                ReadCause.ASKED_TO_SLOW_DOWN -> "$who ${if (many) "ask" else "asks"} Caboose to slow down"
                ReadCause.CERT -> "$own secure connection did not check out"
                ReadCause.SERVER -> "Your server did not answer"
                ReadCause.OTHER -> "$who gave an error Caboose does not know"
            }
            val second = when (cause) {
                ReadCause.SLOW -> if (iphone) "Caboose goes on where it stopped, by itself or when you open this folder." else "Caboose goes on where it stopped, at $time."
                ReadCause.UNREACHABLE -> "Caboose tries again at $time."
                ReadCause.NO_INTERNET -> "Reading goes on when it is back."
                ReadCause.SIGNED_OUT -> "Reading goes on after that."
                ReadCause.ASKED_TO_SLOW_DOWN -> "Reading goes on at $time."
                ReadCause.CERT -> "Caboose will not connect. Look at it in Connections."
                ReadCause.SERVER -> "$count mails are on this phone and wait for it. Caboose asks again at $time."
                ReadCause.OTHER -> "Caboose tries again at $time."
            }
            val button = when (cause) {
                ReadCause.SLOW, ReadCause.UNREACHABLE, ReadCause.SERVER, ReadCause.OTHER -> "Try now"
                ReadCause.NO_INTERNET, ReadCause.ASKED_TO_SLOW_DOWN -> ""
                ReadCause.SIGNED_OUT -> "Sign in again"
                ReadCause.CERT -> "Connections"
            }
            return ReadLine(line, second, button, "amber")
        }

        fun causeOf(fault: Fault?, noNetwork: Boolean = false, timedOut: Boolean = false, server: Boolean = false): ReadCause = when {
            timedOut -> ReadCause.SLOW
            server -> ReadCause.SERVER
            fault == null -> ReadCause.OTHER
            fault == Fault.PasswordRefused || fault == Fault.AppPasswordsOff || fault == Fault.NeedsAppPassword || fault == Fault.SignInAgain -> ReadCause.SIGNED_OUT
            fault == Fault.Cert -> ReadCause.CERT
            fault == Fault.Slow -> ReadCause.ASKED_TO_SLOW_DOWN
            fault == Fault.Offline -> if (noNetwork) ReadCause.NO_INTERNET else ReadCause.UNREACHABLE
            else -> ReadCause.OTHER
        }
    }
}
