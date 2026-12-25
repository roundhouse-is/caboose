package app.caboose.computer

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** What a computer says, to what the phone remembers, how it stands and which words it has. The iPhone app reads the same cases. */
class ComputerRulesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun vector(name: String) = json.parseToJsonElement(javaClass.getResource("/computer/$name.json")!!.readText()).jsonObject
    private val base = vector("standing")

    private fun laid(under: JsonElement, over: JsonElement?): JsonElement =
        if (under is JsonObject && over is JsonObject) JsonObject(under + over.mapValues { (k, v) -> under[k]?.let { laid(it, v) } ?: v }) else over ?: under

    private fun hello(over: JsonElement?) = json.decodeFromJsonElement<ComputerHello>(laid(base["hello"]!!, over))

    /** A state is written as its kind alone and gets the contents of the case. */
    private fun live(e: JsonElement, state: JsonElement?) = json.decodeFromJsonElement<ComputerLive>(
        if (e.jsonObject["type"]!!.jsonPrimitive.content == "state") buildJsonObject { put("type", "state"); put("content", laid(base["state"]!!, state)) } else e)

    /** The phone read the code from the screen, and somebody there said yes. */
    private fun ComputerBook.paired(hello: ComputerHello, now: Long) = meets(hello.computer, "p-1", typed = false).connected(hello.computer, "p-1", hello, now)

    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull
    private val state = buildJsonObject { put("type", "state") }
    private val id = "c-7f3a"

    private fun asJson(s: Standing) = buildJsonObject {
        put("type", s.javaClass.simpleName.replaceFirstChar(Char::lowercaseChar))
        when (s) {
            is Standing.Removed -> s.until?.let { put("until", it) }
            is Standing.Off -> put("uninstalled", s.uninstalled)
            is Standing.Paused -> s.until?.let { put("until", it) }
            is Standing.Away -> put("since", s.since)
            is Standing.GettingReady -> s.seconds?.let { put("seconds", it) }
            is Standing.Busy -> { put("before", s.before); s.seconds?.let { put("seconds", it) } }
            else -> {}
        }
    }

    @Test fun whatTheComputerSaidDecidesHowItStands() {
        val now = base.long("now")!!
        val cases = base["cases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(53, cases.size)
        for (c in cases) {
            val name = c.text("name")!!
            var book = ComputerBook().paired(hello(null), now)
            val heard = (if (c["noState"] == null) listOf(state) else emptyList()) + c["heard"]?.jsonArray.orEmpty()
            for (h in heard) book = book.hears(id, live(h, c["state"]), now).book
            val known = book[id]!!
            fun yes(k: String) = c[k]?.jsonPrimitive?.boolean ?: true
            val key = KeyIs.entries.first { it.name.equals(c.text("key") ?: "there", ignoreCase = true) }
            val stands = Standing.of(known, yes("network"), yes("connected"), c["turn"]?.let { json.decodeFromJsonElement<ComputerTurn>(it) }, key, now)
            assertEquals(name, c["standing"], asJson(stands))
            assertEquals(name, c.text("question"), stands.question.name.replaceFirstChar(Char::lowercaseChar))
            assertEquals(name, c.text("kept"), stands.kept.name.replaceFirstChar(Char::lowercaseChar))
            val line = (c["line"] as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(name, line, ComputerWords.line(stands, known.name, yes("ownAi"), now, ZoneOffset.UTC)?.let { listOf(it.title, it.rest) })
            assertEquals(name, ComputerWords.Setting(c.text("setting")!!, c["amber"] != null), ComputerWords.setting(listOf(stands)))
        }
    }

    @Test fun thatAnAiIsOffIsNewsOnlyAsLongAsItIsOff() {
        val cases = base["news"]!!.jsonArray.map { it.jsonObject }
        assertEquals(20, cases.size)
        for (c in cases) {
            val news = ContractReading.read<ComputerNumbered>(buildJsonObject { put("n", c.long("n") ?: 12); put("at", 1); put("news", c["news"]!!) }.toString())!!
            val state = if (c["noState"] == null) ContractReading.read<ComputerState>(laid(base["state"]!!, c["state"]).toString())!! else null
            assertEquals(c.text("name"), c["still"]!!.jsonPrimitive.boolean, ContractRules.isStillNews(news, state))
        }
    }

    /** It must not count as an AI that is ready, and the rest of the state is still read. */
    @Test fun anAiInAWordOfALaterContractIsNobody() {
        fun ai(type: String) = ContractReading.read<ComputerState>(laid(base["state"]!!, Json.parseToJsonElement("""{"ai":{"state":{"type":"$type"}}}""")).toString())
        assertEquals(ComputerAiState.SwitchedOff, ai("switchedOff")?.ai?.state)
        assertEquals(ComputerAiState.Nobody, ai("later")?.ai?.state)
    }

    @Test fun aQuestionIsSentAgainOnlyWhenItNeverCame() {
        val doc = vector("refusals")
        val cases = doc["refusals"]!!.jsonArray.map { it.jsonObject }
        assertEquals(27, cases.size)
        for (c in cases) {
            val got = Refusal.read(c.text("body")!!)
            val want = (c["refusal"] as? JsonObject)?.let { r -> Refusal(ComputerWhy.entries.first { it.string == r.text("why") }, r.long("seconds")?.toInt(), r.long("until")) }
            assertEquals(c.text("name"), want, got)
            assertEquals(c.text("name"), c.text("repeat"), got?.repeat?.name?.replaceFirstChar(Char::lowercaseChar))
            assertEquals(c.text("name"), c.text("code"), got?.code?.name?.replaceFirstChar(Char::lowercaseChar))
            assertEquals(c.text("name"), c.text("says"), got?.let { ComputerWords.notAnswered(it.why, null) })
        }
        val ids = doc["ids"]!!.jsonArray.map { it.jsonObject }
        assertEquals(10, ids.size)
        for (c in ids) assertEquals("$c", c["fits"]!!.jsonPrimitive.boolean, RequestId.fits(c.text("id")!!))
        assertTrue(RequestId.fits(RequestId.new()))
    }

    @Test fun theRowInSettingsCountsTheComputers() {
        assertEquals("Not connected", ComputerWords.setting(emptyList()).value)
        assertEquals(ComputerWords.Setting("2 computers"), ComputerWords.setting(listOf(Standing.Ready, Standing.Removed(null))))
    }

    @Test fun theBookKeepsWhatEachMessageChanges() {
        val cases = vector("book")["cases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(32, cases.size)
        for (c in cases) {
            var book = ComputerBook()
            c["steps"]!!.jsonArray.map { it.jsonObject }.forEachIndexed { i, s ->
                val name = "${c.text("name")}, step ${i + 1}"
                val at = s.long("at") ?: 0
                val pairing = s.text("pairing") ?: "p-1"
                var news: Long? = null
                when {
                    "in" in s -> book = book.paired(hello(s["in"]), at)
                    "meets" in s -> book = book.meets(s.text("line") ?: id, pairing, s.text("meets") == "typed")
                    "theyMatch" in s -> book = book.theyMatch(id, pairing, at)
                    "unmet" in s -> book = book.unmet(id)
                    "connected" in s -> book = book.connected(s.text("line") ?: id, pairing, hello(s["connected"]), at)
                    "hello" in s -> book = hello(s["hello"]).let { book.hears(s.text("line") ?: it.computer, it, at) }
                    "live" in s -> book.hears(id, live(s["live"]!!, s["state"]), at).let { book = it.book; news = it.news?.n }
                    "shown" in s -> book = book.shown(id, s.long("shown")!!)
                    "sees" in s -> book = book.sees(id, s.text("sees")!!)
                    "missing" in s -> book = book.missing(id, s.text("missing")!!, at)
                    "told" in s -> book = book.told(id, s.text("told")!!)
                    "stored" in s -> book = book.stored(id, s.text("stored")!!)
                    else -> { assertTrue(name, "without" in s); book = book.without(id) }
                }
                if ("news" in s) assertEquals(name, s.long("news"), news)
                s.long("computers")?.let { assertEquals(name, it, book.computers.size.toLong()) }
                s["replaces"]?.let { assertEquals(name, it.jsonPrimitive.boolean, book.met.single().replaces) }
                s.long("met")?.let { assertEquals(name, it, book.met.size.toLong()) }
                for ((k, want) in s["computer"]?.jsonObject.orEmpty()) {
                    val known = book[s.text("of") ?: id]!!
                    val got: Any? = when (k) {
                        "name" -> known.name
                        "seen" -> known.seen
                        "open" -> known.ends.toSortedMap().entries.joinToString { (n, end) -> "$n ${end.work}" }
                        "gaveUp" -> known.gaveUp.toSortedMap().entries.joinToString { (n, g) -> "$n ${g.work}" + if (g.told) " told" else "" }
                        "contact" -> known.contact
                        "access" -> known.access.javaClass.simpleName.replaceFirstChar(Char::lowercaseChar)
                        "goodbye" -> known.goodbye?.name?.lowercase()
                        "ways" -> known.ways?.joinToString(" ")
                        "services" -> known.services.sorted().joinToString(" ")
                        "state" -> known.state != null
                        "works" -> known.state?.works?.joinToString { "${it.work} ${it.state.javaClass.simpleName.replaceFirstChar(Char::lowercaseChar)}" }
                        else -> error("$name: $k")
                    }
                    assertEquals("$name: $k", want.jsonPrimitive.contentOrNull, got?.toString())
                }
            }
        }
    }
}
