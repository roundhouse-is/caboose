package app.caboose.agent

import app.caboose.folders.FolderTool
import app.caboose.mail.MailTools
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/**
 * In a window of 64k with all tools of the phone, a mailbox and folders, "No room in this chat" was the answer to an ordinary request. The
 * requests are in give-way.json, for both phones.
 */
class GiveWayTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/give-way.json")!!.readText()).jsonObject
    private val requests = doc.getValue("requests").jsonArray.map { it.jsonObject }
    private fun JsonObject.names(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private val all = (Builtins.all + MailTools.all + MemTools.defs()).filter { it.name != FolderTool.NAME } + FolderTool.def
    private val given = doc.names("given")
    private fun ask(n: String) = buildJsonObject { put("names", JsonArray(listOf(JsonPrimitive(n)))) }.toString()
    private fun cost(k: ToolKit, b: Budget) = estTokens(k.spec.toString())
    private fun ToolKit.names() = defs.map { it.name }
    private fun kit(b: Budget, order: Collection<String> = given, marked: Set<String> = emptySet(), needed: Set<String> = emptySet(), picks: List<String> = emptyList()) =
        ToolKit(all, b, order + picks, kept = order.toSet(), picks = picks, marked = marked, given = given, needed = needed) { ToolRegistry.render(it, b.tier) }.also { it.next() }
    /** Gets [n] as a model does and calls it. */
    private fun ToolKit.use(n: String): String? {
        val said = if (find(n) == null) answer(MoreTools.NAME, ask(n)) else null
        next(); called(n)
        return said
    }

    @Test fun anOrdinaryRequestFindsRoomForAllItsTools() {
        assertEquals(10, requests.size)
        for (ctx in listOf(61_440, 65_536, 100_000)) for (r in requests) {
            val b = Budget.forCtx(ctx); val k = kit(b); val used = mutableListOf<String>()
            for (n in r.names("tools")) {
                val said = k.use(n); used += n
                assertFalse("$ctx ${r["say"]}: $said", said.orEmpty().contains("No room"))
                assertTrue("$ctx ${r["say"]}: $n after $used in ${k.names()}", k.names().containsAll(used))
            }
            assertTrue("$ctx ${r["say"]}: ${cost(k, b)}", cost(k, b) <= b.toolTokens)
            assertTrue("$ctx: what every chat needs stays", k.names().containsAll(all.filter { inCore(it, b.tier) }.map { it.name }))
        }
    }

    @Test fun whatTheAppGivesHasItsRoomFromTheStart() {
        for (ctx in listOf(61_440, 65_536)) { val b = Budget.forCtx(ctx); val k = kit(b); assertTrue("$ctx ${k.names()}", k.names().containsAll(given)); assertTrue(cost(k, b) <= b.toolTokens) }
    }

    /** Without the names the model has to ask for the group first. A few more tokens in the text of a tool took them away on the iPhone. */
    @Test fun whatIsOffIsNamedInEveryWindow() {
        val named = doc.getValue("named").jsonObject
        for (ctx in named.getValue("windows").jsonArray.map { it.jsonPrimitive.int }) {
            val b = Budget.forCtx(ctx); val k = kit(b, if (b.allBuiltIn) given else emptyList()); val more = k.spec.last().toString()
            val off = all.map { it.name } - k.names().toSet()
            assertTrue("$ctx: $off in $more", off.all { it in more })
            if (b.allBuiltIn) assertTrue("$ctx: ${k.names()}", k.names().containsAll(named.names("stays")))
        }
    }

    /** The head of the prompt is the same in the next turn, and a tool that gave way can be asked for again. */
    @Test fun theNextTurnStartsWithTheSameBytes() {
        val b = Budget.forCtx(61_440); val k = kit(b); val said = requests.first().names("tools").mapNotNull { k.use(it) }
        val gone = all.map { it.name } - k.names().toSet()
        val next = kit(b, k.order, k.markedNames)
        assertEquals(k.spec.toString(), next.spec.toString()); assertEquals("nothing is given back on its own", k.order, next.order)
        assertEquals(k.spec.toString(), kit(b, next.order, next.markedNames).spec.toString())
        val more = k.spec.last().toString()
        assertTrue(more, gone.all { it in more }); assertTrue("$said", said.any { "Ask for one again" in it })
        val base = ToolShape.of(all, b).tools.map { it.name }.first { it in gone }
        assertTrue(next.use(base).orEmpty(), base in next.names())
        assertEquals(next.spec.toString(), kit(b, next.order, next.markedNames).spec.toString())
    }

    @Test fun aToolInUseOrOfAnOpenCardOrAskedForWithItNeverGivesWay() {
        val b = Budget.forCtx(61_440); val every = all.map { it.name }
        val k = kit(b, needed = setOf("shop")); k.called("document_write")
        for (n in every) { val had = k.names().toSet(); k.answer(MoreTools.NAME, ask(n)); k.next(); assertTrue("$n: ${had - k.names().toSet()}", k.names().containsAll(listOf("shop", "document_write"))); assertTrue(cost(k, b) <= b.toolTokens) }
        // All that was asked for in one turn stays, so in the end the chat is full and says so.
        assertTrue(k.names().containsAll(k.added)); assertTrue(k.answer(MoreTools.NAME, ask(every.first { it !in k.names() })).contains("No room in this chat"))
    }

    @Test fun aLargeWindowAndWordsInThePromptAreAsTheyWere() {
        val b = Budget.forCtx(61_440)
        val k = ToolKit(all, b, given, given = given, gives = false) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        assertTrue(requests.first().names("tools").any { k.use(it).orEmpty().contains("No room") }); assertTrue(k.order.none { it.startsWith("-") })
        val large = kit(Budget.forCtx(131_072)); requests.forEach { r -> r.names("tools").forEach { large.use(it) } }
        assertTrue(large.order.none { it.startsWith("-") })
    }
}
