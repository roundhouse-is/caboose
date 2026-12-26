package app.caboose.computer

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.data.Opened
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a question is for, as the computer calls it. It puts the person first when several wait. */
enum class AskFor(val word: String, /** The answer goes on when the line breaks, and waits for this phone. */ val kept: Boolean) {
    Question("question", true),
    /** Something at the side, such as the name of a chat. Too late it is worth nothing. */
    Small("small", false),
    /** Work that nobody looks at. */
    Task("task", true),
    /** Only so that the computer has read the beginning before the person asks. */
    Warm("warm", false),
}

/** The line to one connected computer. [IOException] when it cannot be reached, null when its answer cannot be read. */
interface ComputerLine {
    suspend fun hello(): ComputerHello?
    suspend fun state(contract: Int): ComputerState?
    /** The same [id] again is the same call. */
    suspend fun call(contract: Int, call: ComputerCall, id: String = RequestId.new()): ComputerCallResult?
    /**
     * The bytes of a parcel, beginning at [from], each piece as it comes. [IOException] when the line breaks in the middle. False when the computer
     * does not have the parcel any more, and null when it cannot be read or this line has no files.
     */
    suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? = null
    /**
     * The question [id], or without a [body] the rest of its answer beginning at [from], each piece as it comes. True when that was all of it.
     * [IOException] when the line breaks in the middle, [ComputerRefused] when the computer says why there is no more, and [ComputerServiceFault]. Null when it cannot be
     * read or this line has no questions.
     */
    suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor = AskFor.Question, take: suspend (ByteArray) -> Unit): Boolean? = null
    /** A question is on its way, or not any more. Meanwhile the line does not rest, also when the app is away. */
    fun holds(yes: Boolean) = Unit
    /** The phone has all of the answer, or the person wants no more of it. */
    suspend fun lets(contract: Int, question: ComputerId) {}
    /** The phone has the parcel, so the computer may let it go. */
    suspend fun have(contract: Int, parcel: ComputerId) {}
    /** Nobody asks over it any more: its key opens nothing, or this phone has let it go. */
    fun close() {}
}

/** How long the phone waits for a computer. Only a failure needs it, so that an answer that never comes holds nothing up. */
object ComputerBound {
    val ANSWER = 30.seconds
    /**
     * So many times as long for a file. The computer reads all of it before it answers, and nobody knows how fast its disk is. A line that is
     * lost ends by its own signs of life long before that, so this is only for a computer that never answers.
     */
    const val READS = 60
    /** The answer to [call] may take so long. Undo moves each file back before it answers, and a browser may need a while for a page. */
    fun of(call: ComputerCall): Duration = ANSWER * when (call) {
        is ComputerCall.Open, is ComputerCall.Take, is ComputerCall.Undo -> READS
        is ComputerCall.OpenWebsite, is ComputerCall.FollowLink, is ComputerCall.ActOnPage, ComputerCall.LookAtPage, ComputerCall.GoBack -> 4
        else -> 1
    }
    /** What the contract says of an answer that nobody has taken up. */
    val KEPT = 30.minutes
    /** What this phone says when it goes. The computer can do without it. */
    val GOODBYE = 10.seconds
    /** A computer tells a phone that is out nothing, also not that somebody put it back. So an open page asks again after this. */
    val OUT = 3.seconds

    /** What [ask] gives. An answer that takes longer than [most] is a line that broke. */
    suspend fun <T> within(most: Duration, ask: suspend () -> T): T {
        val box = withTimeoutOrNull(most) { listOf(ask()) } ?: throw SocketTimeoutException()
        return box[0]
    }
}

/**
 * What was left open at the end of the last connection: the ends of works that are not whole on the phone, and a `seen` that the computer has
 * not confirmed. Without a connected computer it asks nobody.
 */
object ComputerCatchUp {
    fun start(ctx: Context) {
        if (!ComputerSwitch.on) return
        ComputerFetch.clear(ctx)
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { run(ComputerStore.get(ctx), { System.currentTimeMillis() / 1000 }, ComputerBuild::line) } }
    }

    /** One that never answers does not keep the next one waiting. */
    private class Bounded(private val line: ComputerLine, private val bound: Duration) : ComputerLine by line {
        override suspend fun hello() = ComputerBound.within(bound) { line.hello() }
        override suspend fun state(contract: Int) = ComputerBound.within(bound) { line.state(contract) }
        override suspend fun call(contract: Int, call: ComputerCall, id: String) = ComputerBound.within(bound) { line.call(contract, call, id) }
    }

    suspend fun run(store: ComputerStore, now: () -> Long, line: (ComputerId, String) -> ComputerLine?) = run(store, now, ComputerBound.ANSWER, line)
    suspend fun run(store: ComputerStore, now: () -> Long, bound: Duration, line: (ComputerId, String) -> ComputerLine?) {
        store.tidy(now())
        for (known in store.book.computers.filter { (it.ends.isNotEmpty() || it.seen > it.confirmed) && it.access == ComputerStanding.In }) {
            val key = (store.key(known.id) as? Opened.Text)?.plain ?: continue
            try { of(known, store, now, Bounded(line(known.id, key) ?: continue, bound)) } catch (_: IOException) { }
        }
    }

    private suspend fun of(known: KnownComputer, store: ComputerStore, now: () -> Long, line: ComputerLine) {
        val id = known.id
        fun change(f: (ComputerBook) -> ComputerBook) = store.change(id, known.pairing, f)[id]!!
        val hello = line.hello()?.takeIf { it.computer == id } ?: return
        change { it.hears(id, hello, now()) }
        if (hello.standing != ComputerStanding.In) return
        val contract = (ContractRules.common(ContractRules.SPEAKS, hello.contract) as? CommonContract.Use)?.number ?: return
        settle(store, id, known.pairing, contract, line, now)
    }

    /**
     * Brings every open end onto the phone, and then tells the computer what was seen. True when it has confirmed more than before: so many
     * ended works are gone there.
     */
    suspend fun settle(store: ComputerStore, id: ComputerId, pairing: String, contract: Int, line: ComputerLine, now: () -> Long): Boolean {
        fun change(f: (ComputerBook) -> ComputerBook) = store.change(id, pairing, f)[id]!!
        var last = change { it }
        // The state has every ended work, so one is enough for all of them.
        var works: List<ComputerWork>? = null
        val ends = WorkEnds(store.works(id, pairing), now, { works ?: line.state(contract)?.works.also { works = it } }) { work, after -> line.call(contract, ComputerCall.ShowList(ComputerCallShowListInner(work, after))) }
        for (work in last.ends.toSortedMap().values.map { it.work }.distinct()) when (ends.fetch(work, null)) {
            EndOf.Here -> last = change { it.stored(id, work) }
            EndOf.NotKnown -> last = change { it.missing(id, work, now()) }
            EndOf.NotYet -> {}
        }
        val seen = last.seen
        if (seen <= last.confirmed || line.call(contract, ComputerCall.Seen(ComputerCallSeenInner(seen))) != ComputerCallResult.Done) return false
        change { it.confirmed(id, seen) }
        return true
    }
}
