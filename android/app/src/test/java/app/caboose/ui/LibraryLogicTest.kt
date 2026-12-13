package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.data.*
import app.caboose.net.RhModel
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
        assertEquals("Web search, Calendar · 3 tools, 2 images", rowSubtitle(steps("Web search", "Calendar", "Web search"), 2))
        assertEquals("Web search · 1 tool", rowSubtitle(steps("Web search"), 0))
        assertEquals("2 images", rowSubtitle(emptyList(), 2))
        assertEquals("1 image", rowSubtitle(emptyList(), 1))
        assertEquals("A, B +1 · 3 tools", rowSubtitle(steps("A", "B", "C"), 0))
        assertEquals("", rowSubtitle(emptyList(), 0))
    }

    @Test fun subtitlesComeFromStoredSteps() {
        val json = """[{"id":"1","name":"Web search"},{"id":"2","name":"Calendar"}]"""
        val m = subtitles(listOf(MsgFacts("a", "text", json), MsgFacts("a", "image", null), MsgFacts("a", "image", null), MsgFacts("b", "text", "not json")))
        assertEquals("Web search, Calendar · 2 tools, 2 images", m["a"])
        assertNull(m["b"])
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

    @Test fun voiceReadyNeedsBothSpeechModels() {
        val both = listOf(m("t", "text"), m("a", "audio"), m("s", "speech"))
        assertEquals("CONNECTED · 3 models · voice ready", connectedLine(both, Caps.of(both, s)))
        val one = listOf(m("t", "text"), m("a", "audio"))
        assertEquals("CONNECTED · 2 models", connectedLine(one, Caps.of(one, s)))
    }

    @Test fun anEmptyListIsNotVoiceReady() { assertEquals("CONNECTED · 0 models", connectedLine(emptyList(), Caps.of(emptyList(), s))) }

    @Test fun hiddenFeaturesGiveTheirReason() {
        val ms = listOf(m("t", "text"))
        val r = capsReport(ms, Caps.of(ms, s))
        assertTrue(r.loaded)
        assertTrue(r.hidden.any { it.startsWith("images") && it.contains("no image model") })
        assertTrue(r.hidden.any { it.startsWith("Live voice") })
        assertTrue(r.offers.contains("chat")); assertFalse(r.offers.contains("images"))
    }

    @Test fun nothingIsHiddenBeforeTheListLoads() {
        val r = capsReport(emptyList(), Caps.of(emptyList(), s))
        assertFalse(r.loaded); assertTrue(r.hidden.isEmpty())
        assertTrue(r.lines().single().contains("Not loaded"))
    }
}
