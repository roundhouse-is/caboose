package app.caboose.folders

import app.caboose.mail.Fault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** The state and cause lines in mail-reading.json, shared with the iPhone app. */
class ReadLineTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-reading.json")!!.readText()).jsonObject

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0
    private fun JsonObject.o(k: String) = this[k]!!.jsonObject

    @Test fun causesFollowTheSharedCases() {
        for (c in doc.getValue("causes").jsonArray.map { it.jsonObject }) {
            val f = c.s("fault")
            val cause = when (f) {
                "timeout" -> ReadLine.causeOf(null, timedOut = true)
                "server" -> ReadLine.causeOf(null, server = true)
                else -> ReadLine.causeOf(Fault.entries.first { it.name.equals(f, true) }, noNetwork = c.b("noNetwork"))
            }
            assertEquals(f, c.s("expect"), cause.wire)
        }
    }

    @Test fun linesFollowTheSharedCases() {
        for (c in doc.getValue("lines").jsonArray.map { it.jsonObject }) {
            val state = ReadState.from(c.s("state"))
            val cause = c.s("cause").takeIf { it.isNotEmpty() }?.let { ReadCause.fromWire(it) }
            val got = ReadLine.of(state, cause = cause, name = c.s("name").ifEmpty { "Gmail" }, time = c.s("time"),
                count = c.i("count"), of = c.i("of"), others = c.s("others"), more = c.i("more"))
            val want = c.o("expect")
            assertEquals(c.s("state"), want.s("line"), got.line)
            assertEquals(c.s("state"), want.s("second"), got.second)
            assertEquals(c.s("state"), want.s("button"), got.button)
            assertEquals(c.s("state"), want.s("lamp"), got.lamp)
        }
    }
}
