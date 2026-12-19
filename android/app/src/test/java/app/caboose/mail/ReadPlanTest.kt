package app.caboose.mail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The batches and kept cursors in mail-reading.json, shared with the iPhone app. */
class ReadPlanTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-reading.json")!!.readText()).jsonObject
    private fun JsonObject.i(k: String) = this[k]!!.jsonPrimitive.intOrNull!!
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]!!.jsonPrimitive.booleanOrNull ?: false

    @Test fun slowHalvesTheBatch() {
        val plan = doc.getValue("plan").jsonObject
        for (c in plan.getValue("slow").jsonArray.map { it.jsonObject }) {
            val read = ReadPlan(c.i("before"))
            assertEquals(c.i("before").toString(), c.i("expect"), read.onSlow())
        }
    }

    @Test fun twoGoodStepsDouble() {
        val plan = doc.getValue("plan").jsonObject
        for (c in plan.getValue("good").jsonArray.map { it.jsonObject }) {
            val read = ReadPlan(c.i("before"))
            assertEquals(c.i("before").toString(), c.i("afterFirst"), read.onGood())
            assertEquals(c.i("before").toString(), c.i("afterSecond"), read.onGood())
        }
    }

    @Test fun aHangOnStepThreeResumesAtStepThree() {
        val c = doc.getValue("resume").jsonArray.map { it.jsonObject }.first { it.s("name") == "hang on step three" }
        val uids = c.getValue("uids").jsonArray.map { it.jsonPrimitive.content.toLong() }
        var cursor = ReadPlan.start(c.s("since"), c.getValue("uidValidity").jsonPrimitive.content.toLong(), uids)
        val read = ReadPlan(c.i("batch"))
        repeat(c.i("completedSteps")) {
            val batch = read.next(cursor.pending)
            cursor = ReadPlan.done(cursor, batch)
        }
        // The third step hangs: its fetched mails are not counted, it resumes exactly there.
        val restarted = ReadPlan.resume(cursor, c.getValue("uidValidity").jsonPrimitive.content.toLong(), uids)
        val expect = c.getValue("expect").jsonObject
        assertFalse(restarted.startsOver)
        assertEquals(expect.i("pendingStart").toLong(), restarted.cursor.pending.first())
        assertEquals(expect.i("pendingCount"), restarted.cursor.pending.size)
        assertEquals(expect.i("oldestDone").toLong(), restarted.cursor.oldestDone)
        assertEquals(read.next(restarted.cursor.pending), restarted.cursor.pending.take(25))
    }

    @Test fun newUidValidityStartsOverWithoutDoubles() {
        val c = doc.getValue("resume").jsonArray.map { it.jsonObject }.first { it.s("name") == "new validity starts over without doubles" }
        val old = c.getValue("cursor").jsonObject
        val cursor = ReadPlan.Cursor(old.s("since"), old.getValue("uidValidity").jsonPrimitive.content.toLong(),
            old.getValue("pending").jsonArray.map { it.jsonPrimitive.content.toLong() }, old.getValue("oldestDone").jsonPrimitive.content.toLong())
        val uids = c.getValue("uids").jsonArray.map { it.jsonPrimitive.content.toLong() }
        val known = c.getValue("known").jsonObject.entries.associate { it.key.toLong() to it.value.jsonPrimitive.content }
        val already = c.getValue("already").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val got = ReadPlan.resume(cursor, c.getValue("uidValidity").jsonPrimitive.content.toLong(), uids, known, already)
        val expect = c.getValue("expect").jsonObject
        assertTrue(got.startsOver)
        assertEquals(expect.i("pendingStart").toLong(), got.cursor.pending.first())
        assertEquals(expect.i("pendingCount"), got.cursor.pending.size)
        assertEquals(expect.i("pendingLast").toLong(), got.cursor.pending.last())
        assertEquals(expect.getValue("skipped").jsonArray.map { it.jsonPrimitive.content.toLong() }, got.skipped)
    }
}
