package app.caboose.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** One mail of the list, from the mailbox [box]. [mail] has its header and the names of its files, not its text. */
class PickRow(val box: String, val mail: Full) {
    val key get() = "$box ${mail.header.uid}"
    val header get() = mail.header
    /** A sender without a name is known by the address. */
    val who get() = MailText.header(header.fromName).ifBlank { header.from }.ifBlank { "Unknown sender" }
    val subject get() = MailText.header(header.subject).ifBlank { "No subject" }
    val files get() = MailPick.files(mail.files)
}

/** How a mailbox stands with the last question. [SLOW] one still works on it, and its mails come when it answers. */
enum class PickBox { ASKING, SLOW, DONE, DOWN, OFFLINE, SIGN_IN, NO_SEARCH }

/** What a look that found nothing knows: the nearest [span] that has mails and how many, or no span when there are none at all. */
data class PickMore(val span: PickSpan?, val count: Int)

data class PickState(
    val typed: String = "", val address: String = "", val inside: Boolean = false, val time: PickTime = PickTime(),
    /** Each mailbox by its id, in the order of the accounts. */
    val boxes: Map<String, PickBox> = emptyMap(), val names: Map<String, String> = emptyMap(),
    val rows: List<PickRow> = emptyList(), /** All that were found, of which [rows] are loaded. */ val total: Int = 0,
    val picked: List<PickRow> = emptyList(), val loadingMore: Boolean = false, /** Null while it is not known. */ val more: PickMore? = null, val inboxOnly: Set<String> = emptySet(),
) {
    val asked get() = typed.isNotBlank() || address.isNotEmpty()
    /** Nothing is there yet and a mailbox is still asked. */
    val waiting get() = rows.isEmpty() && boxes.values.any { it == PickBox.ASKING }
    val open get() = boxes.values.any { it == PickBox.ASKING || it == PickBox.SLOW }
    val answered get() = boxes.filterValues { it == PickBox.DONE }.keys
    fun name(box: String) = names[box].orEmpty()
}

/**
 * What the page to pick mails knows and does, apart from how it looks. Each mailbox has one connection while the page is open and answers for
 * itself, so that a slow one holds up nobody. What is ticked stays through a new search, a fault and a mailbox that is asked again.
 */
class MailPicker(all: List<Linked>, val purpose: PickFor, private val zone: ZoneId = ZoneId.systemDefault(), private val now: () -> Long = System::currentTimeMillis, private val slowAfter: Long = SLOW_MS,
                 /** How many more may be ticked. */ private val room: Int = purpose.most, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
    /** One mailbox with its connection. A socket that hangs cannot be asked twice, so to try again is to begin a new one. */
    private class Desk(val link: Linked) {
        private var server: MailBackend? = null; private val one = Mutex()
        suspend fun <T> ask(work: (MailBackend) -> T): T = one.withLock { withContext(Dispatchers.IO) {
            val had = server
            // A server hangs up after a while of silence, as when somebody reads a mail. That says nothing about the mailbox, so it is asked once more.
            if (had != null) try { return@withContext work(had) } catch (e: Exception) { if (Faults.classify(e).fault != Fault.Offline) throw e }
            work(had ?: link.open().keepOpen().also { server = it })
        } }
        fun shut(scope: CoroutineScope) { scope.launch(Dispatchers.IO) { one.withLock { runCatching { server?.close() }; server = null } } }
    }

    private val links = all.filter { it.trouble != MailRoute.SWITCHED_OFF && it.store.value.read }
    private val desks = HashMap(links.associate { it.id to Desk(it) })
    private val _state = MutableStateFlow(PickState(boxes = links.associate { it.id to PickBox.ASKING }, names = links.associate { it.id to it.named(links) }))
    val state: StateFlow<PickState> = _state

    /** What each mailbox found and has not loaded, for the question [turn]. */
    private val left = HashMap<String, List<Pair<Long, Long>>>()
    /** Every row that was loaded while the page is open: what fits by its words is found again also where a server knows whole words only. */
    private val seen = LinkedHashMap<String, Pair<PickRow, Long>>()
    private val whole = HashMap<String, Full>()
    private var turn = 0
    private val jobs = java.util.concurrent.CopyOnWriteArrayList<Job>()

    /** Looks with what is set. Called once for the newest mails, and by each change. */
    fun look() {
        val t: Int; val s: PickState
        synchronized(this) {
            t = ++turn; jobs.forEach { it.cancel() }; jobs.clear(); left.clear()
            _state.update { it.copy(boxes = links.associate { l -> l.id to PickBox.ASKING }, rows = emptyList(), total = 0, more = null, loadingMore = false, inboxOnly = emptySet()) }; s = _state.value
        }
        val range = MailPick.range(s.time, now(), zone)
        links.forEach { go(t, it.id, s, range) }
    }
    fun find(typed: String, address: String = "") { _state.update { it.copy(typed = typed.trim(), address = address, inside = false) }; look() }
    fun time(t: PickTime) { _state.update { it.copy(time = t) }; look() }
    fun inside() { _state.update { it.copy(inside = true) }; look() }
    /** Asks [box] again and leaves what the others gave. */
    fun again(box: String) {
        val l = links.firstOrNull { it.id == box } ?: return; val s = _state.value
        desks[box]?.shut(scope); desks[box] = Desk(l); mark(turn, box, PickBox.ASKING); go(turn, box, s, MailPick.range(s.time, now(), zone))
    }

    private fun go(t: Int, box: String, s: PickState, range: LongRange?) {
        val desk = desks.getValue(box)
        if (desk.link.trouble != null) { mark(t, box, PickBox.SIGN_IN); settled(t, s); return }
        jobs += scope.launch { delay(slowAfter); synchronized(this@MailPicker) { if (_state.value.boxes[box] == PickBox.ASKING) mark(t, box, PickBox.SLOW) } }
        jobs += scope.launch {
            val end = try {
                val f = found(desk, s, range)
                val first = f.mails.take(MailPick.STEP); val heads = load(desk, first)
                synchronized(this@MailPicker) {
                    if (t != turn || desks[box] !== desk) return@launch
                    left[box] = f.mails.drop(MailPick.STEP)
                    // Of those on the phone already, the ones that the mailbox did not name.
                    val named = f.mails.mapTo(HashSet()) { "$box ${it.first}" }
                    val also = if (s.inside || s.typed.isEmpty()) emptyList() else seen.values.filter { (r, at) -> r.box == box && r.key !in named && (range == null || at in range) && r.header.let { MailPick.fits(s.typed, it.fromName, it.from, it.subject) } }.map { it.first }
                    heads.forEach { r -> seen[r.key] = r to (first.firstOrNull { it.first == r.header.uid }?.second?.takeIf { it > 0 } ?: r.header.dateMs) }
                    _state.update { o -> o.copy(rows = sorted(o.rows.filter { it.box != box } + heads + also), total = o.total + f.mails.size + also.size, inboxOnly = if (f.inboxOnly) o.inboxOnly + box else o.inboxOnly) }
                }
                PickBox.DONE
            } catch (e: CancellationException) { throw e } catch (e: Exception) { trouble(e) }
            if (desks[box] === desk) { mark(t, box, end); settled(t, s) }
        }
    }

    private fun trouble(e: Exception): PickBox = Faults.classify(e).fault.let { f -> when {
        f.refused || f == Fault.NotConnected -> PickBox.SIGN_IN; f == Fault.NoSearch -> PickBox.NO_SEARCH; f == Fault.Offline -> if (Faults.online()) PickBox.DOWN else PickBox.OFFLINE; else -> PickBox.DOWN
    } }

    private suspend fun found(desk: Desk, s: PickState, range: LongRange?): MailsFound {
        fun words(plain: Boolean) = MailPick.criteria(s.typed, s.address, range, zone, s.inside, plain)
        val f = try { desk.ask { it.found(words(false), range != null) } } catch (e: MailException) {
            // This server does not know UTF-8. "Mueller" can still be looked for.
            if (e.fault != Fault.NoSearch || s.address.isNotEmpty() || !MailPick.hasPlain(s.typed)) throw e
            desk.ask { it.found(words(true), range != null) }
        }
        return if (range == null) f else MailsFound(f.mails.filter { (_, at) -> at == 0L || at in range }, f.inboxOnly)
    }
    private suspend fun load(desk: Desk, l: List<Pair<Long, Long>>): List<PickRow> = if (l.isEmpty()) emptyList() else desk.ask { it.heads(l.map { m -> m.first }) }.map { PickRow(desk.link.id, it) }
    private fun sorted(l: List<PickRow>) = l.sortedByDescending { it.header.dateMs }

    private fun mark(t: Int, box: String, to: PickBox) = synchronized(this) { if (t == turn) _state.update { it.copy(boxes = it.boxes + (box to to)) } }

    /** Once every mailbox that works has said that it has nothing, the next times are tried until one has a mail. */
    private fun settled(t: Int, s: PickState) {
        synchronized(this) { val n = _state.value; if (t != turn || n.open || n.rows.isNotEmpty() || n.answered.isEmpty() || n.more != null) return }
        jobs += scope.launch {
            for (span in MailPick.wider(s.time)) {
                val range = MailPick.range(PickTime(span), now(), zone)
                var n = 0
                for (box in _state.value.answered) {
                    val desk = desks.getValue(box)
                    // One that gives no answer now is shown like one that never did, and the others are looked through without it.
                    try { n += found(desk, s, range).mails.size } catch (e: CancellationException) { throw e } catch (e: Exception) { if (desks[box] === desk) { mark(t, box, trouble(e)); settled(t, s) }; return@launch }
                }
                if (n > 0) { synchronized(this@MailPicker) { if (t == turn) _state.update { it.copy(more = PickMore(span, n)) } }; return@launch }
            }
            synchronized(this@MailPicker) { if (t == turn) _state.update { it.copy(more = PickMore(null, 0)) } }
        }
    }

    /** The next rows, when the end of the list comes into view. */
    fun next() {
        val t: Int; val todo: Map<String, List<Pair<Long, Long>>>
        synchronized(this) {
            if (_state.value.loadingMore) return
            t = turn; todo = left.filterValues { it.isNotEmpty() }.mapValues { it.value.take(MailPick.STEP) }; if (todo.isEmpty()) return
            _state.update { it.copy(loadingMore = true) }
        }
        jobs += scope.launch {
            for ((box, l) in todo) {
                val desk = desks.getValue(box)
                val got = try { load(desk, l) } catch (e: CancellationException) { throw e } catch (e: Exception) { mark(t, box, trouble(e)); synchronized(this@MailPicker) { if (t == turn) left[box] = emptyList() }; continue }
                synchronized(this@MailPicker) {
                    if (t != turn) return@launch
                    left[box] = left[box].orEmpty().drop(l.size); got.forEach { r -> seen[r.key] = r to r.header.dateMs }
                    _state.update { o -> val had = o.rows.mapTo(HashSet()) { it.key }; o.copy(rows = sorted(o.rows + got.filter { it.key !in had })) }
                }
            }
            synchronized(this@MailPicker) { if (t == turn) _state.update { it.copy(loadingMore = false) } }
        }
    }

    /** False when no more go at once. */
    fun tick(r: PickRow): Boolean {
        val had = _state.value.picked
        if (had.any { it.key == r.key }) { _state.update { it.copy(picked = had.filter { p -> p.key != r.key }) }; return true }
        if (had.size >= room) return false
        _state.update { it.copy(picked = had + r) }; return true
    }

    /** True when more than [r] is ticked, so that it goes in together with the others. */
    fun others(r: PickRow) = _state.value.picked.any { it.key != r.key }
    /** Ticks [r] if it is not. False when no more go at once. */
    fun hold(r: PickRow) = _state.value.picked.any { it.key == r.key } || tick(r)

    /** All of one mail, fetched once. */
    suspend fun read(r: PickRow): Full {
        whole[r.key]?.let { return it }
        val l = links.firstOrNull { it.id == r.box }
        if (l?.trouble != null) throw MailException(Fault.SignInAgain, "${_state.value.name(r.box)} needs you to sign in again.")
        return (desks.getValue(r.box).ask { it.get("all", r.header.uid) } ?: throw MailException(Fault.Other, "\"${r.subject}\" is not in the mailbox any more.")).also { whole[r.key] = it }
    }
    /** All of what is ticked, in the order of the ticks. Nothing is ticked off when it fails, and what was fetched is not fetched again. */
    suspend fun readPicked(): List<Pair<String, Full>> = _state.value.picked.map { it.box to read(it) }
    fun readBefore(r: PickRow): Full? = whole[r.key]

    fun close() { synchronized(this) { turn++; jobs.forEach { it.cancel() }; jobs.clear() }; desks.values.forEach { it.shut(scope) } }

    companion object {
        /** A mailbox that says nothing for so long is called slow. It is still waited for. */
        const val SLOW_MS = 6_000L
    }
}
