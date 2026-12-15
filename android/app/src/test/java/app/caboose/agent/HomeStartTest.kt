package app.caboose.agent

import app.caboose.data.ModelServer
import app.caboose.net.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * How much room a model gets in Ollama. The stand-in takes every window it is asked for, as the real one does, and grows as the real one
 * did: the sizes of Qwen3 0.6B and Qwen3.5 4B are recorded from Ollama 0.40.22 for one answer at a time. Those for several answers side by
 * side follow its source, where the window is multiplied.
 */
class HomeStartTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }

    /**
     * [each] is what a token really takes and [says] what the shape of the model says. [card] is the graphics memory. What does not fit goes
     * to the memory of the computer, without a refusal. Where both are one, everything fits, whatever it does to the computer.
     */
    private class Ollama(val card: Long = 24 * GB, val each: Long = 117_900, val says: Long = 114_688, var sideBySide: Int = 1, val first: Int = 4_096, val refuses: Boolean = false,
                         val longest: Int = 262_144, val shape: Boolean = true, val size: (Long) -> Long? = { it }) : Dispatcher() {
        val loads = mutableListOf<Int>(); var now: Int? = null; var other = false; var slow: (Int) -> Unit = {}; private var most = 0L
        fun weighs(ctx: Int) = 537_000_000 + ctx * each * sideBySide
        val grew get() = most - weighs(first)
        override fun dispatch(r: RecordedRequest): MockResponse {
            val at = r.path!!.replace("//", "/"); val body = if (r.method == "POST") Json.parseToJsonElement(r.body.readUtf8()).jsonObject else null
            return when (at) {
                "/api/generate" -> { val c = (body!!["options"] as? JsonObject)?.get("num_ctx")?.jsonPrimitive?.int; loads += c ?: 0; slow(loads.size)
                    if (c != null && refuses) MockResponse().setResponseCode(500).setBody("""{"error":"model requires more system memory"}""")
                    else { now = c ?: first; most = maxOf(most, weighs(now!!)); MockResponse().setBody("{}") } }
                "/api/show" -> MockResponse().setBody(if (!shape) "{}" else """{"model_info":{"general.architecture":"q","q.block_count":1,"q.attention.head_count":16,"q.attention.head_count_kv":1,"q.attention.key_length":${says / 4},"q.attention.value_length":${says / 4},"q.embedding_length":1024,"q.context_length":$longest}}""")
                "/api/ps" -> MockResponse().setBody("""{"models":[${listOfNotNull(now?.let { c -> size(weighs(c)).let { z -> """{"model":"m",${if (z == null) "" else """"size":$z,"size_vram":${minOf(z, card)},"""}"context_length":$c}""" } },
                    """{"model":"o","size":5,"size_vram":5,"context_length":4096}""".takeIf { other }).joinToString(",")}]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
    }
    /** [joined] runs on the test's one thread when a message has been told that the model is starting. What it launches runs once that message waits for the load. */
    private fun <T> at(o: Dispatcher, joined: CoroutineScope.() -> Unit = {}, f: suspend CoroutineScope.(suspend (Boolean) -> Unit) -> T): Int = app.caboose.MockWebServer().use { s ->
        s.dispatcher = o; val sv = ModelServer("first", s.url("/").toString().trimEnd('/'))
        Catalog.put("first", SavedList(listOf(RhModel("m", "text", "m", false)), url = sv.url, program = HomeProgram.Ollama))
        runBlocking { val test = this; f { waits -> HomeStart.before(sv, Rh(sv), "m", waits) { if (waits) test.joined() } } }
        Catalog.lists.value["first"]!!.models.single().ctx
    }
    /** What a warm-up loads, [times] over. Whatever happens, the window never adds more than was promised. */
    private fun load(o: Ollama, times: Int = 1, between: () -> Unit = {}): Int =
        at(o) { go -> repeat(times) { if (it > 0) { o.now = null; between() }; go(false) } }.also { assertTrue("grew by ${o.grew}", o.grew <= 4 * GB) }
    /** The load is answered once the message waits for it. */
    private fun CountDownLatch.held() = check(await(10, TimeUnit.SECONDS)) { "no message came to wait" }
    private val room get() = Catalog.lists.value["first"]!!.room["m"]?.ctx

    @Test fun aSmallWindowIsMadeUseful() { val o = Ollama(); assertEquals(32_768, load(o)); assertEquals(listOf(0, 8_192, 32_768), o.loads) }
    /** The shape says 82,000 bytes for a token, and 38,000 were measured. */
    @Test fun aModelThatTakesLessThanItsShapeSaysGetsTheSame() { val o = Ollama(each = 37_900, says = 81_920); assertEquals(32_768, load(o)) }
    @Test fun theNextLoadHappensOnce() { val o = Ollama(); assertEquals(32_768, load(o, 2)); assertEquals(listOf(0, 8_192, 32_768, 32_768), o.loads) }
    @Test fun aHeavyModelIsAskedForLess() { val o = Ollama(each = 240_000, says = 240_000); assertEquals(16_384, load(o)); assertEquals(listOf(0, 8_192, 16_384), o.loads) }
    /** The shape alone promised 3.3 GB for 32,768 tokens. It would have been 13.5. */
    @Test fun answersSideBySideTakeTheirOwnWindows() { val o = Ollama(sideBySide = 4); assertEquals(8_192, load(o, 2)); assertEquals(listOf(0, 8_192, 8_192), o.loads) }
    /** There all of it is in graphics memory, at any size. Only what was measured speaks against it. */
    @Test fun sharedMemoryIsNoProofThatItFits() { val o = Ollama(card = Long.MAX_VALUE, sideBySide = 4); assertEquals(8_192, load(o)); assertEquals(listOf(0, 8_192), o.loads) }
    @Test fun evenTheSmallStepIsNotTakenBlindly() {
        val o = Ollama(card = Long.MAX_VALUE, each = 300_000, says = 300_000); assertEquals(4_096, load(o, 2)); assertEquals(listOf(0, 0), o.loads)
        val limit = 4 * GB / 4 / 4_096; assertTrue(HomeStart.mayStep(HomeReader.Shape(limit, 8_192))); assertFalse(HomeStart.mayStep(HomeReader.Shape(limit + 1, 8_192))); assertFalse(HomeStart.mayStep(HomeReader.Shape(Long.MAX_VALUE, 8_192)))
    }
    @Test fun withoutASizeNothingIsAskedFor() { val o = Ollama(size = { null }); assertEquals(4_096, load(o)); assertEquals(listOf(0), o.loads) }
    /** When Ollama cannot read what its engine took, it gives the size of the file. That does not grow. */
    @Test fun aSizeThatDoesNotGrowIsNotBelieved() = listOf<(Long) -> Long?>({ 522_000_000 }, { 522_000_000 + it / 1_000 }, { 9_000_000_000 - it }).forEach { z ->
        val o = Ollama(card = Long.MAX_VALUE, size = z); assertEquals(4_096, load(o)); assertEquals(listOf(0, 8_192, 0), o.loads); reset() }
    /** It can be more than was worked out, for a part that does not grow evenly. Then the small step is what stays. */
    @Test fun whatTurnsOutLargerGoesBack() { var asked = 0L; val o = Ollama(size = { asked = it; if (it > 4_000_000_000) it * 2 else it }); assertEquals(8_192, load(o)); assertEquals(listOf(0, 8_192, 32_768, 8_192), o.loads); assertTrue(asked > 0) }
    @Test fun aSettingThatChangedSinceIsNoticed() { val o = Ollama(each = 30_000); at(o) { go -> go(false); o.now = null; o.sideBySide = 4; go(false) }; assertEquals(listOf(0, 8_192, 32_768, 32_768, 0), o.loads); assertEquals(0, room) }
    @Test fun noMoreThanTheModelCanRead() { val o = Ollama(longest = 8_192); assertEquals(8_192, load(o)); val small = Ollama(longest = 6_000); reset(); assertEquals(4_096, load(small)) }
    @Test fun aModelThatLeftTheGraphicsCardGoesBack() { val o = Ollama(card = 1_200_000_000); assertEquals(4_096, load(o, 2)); assertEquals("and it is not tried again", listOf(0, 8_192, 0, 0), o.loads) }
    @Test fun itKeepsTheSmallStepWhenOnlyMoreDoesNotFit() { val o = Ollama(card = 2 * GB); assertEquals(8_192, load(o, 2)); assertEquals(listOf(0, 8_192, 32_768, 8_192, 8_192), o.loads) }
    @Test fun aRefusalGoesBackToo() { val o = Ollama(refuses = true); assertEquals(4_096, load(o)); assertEquals(listOf(0, 8_192, 0), o.loads) }
    @Test fun aComputerWithoutAGraphicsCardIsLeftAlone() { val o = Ollama(card = 0); assertEquals(4_096, load(o)); assertEquals(listOf(0), o.loads); assertEquals(0, room) }
    @Test fun aWindowThatSomebodyChoseStays() = listOf(2_048, 8_192, 65_536).forEach { val o = Ollama(first = it); assertEquals(it, load(o)); assertEquals(listOf(0), o.loads) }
    @Test fun aModelThatIsLoadedIsNotTouched() { val o = Ollama().also { it.now = 4_096 }; assertEquals(4_096, at(o) { go -> go(false) }); assertTrue(o.loads.isEmpty()) }
    @Test fun nobodyElsesModelIsPushedOut() { val o = Ollama().also { it.other = true }; assertEquals(4_096, load(o)); assertEquals(listOf(0), o.loads) }
    /** Somebody else's question can come while ours is loading. */
    @Test fun alsoNotWhenItCameMeanwhile() { val o = Ollama(); o.slow = { o.other = true }; assertEquals(4_096, load(o)); assertEquals(listOf(0), o.loads) }
    @Test fun alsoNotWhenTheRoomIsKnown() { val o = Ollama(); assertEquals(4_096, load(o, 2) { o.other = true }); assertEquals(listOf(0, 8_192, 32_768, 0), o.loads) }
    @Test fun aModelThatDoesNotSayItsShapeIsLeftAlone() { val o = Ollama(shape = false); assertEquals(4_096, load(o)); assertEquals(listOf(0), o.loads) }

    /** Measuring is for the time in which somebody types. */
    @Test fun nobodyWaitsForTheMeasuring() { val o = Ollama(); assertEquals(4_096, at(o) { go -> go(true) }); assertEquals(listOf(0), o.loads); assertNull("so the next warm-up tries", room) }
    @Test fun aMessageEndsTheMeasuring() = listOf(1 to listOf(0), 2 to listOf(0, 8_192)).forEach { (during, loads) ->
        val o = Ollama(); val here = CompletableDeferred<Unit>(); val waiting = CountDownLatch(1); o.slow = { if (it == during) { here.complete(Unit); waiting.held() } }
        assertEquals(if (during == 1) 4_096 else 8_192, at(o, { launch { waiting.countDown() } }) { go -> val warm = launch(Dispatchers.Default) { go(false) }; here.await(); warm.cancelAndJoin(); go(true) })
        assertEquals(loads, o.loads); assertNull(room); reset()
    }

    /** The warm-up is left when the message is sent, and the load it began is the one the message needs. */
    @Test fun aMessageTakesOverTheLoadThatWasBegun() {
        val o = Ollama(card = 0); val here = CompletableDeferred<Unit>(); val waiting = CountDownLatch(1); o.slow = { here.complete(Unit); waiting.held() }
        assertEquals(4_096, at(o, { launch { waiting.countDown() } }) { go -> val warm = launch(Dispatchers.Default) { go(false) }; here.await(); warm.cancelAndJoin(); go(true) }); assertEquals(listOf(0), o.loads)
    }
    /** Between a large window that did not fit and the way back, the model is loaded, and not as it will stay. */
    @Test fun aMessageInTheMiddleOfALoadWaitsForItsEnd() {
        val o = Ollama(card = 1_200_000_000); val here = CompletableDeferred<Unit>(); val waiting = CountDownLatch(1); o.slow = { if (it == 2) { here.complete(Unit); waiting.held() } }
        assertEquals(4_096, at(o, { launch { waiting.countDown() } }) { go -> Catalog.room("first", "m", 32_768, 4 * GB); val warm = launch(Dispatchers.Default) { go(false) }; here.await(); go(true); warm.join() }); assertEquals(listOf(32_768, 0), o.loads)
    }
    /** Ollama also lists models that it only passes on, which can cost money. */
    @Test fun aModelThatRunsElsewhereIsNotAtHome() {
        val list = parseList("""{"models":[{"name":"big:cloud","model":"big:cloud","remote_host":"https://ollama.com","capabilities":["completion"]},{"name":"m","model":"m","capabilities":["completion"]}]}""")!!
        val sv = ModelServer("first", "http://h"); Catalog.put("first", list.copy(url = sv.url, program = HomeProgram.Ollama))
        assertNull(HomeStart.program(sv, "big:cloud")); assertEquals(HomeProgram.Ollama, HomeStart.program(sv, "m")); assertNull(HomeStart.program(ModelServer("first", "http://other"), "m"))
    }

    /** Measured with Ollama 0.40.22: Qwen3 0.6B grew from 1.02 to 4.40 GB between 4,096 and 32,768 tokens. */
    @Test fun theMemoryOfAWindowIsWorkedOut() {
        val s = HomeReader.shape("""{"model_info":{"general.architecture":"qwen3","qwen3.block_count":28,"qwen3.attention.head_count":16,"qwen3.attention.head_count_kv":8,"qwen3.attention.key_length":128,"qwen3.attention.value_length":128,"qwen3.embedding_length":1024,"qwen3.context_length":40960}}""")!!
        assertEquals(3.3, s.perToken * 28_672 / 1e9, 0.1); assertEquals(40_960, s.longest)
        val unsure = HomeReader.shape("""{"model_info":{"general.architecture":"a","a.block_count":2,"a.attention.head_count":4,"a.attention.head_count_kv":null,"a.embedding_length":400,"a.context_length":9}}""")!!
        assertEquals("what is not said counts as the most", 2L * 4 * 200 * 2, unsure.perToken)
        listOf("{}", "x", """{"model_info":{"general.architecture":"a"}}""").forEach { assertNull(it, HomeReader.shape(it)) }
    }
    private companion object { const val GB = 1L shl 30 }
}
