package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.one
import app.caboose.net.Json
import app.caboose.net.RhModel
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SearchCheckTest {
    @After fun down() { Catalog.models = emptyList() }
    private var n = 0L
    private fun ask(mode: String?) = Message(id = ++n, conversationId = "c", role = "user", content = "q", createdAt = 0, mediaPath = mode?.let { Modes.ref(it) })
    private fun answer(vararg s: ToolStep) = Message(id = ++n, conversationId = "c", role = "assistant", content = "a", createdAt = 0, toolJson = if (s.isEmpty()) null else Json.encodeToString(s.toList()))

    @Test fun anAnswerWithNoSearchBehindItIsFound() = assertEquals(setOf(2L), SearchCheck.missed(listOf(ask("search"), answer())))
    @Test fun aFinishedSearchCountsAndAFailedOneDoesNot() {
        assertEquals(emptySet<Long>(), SearchCheck.missed(listOf(ask("search"), answer(ToolStep("1", "web.search", status = "done")))))
        assertEquals(setOf(4L), SearchCheck.missed(listOf(ask("search"), answer(ToolStep("1", "web.search", status = "failed")))))
        assertEquals(setOf(6L), SearchCheck.missed(listOf(ask("search"), answer(ToolStep("1", "memory.search", status = "done")))))
        assertEquals(emptySet<Long>(), SearchCheck.missed(listOf(ask("search"), answer(ToolStep("1", "kagi/search_web", status = "done")))))
    }
    @Test fun theFirstMessageIsTheQueryAndAWrittenOneIsTidied() = kotlinx.coroutines.runBlocking {
        val none = app.caboose.net.Rh(app.caboose.data.ModelServer("x", "http://127.0.0.1:1"))
        assertEquals("who won", SearchCheck.query(none, app.caboose.data.Settings(), listOf(" who won "), "c"))
        assertEquals("no answer leaves the user's words", "and before?", SearchCheck.query(none, app.caboose.data.Settings(), listOf("who won", "and before?"), "c"))
        assertEquals("Tour de France 2024 winner", SearchCheck.tidy("\n- \"Tour de France 2024 winner\"\nThat should do.")); assertEquals("", SearchCheck.tidy(" \n"))
    }

    @Test fun aNamedPlaceIsKeptAndHereIsNone() {
        assertEquals("Ostrelde, Nordmark", SearchCheck.placeOf("Ostrelde, Nordmark."))
        assertEquals("", SearchCheck.placeOf("here")); assertEquals("", SearchCheck.placeOf("Here.")); assertEquals("", SearchCheck.placeOf(""))
    }

    @Test fun onlyAnswersToASearchMessageAreJudged() =
        assertEquals(setOf(4L), SearchCheck.missed(listOf(ask(null), answer(), ask("search"), answer(), ask("phone"), answer())))

    @Test fun photosThatGoToAnotherModelAreNamed() {
        val s = one(chatModel = "auto")
        Catalog.models = listOf(RhModel("plain", "text", "plain", false, vision = false), RhModel("vision", "text", "vision", true, vision = true, pool = true), RhModel("auto", "text", "auto", true, pool = true))
        assertNull(Router.photos(s))
        assertEquals("Photos go to vision, because plain cannot read images.", Router.photos(one(chatModel = "plain")))
    }
}
