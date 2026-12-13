package app.caboose.agent

import app.caboose.data.MeaningDao
import app.caboose.data.MeaningMark
import app.caboose.data.MeaningRow
import app.caboose.data.MeaningIn
import app.caboose.data.Subject
import app.caboose.data.similar
import app.caboose.net.Embed
import app.caboose.net.Embedded
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MeaningTest {
    private class Rows : MeaningDao {
        val all = LinkedHashMap<Long, MeaningRow>()
        override suspend fun marks() = all.values.map { MeaningMark(it.subject.key, it.model, it.hash) }
        override suspend fun model() = all.values.firstOrNull()?.model
        override suspend fun of(chat: String) = all.values.toList()
        override suspend fun all(model: String) = all.values.map { MeaningIn(it, "") }
        override suspend fun put(key: String, messageId: Long?, documentId: Long?, memoryId: Long?, model: String, hash: String, vector: ByteArray) { all[messageId!!] = MeaningRow(Subject(key, messageId), model, hash, vector) }
        override suspend fun drop(key: String) { all.values.removeIf { it.subject.key == key } }
        override suspend fun dropOf(chat: String) = all.clear()
    }
    private val rows = Rows(); private val asked = mutableListOf<Pair<String, List<String>>>()
    private fun fine(texts: List<String>) = Embedded.Of(texts.map { floatArrayOf(1f, 0f) })
    private fun pass(texts: Map<Long, String>, models: List<String> = listOf("m"), reach: Boolean = true, answer: (String, List<String>) -> Embedded = { _, t -> fine(t) }) =
        runBlocking { Meaning.pass(rows, texts.mapKeys { Subject.talk(it.key) }, models, { reach }) { m, t -> asked += m to t; answer(m, t) } }

    @Test fun onlyWhatIsNewIsSent() {
        assertEquals(Meaning.Left.Nothing, pass(mapOf(1L to "a", 2L to "b"))); asked.clear()
        pass(mapOf(1L to "a", 2L to "b changed", 3L to "c")); assertEquals(listOf("m" to listOf("b changed", "c")), asked); asked.clear()
        pass(mapOf(1L to "a", 2L to "b changed", 3L to "c")); assertTrue("nothing new, so nobody is asked", asked.isEmpty())
    }
    @Test fun whatIsGoneLeavesAlsoWithoutAModel() {
        pass(mapOf(1L to "a", 2L to "b")); pass(mapOf(1L to "a"), models = emptyList()); assertEquals(setOf(1L), rows.all.keys)
    }
    @Test fun aRunIsShortAndSaysThatMoreIsLeft() {
        val many = (1L..200L).associateWith { "text $it" }
        assertEquals(Meaning.Left.More, pass(many)); assertEquals(10, asked.size); assertTrue(asked.all { it.second.size <= 16 })
        assertEquals(Meaning.Left.Nothing, pass(many)); assertEquals(many.keys, rows.all.keys)
    }
    @Test fun aBusyServerIsLeftAlone() {
        assertEquals(Meaning.Left.Later, pass((1L..40L).associateWith { "$it" }) { _, _ -> Embedded.Busy }); assertEquals(1, asked.size); asked.clear()
        assertEquals(Meaning.Left.Later, pass(mapOf(1L to "a"), reach = false)); assertTrue(asked.isEmpty())
    }
    @Test fun aModelThatRefusesMakesRoomForTheNext() {
        pass(mapOf(1L to "a"), listOf("rates", "m")) { m, t -> if (m == "rates") Embedded.Refused else fine(t) }; assertEquals("m", rows.all.getValue(1).model)
        pass(mapOf(1L to "a", 2L to "b"), listOf("rates", "m")); assertEquals("one that worked stays", "m", asked.last().first)
        pass(mapOf(1L to "a"), listOf("other")); assertEquals("other", rows.all.getValue(1).model)
    }
    @Test fun oneTextThatIsRefusedDoesNotStopTheRest() {
        pass((1L..32L).associateWith { "$it" }) { _, t -> if ("20" in t) Embedded.Refused else fine(t) }; assertEquals((1L..16L).toSet(), rows.all.keys)
    }
    @Test fun eachKindHasItsOrderAndAChatIsNamedOnce() {
        fun row(x: Subject, a: Float, b: Float, chat: String? = null) = MeaningIn(MeaningRow(x, "m", "", Meaning.bytes(floatArrayOf(a, b))), chat)
        val r = Meaning.rank(floatArrayOf(1f, 0f), listOf(row(Subject.talk(1), 0f, 1f, "a"), row(Subject.talk(2), 1f, 0f, "b"), row(Subject.talk(3), .8f, .6f, "b"), row(Subject("d2.doc-x.txt", 2), .6f, .8f, "b"),
            row(Subject.document(1), 1f, 0f), row(Subject.memory(1), 0f, 1f), row(Subject.memory(2), .8f, .6f)))
        assertEquals(listOf("b", "a"), r.chats); assertEquals(listOf("p1", "d2.doc-x.txt"), r.entries); assertEquals(listOf("r2", "r1"), r.memories)
        assertEquals("one alone is the nearest", listOf("p1"), Meaning.rank(floatArrayOf(1f, 0f), listOf(row(Subject.document(1), 0f, 1f))).entries)
        assertEquals("numbers of another model", emptyList<String>(), Meaning.rank(floatArrayOf(1f), listOf(row(Subject.document(1), 0f, 1f))).entries)
    }
    @Test fun whatTheWordsFoundIsNotShownTwice() =
        assertEquals(listOf("c", "d"), similar(listOf("a", "gone", "c", "d", "e"), listOf("a", "c", "d", "e"), listOf("a")))
    @Test fun onlyAModelThatTheListCallsOneIsTaken() {
        fun m(id: String, kind: String, ctx: Int = 0) = RhModel(id, kind, id, false, ctx)
        val l = listOf(m("chat", "text"), m("tiny", "embedding", 128), m("b", "embedding", 8192), m("a", "embedding"))
        assertEquals(listOf("a", "b"), Meaning.models(SavedList(l))); assertEquals(emptyList<String>(), Meaning.models(null))
        assertEquals("names alone say nothing", emptyList<String>(), Meaning.models(SavedList(l, ListState.Names)))
    }
    @Test fun numbersAreReadInOrderAndComparedByDirection() {
        val v = Embed.read("""{"data":[{"index":1,"embedding":[0,2]},{"index":0,"embedding":[3,4]}]}""", 2)!!
        assertEquals(0.6f, v[0][0], 1e-6f); assertEquals(0.8, Meaning.alike(v[1], Meaning.bytes(v[0]))!!, 1e-6)
        assertNull("another model", Meaning.alike(floatArrayOf(1f, 0f, 0f), Meaning.bytes(v[0])))
        for (bad in listOf("{}", "<html>", """{"data":[{"embedding":[1,2]}]}""", """{"data":[{"embedding":[1]},{"embedding":[2]}]}""", """{"data":[{"embedding":[0,0]},{"embedding":[1,2]}]}""")) assertNull(bad, Embed.read(bad, 2))
    }
}
