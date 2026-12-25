package app.caboose.agent

import app.caboose.data.Memory
import app.caboose.net.Scored
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** What About me decides, from the cases that both phones share. */
class AboutMeTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/about-me.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.i(k: String) = this[k]!!.jsonPrimitive.int
    private fun JsonObject.ids(k: String = "ids") = (this[k] as? JsonArray)?.map { it.jsonPrimitive.long }
    private fun JsonObject.fit() = (this["fit"] as? JsonObject)?.map { (k, p) -> k.toLong() to p.jsonPrimitive.double }?.toMap()
    private fun each(k: String, run: (JsonObject) -> Unit) { val l = v[k]!!.jsonArray; assertTrue(l.isNotEmpty()); l.forEach { run(it.jsonObject) } }
    private val things = v["things"]!!.jsonArray.map { it.jsonObject }.map { t ->
        Memory(t["id"]!!.jsonPrimitive.long, t.s("text"), t.s("source").ifEmpty { "learned" }, t.b("pinned"), t.i("at").toLong(), never = t.b("never"), topic = t.s("topic"), chat = t.s("chat"), said = t.b("said"))
    }
    private fun List<Memory>.ids() = map { it.id }

    @Test fun whatTheStartOfAChatHolds() = each("start") { assertEquals(it.s("say"), it.ids(), AboutMe.start(things, it.i("room"), it.b("tells")).ids()) }
    @Test fun whatAMessageMayStillBring() = each("waiting") { assertEquals(it.s("say"), it.ids(), AboutMe.waiting(things, it.s("start"), it.s("ends")).ids()) }
    @Test fun oneQuestionForATopicAndOneForAThingWithout() = each("questions") { assertEquals(it.s("say"), it["is"]!!.jsonArray.map { q -> q.jsonPrimitive.content }.toSet(), AboutMe.questions(AboutMe.waiting(things, "", ""), it.i("room")).keys) }
    @Test fun whatGoesWithAMessage() = each("along") { assertEquals(it.s("say"), it.ids(), AboutMe.along(AboutMe.waiting(things, "", ""), it.s("text"), it.fit(), it.i("room")).ids()) }
    @Test fun whatTheModelFindsFitting() = each("fitting") { c ->
        val said = (c["answers"] as? JsonObject)?.let { a -> Scored.Of(JsonObject(a.mapValues { buildJsonObject { put("noul", it.value) } })) } ?: Scored.Missing
        assertEquals(c.s("say"), c.fit(), AboutMe.fitting(AboutMe.waiting(things, "", ""), said))
    }
    /** What a model of a server without a decision model was always told must not get lost where there is one. */
    @Test fun anOldThingThatFitsBestIsNotLostBehindManyNewer() {
        val food = listOf(Memory(1, "Allergic to peanuts", createdAt = 1, topic = "food")) + (2L..60L).map { Memory(it, "Dish $it", createdAt = it, topic = "food") }
        val q = AboutMe.questions(food, 8); assertTrue("thing:1" in q)
        val said = Scored.Of(JsonObject(q.keys.associateWith { k -> buildJsonObject { put("noul", if (k == "thing:1") 0.95 else 0.7) } }))
        assertEquals(1L, AboutMe.along(food, "What shall I cook?", AboutMe.fitting(food, said), 8).first().id)
        assertEquals("each thing without a topic is asked about", 60, AboutMe.questions(food.map { it.copy(topic = "") }, 40).size)
    }
    @Test fun whatNoLongerCountsIsNamed() = each("gone") { c ->
        val gone = AboutMe.gone(things, c.s("start"), c.s("ends"))
        assertEquals(c.s("say"), c["gone"]!!.jsonArray.map { it.jsonPrimitive.content }, gone); assertEquals(c.s("line"), AboutMe.goneLine(gone))
    }
    @Test fun turnedOnAgainIsSaidOnce() = each("on") { assertEquals(it.s("say"), it.s("line"), AboutMe.onLine(it.s("ends"))) }
    @Test fun turnedOffIsSaidOnceSomethingWasNamed() = each("off") { assertEquals(it.s("say"), it.s("line"), AboutMe.offLine(it.s("start"), it.s("ends"))) }
    @Test fun howSureIsTheSame() = each("same") { assertEquals(it.s("is"), AboutMe.same(it["p"]!!.jsonPrimitive.doubleOrNull).name) }
    @Test fun whatWasTurnedDownDoesNotComeBack() = each("verdict") {
        assertEquals(it.s("say"), it.s("is"), AboutMe.verdict(AboutMe.Same.valueOf(it.s("same")), it.b("asked"), it.b("forgot"), it.b("none"), it.b("near")).name)
    }
    @Test fun nearInWordsOrInTheChat() = each("near") { assertEquals(it.s("say"), it.b("is"), AboutMe.near(it.s("fact"), it.s("chat"), things.filter { m -> m.never })) }
    @Test fun onlyTheirOwnWordsAreCalledSaid() = each("said") { assertEquals(it.s("fact"), it.b("is"), AboutMe.saidIn(it.s("fact"), it.s("message"))) }
    @Test fun whereAThingComesFrom() = each("proof") { assertEquals(it.s("is"), AboutMe.proof(Memory(text = "x", source = it.s("source"), chat = it.s("chat"), said = it.b("said"), createdAt = 0), "3 Jan")) }
    @Test fun aLeverSaysWhatItDoes() {
        each("does") { assertEquals(it.s("is"), AboutMe.does(it.s("lever"), it.b("tells"), 3, it.b("out"))) }
        assertEquals(v.s("older"), AboutMe.does(AboutMe.ALWAYS, true, 3, true))
    }
    @Test fun thePartsOfThePage() = assertEquals(v["parts"]!!.jsonArray.map { it.jsonObject }.map { it.s("topic") to it.ids() }, AboutMe.parts(things).map { (t, l) -> t to l.ids() })
    @Test fun howMuchIsNotForMe() = each("counts") { assertEquals(it.s("is"), AboutMe.notForMe(it.i("things"), it.i("places"))) }
    @Test fun allOfItAsAFile() = assertEquals(v.s("file"), AboutMe.file(things) { "day $it" })
    @Test fun aLeverIsWhatAnOlderVersionReadsAsPinned() {
        val m = things[1]
        val always = AboutMe.set(m, AboutMe.ALWAYS, 9); assertTrue(always.pinned); assertEquals(AboutMe.ALWAYS, AboutMe.lever(always))
        val never = AboutMe.set(always, AboutMe.NEVER, 9); assertFalse("an older version must not put it first", never.pinned); assertEquals(9L, never.neverAt); assertEquals(9L, AboutMe.set(never, AboutMe.NEVER, 12).neverAt)
        assertEquals(m, AboutMe.set(never, AboutMe.FITS, 12))
    }
}
