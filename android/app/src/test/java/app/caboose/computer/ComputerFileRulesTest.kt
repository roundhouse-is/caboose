package app.caboose.computer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Both phones treat a file of a computer the same way and say the same about it, see `computer/files.json`. */
class ComputerFileRulesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/computer/files.json")!!.readText()).jsonObject
    private fun of(key: String) = all.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun aNameLeadsNowhereAndHidesNothing() = of("names").forEach { assertEquals(it.toString(), it.word("name"), ComputerFileRules.name(it.word("given"))) }

    @Test fun aLongNameKeepsItsEndAndFitsOnTheDisk() = of("longNames").forEach { c ->
        val letter = c.word("letter"); val times = c.getValue("times").jsonPrimitive.int; val left = c.getValue("left").jsonPrimitive.int
        val name = ComputerFileRules.name(letter.repeat(times) + c.word("end"))
        assertEquals("$c", letter.repeat(left) + (if (left < times) "…" else "") + c.word("end"), name); assertTrue(name.toByteArray().size <= 200)
    }

    @Test fun twoFilesOfOneNameStandBesideEachOther() = of("unique").forEach { c -> assertEquals("$c", c.word("kept"), ComputerFileRules.unique(c.word("name"), c.getValue("taken").jsonArray.map { it.jsonPrimitive.content })) }

    @Test fun whatIsInsideSaysWhatShowsIt() = of("kinds").forEach { assertEquals("$it", it.word("kind"), ComputerFileRules.kind(bytes(it.word("head"))).name) }

    @Test fun wordsAreReadHoweverTheyWereSaved() = of("texts").forEach { assertEquals("$it", it.word("text"), ComputerFileRules.text(bytes(it.word("bytes")), it.getValue("cut").jsonPrimitive.boolean)) }

    @Test fun bothPhonesSayTheSame() {
        val done = 12L shl 20; val total = 48L shl 20
        fun line(l: ComputerPageWords.Line?) = "${l!!.title} ${l.rest}"
        fun not(why: ComputerFetch.Why) = line(ComputerPageWords.not(why, "Studio", 0))
        assertEquals(all.getValue("words").jsonObject.mapValues { it.value.jsonPrimitive.content }, mapOf(
            "fetching" to ComputerPageWords.fetching("Studio"), "from" to ComputerPageWords.from("Studio"), "far" to ComputerPageWords.far(done, total), "keepOpen" to ComputerPageWords.KEEP_OPEN,
            "mobile" to line(ComputerPageWords.mobile(total)), "mobileYes" to ComputerPageWords.MOBILE_YES, "notNow" to ComputerPageWords.NOT_NOW, "empty" to ComputerPageWords.EMPTY_FILE, "noView" to ComputerPageWords.NO_VIEW,
            "textCut" to ComputerPageWords.TEXT_CUT, "keeping" to ComputerPageWords.KEEPING, "kept" to ComputerPageWords.KEPT, "notKept" to ComputerPageWords.NOT_KEPT, "share" to ComputerPageWords.SHARE, "ask" to ComputerPageWords.ASK_ABOUT,
            "brokeOff" to not(ComputerFetch.Why.BrokeOff(done, total)), "noSpaceHere" to not(ComputerFetch.Why.NoSpaceHere(total)), "damaged" to not(ComputerFetch.Why.Damaged), "notWritten" to not(ComputerFetch.Why.NotWritten),
            "noSpaceThere" to not(ComputerFetch.Why.There(ComputerDesk.Said.NoSpaceThere)), "tooLargeThere" to not(ComputerFetch.Why.There(ComputerDesk.Said.TooLarge)), "removed" to not(ComputerFetch.Why.There(ComputerDesk.Said.Removed))))
    }
}
