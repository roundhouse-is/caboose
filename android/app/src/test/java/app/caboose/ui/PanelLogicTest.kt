package app.caboose.ui

import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import app.caboose.data.Memory
import app.caboose.docs.DocText
import app.caboose.data.Message
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PanelLogicTest {
    private fun step(id: String, name: String = "web.search", args: String = "{}", result: String = "", status: String = "done") = ToolStep(id, name, args, status, result)
    private fun msg(id: Long, role: String = "assistant", content: String = "", kind: String = "text", media: String? = null, steps: List<ToolStep> = emptyList()) =
        Message(id, "c", role, content, 0, kind, media, if (steps.isEmpty()) null else Json.encodeToString(steps))

    @Test fun turnsSkipRepliesWithNoToolsAndEndWithTheLiveOne() {
        val t = PanelLogic.turns(listOf(msg(1, steps = listOf(step("a"))), msg(2), msg(3, steps = listOf(step("b")))), listOf(step("c")))
        assertEquals(listOf(1L, 3L, 0L), t.map { it.id })
    }

    @Test fun pickedStepFindsItsTurnAndNothingPickedFollowsTheNewest() {
        val one = step("call_0", args = "{\"q\":1}"); val two = step("call_0", args = "{\"q\":2}")
        val t = PanelLogic.turns(listOf(msg(1, steps = listOf(one)), msg(2, steps = listOf(two))))
        assertEquals(0, PanelLogic.turnOf(t, PanelLogic.key(one)))
        assertEquals(1, PanelLogic.turnOf(t, PanelLogic.key(two)))
        assertEquals(1, PanelLogic.turnOf(t, ""))
        assertEquals(1, PanelLogic.turnOf(t, "gone"))
    }

    @Test fun memoryIsSplitIntoWrittenUsedAndForgotten() {
        val mems = listOf(Memory(1, "Prefers trains", createdAt = 0), Memory(2, "Has a bicycle", createdAt = 0), Memory(3, "Unrelated", createdAt = 0), Memory(4, "Lives north", createdAt = 0))
        val msgs = listOf(msg(1, steps = listOf(step("a", "memory.search", result = "- Prefers trains"))), msg(2, "system", "Has a bicycle", "memory"), msg(3, "system", "Gone fact", "memory"))
        val u = PanelLogic.memoryUse(msgs, emptyList(), mems, "Known about the user:\n- Lives north\n")
        assertEquals(listOf("Has a bicycle" to mems[1], "Gone fact" to null), u.written)
        assertEquals(listOf(1L, 4L), u.used.map { it.id })
    }

    @Test fun aFailedSearchUsedNoMemory() {
        val u = PanelLogic.memoryUse(listOf(msg(1, steps = listOf(step("a", "memory.search", result = "- Prefers trains", status = "failed")))), emptyList(), listOf(Memory(1, "Prefers trains", createdAt = 0)), "")
        assertTrue(u.isEmpty)
    }

    @Test fun aLongMemoryIsMatchedByWhatThePromptKept() {
        val long = "x".repeat(260)
        val u = PanelLogic.memoryUse(emptyList(), emptyList(), listOf(Memory(1, long, createdAt = 0)), "- " + long.take(200))
        assertEquals(1, u.used.size)
    }

    @Test fun attachedTextComesBackAsItWasSent() {
        val docs = listOf(Attachment.Doc("a.md", DocText.ofLines("one <b>\ntwo")), Attachment.Doc("b.txt", DocText.ofLines("three")))
        assertEquals(listOf("a.md" to "[part 1]\none <b>\ntwo", "b.txt" to "[part 1]\nthree"), PanelLogic.docs(withDocs("See these", docs, 131_072)))
        assertEquals("as older versions wrote them", listOf("a.md" to "one\n```\ncode\n```\ntwo", "b.txt" to "three"), PanelLogic.docs("See these\n\n[attached: a.md]\n```\none\n```\ncode\n```\ntwo\n```\n\n[attached: b.txt, cut]\n```\nthree\n```"))
    }

    @Test fun filesAreNewestFirstAndLeaveOutWhatHasNoFile() {
        val f = PanelLogic.files(listOf(msg(1, "user", withDocs("", listOf(Attachment.Doc("n.txt", DocText.ofLines("tea"))), 0)), msg(2, content = "A train", kind = "image", media = "/x/i.png"), msg(3, "user", "say", "audio", "making"), msg(4, "user", "hi", media = "mode:search")))
        assertEquals(listOf("A train", "n.txt"), f.map { it.name })
        assertEquals(listOf("Caboose", "You"), f.map { it.from })
    }

    @Test fun everyFinishedTakeOfAPictureIsAFile() {
        val m = msg(1, content = "A train", kind = "image").copy(tiles = Tiles.encode(listOf(Tile(Tile.READY, "/x/1.png"), Tile(Tile.FAILED), Tile(Tile.READY, "/x/3.png"))))
        assertEquals(setOf("/x/1.png", "/x/3.png"), PanelLogic.files(listOf(m)).map { it.path }.toSet())
    }

    @Test fun panelDocksOnlyWhenTheThreadStaysReadable() {
        assertFalse(PanelRules.docks(Win(411, 914, 1f)))
        assertFalse(PanelRules.docks(Win(719, 900, 1f)))
        assertTrue(PanelRules.docks(Win(720, 900, 1f)))
        assertFalse(PanelRules.docks(Win(935, 900, 1f)))
        assertTrue(PanelRules.docks(Win(936, 900, 1f)))
        assertFalse(PanelRules.docks(Win(1000, 900, 2f)))
    }

    @Test fun panelOpensByItselfOnlyWithSomethingToShowAndRoomToReadIt() {
        val tablet = Win(1000, 750, 1f); val landscapePhone = Win(914, 411, 1f)
        assertTrue(PanelRules.shown(tablet, null, hasMessages = true))
        assertFalse(PanelRules.shown(tablet, null, hasMessages = false))
        assertFalse(PanelRules.shown(tablet, false, hasMessages = true))
        assertFalse(PanelRules.shown(landscapePhone, null, hasMessages = true))
        assertTrue(PanelRules.shown(landscapePhone, true, hasMessages = true))
        assertFalse(PanelRules.shown(Win(411, 914, 1f), true, hasMessages = true))
    }
}
