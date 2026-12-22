package app.caboose.agent

import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.net.RhException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class PagePicturesTest {
    private val old = PageReading.host
    @Before fun save() { PageReading.forgetPictures() }
    @After fun restore() { PageReading.host = old; PageReading.forgetPictures() }

    private fun page(pictures: Int, html: String = ""): Web.Page {
        val body = (1..pictures).joinToString("\n\n") { i ->
            if (i == 1) "![Solar over time](https://example.com/$i.png)" else "![Chart $i](https://example.com/$i.png)"
        }
        return Web.Page("https://example.com/a", "Solar", "Words before.\n\n$body\n\nWords after.", emptyList(), false,
            pictures = listOf(app.caboose.agent.HtmlText.convert("<figure><img src=\"https://example.com/1.png\"><figcaption>Solar over time</figcaption></figure>", "https://example.com/a").pictures.first()) +
                (2..pictures).map { HtmlText.Picture("https://example.com/$it.png", "Chart $it", "", false) })
    }

    private class Host(
        override val settings: Settings,
        override val caps: Caps,
        val page: Web.Page,
        val looks: MutableList<String> = CopyOnWriteArrayList(),
        val active: AtomicInteger = AtomicInteger(0),
        val maxActive: AtomicInteger = AtomicInteger(0),
        val answer: (String) -> String = { """{"kind":"chart","say":"A chart shows Nano ahead of four others.","detail":"Bars compare Nano and four others."}""" },
        val refuseOne: Boolean = false,
    ) : PageReading.Host {
        override fun looker() = "looker"
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String {
            val n = active.incrementAndGet(); maxActive.updateAndGet { maxOf(it, n) }
            try {
                delay(15)
                looks += user
                if (refuseOne && "Chart 2" in user) throw RhException("The model does not support images", 400)
                return answer(user)
            } finally { active.decrementAndGet() }
        }
        override suspend fun image(url: String): ByteArray = byteArrayOf(1, 2, 3)
        override suspend fun prepareImage(bytes: ByteArray): ByteArray? = bytes
        override suspend fun phone(url: String): Web.Page = page
        override suspend fun browser(url: String): BrowserOutcome = BrowserOutcome.Nothing
    }

    private fun read(p: Web.Page, host: Host): String = runBlocking {
        PageReading.host = host
        WebPages.read(buildJsonObject { put("url", "https://example.com/a") }, 8_000, null)
    }

    @Test fun sixAtMostThreeAtOnceAndMoreIsOffered() {
        val h = Host(Settings(), Caps(vision = true, visionKnown = true), page(8))
        val out = read(page(8), h)
        assertEquals(6, h.looks.size)
        assertTrue("at most three at once: ${h.maxActive.get()}", h.maxActive.get() <= 3)
        assertTrue(out, "[Picture 1, a chart, described by your server: Bars compare Nano and four others. Caption on the page: Solar over time. Address: https://example.com/1.png]" in out)
        assertTrue(out, "Ask to see more of the pictures" in out)
        assertEquals(1, PageReading.picture("https://example.com/1.png")?.let { 1 } ?: 0)
    }

    @Test fun noVisionModelUsesCaptionsOnceAndMakesNoLook() {
        val p = Web.Page("https://example.com/a", "Solar", "Words.\n\n![Solar by year](https://example.com/a.png)\n\n![Other](https://example.com/b.png)\n\n![Third](https://example.com/c.png)", emptyList(), false,
            pictures = listOf(HtmlText.Picture("https://example.com/a.png", "Solar by year", "", false), HtmlText.Picture("https://example.com/b.png", "Other", "", false), HtmlText.Picture("https://example.com/c.png", "Third", "", false)))
        val h = Host(Settings(), Caps(vision = false, visionKnown = true), p)
        val out = read(p, h)
        assertTrue("no look made", h.looks.isEmpty())
        assertTrue(out, "This page has 3 pictures. No model on this server looks at pictures, so only their captions are given." in out)
        assertTrue(out, "Solar by year" in out)
    }

    @Test fun anUnknownListTriesTheLookAnyway() {
        val h = Host(Settings(), Caps(vision = true, visionKnown = false), page(1))
        val out = read(page(1), h)
        assertEquals(1, h.looks.size)
        assertTrue(out, "described by your server" in out)
    }

    @Test fun aRefusedPictureKeepsItsCaptionAndTheOthersGoOn() {
        val h = Host(Settings(), Caps(vision = true, visionKnown = true), page(3), refuseOne = true)
        val out = read(page(3), h)
        assertEquals(3, h.looks.size)
        assertTrue(out, "Chart 2" in out)
        assertTrue(out, "Bars compare Nano" in out)
    }

    @Test fun aSkipSaysNothing() {
        val h = Host(Settings(), Caps(vision = true, visionKnown = true), page(1), answer = { """{"kind":"skip"}""" })
        val out = read(page(1), h)
        assertFalse(out, "Solar over time" in out && "[Picture" in out)
        assertFalse("picture line", "[Picture 1" in out)
        assertEquals(1, h.looks.size)
    }

    @Test fun aReadOutUsesTheLookWhenReadyElseTheCaption() = runBlocking {
        val p = page(1)
        val h = Host(Settings(), Caps(vision = true, visionKnown = true), p)
        PageReading.host = h
        val words = ReadOut.words(p)
        // Wait for the look to finish, then the chunk at the picture speaks its sentence once.
        words.gates.forEach { it.look.await() }
        assertEquals(1, h.looks.size)
        val chunks = ReadOut.chunks(words)
        val said = chunks.map { it() }.filter { it.isNotBlank() }.joinToString("\n")
        assertTrue(said, "A chart shows Nano ahead of four others." in said)
        assertEquals("1 picture described by your server", words.cardLine)

        val no = Host(Settings(), Caps(vision = false, visionKnown = true), p)
        PageReading.host = no
        val w = ReadOut.words(p)
        val s = ReadOut.chunks(w).map { it() }.filter { it.isNotBlank() }.joinToString("\n")
        assertTrue(s, "A picture, with the caption: Solar over time." in s)
        assertTrue(w.cardLine, "1 picture not described: your server has no model that looks at pictures" == w.cardLine)
        assertTrue(no.looks.isEmpty())
    }
}
