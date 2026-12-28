package app.caboose.asks

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** The cases of `spoken-ask.json`, which the iPhone runs too. */
class SpokenAskTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/spoken-ask.json")!!.readText()).jsonObject

    private fun card(name: String) = v["cards"]!!.jsonObject[name]!!.jsonObject.let { c ->
        fun s(k: String) = c[k]?.jsonPrimitive?.content.orEmpty()
        AskedCard(s("id"), c["version"]!!.jsonPrimitive.int, s("say"), s("short"), s("name"), s("read"), c["voice"]?.jsonPrimitive?.boolean != false, c["light"]?.jsonPrimitive?.boolean == true)
    }

    private fun input(e: JsonElement): AskIn {
        if (e is JsonPrimitive) return when (e.content) { "lost" -> AskIn.Lost; "back" -> AskIn.Back; else -> AskIn.AsideOver }
        val o = e.jsonObject; fun has(k: String) = o[k]
        return has("ask")?.let { AskIn.Ask(card(it.jsonPrimitive.content)) }
            ?: has("said")?.let { AskIn.Said(it.jsonPrimitive.int) }
            ?: has("speaks")?.let { AskIn.Speaks(it.jsonPrimitive.boolean) }
            ?: has("heard")?.let { AskIn.Heard(it.jsonPrimitive.content, o["over"]?.jsonPrimitive?.boolean == true, o["after"]?.jsonPrimitive?.long ?: 0, more = o["more"]?.jsonPrimitive?.boolean == true) }
            ?: has("judged")?.jsonArray?.let { AskIn.Judged(it[0].jsonPrimitive.int, Reply.valueOf(it[1].jsonPrimitive.content.uppercase())) }
            ?: has("changed")?.let { AskIn.Changed(card(it.jsonPrimitive.content)) }
            ?: has("unchanged")?.let { AskIn.Unchanged(it.jsonPrimitive.content) }
            ?: AskIn.Done(has("done")!!.jsonPrimitive.content)
    }

    private fun json(o: AskOut): JsonObject = buildJsonObject {
        when (o) {
            is AskOut.Say -> putJsonArray("say") { add(o.ticket); add(o.text) }
            is AskOut.Judge -> putJsonArray("judge") { add(o.of); add(o.asked); add(o.words); if (o.light) add(true) }
            is AskOut.Allow -> putJsonArray("allow") { add(o.id); add(o.version) }
            is AskOut.Deny -> put("deny", o.id)
            is AskOut.Change -> putJsonArray("change") { add(o.id); add(o.version); add(o.words) }
            is AskOut.Aside -> put("aside", o.words)
        }
    }

    @Test fun `every case comes out as written`() {
        val wrong = mutableListOf<String>()
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val ask = SpokenAsk()
            for ((i, s) in c["steps"]!!.jsonArray.map { it.jsonObject }.withIndex()) {
                val got = JsonArray(ask.step(input(s["in"]!!)).map(::json))
                if (got != s["out"]) { wrong += "${c["name"]!!.jsonPrimitive.content}, step ${i + 1}: $got"; break }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Whatever comes in, in any order: an allow follows only a yes to the newest words, after the question was heard whole, and for the card as it is. */
    @Test fun `no order of events allows a card without its own yes`() {
        val cards = listOf("dentist", "dentist4", "mail", "long", "eyes").map(::card)
        repeat(20_000) { seed ->
            val r = java.util.Random(seed.toLong()); val ask = SpokenAsk()
            var ticket = 0; var whole = false; var judge = 0; var newest: AskedCard? = null; var lost = false
            val versions = HashMap<String, Int>()
            repeat(25) {
                val input = when (r.nextInt(10)) {
                    0 -> cards[r.nextInt(cards.size)].let { c -> if (c.id in versions) AskIn.Changed(c) else AskIn.Ask(c) }
                    1, 2 -> AskIn.Said(if (r.nextInt(4) == 0) ticket - 1 else ticket)
                    3, 4 -> AskIn.Heard(listOf("Yes.", "No.", "Four.", "")[r.nextInt(4)], r.nextInt(4) == 0, r.nextInt(30_000).toLong())
                    5, 6, 7 -> AskIn.Judged(if (r.nextInt(4) == 0) judge - 1 else judge, Reply.entries[r.nextInt(Reply.entries.size)])
                    8 -> if (r.nextBoolean()) AskIn.Speaks(r.nextBoolean()) else AskIn.Done(cards[r.nextInt(cards.size)].id)
                    else -> if (r.nextInt(3) > 0) AskIn.Back else AskIn.Lost
                }
                if (input is AskIn.Ask) versions[input.card.id] = input.card.version
                if (input is AskIn.Changed) versions[input.card.id] = input.card.version
                if (input is AskIn.Lost) lost = true
                if (input is AskIn.Back) lost = false
                if (input is AskIn.Said && input.ticket == ticket) whole = true
                for (o in ask.step(input)) when (o) {
                    is AskOut.Say -> { ticket = o.ticket; whole = false }
                    is AskOut.Judge -> judge = o.of
                    is AskOut.Allow -> {
                        assertEquals("seed $seed: the card as it is", versions[o.id], o.version)
                        assertEquals("seed $seed: heard whole", true, whole); assertEquals("seed $seed: lost", false, lost)
                        assertEquals("seed $seed: a yes, or the end of a sound after it", true, input is AskIn.Judged && input.of == judge && input.reply in setOf(Reply.YES, Reply.NAMED) || input is AskIn.Heard && input.words.isEmpty())
                        assertEquals("seed $seed: needs the eyes", false, o.id == "e")
                        versions -= o.id
                    }
                    is AskOut.Deny -> versions -= o.id
                    else -> {}
                }
                if (input is AskIn.Done) versions -= input.id
            }
        }
    }
}
