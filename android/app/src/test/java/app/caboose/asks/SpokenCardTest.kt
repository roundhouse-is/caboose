package app.caboose.asks

import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The sentences of `spoken-card.json`, which the iPhone has too, and the call behind a card. */
class SpokenCardTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/spoken-card.json")!!.readText()).jsonObject

    @Test fun `times are said as one says them`() = v["clock"]!!.jsonArray.map { it.jsonArray.map { x -> x.jsonPrimitive.content } }.forEach { (raw, said) -> assertEquals(said, ClockSay.of(raw)) }

    @Test fun `each card has its sentence, its question and its name`() {
        for (c in v["cards"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c[k]!!.jsonPrimitive.content
            assertEquals(s("name"), AskedCard("x", 3, s("say"), s("short"), s("about"), s("read"), light = c["light"]?.jsonPrimitive?.boolean == true), SpokenCard.of("x", 3, s("label"), c["args"]!!.jsonObject, s("summary"), LocalDate.parse(v["today"]!!.jsonPrimitive.content)))
        }
    }

    @Test fun `after a change every value that differs is said, and no other`() {
        val today = LocalDate.parse(v["today"]!!.jsonPrimitive.content)
        for (c in v["changed"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c[k]!!.jsonPrimitive.content
            val now = c["now"]!!.jsonObject; val card = SpokenCard.changed(SpokenCard.of("x", 1, s("label"), now, "", today), s("label"), c["was"]!!.jsonObject, now, today)
            assertEquals(s("name"), s("say") to s("read"), card.say to card.read)
        }
    }

    private fun args(t: String) = buildJsonObject { put("title", t) }

    @Test fun `a yes runs only what the card showed when it was given`() = runBlocking {
        val call = GateCall(args("Dentist"), "Dentist?") { if ("bad" in it.toString()) throw RhException("No such day.") else it to "Now: $it" }
        assertEquals("No such day.", call.change(args("bad")))
        assertEquals(0, call.state.value.revision)
        assertNull(call.change(args("Zahnarzt")))
        assertNull("the yes was for the card before", call.take(0))
        assertEquals(args("Zahnarzt"), call.take(1))
        assertEquals("nothing changes a card that was answered", "The card is answered already.", call.change(args("Other")))
        assertEquals(args("Zahnarzt"), call.state.value.args)
    }

    @Test fun `a yes while a change is checked wins, and the change is refused`() = runBlocking {
        lateinit var call: GateCall
        call = GateCall(args("Dentist"), "Dentist?") { call.take(); it to "" }
        assertEquals("The card is answered already.", call.change(args("Zahnarzt")))
        assertEquals(args("Dentist"), call.state.value.args)
    }
}
