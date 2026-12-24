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
    /** When something of it was written last, in seconds since 1970. */
    val at: Long,
    /** Without its list, which is in [tried]. Null when the computer did not show the work any more. */
    val shown: ComputerWork? = null,
    /** All pages so far. `more` is where the next one begins. */
    val tried: ComputerTried? = null,
    /** Everything that the computer has is here. With `more` the rest was gone there. */
    val whole: Boolean = false,
    val cards: List<AnsweredCard> = emptyList(),
) {
    /** The work as it ended, with all pages. */
    val end: ComputerWork? get() = shown?.copy(tried = tried)
}

/** Writes a file anew. It is on the disk when the call comes back, and the old one stays until then. */
internal fun File.replaceWith(text: String) {
    absoluteFile.parentFile?.mkdirs()
    val next = File("$path.new")
    next.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
    if (!next.renameTo(this)) throw IOException("What the phone keeps of a computer could not be saved.")
}

/** One file, which has to lie outside of the backup. Every change is on the disk when the call comes back. */
class ComputerKeep(private val file: File) {
    private var known: List<KeptWork>? = null

    /** A file that is damaged counts as empty: the computer still has everything that was not seen. One that cannot be read is an error. */
    private fun all(): List<KeptWork> = known ?: (if (file.exists()) read(file.readText()) else emptyList()).also { known = it }

    private fun read(text: String) = try { json.decodeFromString<List<KeptWork>>(text) } catch (_: IllegalArgumentException) { emptyList() }

    @Synchronized operator fun get(computer: ComputerId, work: ComputerId): KeptWork? = all().firstOrNull { it.computer == computer && it.work == work }

    /**
     * [f] gets what is there, or an empty one. Others go after a week, but only when nothing is missing any more: a clock that is wrong for a
     * moment must not take an end away that is still on its way.
     */
    @Synchronized fun change(computer: ComputerId, work: ComputerId, now: Long, f: (KeptWork) -> KeptWork): KeptWork {
        val was = this[computer, work] ?: KeptWork(computer, work, now)
        val new = f(was)
        if (new == was) return was
        return new.copy(at = now).also { n -> save(all().filter { it !== was && !(it.whole && it.at <= now - WEEK) } + n) }
    }

    /** Disconnected: nothing of it stays. */
    @Synchronized fun without(computer: ComputerId) = save(all().filter { it.computer != computer })

    private fun save(new: List<KeptWork>) { if (new != all()) { file.replaceWith(json.encodeToString(new)); known = new } }

    private companion object {
        /** As long as the computer keeps the end of a work. */
        const val WEEK = 7L * 24 * 60 * 60
        val json = Json { ignoreUnknownKeys = true }
    }
}
