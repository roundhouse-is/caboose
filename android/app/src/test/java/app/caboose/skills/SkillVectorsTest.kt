package app.caboose.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `skills.json` is read by the tests of the iPhone app too, so a skill means the same on both phones. */
class SkillVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/skills.json")!!.readText()).jsonObject
    private fun rows(key: String) = all.getValue(key).jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }

    @Test fun aSkillIsTheSameFileOnBothPhones() = all.getValue("files").jsonArray.map { it.jsonObject }.forEach { o ->
        fun s(k: String) = o.getValue(k).jsonPrimitive.content
        fun pairs(k: String) = o.getValue(k).jsonArray.map { p -> p.jsonArray.map { it.jsonPrimitive.content } }.map { it[0] to it[1] }
        val c = SkillContent(s("name"), s("description"), s("body"), o.getValue("tools").jsonArray.map { it.jsonPrimitive.content }, pairs("extra"), pairs("files").map { (p, t) -> SkillFileData(p, SkillFileData.kindOf(p), t) })
        assertEquals(s("markdown"), c.skillMd()); assertEquals(s("hash"), c.hash())
    }

    @Test fun wordsLinesAndHintsAreTheSame() {
        rows("words").forEach { (text, want) -> assertEquals(text, want, SkillText.tokens(text).sorted().joinToString(" ")) }
        val five = rows("skills"); val pool = five.mapIndexed { i, (n, d) -> SkillEntry(n, d, updatedAt = (five.size - i).toLong()) }
        rows("chosen").forEach { (ctx, first, want) -> assertEquals(first, want, SkillText.select(pool, first, SkillBudget.forCtx(ctx.toInt())).joinToString(" ") { it.name }) }
        rows("hints").forEach { (text, want) -> assertEquals(text, want, SkillText.hint(pool, text, emptySet(), SkillBudget.forCtx(32_768)).joinToString(" ")) }
    }
}
