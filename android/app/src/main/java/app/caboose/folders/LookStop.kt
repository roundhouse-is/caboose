package app.caboose.folders

import app.caboose.net.RhException
import app.caboose.net.ServiceFault
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicReference

/**
 * What stopped the look of a folder, kept with it until a look goes through. [who] is the mailbox that wants a sign-in, and [boxes] are
 * those that did not answer at any of the tries, by their ids. [first] and [last] are the times of the first and the newest try with this fault. [tries] counts those at least [APART_MS] apart, the newest of them at [counted].
 */
@Serializable
data class LookStop(val why: String = "", val who: String = "", val tries: Int = 0, val first: Long = 0, val last: Long = 0, val counted: Long = first, val boxes: List<String> = emptyList()) {
    /** Caboose cannot help itself: a sign-in or a key is wanted, or [TRIES] tries over at least a day came to nothing. */
    val needs: Boolean get() = why == SIGN_IN || why == SERVICE || why == KEY || tries >= TRIES && last - first >= DAY_MS
    /** It was kept from the mailbox, so only a look at the mailbox ends it. */
    val ofMail: Boolean get() = ofMail(why)
    /** What stopped this folder stops all that need the server. */
    val ofServer: Boolean get() = ofServer(why)

    /** One of [others] did not answer here too. True as well when it is not known which did not. */
    fun meets(others: List<String>): Boolean = boxes.isEmpty() || others.isEmpty() || boxes.any { it in others }

    /** For the row of the folder. */
    val shown: FolderStop get() = FolderStop(why, who, java.time.Instant.ofEpochMilli(first).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(), needs, boxes.map { FolderBox(it, "") }, first)

    companion object {
        const val SIGN_IN = "sign_in"
        /** The service that stands in for a server ended the sign-in. */
        const val SERVICE = "service"
        const val KEY = "key"
        const val SERVER = "server"
        const val MAIL = "mail"
        const val OTHER = "other"
        const val OFFLINE = "offline"
        private const val TRIES = 3
        private const val DAY_MS = 86_400_000L
        private const val APART_MS = 3 * 3_600_000L

        internal fun ofServer(why: String) = why == SERVICE || why == KEY || why == SERVER
        internal fun ofMail(why: String) = why == SIGN_IN || why == MAIL || why == OFFLINE

        /**
         * [was] after one more try that [why] stopped. A phone without a network tried nothing, so that neither counts nor hides what was known.
         * Another fault, other mailboxes, or a clock that was set back, begins a new count. Two tries right after a week with the phone off are one.
         */
        fun after(was: LookStop?, why: String, who: String, now: Long, boxes: List<String> = emptyList()): LookStop {
            if (why == OFFLINE) return was?.takeIf { it.tries > 0 } ?: LookStop(OFFLINE, first = now, last = now)
            val same = was?.takeIf { it.tries > 0 && it.why == why && it.who == who && now >= it.last && it.meets(boxes) } ?: return LookStop(why, who, 1, now, now, boxes = boxes)
            val still = same.copy(boxes = if (same.boxes.isEmpty()) boxes else if (boxes.isEmpty()) same.boxes else same.boxes.filter { it in boxes })
            return if (now - same.counted >= APART_MS) still.copy(tries = same.tries + 1, last = now, counted = now) else still.copy(last = now)
        }

        /** What kept the server from reading, from the fault [e]. Its own words are on the page of the folder. */
        fun ofServer(e: Throwable, network: Boolean): String = when {
            e is ServiceFault && e.why == ServiceFault.Why.SignedOut -> SERVICE
            e is RhException -> if (e.code == 401) KEY else if (e.code >= 500) SERVER else OTHER
            e is java.io.IOException -> if (network) SERVER else OFFLINE
            else -> OTHER
        }
    }
}

/**
 * What the row of a folder says of its [LookStop]. [since] is the day of [first] as 2026-12-25, and [needs] is true when only the person can
 * help. [boxes] are the mailboxes that want a sign-in, or for a fault of the mail those that do not answer, and none when the person has only one.
 */
data class FolderStop(val why: String, val who: String = "", val since: String = "", val needs: Boolean = false, val boxes: List<FolderBox> = emptyList(), val first: Long = 0) {
    /** A fault of a mailbox or the server, not of one folder. */
    val shared: Boolean get() = why != LookStop.OTHER && why != LookStop.OFFLINE
    val ofMail: Boolean get() = LookStop.ofMail(why)

    companion object {
        /** [kept] with how the mailboxes are now: [out] are those that want a sign-in, null when that is not known yet, and [all] every one by its name. */
        fun now(kept: FolderStop?, out: List<FolderBox>?, all: List<FolderBox> = emptyList()): FolderStop? = when {
            out == null -> kept?.copy(boxes = emptyList())
            // What the server wants is said too, with the mailboxes beside it.
            out.isNotEmpty() && kept != null && LookStop.ofServer(kept.why) -> kept.copy(boxes = out)
            out.isNotEmpty() -> FolderStop(LookStop.SIGN_IN, out.first().name, kept?.since.orEmpty(), true, out, kept?.first ?: 0)
            // Signed in since. The look that follows ends it.
            kept?.why == LookStop.SIGN_IN -> kept.copy(why = LookStop.MAIL, who = "", needs = false)
            kept?.why == LookStop.MAIL && kept.boxes.isNotEmpty() -> all.filter { b -> kept.boxes.any { it.id == b.id } }.let { l ->
                // One that was taken away is asked for no more.
                kept.copy(needs = kept.needs && l.isNotEmpty(), boxes = if (all.size > 1) l else emptyList())
            }
            else -> kept
        }
    }
}

/** Lets [run] begin at most once in [gapMs]. All that is asked meanwhile is one more run after that, so a network that comes and goes costs little. */
internal class OnceIn(private val gapMs: Long, private val now: () -> Long, private val run: suspend (back: Boolean) -> Unit) {
    private val turn = Mutex()
    private val waits = AtomicReference<Boolean?>(null)
    private var began: Long? = null

    suspend fun ask(back: Boolean) {
        // One that waits already takes this along.
        if (waits.getAndUpdate { it == true || back } != null) return
        try {
            turn.withLock {
                began?.let { delay((it + gapMs - now()).coerceIn(0, gapMs)) }
                began = now()
                run(waits.getAndSet(null) == true)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { waits.set(null); throw e }
    }
}
