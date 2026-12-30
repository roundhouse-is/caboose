package app.caboose.computer

import app.caboose.mail.PlainBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/** Who answers a question to a computer is shown before the first one goes there, held by `computer/answers.json`. */
class ComputerQuestionTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun vector(name: String) = Json.parseToJsonElement(javaClass.getResource("/computer/$name.json")!!.readText()).jsonObject
    private val all = vector("answers"); private val base = vector("standing")
    private fun JsonObject.word(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.words(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun laid(under: JsonElement, over: JsonElement): JsonElement =
        if (under is JsonObject && over is JsonObject && "type" !in over) JsonObject(under + over.mapValues { (k, v) -> laid(under[k] ?: JsonNull, v) }) else over
    private fun state(over: JsonElement) = ContractReading.read<ComputerState>(laid(base["state"]!!, over).toString())!!
    private val hello = ContractReading.read<ComputerHello>(base["hello"]!!.toString())!!

    @Test fun aNameIsShownBeforeTheFirstQuestionGoesThere() {
        val cases = all["who"]!!.jsonArray.map { it.jsonObject }; assertEquals(16, cases.size)
        for (c in cases) {
            val name = c.word("name"); val known = KnownComputer("c-1", "p-1", state = state(c["state"]!!), services = c.words("shown").toSet(), told = c.words("told").toSet())
            val by = WhoAnswers.of(known)
            assertEquals(name, c.word("model"), (by as? WhoAnswers.Known)?.model)
            assertEquals(name, c.word("notSeen"), (by as? WhoAnswers.NotSeen)?.service?.service)
            val quietly = (by as? WhoAnswers.Known)?.quietly; val shown = by as? WhoAnswers.NotSeen ?: quietly
            assertEquals(name, c.word("quietly"), quietly?.service?.service)
            assertEquals(name, c["mayRefuse"]?.jsonPrimitive?.boolean, shown?.mayRefuse)
            assertEquals(name, c["nobody"] != null, by == WhoAnswers.Nobody)
            if (shown != null) assertEquals(name, c.words("line"), ComputerWords.answers(shown.service, null).let { listOf(it.title, it.rest) })
            assertEquals(name, c.words("refused"), WhoAnswers.refused(known.state).map(ComputerWords::refused))
        }
    }

    /** A computer that says what stands in the case. */
    private inner class Scripted(private val states: List<ComputerState?>, private val replies: List<JsonObject> = emptyList(), private var backs: Int = 0, private val calls: (ComputerCall) -> ComputerCallResult = { ComputerCallResult.Done }) : ComputerLine, ComputerChanges {
        /** Set when a computer that was away can be reached again. */
        val back = CompletableDeferred<Unit>()
        override suspend fun changed() { if (backs-- <= 0) back.await() }
        val let = CompletableDeferred<String>()
        override suspend fun lets(contract: Int, question: ComputerId) { let.complete(question) }
        /** What comes over the live line. Without it that ends at once. */
        var news: Channel<ComputerLive>? = null
        override suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) { news?.let { for (n in it) heard(n) } }
        val sent = mutableListOf<String>(); val ids = mutableSetOf<String>(); val uses = mutableSetOf<AskFor>(); val asked = mutableListOf<ComputerCall>()
        private var looks = 0
        /** It says that this phone is out. The line is over then, and waits for nothing. */
        @Volatile var out = false; @Volatile var refused = 0
        var onCut: suspend () -> Unit = {}
        override suspend fun hello(): ComputerHello { if (out) { refused++; back.complete(Unit); throw ComputerRevoked() }; return this@ComputerQuestionTest.hello.copy(computer = "c-1", contract = ComputerVersions(1, 3)) }
        override suspend fun state(contract: Int) = states[minOf(looks++, states.lastIndex)] ?: throw IOException("It is away.")
        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult { asked += call; return calls(call) }
        override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? {
            uses += use
            val r = replies[sent.size]; ids += id
            sent += if (body == null) "from $from" else Json.parseToJsonElement(body).jsonObject.let { assertEquals("hello", it.word("ask")); it.word("model")!! }
            r.word("text")?.let { take(it.toByteArray()) }
            if (r["cut"] != null) onCut()
            if (r["cut"] != null) throw IOException("The line broke.")
            r.word("status")?.let { throw ComputerServiceFault(it.toInt(), r.word("fault")!!) }
            r.word("why")?.let { throw ComputerRefused(Refusal.read("""{"error":{"type":"caboose","code":"$it"}}""")!!) }
            return true
        }
    }
    private fun desk(line: ComputerLine, says: MutableStateFlow<PhoneSays>? = null, hasKey: (suspend () -> PickKey.Kept?)? = null): ComputerDesk {
        val store = ComputerStore(File(tmp.newFolder(), "computer"), PlainBox())
        store.connected("c-1", store.meets("c-1", "key-1", typed = false), hello.copy(computer = "c-1"), NOW)
        return ComputerDesk(store, "c-1", { _, _ -> line }, kept = 100.milliseconds, hasKey = hasKey, says = says) { NOW }
    }
    private val question = JsonObject(mapOf("ask" to JsonPrimitive("hello")))
    private fun soon(test: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, test) }

    @Test fun aQuestionGoesOnlyToWhoWasShownAndKeepsItsId() = soon {
        val cases = all["asks"]!!.jsonArray.map { it.jsonObject }; assertEquals(24, cases.size)
        for (c in cases) {
            val name = c.word("name"); val line = Scripted(c["states"]!!.jsonArray.map { if (it == JsonNull) null else state(it) }, c["replies"]!!.jsonArray.map { it.jsonObject }, c["back"]?.jsonPrimitive?.int ?: 0); val desk = desk(line)
            c.words("shown").forEach { desk.sees(it) }
            val got = StringBuilder(); val end = desk.ask("q-1", question) { got.append(it.decodeToString()) }
            assertEquals(name, c.words("sent"), line.sent); assertTrue(name, line.ids.all { it == "q-1" }); assertEquals(name, c.word("got").orEmpty(), got.toString())
            assertEquals(name, c.word("end"), when (end) { Asked.Whole -> "whole"; Asked.Nobody -> "nobody"; is Asked.NotSeen -> "notSeen ${end.by.service.service}"; is Asked.Not -> "not"; is Asked.Fault -> "fault ${end.status} ${end.body}" })
            assertEquals(name, c["had"]?.jsonPrimitive?.boolean, (end as? Asked.Not)?.had)
            if (end == Asked.Whole) assertEquals(name, "q-1", line.let.await())
            if (end is Asked.Not) assertEquals(name, c.words("says"), ComputerPageWords.notAnswered(end, "Home computer", NOW).let { l -> listOf(l.title, l.rest).take(c.words("says").size) })
        }
    }

    private val fernwood = all["who"]!!.jsonArray[1].jsonObject["state"]!!
    private val birch = all["who"]!!.jsonArray[13].jsonObject["state"]!!

    @Test fun goingOnSendsItThere() = soon {
        val line = Scripted(listOf(state(fernwood)), listOf(JsonObject(mapOf("text" to JsonPrimitive("abc"))))); val desk = desk(line)
        assertTrue(desk.ask("q-1", question) { fail() } is Asked.NotSeen)
        desk.sees("4"); assertEquals(Asked.Whole, desk.ask("q-1", question) {}); assertEquals(listOf("service/4"), line.sent)
    }

    @Test fun workInTheBackgroundWaitsUntilTheNameWasSeen() = soon {
        val line = Scripted(listOf(state(fernwood)), listOf(JsonObject(mapOf("text" to JsonPrimitive("abc"))))); val desk = desk(line); desk.refresh()
        val work = async(Dispatchers.Default) { desk.ask("q-1", question, AskFor.Task) {} }
        repeat(50) { kotlinx.coroutines.yield() }; assertTrue(work.isActive); assertEquals(emptyList<String>(), line.sent)
        desk.sees("4"); assertEquals(Asked.Whole, work.await()); assertEquals(listOf("service/4"), line.sent)
    }

    /** The app was started again, and the computer is off until later. */
    @Test fun workInTheBackgroundWaitsForAComputerThatIsAway() = soon {
        val line = Scripted(listOf(null, state(all["asks"]!!.jsonArray[6].jsonObject["states"]!!.jsonArray[0])), listOf(JsonObject(mapOf("text" to JsonPrimitive("abc"))))); val desk = desk(line)
        val work = async(Dispatchers.Default) { desk.ask("q-1", question, AskFor.Task) {} }
        desk.view.first { it.reach == ComputerDesk.Reach.NotHere }; repeat(50) { kotlinx.coroutines.yield() }; assertTrue(work.isActive); assertEquals(emptyList<String>(), line.sent)
        line.back.complete(Unit); assertEquals(Asked.Whole, work.await()); assertEquals(listOf("computer"), line.sent); assertEquals("nobody is kept waiting by it", setOf(AskFor.Task), line.uses)
    }

    /** Nothing brings that back, so the work ends and says it. */
    @Test fun aPhoneThatIsOutIsToldSoAndDoesNotAskOn() = soon {
        for ((use, later) in listOf(AskFor.Question to false, AskFor.Task to false, AskFor.Task to true)) {
            val line = Scripted(listOf(null)); line.out = !later; val desk = desk(line)
            val work = async(Dispatchers.Default) { withTimeoutOrNull(5_000) { desk.ask("q-1", question, use) { fail() } } }
            if (later) { desk.view.first { it.reach == ComputerDesk.Reach.NotHere }; line.out = true; line.back.complete(Unit) }
            assertEquals("$use, later: $later", Asked.Not(ComputerDesk.Said.Removed), work.await()); assertEquals(emptyList<String>(), line.sent)
        }
    }

    /** The page hears it while an answer is on its way, and the line that broke is not waited for any more. */
    @Test fun anAnswerToAPhoneThatIsOutEnds() = soon {
        val line = Scripted(listOf(state(all["asks"]!!.jsonArray[6].jsonObject["states"]!!.jsonArray[0])), List(200) { JsonObject(if (it == 0) mapOf("text" to JsonPrimitive("ab"), "cut" to JsonPrimitive(true)) else emptyMap()) }); val desk = desk(line)
        line.onCut = { line.out = true; desk.refresh() }; val got = StringBuilder()
        val end = async(Dispatchers.Default) { withTimeoutOrNull(5_000) { desk.ask("q-1", question) { got.append(it.decodeToString()) } } }
        assertEquals(Asked.Not(ComputerDesk.Said.Removed, had = true), end.await()); assertEquals("ab", "$got"); assertEquals(listOf("computer"), line.sent); assertEquals("nobody asks on", 1, line.refused)
    }

    /** Nobody has to say yes for it, and its line is there once. */
    @Test fun aServiceAtHomeAnswersAtOnce() = soon {
        val home = JsonObject(fernwood.jsonObject + ("services" to JsonArray(listOf(JsonObject(fernwood.jsonObject["services"]!!.jsonArray[0].jsonObject + ("runs" to JsonPrimitive("homeNetwork")))))))
        val line = Scripted(listOf(state(home)), listOf(JsonObject(mapOf("text" to JsonPrimitive("abc"))))); val desk = desk(line)
        assertEquals("not even for work that nobody looks at", Asked.Whole, desk.ask("q-1", question, AskFor.Task) {}); assertEquals(listOf("service/4"), line.sent)
        fun by() = WhoAnswers.of(desk.view.value.computer!!) as WhoAnswers.Known
        assertEquals("4", by().quietly?.service?.service); desk.told("4"); assertNull(by().quietly); assertEquals(emptySet<String>(), desk.view.value.computer!!.services)
    }

    @Test fun notThisOneBringsTheNextNameAndCanBeTakenBack() = soon {
        val line = Scripted(listOf(state(fernwood), state(birch), state(fernwood))); val desk = desk(line)
        assertEquals("4", (desk.ask("q-1", question) {} as Asked.NotSeen).by.service.service)
        assertEquals(ComputerDesk.Said.Done, desk.use("4", yes = false))
        assertEquals(listOf<ComputerCall>(ComputerCall.UseService(ComputerCallUseServiceInner("4", false))), line.asked)
        assertEquals("5", (desk.ask("q-1", question) {} as Asked.NotSeen).by.service.service); assertEquals(listOf("4"), desk.view.value.refused.map { it.service })
        assertEquals(ComputerDesk.Said.Done, desk.use("4", yes = true)); assertEquals(emptyList<ComputerService>(), desk.view.value.refused)
        assertEquals("who takes it back has read its name", WhoAnswers.Known("service/4"), WhoAnswers.of(desk.view.value.computer!!)); assertEquals(emptyList<String>(), line.sent)
    }

    /** It was removed at the computer in the meantime, so the state is taken anew. Any other refusal leaves all as it is. */
    @Test fun aServiceThatIsGoneIsAsGoodAsRefused() = soon {
        val gone = Scripted(listOf(state(fernwood), state(birch))) { ComputerCallResult.Fault(ComputerFault(ComputerWhy.Changed)) }
        desk(gone).let { it.refresh(); assertEquals(ComputerDesk.Said.Done, it.use("4", yes = false)); assertEquals("5", (WhoAnswers.of(it.view.value.computer!!) as WhoAnswers.NotSeen).service.service) }
        val busy = Scripted(listOf(state(fernwood), state(birch))) { ComputerCallResult.Fault(ComputerFault(ComputerWhy.Busy)) }
        desk(busy).let { it.refresh(); assertEquals(ComputerDesk.Said.Later(null), it.use("4", yes = false)); assertEquals("4", (WhoAnswers.of(it.view.value.computer!!) as WhoAnswers.NotSeen).service.service) }
    }

    @Test fun allMyFilesWorksOnceItIsSwitchedOnThere() = soon {
        val on = JsonObject(mapOf("can" to Json.parseToJsonElement("""["folders","fetch"]"""), "you" to Json.parseToJsonElement("""{"may":{"type":"ownThings","content":{"fetch":true}}}""")))
        var may = false; val found = ComputerFound("l-1", listOf(ComputerFoundFile("l-1-0", "Plan.txt", listOf("Documents"), 6, NOW)), ComputerNotAll.Time)
        val line = Scripted(listOf(state(JsonObject(on - "you")), state(on))) { call ->
            when (call) { is ComputerCall.Introduce -> ComputerCallResult.Done; is ComputerCall.Find -> if (may) ComputerCallResult.Found(found) else ComputerCallResult.Fault(ComputerFault(ComputerWhy.NotAllowed)); else -> ComputerCallResult.Fault(ComputerFault(ComputerWhy.Expired)) }
        }
        val desk = desk(line); assertNull(desk.view.value.allFiles); desk.refresh(); assertEquals(false, desk.view.value.allFiles)
        assertEquals(ComputerDesk.Said.NotSwitchedOn, desk.find("plan", "key"))
        may = true; desk.refresh(); assertEquals(true, desk.view.value.allFiles)
        assertEquals(ComputerDesk.Said.Found(found), desk.find(" the  plan ", "key"))
        assertEquals(ComputerCall.Introduce(ComputerIntroduce(ContractRules.SPEAKS, "key", uses = ComputerCan.USES)) to ComputerCall.Find(ComputerFind(listOf("the", "plan"))), line.asked.takeLast(2).let { it[0] to it[1] })
        assertEquals(ComputerDesk.Said.TooOld, desk.take("l-1", "l-1-0", "proof")); assertEquals(ComputerCall.Take(ComputerTake("l-1", "l-1-0", "proof")), line.asked.last())
    }

    /** The list was let go of, or brought all that it may, or the file is another one or gone since then. The person has tapped a file, and hears nothing of that. */
    @Test fun aListThatIsOverIsSearchedAgainQuietly() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"""))
        fun found(list: String, vararg places: String) = ComputerFound(list, places.mapIndexed { i, p -> ComputerFoundFile("$list-$i", "Plan.txt", listOf(p), 6, NOW) })
        for (over in listOf(ComputerWhy.Expired, ComputerWhy.TooMany, ComputerWhy.Changed)) for ((again, end) in listOf(found("l-2", "House", "Documents") to ComputerDesk.Said.Ready(ComputerParcel("p-1", "Plan.txt", 6, "00", NOW)), found("l-2", "House") to ComputerDesk.Said.NotThere, found("l-2", "House").copy(notAll = ComputerNotAll.Time) to ComputerDesk.Said.TooOld)) {
            val line = Scripted(listOf(on)) { call -> when (call) {
                is ComputerCall.Introduce -> ComputerCallResult.Done; is ComputerCall.Find -> ComputerCallResult.Found(again)
                is ComputerCall.Take -> if (call.content.list == "l-1") ComputerCallResult.Fault(ComputerFault(over)) else ComputerCallResult.Parcel(ComputerParcel("p-1", "Plan.txt", 6, "00", NOW))
                else -> throw AssertionError("$call")
            } }
            val desk = desk(line); desk.refresh(); val signed = mutableListOf<String>(); val old = found("l-1", "Documents")
            val pick = desk.Pick("the plan", old.list, old.files[0], { "key" }) { signed += it; "proof ${signed.size}" }
            assertEquals("$over", end, pick.take()); assertEquals("$over", if (end == ComputerDesk.Said.NotThere) 1 else 0, desk.missing.value); assertEquals(1, line.asked.count { it is ComputerCall.Find })
            if (end is ComputerDesk.Said.Ready) { assertEquals(listOf(ContractRules.pickText("c-1", "l-1", "l-1-0"), ContractRules.pickText("c-1", "l-2", "l-2-1")), signed); assertEquals("each has its own proof", 2, line.asked.filterIsInstance<ComputerCall.Take>().map { it.content.proof }.toSet().size) }
        }
    }

    /** The computer has the key of before a new screen lock. The search that brings the new one is quiet as well. */
    @Test fun aKeyThatIsOverIsReplacedQuietly() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}""")); val parcel = ComputerParcel("p-1", "Plan.txt", 6, "00", NOW)
        for ((case, end) in mapOf("not proved" to ComputerDesk.Said.Ready(parcel), "dead here" to ComputerDesk.Said.Ready(parcel), "the person said no" to ComputerDesk.Said.NotConfirmed)) {
            var known: String? = null; var mine = "old"; var lists = 0
            val line = Scripted(listOf(on)) { call -> when (call) {
                is ComputerCall.Introduce -> { known = call.content.pickKey; ComputerCallResult.Done }
                is ComputerCall.Find -> ComputerCallResult.Found(ComputerFound("l-${++lists}", listOf(ComputerFoundFile("f-$lists", "Plan.txt", listOf("Documents"), 6, NOW))))
                is ComputerCall.Take -> if (call.content.proof == "by $known") ComputerCallResult.Parcel(parcel) else ComputerCallResult.Fault(ComputerFault(ComputerWhy.PickNotProved))
                else -> throw AssertionError("$call")
            } }
            val desk = desk(line); desk.refresh(); val old = (desk.find("the plan", mine) as ComputerDesk.Said.Found).found
            var dead = case == "dead here"; if (case == "not proved") mine = "new"
            val pick = desk.Pick("the plan", old.list, old.files[0], { if (dead) { dead = false; mine = "new" }; mine }) { if (dead || case == "the person said no") null else "by $mine" }
            assertEquals(case, end, pick.take()); assertEquals(case, if (end is ComputerDesk.Said.Ready) 2 else 1, lists)
        }
    }

    /** The pages of the computer offer only what this app can use. Each such call replaces the key as well, so one without it would end a search. */
    @Test fun theComputerHearsOnceWhatTheAppCanUse() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"""))
        val told = Channel<ComputerIntroduce>(Channel.UNLIMITED); var known: String? = "of before"; var away = 1
        val line = Scripted(listOf(on)) { call -> when (call) {
            is ComputerCall.Introduce -> if (away-- > 0) throw IOException("It is away.").also { told.trySend(call.content) } else { known = call.content.pickKey; told.trySend(call.content); ComputerCallResult.Done }
            is ComputerCall.Find -> ComputerCallResult.Found(ComputerFound("l-1", listOf(ComputerFoundFile("f-1", "Plan.txt", listOf("Documents"), 6, NOW))))
            else -> ComputerCallResult.Done
        } }
        var kept: PickKey.Kept? = null; val looked = Channel<Unit>(Channel.UNLIMITED); val desk = desk(line) { kept.also { looked.trySend(Unit) } }
        desk.refresh(); looked.receive()
        kept = PickKey.Kept("mine"); val all = listOf("chat", "services", "folders", "fetch", "jobs", "sort", "sortInside", "lookInto", "websites", "actOnWebsites", "signIns", "showBrowsers")
        desk.refresh(); assertEquals("a key that cannot be read now is not replaced by none", "mine", told.receive().pickKey); desk.refresh(); val said = told.receive(); assertEquals("mine" to all, said.pickKey to said.uses)
        desk.find("plan", "new"); assertEquals("new" to all, told.receive().let { it.pickKey to it.uses })
        repeat(2) { desk.refresh() }; desk.find("plan", "new"); assertEquals("new", known); assertEquals("once, and with each search", 4, line.asked.count { it is ComputerCall.Introduce })
    }

    /** The computer gets ready what this phone has no service for, so it hears of it with each greeting that is new to it, and once after each change. */
    @Test fun theComputerHearsWhatThisPhoneLacks() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"""))
        val told = Channel<ComputerIntroduce>(Channel.UNLIMITED); val breaks = AtomicBoolean(false)
        val line = Scripted(listOf(on)) { call -> when (call) {
            is ComputerCall.Introduce -> { val fail = breaks.get(); told.trySend(call.content); if (fail) throw IOException("The line broke."); ComputerCallResult.Done }
            is ComputerCall.Find -> ComputerCallResult.Found(ComputerFound("l-1", emptyList()))
            else -> ComputerCallResult.Done
        } }
        val all = PhoneSays(PhoneLacks.ALL, ownVoice = true, language = "de-AT"); val says = MutableStateFlow(all.copy(lacks = null))
        fun ComputerIntroduce.says() = PhoneSays(lacks, ownVoice, language)
        val desk = desk(line, says) { PickKey.Kept("mine") }
        repeat(50) { kotlinx.coroutines.yield() }; assertTrue("nothing before it was reached", line.asked.isEmpty())
        desk.refresh(); assertEquals("the list has not loaded, so the field is left out", all.copy(lacks = null), told.receive().says())
        says.value = all; told.receive().let { assertEquals(all, it.says()); assertEquals("the key goes along", "mine", it.pickKey); assertEquals(ComputerCan.USES, it.uses) }
        repeat(2) { desk.refresh() }; says.value = all.copy()
        desk.find("plan", "new"); assertEquals("a search keeps the list", all, told.receive().says())
        val less = all.copy(lacks = PhoneLacks.ALL - "chat"); breaks.set(true)
        says.value = less; assertEquals("a service was added", less, told.receive().says())
        // The line broke, so the next greeting brings it.
        breaks.set(false); desk.refresh(); assertEquals(less, told.receive().says())
        repeat(2) { desk.refresh() }; desk.find("plan", "new"); assertEquals(less, told.receive().says())
        assertEquals("nothing twice", 6, line.asked.count { it is ComputerCall.Introduce })
    }

    /** Two of one name in one place, such as on two disks. Size and time tell them apart, and where they do not, they are the same to the person too. */
    @Test fun twoOfOneNameInOnePlaceAreToldApart() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}""")); val parcel = ComputerParcel("p-1", "Plan.txt", 6, "00", NOW)
        for ((sizes, taken) in listOf(listOf(9L, 6L) to "n-1", listOf(6L, 6L) to "n-0", listOf(8L, 9L) to null)) {
            val line = Scripted(listOf(on)) { call -> when (call) {
                is ComputerCall.Find -> ComputerCallResult.Found(ComputerFound("l-2", sizes.mapIndexed { i, b -> ComputerFoundFile("n-$i", "Plan.txt", listOf("Documents"), b, NOW) }))
                is ComputerCall.Take -> if (call.content.list == "l-2") ComputerCallResult.Parcel(parcel) else ComputerCallResult.Fault(ComputerFault(ComputerWhy.Expired))
                else -> ComputerCallResult.Done
            } }
            val desk = desk(line); desk.refresh()
            val said = desk.Pick("the plan", "l-1", ComputerFoundFile("l-1-0", "Plan.txt", listOf("Documents"), 6, NOW), { "key" }) { "proof" }.take()
            assertEquals("$sizes", if (taken == null) ComputerDesk.Said.TooOld else ComputerDesk.Said.Ready(parcel), said)
            assertEquals("$sizes", taken, line.asked.filterIsInstance<ComputerCall.Take>().map { it.content.file }.singleOrNull { it != "l-1-0" })
        }
    }

    @Test fun oneUnlockHoldsForFiveMinutes() = soon {
        var now = 1_000L; var asked = 0; var yes = true; var opens = true; val unlock = PickUnlock { now }
        suspend fun sign() = unlock.sign({ asked++; yes.also { opens = it } }) { if (opens) "signed" else null }
        assertEquals("signed", sign()); assertEquals(1, asked); now += PickUnlock.HOLDS_MS - 1; assertEquals("signed", sign()); assertEquals(1, asked)
        assertEquals(300_000L, PickUnlock.HOLDS_MS); now += 1; assertEquals("signed", sign()); assertEquals("it does not go on by being used", 2, asked)
        opens = false; assertEquals("the key shut earlier", "signed", sign()); assertEquals(3, asked)
        now += PickUnlock.HOLDS_MS; yes = false; assertNull(sign()); assertNull(sign()); assertEquals("a no holds for nothing", 5, asked)
    }

    private companion object { const val NOW = 1_798_051_320L }

    /** The list of the websites comes by asking alone, once after each greeting and once after each news of a change. */
    @Test fun theWebsitesAreAskedForWhenTheyChange() = soon {
        val on = state(Json.parseToJsonElement("""{"can":["websites","signIns"]}"""))
        var there = listOf(ComputerSignIn("library.example", signedIn = NOW - 5)); val asked = Channel<Unit>(Channel.UNLIMITED)
        val line = Scripted(listOf(on)) { call -> if (call == ComputerCall.ShowWebsites) ComputerCallResult.Websites(ComputerSignIns(there)).also { asked.trySend(Unit) } else ComputerCallResult.Done }
        val news = Channel<ComputerLive>(Channel.UNLIMITED).also { line.news = it }; val desk = desk(line)
        assertNull("not known is not the same as none", desk.view.value.sites)
        val page = async(Dispatchers.Default) { desk.watch() }
        news.send(ComputerLive.State(on)); assertEquals(there, desk.view.first { it.sites != null }.sites); asked.receive()
        news.send(ComputerLive.State(on)); there = there.map { it.copy(asksAgain = NOW) }
        news.send(ComputerLive.News(ComputerNumbered(9, NOW, ComputerNews.WebsitesChanged)))
        asked.receive(); assertEquals(NOW, desk.view.first { it.sites?.single()?.asksAgain != null }.sites!!.single().asksAgain)
        there = emptyList(); assertEquals(ComputerDesk.Said.Done, desk.askSites()); assertEquals("none is said too", emptyList<ComputerSignIn>(), desk.view.value.sites)
        assertEquals("a state brings no new question", 3, line.asked.count { it == ComputerCall.ShowWebsites }); page.cancel()
    }

    @Test fun aComputerThatCannotSayItIsNotAsked() = soon {
        val line = Scripted(listOf(state(Json.parseToJsonElement("""{"can":["websites"]}""")))); val desk = desk(line)
        desk.refresh(); desk.refresh(); repeat(50) { kotlinx.coroutines.yield() }
        assertNull(desk.view.value.sites); assertTrue(line.asked.none { it == ComputerCall.ShowWebsites })
    }

    /** What is known stays when no answer comes, and the page hears why. */
    @Test fun withoutAnAnswerTheListOfBeforeStays() = soon {
        var fails = false; val there = listOf(ComputerSignIn("library.example", signedIn = NOW))
        val line = Scripted(listOf(state(Json.parseToJsonElement("""{"can":["signIns"]}""")))) { if (it != ComputerCall.ShowWebsites) ComputerCallResult.Done else if (fails) throw IOException("It is away.") else ComputerCallResult.Websites(ComputerSignIns(there)) }
        val desk = desk(line); desk.refresh(); assertEquals(ComputerDesk.Said.Done, desk.askSites())
        fails = true; assertEquals(ComputerDesk.Said.NotReached, desk.askSites()); assertEquals(there, desk.view.value.sites)
    }
}
