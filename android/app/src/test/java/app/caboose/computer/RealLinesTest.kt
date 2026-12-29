package app.caboose.computer

import app.caboose.computer.line.Header
import app.caboose.computer.line.LineEvents
import app.caboose.computer.line.LineIs
import app.caboose.computer.line.LineState
import app.caboose.computer.line.NoHandle
import app.caboose.computer.line.Paired
import app.caboose.computer.line.PairingFault
import app.caboose.computer.line.PhoneLine
import app.caboose.computer.line.Reply
import app.caboose.computer.line.RequestFault
import app.caboose.computer.line.Stop
import app.caboose.computer.line.WhyNot
import app.caboose.mail.PlainBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What the phone makes of the line to a computer, with a line that is played. The iPhone app has the same tests. The line itself is tried in `line/phone/tests`. */
class RealLinesTest {
    @get:Rule val dir = TemporaryFolder()
    private val all = Json.parseToJsonElement(javaClass.getResource("/computer/line.json")!!.readText()).jsonObject
    private fun of(key: String) = all.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.word(key: String) = get(key)?.jsonPrimitive?.contentOrNull
    private fun JsonObject.words(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }
    private val base = Json.parseToJsonElement(javaClass.getResource("/computer/standing.json")!!.readText()).jsonObject

    // The rules

    @Test fun eachFaultOfAPairingHasItsReason() {
        val faults = listOf(PairingFault.NotACode(), PairingFault.UpdatePhone(), PairingFault.OtherComputer(), PairingFault.NotReached(), PairingFault.OtherKey(), PairingFault.UsedByAnother(),
            PairingFault.CodeOver(), PairingFault.BrokeOff(), PairingFault.Stopped(), PairingFault.Failed()).associateBy { it.javaClass.simpleName }
        assertEquals(faults.keys, of("pairing").map { it.word("fault") }.toSet())
        for (c in of("pairing")) assertEquals(c.word("fault"), c.word("why"), LineRules.why(faults.getValue(c.word("fault")!!)).name)
    }
    private inline fun <reified T : Enum<T>> named(word: String?) = enumValues<T>().first { it.name.replace("_", "").equals(word, ignoreCase = true) }
    @Test fun aLineIsWaitedForOrNot() = of("trouble").forEach { c ->
        assertEquals("$c", c.word("is"), LineRules.trouble(named(c.word("line")), named(c.word("why")), c.getValue("failed").jsonPrimitive.int)?.name)
    }
    @Test fun thePhoneSaysWhatItIsInPlainLetters() {
        for (c in of("hello")) assertEquals("$c", c.word("path"), LineRules.hello(c.getValue("wait").jsonPrimitive.boolean, c.word("model")!!))
        for (c in of("android")) assertEquals("$c", c.word("is"), LineRules.model(c.word("maker")!!, c.word("model")!!))
    }
    @Test fun messagesComeInPieces() {
        for (c in of("events")) { val e = LineRules.Events(); assertEquals("$c", c.words("said"), c.words("pieces").flatMap { e.take(it.toByteArray()) }) }
        val e = LineRules.Events(most = 100)
        assertThrows(IOException::class.java) { repeat(11) { e.take(ByteArray(10) { 'x'.code.toByte() }) } }
    }
    @Test fun anAnswerToACallIsReadOrNot() = of("answers").forEach { c ->
        val said = LineRules.answer(c.getValue("status").jsonPrimitive.int == 200, c.getValue("body").toString(), "k-1")
        assertEquals("$c", c.getValue("is").takeIf { it != JsonNull }?.let { ContractReading.read<ComputerCallResult>(it.toString()) }, said)
    }
    @Test fun onlyAMomentIsWaitedForByItself() = of("waits").forEach { c ->
        val why = ComputerWhy.entries.first { it.string == c.word("why") }
        assertEquals("$c", c.word("waits")?.toInt()?.seconds, LineRules.waits(why, c.word("seconds")?.toInt()))
    }
    @Test fun anAnswerIsOnlyAsLongAsThatQuestionNeeds() {
        val most = all.getValue("most").jsonObject
        assertEquals(listOf("hello", "state", "call", "list").map { most.getValue(it).jsonPrimitive.int }, listOf(LineRules.HELLO, LineRules.STATE, LineRules.CALL, LineRules.LIST))
        val calls = Json.parseToJsonElement(javaClass.getResource("/computer/wire.json")!!.readText()).jsonObject.getValue("Called").jsonArray.map { it.jsonObject.getValue("call").jsonObject }
        assertEquals(52, calls.map { it.word("type") }.toSet().size)
        for (c in calls) assertEquals("$c", if (c.word("type") in most.words("short")) LineRules.CALL else LineRules.LIST, LineRules.most(ContractReading.read<ComputerCall>(c.toString())!!))
    }
    @Test fun theAiOfTheComputerIsOfferedOnlyOnceThePersonTurnedItOn() = of("can").forEach { c ->
        assertEquals("$c", c.words("offers").toSet(), ComputerCan.offered(c.words("words"), aiTurnedOn = c["aiTurnedOn"]?.jsonPrimitive?.boolean ?: false).map { it.word }.toSet())
    }

    // The line

    private class Said(val status: Int, vararg pieces: String) : Reply(NoHandle) {
        val pieces = Channel<String>(Channel.UNLIMITED).also { c -> pieces.forEach { c.trySend(it) } }
        var closed = false
        fun ends() = apply { pieces.close() }
        fun breaks() = apply { pieces.close(RequestFault.Broke()) }
        override fun status() = status.toUShort()
        override suspend fun next(boundMs: ULong?): ByteArray? = pieces.receiveCatching().let { r -> r.getOrNull()?.toByteArray() ?: r.exceptionOrNull()?.let { throw it } }
        override fun close() { closed = true }
    }

    /** One computer behind a line. [answers] gets what was asked, such as `GET /caboose/hello`. */
    private inner class Computer(val id: ComputerId = ID, val events: LineEvents? = null) : PhoneLine(NoHandle) {
        val now = MutableStateFlow(LineState(LineIs.RESTING, WhyNot.NOTHING, 0u))
        val asked = CopyOnWriteArrayList<String>()
        val headers = CopyOnWriteArrayList<Header>()
        val calls = MutableStateFlow(0)
        /** Gets the id of each call. */
        @Volatile var heard: (String) -> Unit = {}
        /** How long each call may take, in milliseconds. */
        val bounds = CopyOnWriteArrayList<Long>()
        @Volatile var dials = 0
        @Volatile var opens = true
        /** What happens at the very moment in which it is dialed. */
        @Volatile var meanwhile: () -> Unit = {}
        /** The same as it is told to rest, once. */
        @Volatile var atRest: () -> Unit = {}
        @Volatile var standing: ComputerStanding = ComputerStanding.In
        @Volatile var calledItself = id
        @Volatile var can = listOf("folders")
        /** What it says to a call, or null to go on with "done". */
        @Volatile var says: (String) -> JsonObject? = { null }
        @Volatile var pause: JsonElement = JsonNull
        fun pauses(until: Long?) { pause = if (until == null) JsonNull else buildJsonObject { put("until", until) }; lives.last().pieces.trySend("data: {\"type\":\"state\",\"content\":${stateSaid()}}\n\n") }
        val more = java.util.concurrent.ConcurrentHashMap<String, () -> Reply>()
        val lives = CopyOnWriteArrayList<Said>()

        fun goes(line: LineIs, why: WhyNot = WhyNot.NOTHING) { now.value = LineState(line, why, now.value.lines + if (line == LineIs.OPEN) 1u else 0u); events!!.changed(now.value) }
        fun loses(why: WhyNot) { lives.forEach { it.breaks() }; goes(LineIs.WAITING, why) }
        override fun computer() = id
        override fun state() = now.value
        override fun connect() { dials++; meanwhile(); if (now.value.line != LineIs.OPEN && opens) goes(LineIs.OPEN) }
        override fun rest() { atRest.also { atRest = {} }(); goes(LineIs.RESTING) }
        override fun networkChanged() { goes(LineIs.OPEN) }
        override suspend fun request(method: String, path: String, headers: List<Header>, body: ByteArray?, boundMs: ULong, stop: Stop?): Reply {
            assertTrue("no bound", boundMs in 1uL..1_800_000uL); if (path.endsWith("/call")) bounds += boundMs.toLong()
            now.first { it.line == LineIs.OPEN }
            if (path.endsWith("/call")) heard(Json.parseToJsonElement(body!!.decodeToString()).jsonObject["id"]!!.jsonPrimitive.content)
            asked += "$method $path"; this.headers += headers; calls.value++
            val short = path.substringBefore('?').substringAfterLast('/')
            return more[short]?.invoke() ?: when (short) {
                "hello" -> Said(200, hello().toString()).ends()
                "state" -> Said(200, stateSaid().toString()).ends()
                "live" -> Said(200, "data: {\"type\":\"state\",\"content\":${stateSaid()}}\n\n").also { lives += it }
                "call" -> Json.parseToJsonElement(body!!.decodeToString()).jsonObject.let { c ->
                    val fault = if (pause == JsonNull) null else buildJsonObject { put("type", "fault"); putJsonObject("content") { put("why", "paused"); put("until", pause.jsonObject["until"]!!) } }
                    Said(200, buildJsonObject { put("id", c["id"]!!); put("result", fault ?: says(c["call"]!!.jsonObject["type"]!!.jsonPrimitive.content) ?: buildJsonObject { put("type", "done") }) }.toString()).ends()
                }
                else -> Said(404, "{\"why\":\"notFound\"}").ends()
            }
        }
        fun hello() = JsonObject(base["hello"]!!.jsonObject + mapOf("computer" to JsonPrimitive(calledItself), "standing" to Json.encodeToJsonElement(standing), "can" to Json.encodeToJsonElement(can)))
        fun stateSaid() = JsonObject(base["state"]!!.jsonObject + ("can" to Json.encodeToJsonElement(can)) + ("computer" to JsonObject(base["state"]!!.jsonObject["computer"]!!.jsonObject + ("paused" to pause))))
    }
    private class Met(private val id: ComputerId, private val key: String, private val computerKey: String, private val rows: List<List<String>>) : Paired(NoHandle) {
        override fun computer() = id
        override fun computerKey() = computerKey
        override fun words() = rows
        override fun key() = key
    }

    private val computers = java.util.concurrent.ConcurrentHashMap<String, Computer>()
    /** Set before the line to a key is made. */
    private var made: (Computer) -> Unit = {}
    private var pairedInTunnel: Boolean? = null
    private var meets: () -> Paired = { Met(ID, "key-1", "aa", listOf(listOf("maple", "river", "lantern"))) }
    private fun lines(front: Boolean = true, back: Duration = 200.milliseconds) = RealLines("Pixel 9", back, { _, tunnel -> pairedInTunnel = tunnel; meets() }) { key, events -> if (key == "none") throw PairingFault.Failed() else Computer(events = events).also { made(it); computers[key] = it } }.also { if (front) it.front() }
    private val store by lazy { ComputerStore(dir.root, PlainBox()) }
    private val saved get() = File(dir.root, "known.json").readBytes()
    private fun pairing(lines: RealLines) = ComputerPairing(store, lines, lines::line, { NOW }) { f -> runBlocking { f() } }
    private fun desk(lines: RealLines) = ComputerDesk(store, ID, lines::line) { NOW }
    private fun connected(lines: RealLines, key: String = "key-1") = runBlocking { meets = { Met(ID, key, "aa", listOf(listOf("maple", "river", "lantern"))) }; pairing(lines).also { it.run(CODE); assertTrue("${it.step.value}", it.step.value is ComputerPairing.Step.Connected) }; computers.getValue(key) }
    private fun soon(test: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, test) }

    /** A line counts only once `hello` was answered on it, and so does each one that comes after it. */
    @Test fun nothingIsAskedOnALineBeforeTheGreeting() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        assertEquals("dialed by itself", 0, computer.dials)
        assertNotNull(line.state(3)); assertNotNull(line.state(3))
        assertEquals(listOf(HELLO, "GET /caboose/3/state", "GET /caboose/3/state"), computer.asked)
        line.hello(); assertEquals("once for each line is enough", "GET /caboose/hello", computer.asked.last())
        computer.loses(WhyNot.BROKE); computer.goes(LineIs.OPEN); computer.asked.clear()
        line.call(3, ComputerCall.AddFolder)
        assertEquals(listOf(HELLO, "POST /caboose/3/call"), computer.asked)
    }

    @Test fun aComputerThatCallsItselfSomethingElseIsNotListenedTo() = soon {
        val lines = lines(); val computer = connected(lines); val before = saved
        computer.calledItself = "dev-ffffffffffffffff"; computer.asked.clear()
        val line = lines.line(ID, "key-1")!!
        assertTrue(runCatching { line.hello() }.exceptionOrNull() is ComputerNotVerified)
        computer.loses(WhyNot.BROKE); computer.goes(LineIs.OPEN)
        assertTrue(runCatching { line.call(3, ComputerCall.AddFolder) }.exceptionOrNull() is ComputerNotVerified)
        assertEquals("it was asked for more", listOf("GET /caboose/hello", HELLO), computer.asked)
        assertArrayEquals(before, saved)
        assertNull("another id than that of the key", lines.line("dev-ffffffffffffffff", "key-1")); assertNull(lines.line(ID, "none"))
    }

    /** The name is only a part of the key, so two computers can have the same one. */
    @Test fun aStrangerWithTheNameOfMyComputerReplacesNothing() = soon {
        val lines = lines(); connected(lines); val before = saved
        meets = { Met(ID, "key-2", "bb", listOf(listOf("maple", "river", "lantern"))) }
        val p = pairing(lines); p.run(CODE)
        assertEquals(ComputerPairing.Step.Not(NotConnected.Other), p.step.value)
        meets = { throw PairingFault.OtherComputer() }
        p.again(); p.run(CODE); assertEquals(ComputerPairing.Step.Not(NotConnected.Other), p.step.value)
        assertArrayEquals(before, saved); assertEquals("key-1", store.key(ID).let { (it as app.caboose.data.Opened.Text).plain })
    }

    @Test fun wordsWithoutALanguageStandInBoth() = soon {
        meets = { Met(ID, "key-1", "aa", listOf(listOf("maple", "river", "lantern"), listOf("Ahorn", "Fluss", "Laterne"))) }
        assertEquals(listOf("maple / Ahorn", "river / Fluss", "lantern / Laterne"), (lines().meet(CODE) as ComputerMeeting.Answer.Met).words)
    }

    /** The line breaks and the app is put away while somebody at the computer reads the words. */
    @Test fun theYesComesOverALineThatWasLostAndAnAppThatWasAway() = soon {
        val lines = lines(back = 3.seconds)
        val p = pairing(lines); val broke = MutableStateFlow(0)
        made = { it.standing = ComputerStanding.Waiting; it.more["hello"] = { broke.value++; throw RequestFault.Broke() } }
        val run = launch(Dispatchers.Default) { p.run(CODE) }
        p.step.first { it is ComputerPairing.Step.Words }
        val there = computers.getValue("key-1")
        // The one that found no line yet, and one on the line that it dialed. Then it waits for another line.
        broke.first { it >= 2 }; assertEquals("GET /caboose/hello?wait=30&model=Pixel%209", there.asked.first()); there.goes(LineIs.WAITING, WhyNot.BROKE); there.goes(LineIs.OPEN)
        // Until the third one broke too, or it would hear the yes that is only for later.
        broke.first { it >= 3 }
        lines.away(); there.standing = ComputerStanding.In; there.more.clear()
        kotlinx.coroutines.delay(3300) // Longer than a line may take to come back: while the app is away nobody counts.
        assertTrue("${p.step.value}", p.step.value is ComputerPairing.Step.Words)
        lines.front(); run.join()
        assertTrue("${p.step.value}", p.step.value is ComputerPairing.Step.Connected)
    }

    @Test fun aLineThatDoesNotComeBackEndsThePairing() = soon {
        made = { it.more["hello"] = { it.goes(LineIs.WAITING, WhyNot.BROKE); throw RequestFault.Broke() }; it.opens = true }
        val p = pairing(lines()); p.run(CODE)
        assertEquals(ComputerPairing.Step.Not(NotConnected.BrokeOff), p.step.value); assertTrue(store.book.computers.isEmpty())
    }

    @Test fun aNoIsANoAndTheKeyIsLetGo() = soon {
        made = { it.standing = ComputerStanding.Unknown }
        val p = pairing(lines()); p.run(CODE)
        assertEquals(ComputerPairing.Step.Not(NotConnected.SaidNo), p.step.value)
        made = { it.more["hello"] = { it.goes(LineIs.REVOKED); throw RequestFault.Broke() } }; meets = { Met(ID, "key-2", "aa", listOf(listOf("maple", "river", "lantern"))) }
        p.again(); p.run(CODE)
        assertEquals(ComputerPairing.Step.Not(NotConnected.NotLetIn), p.step.value); assertTrue(store.book.computers.isEmpty())
    }

    @Test fun connectedAgainTheOldLineRests() = soon {
        val lines = lines(); val old = connected(lines); assertEquals(LineIs.OPEN, old.state().line)
        connected(lines, "key-2")
        assertEquals(LineIs.RESTING, old.state().line); val dials = old.dials
        lines.away(); lines.front(); assertEquals(dials, old.dials)
    }

    /** 1008 only means: ask again. The key goes with the word of the library, and with nothing else. */
    @Test fun takenOutKeepsTheKeyUntilItIsRevoked() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines)
        val page = launch(Dispatchers.Default) { desk.watch() }
        desk.view.first { it.reach == ComputerDesk.Reach.Here && it.folders != null }
        computer.standing = ComputerStanding.Removed(ComputerStandingRemovedInner(NOW + 1000))
        computer.loses(WhyNot.TAKEN_OUT); computer.goes(LineIs.OPEN)
        desk.view.first { it.computer?.access is ComputerStanding.Removed }
        assertEquals(KeyIs.There, store.keyIs(ID))
        // Put back: the same key.
        computer.standing = ComputerStanding.In; computer.loses(WhyNot.CLOSED_THERE); computer.goes(LineIs.OPEN)
        desk.view.first { it.computer?.access == ComputerStanding.In && it.reach == ComputerDesk.Reach.Here }
        for (why in listOf(WhyNot.OTHER_KEY_OR_CLOCK, WhyNot.BROKE, WhyNot.SILENT, WhyNot.CLOSED_THERE, WhyNot.NOT_REACHED)) {
            computer.opens = false; computer.loses(why); computer.goes(LineIs.WAITING, why); computer.goes(LineIs.WAITING, why)
            desk.view.first { it.reach != ComputerDesk.Reach.Here }
            assertEquals("$why", KeyIs.There, store.keyIs(ID)); assertEquals("$why", ComputerStanding.In, store.book[ID]!!.access)
            computer.opens = true; computer.goes(LineIs.OPEN); desk.view.first { it.reach == ComputerDesk.Reach.Here }
        }
        computer.loses(WhyNot.BROKE); computer.goes(LineIs.REVOKED)
        desk.view.first { it.key == KeyIs.Gone }; page.join()
        assertEquals(KeyIs.Gone, store.keyIs(ID))
    }

    /** The computer says nothing to a phone that is out, and its line stays as it is. */
    @Test fun aPhoneThatIsPutBackIsSeenOnTheOpenPage() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines)
        computer.standing = ComputerStanding.Removed(ComputerStandingRemovedInner(NOW + 1000))
        val page = launch(Dispatchers.Default) { desk.watch() }
        desk.view.first { it.computer?.access is ComputerStanding.Removed && it.reach == ComputerDesk.Reach.Here }
        computer.standing = ComputerStanding.In
        desk.view.first { it.computer?.access == ComputerStanding.In && it.folders != null }
        computer.asked.clear(); kotlinx.coroutines.delay(ComputerBound.OUT + 500.milliseconds)
        assertEquals("a phone that is in hears it by itself", emptyList<String>(), computer.asked); page.cancel()
    }

    /** What the pages go by when they read a list again, or let a file go on. */
    @Test fun thePagesHearOfANewLineAndOfWhatIsGone() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines)
        val page = launch(Dispatchers.Default) { desk.watch() }
        desk.view.first { it.reach == ComputerDesk.Reach.Here && it.folders != null }; val first = desk.greeted.value; assertTrue(first > 0)
        computer.loses(WhyNot.BROKE); computer.goes(LineIs.OPEN); desk.greeted.first { it > first }; page.cancel()
        computer.says = { buildJsonObject { put("type", "fault"); putJsonObject("content") { put("why", "notFound") } } }
        assertEquals(ComputerDesk.Said.NotThere, desk.list("f-1", "Old")); assertEquals("a list would be read again and again", 0, desk.missing.value)
        assertEquals(ComputerDesk.Said.NotThere, desk.open("f-1", "Plan.txt")); assertEquals(1, desk.missing.value)
        assertEquals(ComputerDesk.Said.NotThere, desk.take("l-1", "l-1-0", "proof")); assertEquals(2, desk.missing.value)
    }

    @Test fun afterTooMuchNobodyCutsThePauseShort() = soon {
        val lines = lines(); val computer = connected(lines); val line = lines.line(ID, "key-1")!!
        computer.opens = false; computer.loses(WhyNot.TOO_MUCH); val dials = computer.dials
        assertTrue(runCatching { line.hello() }.exceptionOrNull() is ComputerTooMuch); assertEquals(dials, computer.dials)
        computer.goes(LineIs.OPEN); assertNotNull(line.hello())
    }

    /** Without an answer at all it is over as soon as the line says so, and not only after half a minute. */
    @Test fun aComputerThatIsOffIsKnownSoon() = soon {
        made = { it.opens = false }
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        for ((why, fault) in listOf(WhyNot.NOT_REACHED to IOException::class, WhyNot.OTHER_KEY_OR_CLOCK to ComputerNotVerified::class)) {
            val dials = computer.dials
            val asks = async(Dispatchers.Default) { runCatching { line.hello() }.exceptionOrNull() }
            while (computer.dials == dials) kotlinx.coroutines.yield()
            computer.goes(LineIs.WAITING, why); if (why == WhyNot.NOT_REACHED) { computer.goes(LineIs.DIALING); computer.goes(LineIs.WAITING, why) }
            assertEquals(fault, asks.await()!!::class)
        }
    }

    @Test fun theLineRestsWhileTheAppIsAway() = soon {
        val lines = lines(front = false); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        val asks = async(Dispatchers.Default) { line.hello() }
        kotlinx.coroutines.delay(100); assertEquals("dialed in the back", 0, computer.dials)
        lines.networkChanged(); assertEquals(LineIs.RESTING, computer.state().line)
        lines.front(); assertNotNull(asks.await())
        lines.networkChanged(); assertEquals("another network", 2u, computer.state().lines)
        lines.away(); assertEquals(LineIs.RESTING, computer.state().line)
        lines.front(); assertEquals(LineIs.OPEN, computer.state().line)
        line.close(); lines.away(); val dials = computer.dials; lines.front(); assertEquals(dials, computer.dials)
        assertTrue(runCatching { line.hello() }.exceptionOrNull() is IOException)
    }

    /** The answer goes on when the app is away, and work that begins there gets through. Then the line rests like any other. */
    @Test fun aQuestionHoldsTheLineWhileTheAppIsAway() = soon {
        val lines = lines(front = false); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        line.holds(true); assertNotNull("nobody has to come back for it", line.hello()); assertEquals(LineIs.OPEN, computer.state().line)
        lines.front(); lines.away(); assertEquals(LineIs.OPEN, computer.state().line)
        line.holds(true); line.holds(false); assertEquals("another one is still on its way", LineIs.OPEN, computer.state().line)
        line.holds(false); assertEquals(LineIs.RESTING, computer.state().line)
    }

    /** The app went away between the look and the dial. Nobody would end that line. */
    @Test fun aLineThatOpensAsTheAppGoesAwayRests() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        computer.meanwhile = { computer.meanwhile = {}; lines.away() }
        val asks = async(Dispatchers.Default) { line.hello() }
        while (computer.dials == 0) kotlinx.coroutines.yield()
        withTimeout(2_000) { computer.now.first { it.line == LineIs.RESTING && it.lines > 0u } }
        assertTrue(computer.asked.size <= 1)
        lines.front(); assertNotNull(asks.await())
        computer.meanwhile = { computer.meanwhile = {}; lines.away() }
        lines.away(); lines.front(); assertEquals(LineIs.RESTING, computer.state().line)
    }

    /** The other way round: it comes back between that look and the rest. Until the next question nobody would dial. */
    @Test fun aLineThatRestsAsTheAppComesBackIsDialed() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        assertNotNull(line.hello()); lines.away()
        computer.meanwhile = { computer.meanwhile = {}; lines.away(); computer.atRest = { lines.front() } }
        lines.front(); assertEquals(LineIs.OPEN, computer.state().line)
    }

    @Test fun anAnswerThatIsTooLongIsNotTakenIn() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        val hello = computer.hello().toString()
        computer.more["hello"] = { Said(200, hello, " ".repeat(LineRules.HELLO - hello.length)).ends() }; assertNotNull(line.hello())
        val asks = mapOf<String, Pair<Int, suspend () -> Any?>>("hello" to (LineRules.HELLO to { line.hello() }), "state" to (LineRules.STATE to { line.state(3) }), "call" to (LineRules.CALL to { line.call(3, ComputerCall.AddFolder, "k-1") }))
        for ((what, ask) in asks) {
            computer.more.clear(); line.hello()
            val said = Said(200, " ".repeat(ask.first), " ", "never asked for"); computer.more[what] = { said }
            assertTrue(what, runCatching { ask.second() }.exceptionOrNull() is ComputerUnreadable); assertTrue(what, said.closed)
        }
    }

    @Test fun theLiveLineTellsEachThingAndTakesTheStateWhenItCannotReadOne() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        val heard = Channel<ComputerLive>(Channel.UNLIMITED)
        val live = async(Dispatchers.Default) { runCatching { (line as ComputerChanges).live(3, 7) { heard.send(it) } }.exceptionOrNull() }
        assertTrue(heard.receive() is ComputerLive.State); assertTrue("GET /caboose/3/live?after=7" in computer.asked)
        computer.lives.single().pieces.run { send("data: {\"type\":\"good"); send("bye\",\"content\":{\"removed\":false}}\n\ndata: {\"type\":\"song\"}\n\n") }
        assertTrue(heard.receive() is ComputerLive.Goodbye); assertTrue(heard.receive() is ComputerLive.State); assertEquals("GET /caboose/3/state", computer.asked.last())
        computer.loses(WhyNot.BROKE)
        assertTrue(live.await() is IOException); assertTrue("left open", computer.lives.single().closed)
        // Only a new line is worth another look.
        val waits = async(Dispatchers.Default) { (line as ComputerChanges).changed() }
        kotlinx.coroutines.delay(100); assertFalse(waits.isCompleted)
        computer.goes(LineIs.OPEN); lines.line(ID, "key-1")!!.hello(); waits.await()
    }

    /** Two pages: the later one takes the live line over, and gives it back. */
    @Test fun aLiveLineThatWasTakenOverComesBack() = soon {
        val lines = lines(); val first = lines.line(ID, "key-1")!!; val second = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1")
        val one = launch(Dispatchers.Default) { first.hello(); (first as ComputerChanges).live(3, 0) { } }
        while (computer.lives.size < 1) kotlinx.coroutines.yield()
        val two = launch(Dispatchers.Default) { second.hello(); (second as ComputerChanges).live(3, 0) { } }
        while (computer.lives.size < 2) kotlinx.coroutines.yield()
        computer.lives[0].ends(); one.join()
        val waits = async(Dispatchers.Default) { (first as ComputerChanges).changed() }
        kotlinx.coroutines.delay(100); assertFalse(waits.isCompleted)
        two.cancel(); waits.await()
    }

    @Test fun aFileComesInPiecesAndGoesOnFromWhereItWas() = soon {
        val lines = lines(); val line = lines.line(ID, "key-1")!!; val computer = computers.getValue("key-1"); val out = StringBuilder()
        computer.more["p-1"] = { Said(200, "ab", "cd").breaks() }
        assertTrue(runCatching { line.parcel(3, "p-1", 0) { out.append(it.decodeToString()) } }.exceptionOrNull() is IOException)
        computer.more["p-1"] = { Said(206, "ef").ends() }
        assertEquals(true, line.parcel(3, "p-1", 4) { out.append(it.decodeToString()) })
        assertEquals("abcdef", out.toString()); assertEquals(listOf(Header("range", "bytes=4-")), computer.headers.toList())
        // Bytes from the beginning in the place of the rest would damage the file.
        computer.more["p-1"] = { Said(200, "abcdef").ends() }; assertNull(line.parcel(3, "p-1", 4) { fail() })
        for (c in of("parcels")) { computer.more["p-1"] = { Said(c.getValue("status").jsonPrimitive.int, c.getValue("body").toString()).ends() }
            assertEquals("$c", c.word("said"), "${desk(lines).also { connected(lines) }.bytes("p-1", 0) { fail() }}") }
        assertEquals(false, line.parcel(3, "p-2", 0) { fail() }); assertEquals(false, line.parcel(3, "../state", 0) { fail() })
        line.have(3, "p-1"); assertEquals("DELETE /caboose/3/parcel/p-1", computer.asked.last())
    }

    /** The question goes as to any AI server, and the rest of a broken answer is asked for under its id. */
    @Test fun anAnswerComesOverTheLineAndGoesOnWhereItBroke() = soon {
        val lines = lines(); val computer = connected(lines); val line = lines.line(ID, "key-1")!!; val out = StringBuilder()
        computer.more["completions"] = { Said(200, "ab", "cd").breaks() }; computer.headers.clear()
        assertTrue(runCatching { line.question(3, "q-1", "{}", 0) { out.append(it.decodeToString()) } }.exceptionOrNull() is IOException)
        assertEquals("POST /v1/chat/completions", computer.asked.last()); assertTrue(computer.headers.containsAll(listOf(Header("caboose-request", "q-1"), Header("caboose-keep", "1"), Header("caboose-for", "question"))))
        for (use in AskFor.entries) { computer.headers.clear(); computer.more["completions"] = { Said(200, "").ends() }; line.question(3, "q-1", "{}", 0, use) { }
            assertEquals(use.word, computer.headers.single { it.name == "caboose-for" }.value); assertEquals("$use", use.kept, computer.headers.any { it.name == "caboose-keep" }) }
        computer.more["q-1"] = { Said(200, "ef").ends() }; assertEquals(true, line.question(3, "q-1", null, 4) { out.append(it.decodeToString()) })
        assertEquals("abcdef", out.toString()); assertEquals("GET /caboose/3/answer/q-1?from=4", computer.asked.last())
        computer.more["completions"] = { Said(409, """{"error":{"type":"caboose","code":"changed"}}""").ends() }
        assertEquals(ComputerWhy.Changed, (runCatching { line.question(3, "q-1", "{}", 0) { fail() } }.exceptionOrNull() as ComputerRefused).refusal.why)
        // The fault of a service is not one of the computer.
        computer.more["completions"] = { Said(429, """{"error":{"type":"rate_limit"}}""").ends() }; assertEquals(429, (runCatching { line.question(3, "q-1", "{}", 0) { fail() } }.exceptionOrNull() as ComputerServiceFault).status)
        // Nothing of it went out on a line that does not greet, and all of it may have on one that breaks later.
        computer.loses(WhyNot.BROKE); computer.goes(LineIs.OPEN); val name = computer.calledItself; computer.calledItself = "dev-ffffffffffffffff"
        assertTrue(runCatching { line.question(3, "q-1", "{}", 0) { fail() } }.exceptionOrNull() is ComputerNeverLeft); computer.calledItself = name; line.hello()
        val asked = computer.asked.size; assertNull(line.question(3, "../state", "{}", 0) { fail() }); assertEquals("an id that leads elsewhere", asked, computer.asked.size)
    }

    /** A pause refuses the folders and ends a file on its way. What is listed stays, and what was refused comes once after it, by itself. */
    @Test fun aPauseTakesNothingAwayAndGoesOnOnceAfterIt() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines); val until = NOW + 3600
        val page = launch(Dispatchers.Default) { desk.watch() }
        desk.view.first { it.reach == ComputerDesk.Reach.Here && it.folders != null }
        val item = """{"name":"Plan.txt","path":"Plan.txt","bytes":6,"changed":1}"""
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest("abcdef".toByteArray()).joinToString("") { "%02x".format(it) }
        fun calls(kind: String) = Json.parseToJsonElement(if (kind == "list") """{"type":"page","content":{"items":[$item],"more":"2"}}""" else """{"type":"parcel","content":{"parcel":"p-1","name":"Plan.txt","bytes":6,"sha256":"$sum","until":$until}}""").jsonObject
        computer.says = ::calls
        val listing = ComputerListing { path, find, after -> desk.list("f-1", path, find, after) }
        listing.look("", ""); assertEquals(1, listing.shown.value.items?.size)
        val dir = File(dir.root, "fetch")
        val files = ComputerItem("Plan.txt", "Plan.txt", null, 6, 1)
        val fetch = ComputerFetch(files, { desk.open("f-1", "Plan.txt") }, desk::bytes, desk::have, dir, { Long.MAX_VALUE / 2 }, { false }, paused = desk::paused)
        val open = Said(200, "abc"); computer.more["p-1"] = { open }
        val going = async(Dispatchers.Default) { fetch.go() }
        fetch.step.first { it == ComputerFetch.Step.Going(3, 6) }

        // The bytes end first, and what the page knows of the pause comes from the question after it.
        computer.pause = buildJsonObject { put("until", until) }; open.breaks(); going.await()
        val paused = ComputerDesk.Said.Paused(until)
        assertEquals(ComputerFetch.Step.Not(ComputerFetch.Why.There(paused)), fetch.step.value)
        assertEquals("Studio is paused until 20:00.", ComputerPageWords.not(ComputerFetch.Why.There(paused), "Studio", NOW, java.time.ZoneOffset.UTC).title)
        assertEquals("what came stays", 3L, File(dir, "part").length()); assertNotNull(desk.view.value.pause(NOW))
        listing.more(); assertEquals(paused, listing.shown.value.said); assertEquals(1, listing.shown.value.items?.size)
        listing.look("", ""); assertEquals(paused, listing.shown.value.said); assertEquals(1, listing.shown.value.items?.size); assertEquals("2", listing.shown.value.more)
        fetch.back(); assertEquals("tried in the pause", ComputerFetch.Step.Not(ComputerFetch.Why.There(paused)), fetch.step.value)

        computer.pauses(null); desk.view.first { it.pause(NOW) == null }
        computer.more["p-1"] = { Said(206, "def").ends() }; computer.asked.clear()
        fetch.back(); fetch.back(); listing.goesOn(); listing.goesOn(); page.cancel()
        assertEquals("abcdef", (fetch.step.value as ComputerFetch.Step.Here).file.readText()); assertTrue(listing.shown.value.said is ComputerDesk.Said.Page)
        assertEquals("only the list is asked for again", 1, computer.asked.count { it.endsWith("/call") }); assertEquals(1, computer.asked.count { it.startsWith("GET") && it.endsWith("/parcel/p-1") })
    }

    /** A line that is really gone is no pause. */
    @Test fun aFileThatIsCutWithoutAPauseGoesOnFromThere() = soon {
        val lines = lines(); connected(lines); val desk = desk(lines); val dir = File(dir.root, "fetch")
        val fetch = ComputerFetch(ComputerItem("Plan.txt", "Plan.txt", null, 6, 1), { ComputerDesk.Said.Ready(ComputerParcel("p-1", "Plan.txt", 6, "aa", NOW)) }, desk::bytes, desk::have, dir, { Long.MAX_VALUE / 2 }, { false }, paused = desk::paused)
        computers.getValue("key-1").more["p-1"] = { Said(200, "abc").breaks() }
        fetch.go(); assertEquals(ComputerFetch.Step.Not(ComputerFetch.Why.BrokeOff(3, 6)), fetch.step.value)
    }

    /** The computer reads a file to its end before it answers, which takes minutes for a large one on a slow disk. */
    @Test fun aFileIsWaitedForLongerThanAnythingElse() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines); computer.bounds.clear()
        desk.remove("f-9"); desk.open("f-1", "Plan.txt"); desk.list("f-1", ""); desk.take("l-1", "l-1-0", "proof")
        assertEquals(listOf(30_000L, 1_800_000L, 30_000L, 1_800_000L), computer.bounds)
    }

    /** Undo moves each file back before it answers, so it is waited for as long as a file is. */
    @Test fun undoWaitsAsLongAsAFileDoes() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines); computer.bounds.clear()
        val undo = ComputerCall.Undo(ComputerCallUndoInner("d-1"))
        val read = ComputerBound.of(ComputerCall.Open(ComputerCallOpenInner("f-1", "Plan.txt")))
        assertEquals(read, ComputerBound.of(undo)); assertEquals(read, ComputerBound.of(ComputerCall.Take(ComputerTake("l-1", "l-1-0", "proof"))))
        desk.hear(undo, ComputerBound.of(undo)); assertEquals(listOf(read.inWholeMilliseconds), computer.bounds)
    }

    @Test fun whatIsTooLargeIsSaid() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines)
        computer.more["call"] = { throw RequestFault.TooLarge() }; assertEquals(ComputerDesk.Said.TooLarge, desk.remove("f-9"))
        computer.more["call"] = { Said(413, "{\"why\":\"tooLong\"}").ends() }; assertEquals(ComputerDesk.Said.TooLarge, desk.remove("f-9"))
    }

    /** It has not caught up with this phone. Nobody hears of it, unless it goes on and on. */
    @Test fun aComputerThatNeedsAMomentIsAskedAgain() = soon {
        val lines = lines(); val computer = connected(lines); val desk = desk(lines)
        val held = { Said(429, "{\"why\":\"tooMany\",\"seconds\":1}").ends() }
        computer.more["call"] = { computer.more.remove("call"); held() }
        val ids = mutableListOf<String>(); computer.heard = { ids += it }
        assertEquals(ComputerDesk.Said.Done, desk.remove("f-9"))
        assertEquals("the same call", 1, ids.toSet().size); assertEquals(2, ids.size)
        var asked = 0
        computer.more["p-1"] = { if (asked++ == 0) held() else Said(200, "abc").ends() }
        assertEquals(ComputerDesk.Said.Done, desk.bytes("p-1", 0) {}); assertEquals(2, asked)
        asked = 0; computer.more["call"] = { asked++; held() }
        assertEquals(ComputerDesk.Said.Later(1), desk.remove("f-9")); assertEquals(LineRules.PATIENCE, asked)
        asked = 0; computer.more["call"] = { asked++; Said(429, "{\"why\":\"tooMany\"}").ends() }
        assertEquals(ComputerDesk.Said.Failed, desk.remove("f-9")); assertEquals(1, asked)
    }

    /** The line asks before each try, because a tunnel can be switched on at any time. */
    @Test fun theLineHearsWhetherThereIsATunnel() = soon {
        val lines = lines(); val computer = connected(lines); assertEquals(false, pairedInTunnel); assertFalse(computer.events!!.hasTunnel())
        lines.tunnel = { true }; assertTrue(computer.events.hasTunnel())
        lines.meet(CODE); assertEquals(true, pairedInTunnel)
    }

    /** The first computers offer folders alone. One that has more to offer later changes nothing here by itself. */
    @Test fun aComputerIsNeverAskedAQuestion() = soon {
        for (can in listOf(listOf("folders"), listOf("folders", "dance", "services", "chat"))) {
            computers.clear(); made = { it.can = can }
            val key = "key-${can.size}"; val lines = lines(); val computer = connected(lines, key); val desk = desk(lines)
            val page = launch(Dispatchers.Default) { desk.watch() }
            val view = desk.view.first { it.reach == ComputerDesk.Reach.Here && it.folders != null }
            assertEquals(setOf(ComputerCan.Folders), view.can)
            assertEquals("Ready", ComputerPageWords.setting(view, network = true, now = NOW).value); assertNull(ComputerPageWords.top(view.standing(true, NOW)!!, "Studio", 0, NOW))
            desk.remove("f-9"); desk.list("f-1", ""); desk.refresh(); page.cancel()
            assertTrue("${computer.asked}", computer.asked.size > 4 && computer.asked.all { it.contains(" /caboose/") && !it.contains("/answer/") })
        }
    }

    private companion object {
        const val ID = "dev-0123456789abcdef"; const val NOW = 1_766_602_800L
        /** Another one each time, because a code works once. */
        val CODE get() = "https://caboose.example/connect?l=en&w=1#v=1&host=Caboose&n=${RequestId.new()}"
        const val HELLO = "GET /caboose/hello?model=Pixel%209"
    }
}
