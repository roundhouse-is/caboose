package app.caboose.computer

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.caboose.computer.line.Header
import app.caboose.computer.line.LineEvents
import app.caboose.computer.line.LineIs
import app.caboose.computer.line.LineState
import app.caboose.computer.line.Paired
import app.caboose.computer.line.PairingFault
import app.caboose.computer.line.PhoneKind
import app.caboose.computer.line.PhoneLine
import app.caboose.computer.line.Reply
import app.caboose.computer.line.RequestFault
import app.caboose.computer.line.WhyNot
import app.caboose.computer.line.pair
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

/**
 * The lines to real computers, one for each key. Nothing dials by itself: a line begins with the first question for its computer, rests while the
 * app is away, and is then dialed again. The iPhone app has the same.
 */
class RealLines(
    /** What this phone is, see [LineRules.model]. */
    private val model: String,
    /** The longest that a line which broke may take to come back while somebody at the computer is asked. */
    private val back: Duration = ComputerBound.ANSWER,
    private val pairs: suspend (code: String, tunnel: Boolean) -> Paired = { code, tunnel -> pair(code, PhoneKind.ANDROID, tunnel, null) },
    private val opens: (String, LineEvents) -> PhoneLine = { key, events -> PhoneLine(key, events) },
) : ComputerMeeting {
    private val links = mutableMapOf<String, Link>()
    private val inFront = MutableStateFlow(false)

    fun front() { inFront.value = true; all().forEach { it.goesOn() } }
    fun away() { inFront.value = false; all().forEach { it.mayRest() } }
    private fun all() = synchronized(links) { links.values.toList() }

    /** Whether this phone is in a private network such as Tailscale now, as Android says it. */
    @Volatile internal var tunnel: () -> Boolean = { false }

    /** Another network has no way for the old line. */
    fun networkChanged() = all().forEach { if (it.on) it.moves() }
    private val follows = AtomicBoolean()
    /** Once is enough for as long as the app runs. */
    fun follow(ctx: Context) {
        if (follows.getAndSet(true)) return
        val net = ctx.getSystemService(ConnectivityManager::class.java)
        tunnel = { net.getNetworkCapabilities(net.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        fun ways(caps: NetworkCapabilities?) = (0..NetworkCapabilities.TRANSPORT_LOWPAN).filter { caps?.hasTransport(it) == true }
        // With a tunnel on, its network stays the same one when the phone goes from Wi-Fi to mobile data, and only what is below it changes.
        var last = net.activeNetwork to ways(net.getNetworkCapabilities(net.activeNetwork))
        // Android allows an app a number of these, and says so with a RuntimeException. Then the line finds out by itself, a few seconds later.
        try {
            net.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { val was = last; last = network to ways(caps); if (was != last) networkChanged() }
            })
        } catch (_: RuntimeException) { }
    }

    /** Null when the key is none, or that of another computer. */
    fun line(id: ComputerId, key: String): ComputerLine? = link(key)?.takeIf { it.computer == id }?.let(::Asker)

    private fun link(key: String): Link? = synchronized(links) { links[key] ?: try { Link(key).also { links[key] = it } } catch (_: PairingFault) { null } }

    override suspend fun meet(code: String): ComputerMeeting.Answer {
        val paired = try { pairs(code, tunnel()) } catch (e: PairingFault) { return ComputerMeeting.Answer.Not(LineRules.why(e)) }
        val key = paired.key()
        val link = link(key) ?: return ComputerMeeting.Answer.Not(NotConnected.Other)
        // One row for each language when the code does not say which one the computer shows.
        val rows = paired.words()
        val words = rows.firstOrNull().orEmpty().indices.map { i -> rows.mapNotNull { it.getOrNull(i) }.joinToString(" / ") }
        return ComputerMeeting.Answer.Met(paired.computer(), key, null, words, paired.computerKey()) { said(link) }
    }

    /** Waits for the yes or no. The computer goes on asking when the line breaks, so the phone comes back to it. */
    private suspend fun said(link: Link): ComputerHello? {
        val asker = Asker(link)
        while (true) {
            val hello = try { asker.hello(wait = true) } catch (e: ComputerRevoked) { throw e } catch (e: ComputerNotVerified) { throw e } catch (e: IOException) {
                // While the app is away nobody counts, and the next greeting waits for it.
                if (withTimeoutOrNull(back) { asker.changed() } == null && inFront.value) throw e
                continue
            } ?: return null
            if (hello.standing == ComputerStanding.Waiting) continue
            // The computer knows this phone by the new key alone.
            if (hello.standing == ComputerStanding.In) all().filter { it !== link && it.computer == link.computer }.forEach { it.close() }
            return hello
        }
    }

    /** [lost] counts how many times the line was lost or not reached. [closed]: nobody asks over it any more. */
    private data class Now(val line: LineIs = LineIs.RESTING, val why: WhyNot = WhyNot.NOTHING, val lines: UInt = 0u, val lost: Int = 0, val closed: Boolean = false)

    private inner class Link(private val key: String) : LineEvents {
        val now = MutableStateFlow(Now())
        private val raw = opens(key, this)
        val computer: ComputerId = raw.computer()
        /** The number of the line on which the computer has greeted. Before that a line counts for nothing. */
        @Volatile var greeted = 0u
            private set
        /** The one on which the computer has heard what this phone is. It never changes while the app runs, so once for each line is enough. */
        @Volatile private var named = 0u
        @Volatile private var wanted = false
        /** How many live lines there are. A second one ends the first. */
        val lives = MutableStateFlow(0)

        override fun changed(state: LineState) = now.update { it.copy(line = state.line, why = state.why, lines = state.lines, lost = it.lost + if (state.line == LineIs.WAITING) 1 else 0) }

        override fun hasTunnel() = tunnel()

        fun goesOn() { if (wanted && !now.value.closed) dial() }
        /** The app may have gone away since somebody looked, and then nobody else ends this line. It may also come back before the rest, and then nobody else dials. */
        private fun dial() { do { raw.connect(); if (on) return; raw.rest() } while (on) }
        /** How many questions are on their way. An answer goes on when the app is away, and so does work that nobody looks at. */
        private val held = MutableStateFlow(0)
        val on get() = inFront.value || held.value > 0
        fun holds() { held.update { it + 1 } }
        fun frees() { held.update { it - 1 }; mayRest() }
        fun mayRest() { if (!on) { raw.rest(); if (on) goesOn() } }
        fun moves() { if (wanted && !now.value.closed) raw.networkChanged() }

        fun close() {
            now.update { it.copy(closed = true) }
            synchronized(links) { if (links[key] === this) links.remove(key) }
            // Without a hand on it the library lets go of the key by itself.
            raw.rest()
        }

        private fun trouble(since: Now, now: Now = this.now.value) = LineRules.trouble(now.line, now.why, now.lost - since.lost)?.let(LineRules::fault)

        /** One request, until [take] has what it wants of the answer. While the app is away it waits. */
        private suspend fun <T> ask(method: String, path: String, headers: List<Header> = emptyList(), body: String? = null, bound: Duration = ComputerBound.ANSWER, goes: () -> Unit = {}, take: suspend (Reply) -> T): T {
            combine(inFront, held) { front, n -> front || n > 0 }.first { it }
            if (now.value.closed) throw IOException("This line is closed.")
            val since = now.value
            trouble(since)?.let { throw it }
            wanted = true
            dial()
            goes()
            val reply = try {
                coroutineScope {
                    val watch = launch { throw checkNotNull(trouble(since, now.first { trouble(since, it) != null })) }
                    raw.request(method, path, headers, body?.toByteArray(), bound.inWholeMilliseconds.toULong(), null).also { watch.cancel() }
                }
            } catch (e: RequestFault) { throw fault(e, since) }
            return try { take(reply) } catch (e: RequestFault) { throw fault(e, since) } finally { reply.close() }
        }
        private fun fault(e: RequestFault, since: Now) = if (e is RequestFault.TooLarge) ComputerTooLarge() else trouble(since) ?: IOException("The line broke.")

        private suspend fun Reply.next() = next(ComputerBound.ANSWER.inWholeMilliseconds.toULong())
        private val Reply.ok get() = status().toInt() in 200..299
        private suspend fun Reply.text(most: Int): String {
            val all = ByteArrayOutputStream()
            while (true) { all.write(next() ?: break); if (all.size() > most) throw ComputerUnreadable() }
            return all.toString(Charsets.UTF_8.name())
        }

        /** [on] hears which line it is that answered. */
        suspend fun hello(wait: Boolean = false, on: (UInt) -> Unit = {}): ComputerHello? {
            var line = 0u
            val knows = raw.state().let { it.line == LineIs.OPEN && it.lines == named }
            val text = ask("GET", LineRules.hello(wait, if (knows) "" else model), bound = ComputerBound.ANSWER * if (wait) 2 else 1) { line = raw.state().lines; if (!knows) named = line; on(line); it.text(LineRules.HELLO) }
            val hello = ContractReading.read<ComputerHello>(text) ?: return null
            // The line has the key of this computer. One that calls itself something else is not listened to.
            if (hello.computer != computer) throw ComputerNotVerified()
            greeted = line
            return hello
        }
        /** A new line counts only after a greeting. */
        private suspend fun greet() {
            val state = raw.state()
            if (state.line != LineIs.OPEN || state.lines != greeted) hello() ?: throw ComputerUnreadable()
        }

        suspend fun state(contract: Int): ComputerState? { greet(); return ask("GET", "/caboose/$contract/state") { ContractReading.read<ComputerState>(it.text(LineRules.STATE)) } }

        /** A computer that has not caught up with this phone says so, and a moment later the same is fine. */
        private suspend fun <T> patiently(ask: suspend () -> T): T {
            repeat(LineRules.PATIENCE - 1) {
                val wait = try {
                    val said = ask()
                    (said as? ComputerCallResult.Fault)?.content?.let { LineRules.waits(it.why, it.seconds) } ?: return said
                } catch (e: ComputerRefused) { LineRules.waits(e.refusal.why, e.refusal.seconds) ?: throw e }
                delay(wait)
            }
            return ask()
        }

        suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? = patiently {
            greet()
            ask("POST", "/caboose/$contract/call", listOf(Header("content-type", "application/json")), Json.encodeToString(ComputerCalled(id, call)),
                bound = ComputerBound.ANSWER * if (call is ComputerCall.Open || call is ComputerCall.Take) ComputerBound.READS else 1) { LineRules.answer(it.ok, it.text(LineRules.most(call)), id) }
        }

        suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit): Boolean? {
            val path = ContractRules.parcelPath(parcel) ?: return false
            return patiently {
                greet()
                ask("GET", "/caboose/$contract/$path", if (from > 0) listOf(Header("range", "bytes=$from-")) else emptyList()) { reply ->
                    when (reply.status().toInt()) {
                        if (from > 0) 206 else 200 -> { while (true) take(reply.next() ?: break); true }
                        404, 410 -> false
                        else -> { Refusal.read(reply.text(LineRules.CALL))?.let { throw ComputerRefused(it) }; null }
                    }
                }
            }
        }
        suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? {
            val path = ContractRules.answerPath(id) ?: return null
            // The answer begins when the AI does, which may take minutes. The line has signs of life of its own.
            val bound = ComputerBound.ANSWER * ComputerBound.READS
            val reads: suspend (Reply) -> Boolean? = { reply ->
                if (reply.ok) { while (true) take(reply.next(null) ?: break); true } else reply.text(LineRules.CALL).let { said -> throw Refusal.read(said)?.let(::ComputerRefused) ?: ComputerServiceFault(reply.status().toInt(), said) }
            }
            return patiently {
                if (body == null) { greet(); return@patiently ask("GET", "/caboose/$contract/$path?from=$from", bound = bound, take = reads) }
                var went = false
                try {
                    greet()
                    ask("POST", "/v1/chat/completions", listOfNotNull(Header("content-type", "application/json"), Header("caboose-request", id), Header("caboose-for", use.word), if (use.kept) Header("caboose-keep", "1") else null), body, bound, { went = true }, reads)
                } catch (e: IOException) { throw if (went) e else ComputerNeverLeft(e) }
            }
        }
        suspend fun lets(contract: Int, question: ComputerId) { val path = ContractRules.answerPath(question) ?: return; greet(); ask("DELETE", "/caboose/$contract/$path") { } }
        suspend fun have(contract: Int, parcel: ComputerId) { val path = ContractRules.parcelPath(parcel) ?: return; greet(); ask("DELETE", "/caboose/$contract/$path") { } }

        suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) {
            greet()
            lives.update { it + 1 }
            try {
                ask("GET", "/caboose/$contract/live?after=$after") { reply ->
                    if (!reply.ok) throw ComputerUnreadable()
                    val events = LineRules.Events()
                    // The line has signs of life of its own, so a quiet computer is not a lost one.
                    while (true) for (said in events.take(reply.next(null) ?: break))
                        heard(ContractReading.read<ComputerLive>(said) ?: ComputerLive.State(state(contract) ?: throw ComputerUnreadable()))
                }
            } finally { lives.update { it - 1 } }
        }
    }

    /** What one page or one task holds of a line. It remembers what it was told, whoever else asks on the same line. */
    private inner class Asker(private val link: Link) : ComputerLine, ComputerChanges {
        private var told = 0u
        private var toldRevoked = false
        suspend fun hello(wait: Boolean): ComputerHello? {
            val before = link.now.value
            try { return link.hello(wait) { told = it } } catch (e: IOException) {
                // A line that was open and did not answer is not worth another look, or this would go round and round.
                if (before.line == LineIs.OPEN) told = maxOf(told, before.lines)
                throw e
            }
        }
        override suspend fun hello() = hello(wait = false)
        override suspend fun state(contract: Int) = link.state(contract)
        override suspend fun call(contract: Int, call: ComputerCall, id: String) = link.call(contract, call, id)
        override suspend fun parcel(contract: Int, parcel: ComputerId, from: Long, take: suspend (ByteArray) -> Unit) = link.parcel(contract, parcel, from, take)
        override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit) = link.question(contract, id, body, from, use, take)
        override suspend fun lets(contract: Int, question: ComputerId) = link.lets(contract, question)
        override fun holds(yes: Boolean) = if (yes) link.holds() else link.frees()
        override suspend fun have(contract: Int, parcel: ComputerId) = link.have(contract, parcel)
        override suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) = link.live(contract, after, heard)
        override fun close() = link.close()

        override suspend fun changed() {
            // Whoever took the live line over gives it back when that one is over.
            val another = link.lives.value > 0
            val now = combine(link.now, link.lives) { now, lives ->
                now.takeIf { it.closed || it.line == LineIs.OPEN && (it.lines > told || another && lives == 0) || it.line == LineIs.REVOKED && !toldRevoked }
            }.filterNotNull().first()
            if (now.line == LineIs.REVOKED) toldRevoked = true
        }
    }
}
