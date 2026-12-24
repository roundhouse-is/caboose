package app.caboose.computer

import android.content.Context
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The computers of this phone over a restart: the [book], the key of each one and what is kept of its works. [dir] has to lie outside of the
 * backup. What was shown and which ends are open lie in one file, so none is ever without the other. A state is not kept, because it is old
 * by then. Every change is on the disk before the book has it: a `seen` of the book is never ahead of the disk.
 */
class ComputerStore(private val dir: File, private val box: SecretBox = VaultBox) {
    @Serializable
    private data class Saved(
        val id: ComputerId, val name: String?, val access: ComputerStanding, val shown: Long, val ends: Map<Long, ComputerId>, val contact: Long,
        val goodbye: KnownComputer.Goodbye?, /** Sealed as the key of a server is. */ val key: String,
    )

    private val file = File(dir, "known.json")
    val keep = ComputerKeep(File(dir, "works.json"))
    private var saved = emptyList<Saved>()
    private var open: ComputerBook? = null
    /** Of those that are not connected yet. They are never written down, so a pairing that broke off begins anew. */
    private val met = mutableMapOf<ComputerId, String>()

    /** One that cannot be read is an error: written over, every connection would be lost. A damaged one has lost them already. */
    val book: ComputerBook @Synchronized get() = open ?: run {
        saved = if (file.exists()) file.readText().let { t -> runCatching { json.decodeFromString<List<Saved>>(t) }.getOrDefault(emptyList()) } else emptyList()
        ComputerBook(saved.map { KnownComputer(it.id, it.name, it.access, shown = it.shown, ends = it.ends, contact = it.contact, goodbye = it.goodbye) }).also { open = it }
    }

    /** The key of a connected computer, and only of one: so nothing but the pairing can go to another. */
    @Synchronized fun key(id: ComputerId): Opened = if (book[id] == null) Opened.Gone else box.read(saved.first { it.id == id }.key)

    /** What a computer said, see [ComputerBook]. */
    @Synchronized fun change(f: (ComputerBook) -> ComputerBook): ComputerBook = f(book).also { save(it) }

    @Synchronized fun meets(id: ComputerId, key: String, typed: Boolean) {
        open = book.meets(id, typed)
        if (book.met.any { it.id == id }) met[id] = key
    }
    @Synchronized fun theyMatch(id: ComputerId, now: Long) = pairs(id) { it.theyMatch(id, now) }
    @Synchronized fun connected(line: ComputerId, hello: ComputerHello, now: Long) = pairs(line) { it.connected(line, hello, now) }
    @Synchronized fun unmet(id: ComputerId) = pairs(id) { it.unmet(id) }

    private fun pairs(id: ComputerId, f: (ComputerBook) -> ComputerBook): ComputerBook {
        val new = f(book)
        // A yes on both sides makes a new entry. The one of an earlier connection may have the same id.
        if (new[id] != null && new[id] !== book[id]) { keep.without(id); save(new, id to box.seal(met.getValue(id))) } else open = new
        if (new.met.none { it.id == id }) met.remove(id)
        return new
    }

    /** Nothing of it stays on this phone. Asked again after a fault, it takes away what is left. */
    @Synchronized fun disconnect(id: ComputerId) { met.remove(id); save(book.without(id)); keep.without(id) }

    private fun save(new: ComputerBook, joined: Pair<ComputerId, String>? = null) {
        val next = new.computers.map { c ->
            val was = saved.firstOrNull { it.id == c.id }
            val key = joined?.takeIf { it.first == c.id }?.second ?: checkNotNull(was) { "Only a pairing connects a computer." }.key
            // Every message moves the time of the last one, and that alone is written now and then.
            val contact = c.contact.takeUnless { was != null && was.key == key && it - was.contact in 0 until TEN_MINUTES } ?: was!!.contact
            Saved(c.id, c.name, c.access, c.shown, c.ends, contact, c.goodbye, key)
        }
        if (next != saved) { file.replaceWith(json.encodeToString(next)); saved = next }
        open = new
    }

    companion object {
        private const val TEN_MINUTES = 600
        private val json = Json { ignoreUnknownKeys = true }
        @Volatile private var one: ComputerStore? = null
        fun get(ctx: Context) = one ?: synchronized(this) { one ?: ComputerStore(File(ctx.applicationContext.noBackupFilesDir, "computer")).also { one = it } }
    }
}
