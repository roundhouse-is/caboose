package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.Service
import org.junit.Assert.*
import org.junit.Test

class MediaToolsTest {
    private val draw = Builtins.all.first { it.name == "image_generate" }
    private val home = Settings().at("http://192.168.1.20:8080")
    private val paid = Settings().at(Service.OpenRouter.api)

    @Test fun aPictureThatCanCostMoneyAsksFirstAndSaysSo() {
        assertEquals("ask", ToolLevels.of(paid, draw)); assertTrue(PictureCost.line(paid)!!.startsWith("OpenRouter can charge"))
    }
    @Test fun anyOtherDrawsWithoutAQuestion() { assertEquals("auto", ToolLevels.of(home, draw)); assertNull(PictureCost.line(home)) }
    @Test fun whatThePersonSetCounts() {
        assertEquals("auto", ToolLevels.of(paid.copy(toolPerm = mapOf(draw.name to "auto")), draw))
        assertEquals("off", ToolLevels.of(home.copy(toolPerm = mapOf(draw.name to "off")), draw))
    }
    @Test fun nothingElseAsksBecauseOfIt() = Builtins.all.filter { it != draw }.forEach { assertEquals(it.defaultPerm, ToolLevels.of(paid, it)) }

    @Test fun aClipIsOfferedOnlyWithAModelForSpeech() {
        assertTrue(Caps(tts = true).offers(ClipTool.NAME)); assertFalse("the voice of the phone makes no clips", Caps(clips = false).offers(ClipTool.NAME))
        assertFalse(Caps(image = false).offers("image_generate")); assertFalse(Caps(research = false).offers("research")); assertTrue(Caps(image = false, tts = false).offers("web_search"))
    }
    @Test fun theNewToolStandsAfterTheOlderOnes() { val n = Builtins.all.map { it.name }; assertTrue(n.indexOf(ClipTool.NAME) > n.indexOf("research")) }

    @Test fun onlyAChatThatStaysShowsAPlan() {
        assertTrue(Research.plans(Action.Main, false)); assertFalse(Research.plans(Action.Main, true))
        listOf(Action.Live, Action.Scheduled, Action.Second).forEach { assertFalse(Research.plans(it, false)) }
    }
    @Test fun severalPicturesAreOneMessage() {
        val tiles = Tiles.encode(listOf(Tile(Tile.READY, "/a.png"), Tile(Tile.FAILED, why = "No")))
        val m = MadeRows.row(AgentEvent.Image("", "a fox", "m", "{}", tiles), "c", 1)!!
        assertNull(m.mediaPath); assertEquals(listOf("/a.png"), Tiles.paths(m.tiles)); assertEquals("image", m.kind)
        assertEquals("1 of 2 images are done and shown to the user.", ImageTool.said(Made(), 1, 2))
    }
    @Test fun aClipIsTheAnswersOwnMessageAndIsNotReplayed() {
        val m = MadeRows.row(AgentEvent.Clip("/c.wav", "Hello"), "c", 1)!!
        assertEquals("assistant", m.role); assertEquals("audio", m.kind); assertFalse(replayable(m))
    }
}
