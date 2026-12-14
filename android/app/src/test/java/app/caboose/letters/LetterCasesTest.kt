package app.caboose.letters

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The letters that both apps must read alike. */
class LetterCasesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/letters.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.getValue("today").jsonPrimitive.content)
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun JsonObject.yes(k: String) = this[k]?.jsonPrimitive?.boolean ?: false

    @Test fun `every letter gives what stands on it`() {
        val wrong = all.list("letters").mapNotNull { c ->
            val text = LetterCheck.text(c.getValue("pages").jsonArray.map { p -> p.jsonArray.joinToString("\n") { it.jsonPrimitive.content } })
            val known = c.list("known").map { Known(it.str("sender")!!, it.str("label")!!, it.str("value")!!, 0) }
            val l = LetterCheck.of(c.getValue("said").toString(), text, today, c.str("region")!!, known)
            val e = c["expect"] as? JsonObject ?: return@mapNotNull if (l == null) null else "${c.str("id")}: was $l, not nothing"
            if (l == null) return@mapNotNull "${c.str("id")}: nothing"
            val main = l.main(today)
            val got = mapOf<String, Any?>("sender" to l.sender, "date" to l.date, "country" to l.country, "by" to l.countryBy, "talks" to l.talks, "asksCountry" to LetterSay.asksLand(l),
                "items" to l.items.map { listOf(it.kind, it.value, it.doubt, it.counted, if (it.value.isEmpty()) it.period else "", it.before) },
                "title" to LetterSay.title(l, today), "line" to main?.let { LetterSay.by(it, today) }, "open" to l.items.firstNotNullOfOrNull { LetterSay.open(l, it) })
            val want = mapOf<String, Any?>("sender" to e.str("sender"), "date" to e.str("date"), "country" to e.str("country"), "by" to e.str("by"), "talks" to e.yes("talks"), "asksCountry" to e.yes("asksCountry"),
                "items" to e.list("items").map { i -> listOf(i.str("kind"), i.str("value").orEmpty(), i.str("doubt").orEmpty(), i.yes("counted"), i.str("period").orEmpty(), i.str("before").orEmpty()) }, "open" to e.str("open")) +
                listOf("title", "line").filter { it in e }.associateWith { e.str(it) }
            want.keys.filter { got[it] != want[it] }.ifEmpty { null }?.let { k -> "${c.str("id")}: " + k.joinToString { "$it was ${got[it]}, not ${want[it]}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `a period is found in many languages`() = all.list("periods").forEach { assertEquals(it.str("text"), it.words("is"), LetterDays.find(it.str("text")!!).map(Period::toString)) }

    @Test fun `each country counts by its rule`() = all.list("days").forEach { assertEquals(it.toString(), it.str("is"), LetterDays.rule(it.str("country")!!)?.last(Period.of(it.str("period")!!)!!, LocalDate.parse(it.str("from")))?.toString()) }

    @Test fun `one notice a day and at most two for a step`() = all.list("plans").forEach { c ->
        val l = Letter(items = c.list("items").map { i -> LetterItem(i.str("kind")!!, "x", i.str("value")!!, doneOn = i.str("done")) }); val now = LocalDateTime.parse(c.str("now")); val plan = LetterSteps.plan(l, now)
        assertEquals(c.str("why"), c.list("is").map { it.str("at") to it.str("says") }, plan.map { it.at to LetterSteps.notice(it.items.map(l.items::get), it.time) })
    }

    @Test fun `there are at most two notices`() = all.list("notices").forEach { assertEquals(it.toString(), it.words("is"), LetterSteps.notices(LetterItem(it.str("kind")!!, value = it.str("value")!!), LocalDateTime.parse(it.str("now"))).map(LocalDateTime::toString)) }
}
