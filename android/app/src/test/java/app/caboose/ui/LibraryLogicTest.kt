package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.data.*
import app.caboose.net.RhModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class LibraryLogicTest {
    private fun conv(id: String, title: String, updated: Long = 1, pinned: Boolean = false) = Conversation(id, title, 1, updated, pinned)
    private fun mem(id: Long, text: String, pinned: Boolean = false, at: Long = 1) = Memory(id, text, "learned", pinned, at)
    private fun item(k: String, name: String, caption: String = "", at: Long = 1, mime: String = "image/*") = MediaItem(k, "/x/$name", name, mime, 10, at, caption)

    @Test fun titleMatchBeatsMessageMatch() {
        val chats = listOf(conv("a", "Weekly review", 5), conv("b", "Trip to Vienna", 1), conv("c", "Notes", 9))
        val r = search("vienna", chats, setOf("c"), emptyList(), emptyList())
        assertEquals(listOf("b", "c"), r.chats.map { it.id })
    }

    @Test fun startOfTitleBeatsMiddleAndNewerBreaksATie() {
        val chats = listOf(conv("mid", "A trip plan", 9), conv("start", "Plan a trip", 1), conv("start2", "Plan b", 5))
        assertEquals(listOf("start2", "start", "mid"), search("plan", chats, emptySet(), emptyList(), emptyList()).chats.map { it.id })
    }

    @Test fun pinnedGetsALiftAmongEqualMatches() {
        val chats = listOf(conv("a", "Plan x", 9), conv("b", "Plan y", 1, pinned = true))
        assertEquals("b", search("plan", chats, emptySet(), emptyList(), emptyList()).chats.first().id)
    }

    @Test fun oneFieldSearchesAllThreeGroups() {
        val r = search("poster", listOf(conv("a", "Poster for the open day")), emptySet(), listOf(mem(1, "Likes a poster in blue"), mem(2, "Allergic")), listOf(item("m1", "img_1.png", "poster draft"), item("m2", "other.png")))
        assertEquals(1, r.chats.size); assertEquals(listOf(1L), r.memories.map { it.id }); assertEquals(listOf("m1"), r.media.map { it.key })
        assertFalse(r.isEmpty)
    }

    @Test fun nothingMatchingIsEmpty() { assertTrue(search("zzz", listOf(conv("a", "x")), emptySet(), listOf(mem(1, "y")), listOf(item("m", "n"))).isEmpty) }

    @Test fun oneLetterDoesNotFilter() { assertEquals(2, search("a", listOf(conv("a", "x"), conv("b", "y")), emptySet(), emptyList(), emptyList()).chats.size) }

    private fun hit(o: kotlinx.serialization.json.JsonObject, fields: String) = FoundHit(
        id = o.getValue("id").jsonPrimitive.content,
        name = o.getValue("name").jsonPrimitive.content,
        line = o["line"]?.jsonPrimitive?.content.orEmpty(),
        folder = o["folder"]?.jsonPrimitive?.content.orEmpty(),
        at = o["at"]?.jsonPrimitive?.int?.toLong() ?: 0L,
        locked = o["locked"]?.jsonPrimitive?.boolean ?: false,
        closed = o["closed"]?.jsonPrimitive?.boolean ?: false,
    )

    @Test fun noRecordBelowTheFloorIsSeen() {
        assertFalse(isUnseenAnswer(12, null, floor = 20))
        assertFalse(isUnseenAnswer(20, null, floor = 20))
    }

    @Test fun anAnswerAfterTheFloorIsNew() {
        assertTrue(isUnseenAnswer(21, null, floor = 20))
        assertTrue(isUnseenAnswer(21, 20, floor = 20))
        assertFalse(isUnseenAnswer(19, null, floor = 20))
    }

    @Test fun searchGroupsFollowTheSharedCases() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/search-groups.json")!!.readText()).jsonObject
        for (el in doc.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val h = c.getValue("hits").jsonObject
            fun hits(name: String) = h[name]?.jsonArray.orEmpty().map { hit(it.jsonObject, name) }
            val groups = Found.groups(c.getValue("query").jsonPrimitive.content, FoundHits(
                folders = hits("folders"), people = hits("people"), chats = hits("chats"), files = hits("files"), memory = hits("memory"), similar = hits("similar")))
            val want = c.getValue("expect").jsonObject.getValue("groups").jsonArray
            assertEquals("$id: keys", want.map { it.jsonObject.getValue("key").jsonPrimitive.content }, groups.map { it.key })
            for ((i, g) in want.withIndex()) {
                val e = g.jsonObject
                assertEquals("$id: title $i", e.getValue("title").jsonPrimitive.content, groups[i].title)
                assertEquals("$id: count $i", e.getValue("count").jsonPrimitive.int, groups[i].count)
                assertEquals("$id: rows $i", e.getValue("rows").jsonArray.map { it.jsonPrimitive.content }, groups[i].rows.map { it.id })
            }
        }
    }

    @Test fun likeCharactersAreLiteral() { assertEquals("100\\% a\\_b \\\\", likeEscape("100% a_b \\")) }

    @Test fun groupsByWhenAndPinnedFirst() {
        val now = 1_700_000_000_000L
        assertEquals("Pinned", historyGroup(now - 99 * 86_400_000L, true, now))
        assertEquals("Today", historyGroup(now - 1000, false, now))
        assertEquals("This week", historyGroup(now - 3 * 86_400_000L, false, now))
        assertEquals("Earlier", historyGroup(now - 30 * 86_400_000L, false, now))
    }

    private fun steps(vararg names: String) = names.mapIndexed { i, n -> app.caboose.agent.ToolStep("$i", n) }

    @Test fun subtitleNamesToolsAndCounts() {
        assertEquals("Search the web, Set an alarm, 2 images", rowSubtitle(steps("web.search", "alarm_set", "web.search"), 2))
        assertEquals("Used the browser", rowSubtitle(steps("browser.open", "browser.click", "ui.show"), 0))
        assertEquals("2 images", rowSubtitle(emptyList(), 2))
        assertEquals("1 image", rowSubtitle(emptyList(), 1))
        assertEquals("Used Notes, Run code, 1 more", rowSubtitle(steps("Notes/search_pages", "Notes/create_page", "code.run", "screen"), 0))
        assertEquals("", rowSubtitle(emptyList(), 0))
    }

    @Test fun subtitlesComeFromStoredSteps() {
        val json = """[{"id":"1","name":"Web search"},{"id":"2","name":"Calendar"}]"""
        val m = subtitles(listOf(MsgFacts("a", "text", json), MsgFacts("a", "image", null), MsgFacts("a", "image", null), MsgFacts("b", "text", "not json")))
        assertEquals("Web search, Calendar, 2 images", m["a"])
        assertNull(m["b"])
    }

    @Test fun answerLineTakesTheFirstLineAndMatchingLineFindsTheWord() {
        assertEquals("Steam engines turn heat into motion.", answerLine("\n\n**Steam engines** turn heat into motion.\n\nMore detail."))
        assertEquals("", answerLine("  \n "))
        assertEquals("Steam engines turn heat into motion.", matchingLine("Intro.\nSteam engines turn heat into motion.\nEnd.", "engines"))
        assertEquals("Second line has turbine", matchingLine("First line.\nSecond line has turbine", "turbine"))
        assertNull(matchingLine("No match here", "engines"))
        assertEquals(listOf(6..12), matchRanges("Steam engines turn heat", "engines"))
        assertEquals(listOf(0..12), matchRanges("Steam engines", "steam engines"))
        assertEquals(listOf(0..4, 6..12), matchRanges("Steam engines", "steam engines turn"))
    }

    @Test fun filesTabHoldsImagesAndOtherFilesNewestFirst() {
        val imgs = listOf(Message(1, "c", "assistant", "a cat", 5, "image", "/m/img_1.png"), Message(2, "c", "user", "no media", 6, "image", null))
        val files = listOf(StoredFile(1, "/m/report.pdf", "report.pdf", "application/pdf", 2048, "saved", 9))
        val items = mediaItems(imgs, files)
        assertEquals(listOf("f1", "m1"), items.map { it.key })
        assertTrue(items[1].isImage); assertFalse(items[0].isImage)
    }
}

class CapsReportTest {
    private fun m(id: String, mod: String) = RhModel(id, mod, id, false)
    private val s = Settings()

    @Test fun hiddenFeaturesGiveTheirReason() {
        val ms = listOf(m("t", "text"))
        val r = capsReport(ms, Caps.of(ms, s))
        assertTrue(r.loaded)
        assertTrue(r.hidden.any { it.startsWith("making images") && it.contains("no model for it") })
        assertTrue(r.hidden.any { it.startsWith("Live voice") })
        assertTrue(r.offers.contains("chat")); assertFalse(r.offers.contains("making images"))
    }

    @Test fun nothingIsHiddenBeforeTheListLoads() {
        val r = capsReport(emptyList(), Caps.of(emptyList(), s))
        assertFalse(r.loaded); assertTrue(r.hidden.isEmpty())
        assertTrue(r.lines().single().contains("not answered yet"))
    }

    @Test fun fromLineDropsAChatTitleThatRepeatsTheNameOrTheLine() {
        assertEquals("Mon", libraryFrom("Plan the garden", "Garden plan", "Plan the garden for spring", "Mon"))
        assertEquals("Mon", libraryFrom("garden plan", "Garden plan", "", "Mon"))
        assertEquals("Spring jobs, Mon", libraryFrom("Spring jobs", "Garden plan", "Beds and seeds", "Mon"))
        assertEquals("Mon", libraryFrom("", "Garden plan", "", "Mon"))
    }

    @Test fun theSoundOfLiveAnswersIsHiddenFromFiles() {
        fun clip(id: Long, text: String, made: String? = null) = Message(id, "c", "assistant", text, id, "audio", "/a/clip_$id.m4a", made = made)
        val keys = mediaItems(listOf(clip(1, LIVE_SOUND), clip(2, "Spring jobs", made = "{}"), clip(3, LIVE_SOUND, made = "{}")), emptyList()).map { it.key }
        assertEquals(setOf("m2", "m3"), keys.toSet())
    }
}
