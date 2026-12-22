package app.caboose.agent

import app.caboose.audio.Speakable
import app.caboose.data.SearchLogin
import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.net.Json
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `read-pictures.json` is shared with the iPhone app. */
class ReadPicturesVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/read-pictures.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun pic(o: JsonObject) = HtmlText.Picture(o.s("address"), o.s("alt"), o.s("caption"), o.getValue("figure").jsonPrimitive.boolean)
    private fun pictureList(a: kotlinx.serialization.json.JsonArray) = a.map { o ->
        val p = o.jsonObject; HtmlText.Picture(p.s("address"), p.s("alt"), p.s("caption"), p.getValue("figure").jsonPrimitive.boolean)
    }

    @Test fun picturesArePickedAndDroppedByMarkupOnly() {
        for (c in all.getValue("pages").jsonArray.map { it.jsonObject }) {
            val d = HtmlText.convert(c.s("html"), "")
            assertEquals(c.s("name"), c.s("title"), d.title)
            assertEquals(c.s("name"), c.s("text"), d.text)
            assertEquals(c.s("name"), pictureList(c.getValue("pictures").jsonArray), d.pictures)
        }
    }

    @Test fun looksSayAndShowTheSameLines() {
        for (c in all.getValue("looks").jsonArray.map { it.jsonObject }) {
            val look = PictureLook(c.s("kind"), c.s("say"), c.s("detail"))
            assertEquals(c.s("name"), c.s("tool"), PageReading.toolLine(1, pic(c.getValue("picture").jsonObject), look))
            val speech = PagePictures.speech(pic(c.getValue("picture").jsonObject), look)
            assertEquals(c.s("name"), if (c.s("speech").isEmpty()) "" else Speakable.of(c.s("speech")), if (speech.isEmpty()) "" else Speakable.of(speech))
            assertEquals(c.s("name"), c.s("speech"), speech)
        }
    }

    @Test fun captionsAreSpokenOncePlainly() {
        for (c in all.getValue("speech").jsonArray.map { it.jsonObject }) {
            val said = PagePictures.speech(pic(c.getValue("picture").jsonObject), null)
            assertEquals(c.s("said"), said)
            assertEquals(c.s("said"), if (said.isEmpty()) "" else Speakable.of(said))
        }
        val skip = PageReading.parseLook("""{"kind":"skip"}""")!!
        assertTrue(skip.skip)
        assertNull(PageReading.parseLook("not json"))
    }

    @Test fun theCardSaysWhatItDidOnce() {
        for (c in all.getValue("cards").jsonArray.map { it.jsonObject }) {
            val avail = when (c.s("avail")) { "yes" -> VisionAvail.Yes; "no" -> VisionAvail.No; else -> VisionAvail.Unknown }
            assertEquals(c.s("line"), PageReading.cardLine(c.getValue("kinds").jsonArray.map { it.jsonPrimitive.content }, c.getValue("total").jsonPrimitive.int, avail, c.getValue("looked").jsonPrimitive.int))
        }
        assertTrue("the 6 limit", PageReading.chosen((1..8).map { HtmlText.Picture("https://example.com/$it.png", "P$it", "", false) }, "", null).size == 6)
        val figs = listOf(HtmlText.Picture("a", "A", "", false), HtmlText.Picture("b", "", "Cap", true), HtmlText.Picture("c", "C", "Caption", false))
        assertEquals(listOf("b", "c", "a"), PageReading.chosen(figs, "", null).map { it.address })
    }

    private class FakeHost(
        override val settings: Settings,
        val nowMs: Long,
        val public: Boolean,
        val kagi: Boolean,
        val phoneMode: String,
        val browserText: String?,
        val free: Map<String, String>,
        val calls: MutableList<String>,
        val saved: MutableList<Map<String, SearchRest>>,
    ) : PageReading.Host {
        override fun now() = nowMs
        override fun saveRests(rests: Map<String, SearchRest>, last: Map<String, Long>) { saved += rests }
        override fun isPublic(url: String) = public
        override fun kagiSignedIn() = kagi
        override suspend fun kagiRead(url: String): String? { calls += "kagi"; return "# Kagi page\n\nWords from Kagi." }
        override suspend fun freeRead(kind: SearchKind, url: String): String? {
            calls += kind.id
            return when (free[kind.id]) {
                "ok" -> "# ${kind.label} page\n\nWords from ${kind.label}."
                "fault" -> throw SearchFault("it had a fault", kind = SearchFaultKind.Fault)
                else -> null
            }
        }
        override suspend fun phone(url: String): Web.Page {
            if (phoneMode == "refuse") throw PageAnswered(403, Web.Page(url, "", "No", emptyList(), false))
            if (phoneMode == "empty") return Web.Page(url, "", "", emptyList(), false)
            return Web.Page(url, "Phone", "Words from phone.", emptyList(), false)
        }
        override suspend fun browser(url: String): BrowserOutcome = browserText?.let { BrowserOutcome.Words(Web.Page(url, "Drawn", it, emptyList(), false)) } ?: BrowserOutcome.Nothing
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = "{}"
        override suspend fun image(url: String): ByteArray? = null
    }

    @Test fun publicRefusalsFollowTheChainWithItsRestsAndOffSwitches() = runBlocking {
        val now = 1_000_000L
        for (c in all.getValue("fallback").jsonArray.map { it.jsonObject }) {
            val off = c.getValue("off").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val rests = c.getValue("rests").jsonObject.mapValues { SearchRest(now + it.value.jsonPrimitive.int, "fault") }
            val free = c.getValue("free").jsonObject.mapValues { it.value.jsonPrimitive.content }
            val s = Settings(searchOff = off, searchRests = rests)
            val calls = mutableListOf<String>(); val saved = mutableListOf<Map<String, SearchRest>>()
            val host = FakeHost(s, now, c.s("name") !in setOf("privateRefusal"), c.getValue("kagi").jsonPrimitive.boolean, c.s("phone"),
                if (c["browser"]?.jsonPrimitive?.boolean == true) "Words drawn by the browser." else null, free, calls, saved)
            val got = runCatching { PageReading.read(c.s("url"), host) }
            val name = c.s("name")
            if (name == "privateRefusal") {
                assertTrue(got.exceptionOrNull() is PageAnswered)
                assertTrue(calls.isEmpty())
            } else if (name == "allFail") {
                assertTrue(got.exceptionOrNull() is PageUnread)
            } else {
                val p = got.getOrThrow()
                assertEquals(name, c.s("readBy"), p.readBy)
                assertEquals(name, c.s("source"), PageReading.sourceLine(p.readBy))
                if (c.s("readBy").isNotEmpty()) assertTrue(name, p.text.isNotBlank())
            }
            assertEquals(name, c.getValue("called").jsonArray.map { it.jsonPrimitive.content }, calls)
            if (name == "restsAndOff") assertTrue("exa came before firecrawl despite the rest", calls == listOf("exa"))
        }
    }

    @Test fun anAddressWithALongTokenStaysOnThePhoneAndPrivateAddressesNeverLeaveIt() {
        assertTrue(PageReading.isPublic("https://example.com/a"))
        assertFalse(PageReading.isPublic("http://192.168.1.20/page"))
        assertFalse(PageReading.isPublic("http://localhost/page"))
        assertFalse(PageReading.isPublic("http://printer.local/page"))
        assertFalse(PageReading.isPublic("https://user:pass@example.com/page"))
        assertTrue(PageReading.hasLongToken("https://example.com/a?token=12345678901234567890123456789012"))
        assertFalse(PageReading.hasLongToken("https://example.com/a?id=7"))
        assertEquals("https://example.com/a", PageReading.withoutQuery("https://example.com/a?token=12345678901234567890123456789012"))
    }

    @Test fun theKagiHookIsClosedUntilItsSignInExists() {
        assertFalse(PageReading.KagiExtract.signedIn(Settings()))
        assertEquals("Read through Kagi · about 0.4 cents", PageReading.sourceLine(PageReading.KagiExtract.LABEL))
    }
}
