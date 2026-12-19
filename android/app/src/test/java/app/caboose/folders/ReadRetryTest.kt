package app.caboose.folders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The retry ladder and its causes in mail-reading.json, shared with the iPhone app. */
class ReadRetryTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-reading.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.contentOrNull.orEmpty()
    private fun JsonObject.i(k: String) = this[k]!!.jsonPrimitive.intOrNull!!

    @Test fun followsTheLadder() {
        for (c in doc.getValue("retry").jsonArray.map { it.jsonObject }) {
            val cause = ReadCause.fromWire(c.s("cause"))
            val want = c["minutes"]?.takeIf { it.toString() != "null" }?.jsonPrimitive?.intOrNull
            assertEquals("${c.s("cause")} ${c.i("failures")}", want, ReadRetry.minutes(cause, c.i("failures")))
        }
        assertEquals(0, ReadRetry.afterGood().failures)
        assertEquals(1, ReadRetry.afterFailure(ReadRetry.afterGood(), ReadCause.SLOW, 1_000).failures)
    }

    @Test fun signedOutWaitsForSignIn() {
        val cause = ReadCause.SIGNED_OUT
        assertNull(ReadRetry.minutes(cause, 1))
        val failed = ReadRetry.TryState(cause, failures = 4, lastFailedAt = 1_000)
        assertFalse("no timed try while signed out", ReadRetry.due(failed, now = 100_000_000, opening = true))
        assertNull(ReadRetry.nextAt(failed, 1_000))
    }

    @Test fun slowDownWaitsFifteen() {
        val cause = ReadCause.ASKED_TO_SLOW_DOWN
        val failed = ReadRetry.TryState(cause, failures = 1, lastFailedAt = 1_000)
        assertEquals(1_000L + 15 * 60_000, ReadRetry.nextAt(failed, 1_000))
        assertFalse("not before fifteen minutes, also when the folder opens", ReadRetry.due(failed, now = 1_000 + 14 * 60_000, opening = true))
        assertTrue(ReadRetry.due(failed, now = 1_000 + 15 * 60_000, opening = false))
    }
}
