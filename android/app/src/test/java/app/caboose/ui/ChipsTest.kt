package app.caboose.ui

import app.caboose.agent.ContextEngine
import app.caboose.agent.Tier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chips of an answer and the rows of a held one, by `tap-to-copy.json`, which the iPhone app runs too. */
class ChipsTest {
    private val v = Json.parseToJsonElement(ChipsTest::class.java.getResource("/tap-to-copy.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.list(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun exactStringsInBackticksAreChips() {
        val cases = v.getValue("chips").jsonArray.map { it.jsonObject }
        assertEquals(11, cases.size)
        for (c in cases) assertEquals(c.s("line"), c.list("want"), Chips.of(c.s("line")))
    }

    @Test fun theWordsSayWhichChip() {
        for (w in v.getValue("words").jsonArray.map { it.jsonObject }) {
            val chip = w.s("chip")
            assertEquals(w.s("copied"), Chips.copied(chip))
            assertEquals(w.s("copy"), Chips.copy(chip))
            assertEquals(w.s("more"), Chips.more(chip))
        }
    }

    @Test fun eachKindHasItsNameAndRow() {
        val kinds = v.getValue("kinds").jsonArray.map { it.jsonObject }
        assertEquals(Chips.Kind.entries.size, kinds.size)
        for (k in kinds) {
            val kind = Chips.Kind.of(k.s("kind"))!!
            assertEquals(k.s("label"), kind.label)
            assertEquals(k.s("row"), kind.row?.label ?: "")
        }
        assertNull(Chips.Kind.of(""))
        assertNull(Chips.Kind.of("url"))
    }

    @Test fun theSheetOffersOnlyWhatCanBeDone() {
        for (c in v.getValue("rows").jsonArray.map { it.jsonObject }) {
            val rows = Chips.rows(Chips.Kind.of(c.s("kind")), app = c.getValue("app").jsonPrimitive.boolean, search = c.getValue("search").jsonPrimitive.boolean, ask = c.getValue("ask").jsonPrimitive.boolean)
            assertEquals(c.toString(), c.list("want"), rows.map { it.label })
        }
    }

    /** One fixed sentence, the same bytes at every tier and on both phones, so the prefix stays stable. */
    @Test fun thePromptAsksForTheMarks() {
        val sentence = v.s("sentence")
        for (tier in Tier.entries) for (temporary in listOf(false, true)) {
            val t = ContextEngine.template(tier, temporary)
            assertTrue("$tier $temporary", sentence in t)
            assertEquals(t, ContextEngine.template(tier, temporary))
        }
    }
}
