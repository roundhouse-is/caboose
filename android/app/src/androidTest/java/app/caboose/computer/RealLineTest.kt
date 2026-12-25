package app.caboose.computer

import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.computer.line.LineEvents
import app.caboose.computer.line.LineIs
import app.caboose.computer.line.LineState
import app.caboose.computer.line.PairingFault
import app.caboose.computer.line.PhoneKind
import app.caboose.computer.line.PhoneLine
import app.caboose.computer.line.RequestFault
import app.caboose.computer.line.lookAtSquare
import app.caboose.computer.line.pair
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** The line in Rust, called from Kotlin. The iPhone app has the same test. What the line itself does is tried in `line/phone/tests`. */
class RealLineTest {
    private fun fault(work: () -> Unit) = runCatching(work).exceptionOrNull()

    @Test fun theLibraryIsThereAndDialsNothingByItself() {
        assertTrue(fault { lookAtSquare("nothing") } is PairingFault.NotACode)
        assertTrue(fault { lookAtSquare("https://caboose.example/connect?w=2#v=9") } is PairingFault.UpdatePhone)
        assertTrue(fault { runBlocking { pair("nothing", PhoneKind.ANDROID, false, null) } } is PairingFault.NotACode)
        assertTrue(fault { PhoneLine("no key", object : LineEvents { override fun changed(state: LineState) = Unit; override fun hasTunnel() = false }) } is PairingFault.Failed)
    }

    /** With `-e pretend_line <window>`, the address of a pretend computer that was started with `--line 0 --say 10.0.2.2`. */
    @Test fun aRealLine() = runBlocking {
        val window = InstrumentationRegistry.getArguments().getString("pretend_line")
        assumeNotNull(window)
        val http = OkHttpClient()
        fun does(path: String, what: String) = http.newCall(Request.Builder().url("$window/api/$path").post(what.toRequestBody("application/json".toMediaType())).build()).execute().use { assertEquals(what, 204, it.code) }
        fun step() = http.newCall(Request.Builder().url("$window/api/view").build()).execute().use { JSONObject(it.body.string()).getJSONObject("flow").getJSONObject("step") }
        suspend fun <T : Any> soon(look: () -> T?): T = withTimeout(30_000) { var it = look(); while (it == null) { kotlinx.coroutines.yield(); it = look() }; it }

        does("intent", """{"kind":"addPhone"}""")
        val square = soon { step().optString("link").ifEmpty { null } }
        val paired = pair(square, PhoneKind.ANDROID, false, null)
        val words = soon { step().optJSONArray("words") }.let { w -> List(w.length()) { w.getString(it) } }
        assertTrue(words in paired.words())
        assertTrue(runCatching { pair(square, PhoneKind.ANDROID, false, null) }.exceptionOrNull() is PairingFault.UsedByAnother)

        val states = Channel<LineState>(Channel.UNLIMITED)
        val line = PhoneLine(paired.key(), object : LineEvents { override fun changed(state: LineState) { states.trySend(state) }; override fun hasTunnel() = false })
        suspend fun until(kind: LineIs) = withTimeout(30_000) { var s = states.receive(); while (s.line != kind) s = states.receive(); s }
        suspend fun hello(): JSONObject {
            val reply = line.request("GET", "/caboose/hello", emptyList(), null, 30_000uL, null)
            assertEquals(200, reply.status().toInt())
            var all = ByteArray(0)
            while (true) all += reply.next(30_000uL) ?: break
            return JSONObject(all.decodeToString())
        }
        assertTrue(runCatching { line.request("GET", "/caboose/hello", emptyList(), null, 50uL, null) }.exceptionOrNull() is RequestFault.NoLine)
        line.connect(); until(LineIs.OPEN)
        assertEquals(line.computer(), hello().getString("computer"))
        assertEquals(paired.computer(), line.computer())
        does("intent", """{"kind":"yes"}""")
        withTimeout(30_000) { while (hello().getJSONObject("standing").getString("type") != "in") kotlinx.coroutines.yield() }

        // What the app cancels ends at once, and the line stays.
        val live = launch { line.request("GET", "/caboose/3/live?after=0", emptyList(), null, 30_000uL, null).let { while (it.next(null) != null) Unit } }
        withTimeout(30_000) { line.request("GET", "/caboose/3/state", emptyList(), null, 30_000uL, null).next(null) }
        live.cancel(); live.join()
        assertEquals(1u, line.state().lines)

        does("happen", """{"kind":"lineBreaks"}"""); until(LineIs.WAITING)
        does("happen", """{"kind":"lineIsBack"}"""); assertTrue(until(LineIs.OPEN).lines > 1u)
        line.rest(); until(LineIs.RESTING)
        assertNull(states.tryReceive().getOrNull())
        line.close()
    }
}
