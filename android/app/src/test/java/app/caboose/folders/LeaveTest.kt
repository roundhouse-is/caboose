package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import app.caboose.place.Spot as Point

/** When to leave: start, way, estimate, margin and the time of the notice, in leave.json, which the iPhone app reads too. */
class LeaveTest {
    private val file = Json.parseToJsonElement(javaClass.getResource("/leave.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.d(k: String) = getValue(k).jsonPrimitive.double

    @Test fun eachLookSaysWhenToLeave() {
        val cases = file.getValue("cases").jsonArray.map { it.jsonObject }; assertEquals(44, cases.size); val wrong = ArrayList<String>()
        for (c in cases) {
            val zone = ZoneId.of(c.s("zone")); fun at(s: String) = LocalDateTime.parse(s).atZone(zone)
            val ones = Ahead.of(FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray), zone), zone).map { it.copy(hidden = it.card.legType == c.s("lock")) }
            fun one(l: List<Ahead.One>, k: String) = l.filter { "${it.card.legType}:${it.card.role}" == k.substringBefore('#') }[k.substringAfter('#', "0").toInt()]
            val spots = c["spots"]?.jsonObject.orEmpty().mapValues { (_, v) -> v.jsonPrimitive.content.split(',').let { Point(it[0].toDouble(), it[1].toDouble()) } }
            val none = Leave.Known(spots, last = c.s("last").takeIf { it.isNotEmpty() }?.let(Leave.By::valueOf), here = c["here"]?.jsonObject?.let { Leave.Here(Point(it.d("lat"), it.d("lon")), it.d("within"), at(it.s("read")).toInstant()) })
            val k = c["kept"]?.jsonObject?.let { w ->
                val o = one(ones, w.s("of")); val by = w.s("by").takeIf { it.isNotEmpty() }?.let(Leave.By::valueOf)
                val answer = w["minutes"]?.let { Leave.Answer(by!!, it.jsonPrimitive.int, w.getValue("before").jsonPrimitive.int, w.s("from"), read = w.s("asked").takeIf { t -> t.isNotEmpty() }?.let { t -> at(t).toInstant().toEpochMilli() } ?: 0) }
                none.copy(kept = mapOf(Leave.id(o, Leave.to(o.card, none)!!) to Leave.Kept(Long.MAX_VALUE, answer, w.s("read").takeIf { it.isNotEmpty() }?.let { at(it).toInstant().toEpochMilli() } ?: 0, w["far"]?.jsonPrimitive?.int ?: 0, by)))
            } ?: none
            for (l in c.getValue("looks").jsonArray.map { it.jsonObject }) {
                val now = at(l.s("now")); val all = Leave.fill(ones, k, now.toInstant(), zone); val o = one(all, l.s("of")); val p = o.plan
                val got = listOf(p?.let { Leave.leave(it, zone) }, p?.let { Leave.way(it, zone, now.toInstant()) }, o.alert.atZone(zone).toLocalDateTime().toString(), Ahead.go(all, now)?.let { listOf(it.title, it.text, it.locked, it.leave).joinToString(" | ") }, Leave.stuck(o, all, k, now.toInstant(), zone)?.words)
                val want = listOf("leave", "way", "alert", "go", "stuck").map { l[it]?.jsonPrimitive?.contentOrNull }
                if (got != want) wrong += "${c.s("id")} ${l.s("now")}\n  want $want\n  got  $got"
                assertTrue("${c.s("id")}: never later than without a way", o.alert <= o.card.at.minus(o.card.lead))
            }
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    /** Of 20 ways between public places none takes longer than the estimate, and none less than a third of it. */
    @Test fun theEstimateIsNeverShortOfAKnownWay() {
        val known = file.getValue("known").jsonArray.map { it.jsonObject }; assertEquals(20, known.size)
        for (w in known) {
            val m = w.getValue("minutes").jsonPrimitive.int; val e = Leave.estimate(w.d("metres"), Leave.By.valueOf(w.s("by"))); val about = "${w.s("from")} to ${w.s("to")}: $m min, estimate $e"
            assertTrue(about, e >= m && e <= 3 * m)
        }
        for (w in known.filter { it.s("by") == "CAR" }) assertEquals("public transport is the car and ten minutes, before the quarter", true, Leave.estimate(w.d("metres"), Leave.By.TRANSIT) - Leave.estimate(w.d("metres"), Leave.By.CAR) in 10..15)
    }
}
