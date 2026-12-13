package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.MsgFacts
import app.caboose.data.mediaItems
import app.caboose.data.subtitles
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class TilesTest {
    private val mixed = listOf(Tile(Tile.READY, "/1.png"), Tile(), Tile(Tile.FAILED, why = "Rate limit"), Tile(Tile.READY, "/4.png"))
    private fun msg(t: List<Tile>, prompt: String = "a red train") = Message(id = 7, conversationId = "c", role = "assistant", content = prompt, createdAt = 5, kind = "image", tiles = Tiles.encode(t))

    @Test fun aRequestIsOneToFour() { assertEquals(1, Tiles.start(0).size); assertEquals(4, Tiles.start(9).size) }
    @Test fun tilesSurviveStorage() { assertEquals(mixed, Tiles.decode(Tiles.encode(mixed))); assertTrue(Tiles.decode("junk").isEmpty()); assertTrue(Tiles.decode(null).isEmpty()) }
    @Test fun onlyFinishedTakesHaveAPath() = assertEquals(listOf("/1.png", "/4.png"), Tiles.paths(Tiles.encode(mixed)))
    @Test fun aTakeCutOffByARestartReadsAsFailedAndTheRestStay() {
        val s = Tiles.settle(mixed)
        assertEquals(listOf(Tile.READY, Tile.FAILED, Tile.FAILED, Tile.READY), s.map { it.state })
        assertEquals("Stopped.", s[1].why); assertEquals("Rate limit", s[2].why)
    }
    @Test fun theWholeRequestFailsOnlyWhenEveryTakeDid() {
        assertNull(Tiles.failure(mixed)); assertNull(Tiles.failure(emptyList()))
        assertEquals("Rate limit", Tiles.failure(List(2) { Tile(Tile.FAILED, why = "Rate limit") }))
    }
    @Test fun tryAgainDrawsTheSameNumber() {
        assertEquals(3, Tiles.countOf(Tiles.ref(3))); assertNull(Tiles.countOf("mode:search")); assertNull(Tiles.countOf(null))
        assertNull(Modes.of(Tiles.ref(3)))
    }
    @Test fun copyFollowsTheDesign() {
        assertEquals("MAKING 2 OF 4", Tiles.label(1, 4))
        assertEquals("3 images", Tiles.spoken(3)); assertEquals("1 image", Tiles.spoken(1))
    }

    @Test fun theModelSeesTheSameBytesBeforeAndAfterATakeArrives() {
        val a = replayMessages(listOf(msg(Tiles.start(4))), true) { null }
        val b = replayMessages(listOf(msg(mixed)), true) { null }
        assertEquals(a, b)
        assertTrue("a red train" in a.first().toString())
    }

    private fun model(id: String) = app.caboose.net.RhModel(id, "image_generation", id, false)
    @Test fun drawingAgainKeepsThePromptTheModelAndTheNumber() {
        val one = Message(conversationId = "c", role = "assistant", content = "a red train", createdAt = 0, kind = "image", mediaPath = "/1.png", model = "flux")
        assertEquals(Redraw("a red train", "flux", 1), Tiles.again(one, listOf(model("flux"), model("image")), "image"))
        assertEquals(Redraw("a red train", "flux", 4), Tiles.again(msg(mixed).copy(model = "flux"), emptyList(), "image"))
        assertEquals("image", Tiles.again(one, listOf(model("image")), "image")!!.model)
    }
    @Test fun onlyADrawnImageCanBeDrawnAgain() {
        assertNull(Tiles.again(Message(conversationId = "c", role = "user", content = "what is this", createdAt = 0, kind = "image", mediaPath = "/up.jpg"), emptyList(), "image"))
        assertNull(Tiles.again(Message(conversationId = "c", role = "assistant", content = "hello", createdAt = 0), emptyList(), "image"))
    }

    @Test fun everyFinishedTakeIsInFiles() {
        val items = mediaItems(listOf(msg(mixed)), emptyList())
        assertEquals(listOf("/1.png", "/4.png"), items.map { it.path }); assertEquals(2, items.map { it.key }.toSet().size)
    }
    @Test fun historyCountsTakesNotMessages() =
        assertEquals("3 images", subtitles(listOf(MsgFacts("c", "image", null, Tiles.encode(mixed)), MsgFacts("c", "image", null)))["c"])

    @Test fun aDamagedListIsNotTakenForAnEmptyOne() {
        assertTrue(Tiles.readable(null))
        assertTrue(Tiles.readable(Tiles.encode(Tiles.start(2))))
        assertTrue(Tiles.readable("""[{"state":"ready","path":"/a.png","later":1}]"""))
        assertFalse(Tiles.readable("""[{"state":"ready","path":"/a.p"""))
    }
}
