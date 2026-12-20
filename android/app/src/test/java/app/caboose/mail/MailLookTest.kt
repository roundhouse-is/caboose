package app.caboose.mail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared cases of `mail-view.json` that the iPhone app runs too, and the bounds a kept look must hold. */
class MailLookTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject["look"]!!.jsonObject["cases"]!!.jsonArray.map { it.jsonObject }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun expected(o: JsonObject): MailLook.Look {
        val blocks = o["blocks"]!!.jsonArray.map { b ->
            val obj = b.jsonObject
            when {
                obj["heading"] != null -> MailLook.Block.Heading(obj.s("heading"))
                obj["para"] != null -> MailLook.Block.Para(obj.s("para"))
                obj["row"] != null -> obj["row"]!!.jsonArray.let { MailLook.Block.Row(it[0].jsonPrimitive.content, it[1].jsonPrimitive.content) }
                obj["table"] != null -> obj["table"]!!.jsonObject.let { t ->
                    MailLook.Block.Table(
                        t["headers"]!!.jsonArray.map { it.jsonPrimitive.content },
                        t["rows"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } },
                    )
                }
                obj["list"] != null -> MailLook.Block.ListBlock(obj["list"]!!.jsonArray.map { it.jsonPrimitive.content })
                else -> error("Unknown block ${obj.keys}")
            }
        }
        return MailLook.Look(blocks, o["smallPrint"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun theSharedCasesHold() {
        for (c in cases) assertEquals(c.s("name"), expected(c), MailLook.of(c.s("html"), c["unsubscribe"]?.jsonPrimitive?.content ?: ""))
    }

    @Test fun encodeAndDecodeKeepTheLook() {
        for (c in cases) {
            val look = MailLook.of(c.s("html"), c["unsubscribe"]?.jsonPrimitive?.content ?: "")
            assertEquals(c.s("name"), look, MailLook.decode(MailLook.encode(look)))
        }
    }

    @Test fun neverFoldsADeadline() {
        val html = "<footer>" +
            "<p>Free cancellation until 6 January 2027, 18:00.</p>" +
            "<p>Total 312.40 EUR</p>" +
            "<p>Booking 4400112233</p>" +
            "</footer><p><a href='https://rentacar.example/unsubscribe'>Unsubscribe</a></p>" +
            "<p>Offer ends 6 January 2027, 18:00</p>"
        val look = MailLook.of(html)
        val body = look.blocks.filterIsInstance<MailLook.Block.Para>().map { it.text }
        assertTrue(body.contains("Free cancellation until 6 January 2027, 18:00."))
        assertTrue(body.contains("Total 312.40 EUR"))
        assertTrue(body.contains("Booking 4400112233"))
        assertTrue(body.contains("Offer ends 6 January 2027, 18:00"))
        assertTrue(look.smallPrint.contains("Unsubscribe (rentacar.example)"))
        assertTrue(look.smallPrint.none { it.contains("cancellation") || it.contains("312.40") || it.contains("4400112233") || it.contains("6 January") })
    }

    @Test fun boundsHold() {
        val huge = "<div>" + "<span>a </span>".repeat(200_000) + "</div>"
        val look = MailLook.of(huge)
        assertTrue(MailLook.encode(look).toByteArray(Charsets.UTF_8).size <= 60_000)
        val big = "<p>" + "x".repeat(2_100_000) + "</p>"
        assertTrue(MailLook.encode(MailLook.of(big)).toByteArray(Charsets.UTF_8).size <= 60_000)
        val deep = "<div>".repeat(3_000) + "Still here" + "</div>".repeat(3_000)
        assertTrue(MailLook.of(deep).blocks.isNotEmpty())
        val evil = "<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>"
        assertEquals(listOf(MailLook.Block.Para("<script>alert(1)</script>")), MailLook.of(evil).blocks)
        assertFalse(MailLook.encode(MailLook.of(evil)).contains("<p>"))
        assertTrue(MailLook.encode(MailLook.of("<p>" + "&".repeat(100_000) + "</p>")).toByteArray(Charsets.UTF_8).size <= 60_000)
    }

    @Test fun hostileRunsStayWithinTheTimeCap() {
        for (html in listOf("<p>" + "a-".repeat(50_000) + "</p>", "<p>" + "-".repeat(99_000) + "</p>", "<a ".repeat(600_000))) {
            val start = System.nanoTime()
            MailLook.of(html)
            assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 8_000_000_000)
        }
    }
}
