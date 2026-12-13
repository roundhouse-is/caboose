package app.caboose.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class RunDraftTest {
    private val known = setOf("web_search", "web_fetch", "calendar_read")
    private val words = "every monday at 8 tell me what is on this week"
    private val good = """{"name":"Week ahead","prompt":"List my week.","kind":"weekly","weekday":1,"hour":8,"minute":0,"tools":["calendar_read","made_up"],"needs_place":false}"""
    private fun parse(raw: String) = RunDraft.parse(raw, words, known)

    /** Answers with [replies] in turn and keeps what was asked. */
    private fun ask(vararg replies: String): Pair<RunDraft?, List<JsonArray>> {
        val asked = mutableListOf<JsonArray>()
        return runBlocking { RunDraft.of("system", words, known) { asked += it; replies[asked.size - 1] } } to asked
    }

    @Test fun aPlanIsReadAlsoFromAmongOtherWords() {
        val d = parse("Sure, here it is:\n```json\n$good\n```")!!
        assertEquals(RunDraft("Week ahead", "List my week.", "weekly", DayOfWeek.MONDAY, 8, 0, null, setOf("calendar_read"), false), d)
    }

    @Test fun whatAPlanLeavesOutOrGetsWrongHasAPlainDefault() {
        val d = parse("""{"kind":"hourly","hour":"31","minute":null,"weekday":9,"date":"soon","name":" ","tools":"web_search"}""")!!
        assertEquals("daily", d.kind); assertEquals(23, d.hour); assertEquals(0, d.minute); assertNull(d.day); assertNull(d.date)
        assertEquals(words, d.prompt); assertTrue(d.name.isNotBlank() && d.name.length <= 31); assertTrue(d.tools.isEmpty())
        assertEquals(LocalDate.of(2026, 12, 24), parse("""{"kind":"once","date":"2026-12-24"}""")!!.date)
    }

    @Test fun anythingElseIsNoPlan() = listOf("", "I can do that!", "{", "}{", "[]", "{not json}", """{"error":"busy"}""", """{"name":{"a":1}}""").forEach { assertNull(it, parse(it)) }

    @Test fun aBadAnswerIsSentBackOnce() {
        val (d, asked) = ask("I will tell you every Monday.", good)
        assertEquals("Week ahead", d!!.name); assertEquals(2, asked.size)
        assertEquals(listOf("system", "user", "assistant", "user"), asked[1].map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertEquals("I will tell you every Monday.", asked[1][2].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test fun anEmptyAnswerIsNotSentBack() = assertEquals(2, ask("", good).second[1].size)
    @Test fun aGoodAnswerIsAskedForOnce() = assertEquals(1, ask(good).second.size)
    @Test fun twoBadAnswersAreNoPlan() { val (d, asked) = ask("no", "{\"hour\""); assertNull(d); assertEquals(2, asked.size) }
}
