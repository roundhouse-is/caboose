package app.caboose.share

import app.caboose.agent.UiShow
import app.caboose.agent.AnswerTag
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.data.Message
import app.caboose.docs.DocText
import app.caboose.ui.Attachment
import app.caboose.ui.Quote
import app.caboose.ui.withDocs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatTextTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun m(role: String, text: String, kind: String = "text", ref: String? = null, model: String? = null, steps: String? = null, tiles: String? = null) =
        Message(conversationId = "c", role = role, content = text, createdAt = 0, kind = kind, mediaPath = ref, model = model, toolJson = steps, tiles = tiles)

    @Test fun onlyWhatWasSaidLeavesTheApp() {
        val all = ChatText.of(listOf(
            m("user", "Hi"), m("assistant", "Hello", model = "qwen", steps = "[secret step]"), m("assistant", "", steps = "[only steps]"), m("system", "A card", kind = "ui"),
            m("system", "A fact", kind = "memory"), m("system", "{}", kind = "research"), m("assistant", "It broke", kind = "error"),
        ))
        assertEquals(listOf("Hi", "Hello"), all.map { it.text })
        assertFalse(ChatText.markdown("T", all).contains("step"))
    }
    @Test fun aDocumentGoesAlongByItsNameOnly() {
        val card = app.caboose.documents.DocCard(3, "Packing list", "For Norway").row("c", 0)
        assertEquals(listOf(Said(false, "Here it is.", note = "Document: Packing list")), ChatText.of(listOf(m("assistant", "Here it is."), card)))
    }
    /** Another app cannot draw the card, so its numbers go as a table, under the answer it belongs to. */
    @Test fun aChartLeavesAsItsNumbers() {
        val card = UiShow.Turn().handle("""{"type":"chart","title":"Weight","x":["Jan","Feb"],"y":[82.4,81.9],"unit":"kg"}""", emptyList()).stored!!
        val all = ChatText.of(listOf(m("user", "Plot it"), m("assistant", "Down a little."), m("system", card, kind = "ui")))
        assertEquals(2, all.size); assertTrue(all[1].text, all[1].text.startsWith("Down a little.\n\nWeight\n\n|")); assertEquals(1, all[1].text.lines().count { "Jan" in it && "82" in it })
        assertFalse(ChatText.markdown("T", all).contains("\"type\""))
    }
    @Test fun attachmentsAreCountedAndNeverCopied() {
        val docs = listOf(Attachment.Doc("salary.txt", DocText.ofPages(listOf("SECRET"))))
        val all = ChatText.of(listOf(m("user", "", "image", "/p/a.jpg"), m("user", withDocs("Read it", docs, 0), "image", "/p/b.jpg"), m("user", withDocs("", docs, 0)), m("user", "bye")))
        assertEquals(listOf("Sent with 2 photos and 1 file.", "Sent with 1 file.", ""), all.map { it.note })
        val out = ChatText.markdown("T", all) + ChatText.plain("T", all)
        assertFalse(out.contains("SECRET") || out.contains("salary") || out.contains("/p/"))
    }
    @Test fun aLongFileWithAQuoteLeavesOnlyTheWords() {
        val long = Attachment.Doc("lease.pdf", DocText.ofPages((1..200).map { "SECRET clause $it " + "words ".repeat(300) }))
        val all = ChatText.of(listOf(m("user", withDocs(Quote.join("two months", "Is that right?"), listOf(long), 32_768))))
        assertEquals("T\n\nYou:\n> two months\nIs that right?\nSent with 1 file.\n", ChatText.plain("T", all))
        assertFalse(ChatText.markdown("T", all).let { "SECRET" in it || "attached" in it })
    }
    @Test fun twoAnswersAreNamed() {
        val all = ChatText.of(listOf(m("user", "q"), m("assistant", "a", ref = AnswerTag.by("auto"), model = "qwen"), m("assistant", "b", ref = "think:opus")))
        assertEquals(listOf("You", "Caboose (qwen)", "Another answer (opus)"), all.map(ChatText::who))
    }
    @Test fun aQuoteStaysAQuote() {
        val all = ChatText.of(listOf(m("user", Quote.join("one\ntwo", "why?"))))
        assertEquals("# T\n\n**You**\n\n> one\n> two\n\nwhy?\n", ChatText.markdown("T", all))
        assertEquals("T\n\nYou:\n> one\n> two\nwhy?\n", ChatText.plain("T", all))
    }
    @Test fun finishedPicturesAreNamedByTheirWords() {
        val t = Tiles.encode(listOf(Tile(Tile.READY, "/p/1.png"), Tile(Tile.FAILED), Tile(Tile.READY, "/p/2.png")))
        val all = ChatText.of(listOf(m("assistant", "a red train", "image", tiles = t), m("assistant", "a hat", "image", "/p/3.png"), m("assistant", "none", "image", tiles = Tiles.encode(listOf(Tile(Tile.FAILED))))))
        assertEquals(listOf("2 pictures: a red train", "Picture: a hat"), all.map { it.note }); assertEquals(listOf("/p/1.png", "/p/2.png"), all[0].pictures)
    }

    @Test fun plainTextHasNoMarks() = assertEquals(
        "Plan\n\nBuy milk and x = 1:\n\n• one (https://a.example/x)\n  1. two\n\nhttps://b.example/long\n\nDay | Rain\nMon | 4 mm\n\n  keep(this)\n\n> said",
        ChatText.plain("## Plan\n\nBuy **milk** and `x = 1`:\n\n- [one](https://a.example/x)\n  1. *two*\n\nhttps://b.example/long\n\n| Day | Rain |\n|--|--|\n| Mon | **4** mm |\n\n```\n  keep(this)\n```\n\n> said"))
    @Test fun aLinkWithABoldWordShowsItsAddressOnce() = assertEquals("the big page (https://a.example)", ChatText.plain("[the **big** page](https://a.example)"))
    @Test fun whatAPersonTypedIsNotReadAsMarkdown() = assertEquals("T\n\nYou:\n2 * 3 * 4 and # not a heading\n", ChatText.plain("T", ChatText.of(listOf(m("user", "2 * 3 * 4 and # not a heading")))))
    @Test fun hiddenAddressesAreListedOnce() = assertEquals(listOf("A" to "https://a.example"), ChatText.links(listOf("[A](https://a.example) and https://b.example\n\n| [A](https://a.example) |\n|--|\n| x |\n\n```\n[C](https://c.example)\n```")))
    @Test fun picturesAloneMakeNoListOfAddresses() {
        val p = "![Fern](https://a.example/f.png)"
        assertEquals(emptyList<Pair<String, String>>(), ChatText.links(listOf(p, "Words and https://b.example")))
        assertEquals(listOf("Fern" to "https://a.example/f.png", "B" to "https://b.example"), ChatText.links(listOf(p, "[B](https://b.example)")))
    }

    @Test fun fileNames() {
        assertEquals("Rent rise 12 %", ChatText.fileName("Chat", "# Rent/rise: **12 %**?\n\nText"))
        assertEquals("Reply to the landlord", ChatText.fileName("Reply to the landlord…", "No heading"))
        assertEquals("Caboose answer", ChatText.fileName("New chat", "...")); assertEquals("Caboose answer", ChatText.fileName("../"))
        assertEquals("رسالة", ChatText.fileName("رسالة"))
        assertEquals(60, ChatText.fileName("😀".repeat(90)).let { it.codePointCount(0, it.length) })
    }

    @Test fun columnsFitOrSayThatTheyCannot() {
        assertEquals(listOf(10f, 20f), fitColumns(listOf(10f, 20f), listOf(5f, 5f), 100f))
        val w = fitColumns(listOf(40f, 400f), listOf(30f, 60f), 200f)!!
        assertEquals(200f, w.sum(), 0.01f); assertTrue(w[0] in 30f..40f && w[1] > 150f)
        assertNull(fitColumns(listOf(90f, 90f, 90f), listOf(80f, 80f, 80f), 200f))
    }
    @Test fun oldFilesAreSweptAndNewOnesStay() {
        val dir = tmp.newFolder("share"); val old = dir.resolve("a.pdf").apply { writeText("x"); setLastModified(1_000) }; val new = dir.resolve("b.pdf").apply { writeText("x"); setLastModified(5_000_000) }
        ShareFiles.sweep(tmp.root, 5_000_100)
        assertFalse(old.exists()); assertTrue(new.exists())
    }

    /** Red while the card was lost on its way out: the answer says "Take the umbrella" and nothing of the weather. */
    @Test fun theRowsOfACardGoAlong() {
        val zone = java.time.ZoneId.of("Europe/Zurich"); val at = java.time.LocalDateTime.of(2026, 12, 25, 10, 0).atZone(zone).toInstant()
        val look = app.caboose.cards.CardsAside.Look(locked = true, now = at, zone = zone)
        val card = app.caboose.cards.FactCard(app.caboose.cards.FactCard.DAY, at = at.toEpochMilli(), first = "2026-12-29", last = "2026-12-29", rows = listOf(
            app.caboose.cards.FactRow("Dentist *Marlow*", start = "2026-12-29T09:00", end = "2026-12-29T10:30"), app.caboose.cards.FactRow("Blood test", start = "2026-12-29T15:00", health = true)))
        val sky = app.caboose.weather.WeatherCard(app.caboose.weather.Place("Tarn Island"), "Europe/Zurich", at.toEpochMilli(), app.caboose.weather.Units.entries.first(),
            app.caboose.weather.WeatherCard.Now(7.0, sky = "rain", wind = 3.0), app.caboose.weather.WeatherCard.Day("2026-12-25", 9.0, 4.0, "rain", 80, wind = 3.0), emptyList(), emptyList())
        val steps = app.caboose.data.SavedSteps.encode(listOf(app.caboose.agent.ToolStep("1", "weather", status = "done", weather = sky), app.caboose.agent.ToolStep("1", "calendar.read", status = "done", card = card)))
        val m = m("assistant", "Take the **umbrella**.", steps = steps)
        val text = ChatText.of(listOf(m), look).single().text
        assertTrue(text, text.startsWith("Take the **umbrella**.\n\n- Weather · Tarn Island"))
        assertTrue(text, "- 09:00 to 10:30: Dentist Marlow" in text && "- 15:00: An appointment" in text && "Blood" !in text)
        val plain = ChatText.words(m, look, md = false)
        assertTrue(plain, plain.startsWith("Take the umbrella.\n\nWeather") && "Tue 29 Dec 2026, 2 entries\n- 09:00 to 10:30: Dentist *Marlow*" in plain)
        assertTrue("Blood test" in ChatText.words(m, look.copy(locked = false), md = false))
    }

    @Test fun restoreTempSaidRestoresTextQuoteAndNote() {
        val said = Said(
            you = false,
            text = "Hello [NAME_1]",
            quote = "From [EMAIL_1]",
            note = "Sent to [PHONE_1]",
        )
        val map = mapOf(
            "[NAME_1]" to "Nora Lind",
            "[EMAIL_1]" to "nora.lind@example.test",
            "[PHONE_1]" to "+49 30 555 0194",
        )
        val restored = restoreTempSaid(said) { raw ->
            map.entries.fold(raw) { acc, (k, v) -> acc.replace(k, v) }
        }
        assertEquals("Hello Nora Lind", restored.text)
        assertEquals("From nora.lind@example.test", restored.quote)
        assertEquals("Sent to +49 30 555 0194", restored.note)
    }
}
