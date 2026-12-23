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
                "title" to LetterSay.title(l, today), "line" to main?.let { LetterSay.by(it, today) }, "open" to l.items.firstNotNullOfOrNull { LetterSay.open(l, it) },
                "owes" to l.owes, "onlyPay" to l.onlyPay, "top" to main?.quote)
            val want = mapOf<String, Any?>("sender" to e.str("sender"), "date" to e.str("date"), "country" to e.str("country"), "by" to e.str("by"), "talks" to e.yes("talks"), "asksCountry" to e.yes("asksCountry"),
                "items" to e.list("items").map { i -> listOf(i.str("kind"), i.str("value").orEmpty(), i.str("doubt").orEmpty(), i.yes("counted"), i.str("period").orEmpty(), i.str("before").orEmpty()) }, "open" to e.str("open")) +
                listOf("title", "line", "top").filter { it in e }.associateWith { e.str(it) } +
                listOf("owes", "onlyPay").filter { it in e }.associateWith { e.yes(it) }
            want.keys.filter { got[it] != want[it] }.ifEmpty { null }?.let { k -> "${c.str("id")}: " + k.joinToString { "$it was ${got[it]}, not ${want[it]}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `a step to pay owes and only pays like the shared cases`() = all.list("pay").forEach { c ->
        val l = Letter(items = c.list("items").map { i -> LetterItem(i.str("kind")!!, i.str("words").orEmpty(), i.str("value").orEmpty(), label = i.str("label").orEmpty(), doneOn = i.str("done")) })
        assertEquals(c.str("id"), c.yes("owes"), l.owes)
        assertEquals(c.str("id"), c.yes("onlyPay"), l.onlyPay)
    }

    @Test fun `a period is found in many languages`() = all.list("periods").forEach { assertEquals(it.str("text"), it.words("is"), LetterDays.find(it.str("text")!!).map(Period::toString)) }

    @Test fun `each country counts by its rule`() = all.list("days").forEach { assertEquals(it.toString(), it.str("is"), LetterDays.rule(it.str("country")!!)?.last(Period.of(it.str("period")!!)!!, LocalDate.parse(it.str("from")))?.toString()) }

    @Test fun `one notice a day and at most two for a step`() = all.list("plans").forEach { c ->
        val l = Letter(items = c.list("items").map { i -> LetterItem(i.str("kind")!!, "x", i.str("value")!!, doneOn = i.str("done")) }); val now = LocalDateTime.parse(c.str("now")); val plan = LetterSteps.plan(l, now)
        assertEquals(c.str("why"), c.list("is").map { it.str("at") to it.str("says") }, plan.map { it.at to LetterSteps.notice(it.items.map(l.items::get), it.time) })
    }

    @Test fun `there are at most two notices`() = all.list("notices").forEach { assertEquals(it.toString(), it.words("is"), LetterSteps.notices(LetterItem(it.str("kind")!!, value = it.str("value")!!), LocalDateTime.parse(it.str("now"))).map(LocalDateTime::toString)) }

    @Test fun `payment letters show one sum, compare every amount, or none`() {
        val wrong = all.list("payment").mapNotNull { c ->
            val id = c.str("id")!!
            val text = LetterCheck.text(c.getValue("pages").jsonArray.map { p -> p.jsonArray.joinToString("\n") { it.jsonPrimitive.content } })
            val l = LetterCheck.of(c.getValue("said").toString(), text, today, c.str("region")!!)
            val e = c.getValue("expect").jsonObject
            val asked = l?.asked.orEmpty()
            val compare = e["compare"]?.jsonArray?.map { it.jsonPrimitive.content }
            val confirm = e.str("confirm")
            val sum = e.str("sum")
            listOfNotNull(
                if (l == null) "$id: nothing" else null,
                when {
                    confirm != null -> when {
                        asked.size != 1 -> "$id: asked ${asked.map { it.value to it.doubt }}"
                        asked[0].value != "" -> "$id: value was ${asked[0].value}"
                        asked[0].doubt != LetterItem.COMPARE -> "$id: doubt was ${asked[0].doubt}"
                        LetterSteps.options(asked[0]) != listOf(confirm) -> "$id: choices were ${LetterSteps.options(asked[0])}, not $confirm"
                        LetterSteps.options(LetterNote.of(LetterNote(Letter(items = listOf(asked[0]))).row("c", 1, null))!!.letter.items.single()) != listOf(confirm) -> "$id: choices changed in the row"
                        else -> null
                    }
                    compare != null -> when {
                        asked.size != 1 -> "$id: asked ${asked.map { it.value to it.doubt }}"
                        asked[0].value != "" -> "$id: value was ${asked[0].value}"
                        asked[0].doubt != LetterItem.COMPARE -> "$id: doubt was ${asked[0].doubt}"
                        LetterSteps.options(asked[0]) != compare -> "$id: choices were ${LetterSteps.options(asked[0])}, not $compare"
                        LetterSteps.options(LetterNote.of(LetterNote(Letter(items = listOf(asked[0]))).row("c", 1, null))!!.letter.items.single()) != compare -> "$id: choices changed in the row"
                        else -> null
                    }
                    sum != null -> when {
                        asked.size != 1 -> "$id: asked ${asked.map { it.value to it.doubt }}"
                        !asked[0].sure -> "$id: sum was $sum in doubt ${asked[0].doubt}"
                        asked[0].value != sum -> "$id: sum was ${asked[0].value}, not $sum"
                        else -> null
                    }
                    else -> if (!e.yes("none") || asked.isNotEmpty()) "$id: asked ${asked.map { it.value to it.doubt }}, wanted none" else null
                },
                if (e["payIt"] != null && l?.canPay(e.yes("payIt")) != e.yes("payIt")) "$id: canPay was ${l?.canPay(e.yes("payIt"))}" else null
            ).joinToString("; ").ifEmpty { null }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `pay it stays for a sure asked sum without a pay step`() {
        val wrong = all.list("payit").mapNotNull { c ->
            val l = Letter(items = c.list("items").map { i -> LetterItem(i.str("kind")!!, i.str("words").orEmpty(), i.str("value").orEmpty(), label = i.str("label").orEmpty(), doubt = i.str("doubt").orEmpty(), doneOn = i.str("done")) })
            val got = l.canPay(c.yes("notePays"))
            if (got == c.yes("canPay")) null else "${c.str("id")}: canPay was $got"
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
