package app.caboose.computer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * What the phone keeps of a work: how it ended, with every file that did not work, and which of its cards were answered. Never print it: it
 * names files. The computer forgets the list as soon as the phone says that it has seen the end.
 */
@Serializable
data class KeptWork(
    val computer: ComputerId,
    val work: ComputerId,
    /** When something of it was written last. */
    val noted: Since,
    /** Without its list, which is in [tried]. Null when the computer did not show the work any more. */
    val shown: ComputerWork? = null,
    /** All pages so far. `more` is where the next one begins. */
    val tried: ComputerTried? = null,
    /** Everything that the computer has is here, see [restIsGone]. */
    val whole: Boolean = false,
    val cards: List<AnsweredCard> = emptyList(),
) {
    /** The work as it ended, with all pages. */
    val end: ComputerWork? get() = shown?.copy(tried = tried)
    /** The computer had no more of the list before all of it was here, so it is not a whole one. */
    val restIsGone: Boolean get() = whole && tried?.more != null
    /** How many more did not work than the list names, for "and 300 more". */
    val unnamed: Int get() = tried?.let { maxOf(0, it.failed - it.files.size) } ?: 0
}

/** Writes a file anew. It is on the disk when the call comes back, and the old one stays until then. */
internal fun File.replaceWith(text: String) {
    absoluteFile.parentFile?.mkdirs()
    val next = File("$path.new")
    next.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
    if (!next.renameTo(this)) throw IOException("What the phone keeps of a computer could not be saved.")
}

/** What is kept of the works of one computer. */
interface KeptWorks {
    operator fun get(work: ComputerId): KeptWork?
    fun change(work: ComputerId, now: Long, f: (KeptWork) -> KeptWork): KeptWork
}

/**
 * One file, which has to lie outside of the backup. Every change is on the disk when the call comes back. [damaged] hears that the file could
 * not be understood, before it is written anew.
 */
class ComputerKeep(private val file: File, private val damaged: () -> Unit = {}) {
    private var known: List<KeptWork>? = null

    /** A file that is damaged counts as empty: the computer still has everything that was not seen. One that cannot be read is an error. */
    private fun all(): List<KeptWork> = known ?: (if (file.exists()) read(file.readText()) else emptyList()).also { known = it }

    private fun read(text: String) = try { json.decodeFromString<List<KeptWork>>(text) } catch (_: IllegalArgumentException) {
        damaged()
        file.replaceWith("[]")
        emptyList()
    }

    @Synchronized operator fun get(computer: ComputerId, work: ComputerId): KeptWork? = all().firstOrNull { it.computer == computer && it.work == work }

    /**
     * [f] gets what is there, or an empty one. Others go after a week, as long as the computer keeps the end of a work, but only when
     * nothing is missing any more.
     */
    @Synchronized fun change(computer: ComputerId, work: ComputerId, now: Long, f: (KeptWork) -> KeptWork): KeptWork {
        val was = this[computer, work] ?: KeptWork(computer, work, Since(now))
        val new = f(was)
        if (new == was) return was
        return new.copy(noted = Since(now)).also { save(all().filter { it !== was }.fresh(now) + it) }
    }

    private fun List<KeptWork>.fresh(now: Long) = mapNotNull { o -> if (o.whole) o.noted.look(WEEK, now)?.let { o.copy(noted = it) } else o }

    /** Takes away what is over also when nothing new is written. */
    @Synchronized fun tidy(now: Long) = save(all().fresh(now))

    /** Those of other computers go. */
    @Synchronized fun only(computers: Set<ComputerId>) = save(all().filter { it.computer in computers })

    fun of(computer: ComputerId) = object : KeptWorks {
        override fun get(work: ComputerId) = this@ComputerKeep[computer, work]
        override fun change(work: ComputerId, now: Long, f: (KeptWork) -> KeptWork) = change(computer, work, now, f)
    }

    /** Disconnected: nothing of it stays. */
    @Synchronized fun without(computer: ComputerId) = save(all().filter { it.computer != computer })

    private fun save(new: List<KeptWork>) { if (new != all()) { file.replaceWith(json.encodeToString(new)); known = new } }

    private companion object {
        /** As long as the computer keeps the end of a work. */
        const val WEEK = 7 * Since.DAY
        val json = Json { ignoreUnknownKeys = true }
    }
}
