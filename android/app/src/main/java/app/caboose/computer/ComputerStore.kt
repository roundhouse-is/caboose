package app.caboose.computer

import android.content.Context
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.ui.PhonePickKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException

/** Disconnected, or connected anew: what still comes over the line of before changes nothing. */
class PairingIsOver : IOException("This pairing is over.")
/** It goes by the id of a computer that this phone has, and its key is another one. */
class AnotherComputer : IOException("Another computer has this id.")

/**
 * The computers of this phone over a restart: the [book], the key of each one and what is kept of its works. [dir] has to lie outside of the
 * backup. What was shown and which ends are open lie in one file, so none is ever without the other. A state is not kept, because it is old
 * by then, but for what it says of the services there, see [KnownComputer.shares]. Every change is on the disk before the book has it: a `seen` of the book is never ahead of the disk.
 */
class ComputerStore(private val dir: File, private val box: SecretBox = VaultBox, /** Takes away each [PickKey] but those of these computers. */ private val picks: (Set<ComputerId>) -> Unit = {}) {
    @Serializable
    private data class Saved(
        val id: ComputerId, val pairing: String, val name: String?, val access: ComputerStanding, val shown: Long, val ends: Map<Long, OpenEnd>,
        val gaveUp: Map<Long, GivenUp>, val confirmed: Long, val contact: Long, val goodbye: KnownComputer.Goodbye?, /** Sealed as the key of a server is. */ val key: String,
        val unchecked: Long? = null, /** The computer's own public key, see [ComputerMeeting.Answer.Met]. */ val computerKey: String? = null,
        val ways: List<String>? = null, val services: Set<ComputerId> = emptySet(), val told: Set<ComputerId> = emptySet(), val can: List<String> = emptyList(),
        /** See [KnownComputer.shares]. */ val shares: Set<String>? = null,
    )
    @Serializable
    private data class Known(val computers: List<JsonElement> = emptyList(), val lost: Boolean = false, val lostWorks: Boolean = false)

    private val file = File(dir, "known.json")
    private val keep = ComputerKeep(File(dir, "works.json")) { write(saved, lost, lostWorks = true) }
    private var saved = emptyList<Saved>()
    private var lost = false
    private var worksLost = false
    private var open: ComputerBook? = null
        set(new) { field = new; turns.value++ }
    private val turns = MutableStateFlow(0)
    /** Another number each time the [book] is another one, for a page that shows it. */
    val changes: StateFlow<Int> = turns
    /** Of those that are not connected yet. They are never written down, so a pairing that broke off begins anew. */
    private val met = mutableMapOf<ComputerId, Keys>()
    /** The codes that led to a computer since the app started. Each works once, and the camera may still see it. */
    private val used = mutableSetOf<String>()
    /** Not a data class: printing it would show the key. */
    private class Keys(val own: String, val computer: String?)

    /** A file that cannot be read is an error: written over, every connection would be lost. */
    val book: ComputerBook @Synchronized get() = open ?: read().also { open = it }

    /** A damaged entry costs only itself. Works and keys of a computer that is not there are left from a [disconnect] that broke off. */
    private fun read(): ComputerBook {
        val known = if (!file.exists()) Known() else file.readText().let { t -> runCatching { json.decodeFromString<Known>(t) }.getOrNull() }
        val read = known?.computers.orEmpty().mapNotNull { e -> runCatching { json.decodeFromJsonElement(Saved.serializer(), e) }.getOrNull() }
        worksLost = known?.lostWorks == true
        if (known == null || read.size < known.computers.size) write(read, true) else { saved = read; lost = known.lost }
        val ids = read.map { it.id }.toSet()
        runCatching { keep.only(ids) }; runCatching { picks(ids) }
        return ComputerBook(read.map { KnownComputer(it.id, it.pairing, it.name, it.access, null, it.shown, it.ends, it.gaveUp, it.confirmed, it.contact, it.goodbye, it.unchecked, ways = it.ways, services = it.services, told = it.told, can = it.can, shares = it.shares) })
    }

    /** The computers that are connected. Null when the file does not say: it cannot be read now, or lost one, and that is for the person to hear first. */
    fun connected(): Set<ComputerId>? = try { if (lostOne) null else book.computers.map { it.id }.toSet() } catch (_: IOException) { null }

    /** What was known of a computer was damaged and is gone. A page says so once, and then [toldLost]. */
    val lostOne: Boolean @Synchronized get() { book; return lost }
    @Synchronized fun toldLost() { book; if (lost) write(saved, false) }

    /** What was kept of the works was damaged and is gone. A page says so once too, and then [toldLostWorks]. */
    val lostWorks: Boolean @Synchronized get() { book; return worksLost }
    @Synchronized fun toldLostWorks() { book; if (worksLost) write(saved, lost, lostWorks = false) }

    /** At each start. A file that cannot be read now waits for the next one. */
    @Synchronized fun tidy(now: Long) { book; runCatching { keep.tidy(now) } }

    /**
     * The line said that the connection has ended for good, see [ComputerRevoked]. Only that and a [disconnect] take the key: a phone that was
     * removed can be put back, and the clock here can be wrong about until when.
     */
    @Synchronized fun revoked(id: ComputerId, pairing: String, now: Long) {
        change(id, pairing) { it.hears(id, ComputerLive.Standing(ComputerStanding.Unknown), now).book }
        write(saved.map { if (it.id == id) it.copy(key = "") else it }, lost)
    }

    /** The key of a connected computer, and only of one: so nothing but the pairing can go to another. */
    @Synchronized fun key(id: ComputerId): Opened = if (book[id] == null) Opened.Gone else saved.first { it.id == id }.key.let { if (it.isEmpty()) Opened.Gone else box.read(it) }
    fun keyIs(id: ComputerId) = when (key(id)) { is Opened.Text -> KeyIs.There; Opened.Gone -> KeyIs.Gone; Opened.NotNow -> KeyIs.NotNow }

    /** What came over the line of this pairing, see [ComputerBook]. [PairingIsOver] when it is not the one of now. */
    @Synchronized fun change(id: ComputerId, pairing: String, f: (ComputerBook) -> ComputerBook): ComputerBook { check(id, pairing); return f(book).also { save(it) } }

    /** What is kept of its works, as long as this is the pairing of now. */
    fun works(id: ComputerId, pairing: String) = object : KeptWorks {
        private val all = keep.of(id)
        override fun get(work: ComputerId) = synchronized(this@ComputerStore) { check(id, pairing); all[work] }
        override fun change(work: ComputerId, now: Long, f: (KeptWork) -> KeptWork) = synchronized(this@ComputerStore) { check(id, pairing); all.change(work, now, f) }
    }

    private fun check(id: ComputerId, pairing: String) { if (book[id]?.pairing != pairing) throw PairingIsOver() }

    /**
     * The mark of this pairing. Each has its own, so that an answer to an earlier one counts for nothing. No page takes a [typed] code, so a release refuses one.
     * [key] is that of this phone. Connecting never puts one computer in the place of another, so [AnotherComputer] when the id is known under
     * another [computerKey]. Only a [disconnect] takes a computer away.
     */
    @Synchronized fun meets(id: ComputerId, key: String, typed: Boolean, computerKey: String? = null): String {
        require(!typed || ComputerBuild.TYPED_CODES) { "A code is only scanned." }
        val book = book
        if (saved.any { it.id == id && it.computerKey != computerKey }) throw AnotherComputer()
        val pairing = RequestId.new()
        val new = book.meets(id, pairing, typed, sameKey = (key(id) as? Opened.Text)?.plain == key)
        if (new.met.any { it.pairing == pairing }) met[id] = Keys(key, computerKey)
        open = new
        return pairing
    }
    @Synchronized fun theyMatch(id: ComputerId, pairing: String, now: Long) = pairs(id) { it.theyMatch(id, pairing, now) }
    @Synchronized fun connected(line: ComputerId, pairing: String, hello: ComputerHello, now: Long) = pairs(line) { it.connected(line, pairing, hello, now) }
    @Synchronized fun unmet(id: ComputerId) = pairs(id) { it.unmet(id) }

    private fun pairs(id: ComputerId, f: (ComputerBook) -> ComputerBook): ComputerBook {
        val new = f(book)
        if (new[id] != null && new[id]!!.pairing != book[id]?.pairing) { keep.without(id); val keys = met.getValue(id); save(new, id to Keys(box.seal(keys.own), keys.computer)) } else open = new
        if (new.met.none { it.id == id }) met.remove(id)
        return new
    }

    @Synchronized fun isUsed(code: String) = code in used
    @Synchronized fun uses(code: String) { used += code }

    /** Nothing of it stays on this phone. When it breaks off, the next start takes away what is left. */
    @Synchronized fun disconnect(id: ComputerId) { met.remove(id); save(book.without(id)); runCatching { picks(book.computers.map { it.id }.toSet()) }; keep.without(id) }

    /** [joined] has the own key sealed already. */
    private fun save(new: ComputerBook, joined: Pair<ComputerId, Keys>? = null) {
        val next = new.computers.map { c ->
            val was = saved.firstOrNull { it.id == c.id && it.pairing == c.pairing }
            val keys = was?.let { Keys(it.key, it.computerKey) } ?: checkNotNull(joined?.takeIf { it.first == c.id }) { "Only a pairing connects a computer." }.second
            // Every message moves the time of the last one, and that alone is written now and then.
            val contact = was?.contact?.takeIf { c.contact - it in 0 until TEN_MINUTES } ?: c.contact
            Saved(c.id, c.pairing, c.name, c.access, c.shown, c.ends, c.gaveUp, c.confirmed, contact, c.goodbye, keys.own, c.unchecked, keys.computer, c.ways, c.services, c.told, c.can, c.shares)
        }
        if (next != saved) write(next, lost)
        open = new
    }

    private fun write(new: List<Saved>, lost: Boolean, lostWorks: Boolean = worksLost) {
        file.replaceWith(json.encodeToString(Known(new.map { json.encodeToJsonElement(Saved.serializer(), it) }, lost, lostWorks)))
        saved = new; this.lost = lost; worksLost = lostWorks
    }

    companion object {
        private const val TEN_MINUTES = 600
        private val json = Json { ignoreUnknownKeys = true }
        @Volatile private var one: ComputerStore? = null
        fun get(ctx: Context) = one ?: synchronized(this) { one ?: ComputerStore(File(ctx.applicationContext.noBackupFilesDir, "computer"), picks = PhonePickKey::keepOnly).also { one = it } }
    }
}
