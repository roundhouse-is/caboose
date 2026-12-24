package app.caboose.computer

import app.caboose.net.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A whole talk with a pretend computer of the desktop project, a program for developers that `make test` and CI do not have. It runs with
 * `-Pcaboose.pretend.window=<address> -Pcaboose.pretend.door=<address>`, the two addresses the program prints, and needs a program that was
 * just started. The iPhone app has the same talk.
 */
class PretendComputerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val window = System.getProperty("caboose.pretend.window").orEmpty()
    private val door = System.getProperty("caboose.pretend.door").orEmpty()
    private lateinit var met: PlainLine.Met
    private var book = ComputerBook()
    private val now get() = System.currentTimeMillis() / 1000

    private fun send(rq: Request.Builder, body: String?, inside: Boolean): Response =
        Http.client.newCall(rq.apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())); if (inside) header("Authorization", "Bearer ${met.key}") }.build()).execute()
    private fun parse(text: String) = json.parseToJsonElement(text)
    private fun text(r: Response) = r.use { it.body.string() }

    private fun atTheWindow(kind: String, more: String = "", path: String = "intent") =
        assertEquals(kind, 204, send(Request.Builder().url("$window/api/$path"), """{"kind":"$kind"$more}""", false).use { it.code })
    private fun cutAfter(bytes: Int) = send(Request.Builder().url("$window/api/door/cut"), """{"phone":${met.phone},"after":$bytes}""", false).close()
    private fun arrived(id: String) = parse(text(send(Request.Builder().url("$window/api/door"), null, false))).jsonArray.map { it.jsonObject }
        .firstOrNull { it["phone"]!!.jsonPrimitive.int == met.phone && it["request"]!!.jsonPrimitive.content == id }?.get("times")?.jsonPrimitive?.int ?: 0

    private fun hello(wait: Int = 0) = json.decodeFromString<ComputerHello>(text(send(Request.Builder().url("$door/caboose/hello?wait=$wait"), null, true)))
    private fun call(id: String, call: String) = json.decodeFromString<ComputerAnswered>(text(send(Request.Builder().url("$door/caboose/1/call"), """{"id":"$id","call":$call}""", true))).result

    /** What came of an answer until its end or until the line was cut. */
    private inner class Got(val bytes: ByteArray, val status: Int?, val by: String?) {
        private val said = bytes.decodeToString().lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
        /** The last line may be cut in the middle. */
        val text = said.mapNotNull { runCatching { parse(it).jsonObject }.getOrNull() }.joinToString("") {
            it["choices"]!!.jsonArray[0].jsonObject["delta"]!!.jsonObject["content"]?.jsonPrimitive?.content.orEmpty()
        }
        val whole = said.lastOrNull() == "[DONE]"
        val refusal = if (status == 200) null else Refusal.read(bytes.decodeToString())
    }

    private fun got(rq: Request.Builder, body: String?): Got {
        val came = ByteArrayOutputStream()
        val r = try { send(rq, body, true) } catch (_: IOException) { return Got(came.toByteArray(), null, null) }
        r.use { try { it.body.byteStream().copyTo(came) } catch (_: IOException) { } }
        return Got(came.toByteArray(), r.code, r.header("caboose-by"))
    }

    private fun ask(id: String) =
        got(Request.Builder().url("$door/v1/chat/completions").header("Caboose-Request", id).header("Caboose-Keep", "1"),
            """{"model":"answers","stream":true,"messages":[{"role":"user","content":"Pack for three rainy days in March"}]}""")

    /** The computer keeps no answer yet, so this says only what became of the question. */
    private fun takeUp(id: String) = got(Request.Builder().url("$door/caboose/1/answer/$id?from=0"), null).refusal?.repeat

    /** The live line, each message put into the book. */
    private inner class Live {
        private val lines = LinkedBlockingQueue<String>()
        init {
            val r = send(Request.Builder().url("$door/caboose/1/live?after=${book[met.computer]!!.seen}"), null, true)
            assertEquals(200, r.code)
            thread(isDaemon = true) {
                try { r.use { while (true) { val l = r.body.source().readUtf8Line() ?: break; if (l.startsWith("data:")) lines.put(l.removePrefix("data:").trim()) } } } catch (_: IOException) { }
                lines.put("")
            }
        }

        /** The next message, or false when the line has ended. 10 seconds are only a bound for a failure. */
        private fun hears(): Boolean {
            val line = lines.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("The live line says nothing")
            if (line.isNotEmpty()) book = book.hears(met.computer, json.decodeFromString<ComputerLive>(line), now).book
            return line.isNotEmpty()
        }

        fun until(want: Standing) {
            while (stands(true) != want && hears()) { }
            assertEquals(want, stands(true))
        }

        fun untilItEnds() { while (hears()) { } }
    }

    private fun stands(connected: Boolean) = Standing.of(book[met.computer]!!, network = true, connected = connected, turn = null, now = now)

    @Test fun aFirstTalk() {
        assumeTrue("Skipped: no pretend computer. Give caboose.pretend.window and caboose.pretend.door.", window.isNotBlank() && door.isNotBlank())

        // Connect with a code as a person types it.
        atTheWindow("addPhone"); atTheWindow("typeCode")
        val shown = parse(text(send(Request.Builder().url("$window/api/view"), null, false))).jsonObject["flow"]!!.jsonObject["step"]!!.jsonObject["code"]!!.jsonPrimitive.content
        val code = ContractRules.typedCode(shown.lowercase())!!
        fun refused(typed: String) = assertThrows(PlainLine.Refused::class.java) { runBlocking { PlainLine(door).meet(typed) } }.refusal?.code
        assertEquals(Refusal.Code.TypeAgain, refused(if (code[0] == 'A') "B" + code.drop(1) else "A" + code.drop(1)))
        met = runBlocking { PlainLine(door).meet(code) }
        assertEquals(3, met.words.size)
        assertEquals(Refusal.Code.LookForNew, refused(code))

        // Nothing is connected before the yes at the computer.
        assertEquals(ComputerStanding.Waiting, hello().standing)
        book = book.connected(hello(), now)
        assertEquals(0, book.computers.size)
        atTheWindow("yes")
        val hello = hello(wait = 30)
        val phone = json.decodeFromString<ComputerVersions>("""{"oldest":1,"newest":1}""")
        assertEquals(CommonContract.Use(phone.newest), ContractRules.common(phone, hello.contract))
        book = book.connected(hello, now)
        assertEquals(listOf(met.computer), book.computers.map { it.id })
        assertEquals(ComputerCallResult.Done, call("k-1", """{"type":"introduce","content":{"contract":{"oldest":1,"newest":1},"system":"android","app":"0.17.0","language":"en"}}"""))

        // The state, before the AI is there and after.
        val state = json.decodeFromString<ComputerState>(text(send(Request.Builder().url("$door/caboose/1/state"), null, true)))
        assertEquals(ComputerDoer.Computer, state.ai.answers)
        val live = Live()
        live.until(Standing.GettingReady(240))
        // A question that is asked already waits. A second one with its id is not asked, and the first one gets the answer.
        val waiting = CompletableFuture.supplyAsync { ask("q-1") }
        // It has no turn yet, so only the computer knows when it has come. 10 seconds are only a bound for a failure.
        val bound = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (arrived("q-1") == 0) assertTrue("The question does not come", System.nanoTime() < bound)
        assertEquals(Refusal.Repeat.Wait, ask("q-1").refusal?.repeat)
        assertEquals(Refusal.Repeat.Wait, takeUp("q-1"))
        atTheWindow("timePasses", ""","seconds":7200""", "happen")
        live.until(Standing.Ready)

        val first = waiting.get(30, TimeUnit.SECONDS)
        assertTrue(first.whole); assertTrue(first.text.isNotBlank()); assertEquals("computer", first.by)
        assertEquals(ComputerWhy.Expired, ask("q-1").refusal?.why)

        // Paused for this phone: refused before anybody had it, so it goes out later with its own id.
        assertEquals(ComputerCallResult.Done, call("k-2", """{"type":"pauseForMe","content":{"on":true}}"""))
        live.until(Standing.Paused(null))
        ask("q-2").let { assertEquals(ComputerWhy.Paused, it.refusal?.why); assertEquals(503, it.status) }
        assertEquals(Refusal.Repeat.SendAgain, takeUp("q-2"))
        assertEquals(ComputerCallResult.Done, call("k-3", """{"type":"pauseForMe","content":{"on":false}}"""))
        live.until(Standing.Ready)
        assertTrue(ask("q-2").whole)

        // Cut off in the middle. It came, so it is not sent again. Taking it up comes with the next stage of the computer.
        cutAfter(200)
        val half = ask("q-3")
        assertFalse(half.whole); assertEquals(200, half.bytes.size); assertTrue(first.text.startsWith(half.text) && half.text.isNotEmpty())
        assertEquals(Refusal.Repeat.Tell, takeUp("q-3"))
        // Cut off before the first byte. The phone cannot see whether it came: the computer says so, and refuses a second one.
        cutAfter(0)
        ask("q-4").let { assertNull(it.status); assertEquals(0, it.bytes.size) }
        assertEquals("the app sent it again by itself", 1, arrived("q-4"))
        assertEquals(Refusal.Repeat.Tell, takeUp("q-4"))
        assertEquals(Refusal.Repeat.Tell, ask("q-4").refusal?.repeat)
        assertEquals(Refusal.Repeat.SendAgain, takeUp("q-5"))

        // The line breaks and comes back.
        atTheWindow("lineBreaks", path = "happen")
        live.untilItEnds()
        assertTrue(stands(false) is Standing.Away)
        assertThrows(IOException::class.java) { hello() }
        atTheWindow("lineIsBack", path = "happen")
        book = book.hears(hello(), now)
        val again = Live()
        again.until(Standing.Ready)

        // Removed at the computer, which asks first, and put back.
        atTheWindow("removePhone", ""","phone":${met.phone}"""); atTheWindow("yes")
        again.untilItEnds()
        val until = (hello().standing as ComputerStanding.Removed).content.until
        assertEquals(Standing.Removed(until), stands(true))
        assertEquals(ComputerWhy.Removed, ask("q-6").refusal?.why)
        atTheWindow("putBack", ""","phone":${met.phone}""")
        val back = Live()
        back.until(Standing.Ready)

        // Disconnected on the phone.
        assertEquals(ComputerCallResult.Done, call("k-4", """{"type":"disconnect"}"""))
        back.until(Standing.Removed(null))
        assertEquals(ComputerStanding.Unknown, hello().standing)
    }
}
