package app.caboose.agent

import app.caboose.mail.MailTools
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The measured tool room numbers of the current tool set (invented data only), kept so the docs stay checkable. */
class ToolRoomMeasureTest {
    private val all = Builtins.all + MailTools.all + MemTools.defs()

    @Test fun theToolRoomAt4k128kAndUp() {
        val small = Budget.forCtx(4_096)
        val s4 = ToolShape.of(all, small)
        assertEquals(2, s4.tools.size)
        assertEquals(149, s4.base)
        assertEquals(107, s4.more)
        assertEquals(512, small.toolTokens)
        assertEquals(85, ToolRoom.margin(all, small))
        val save4 = all.first { it.name == MemTools.SAVE }
        assertEquals(66, toolCost(save4, small.tier))
        assertTrue(planTools(all, small, setOf(MemTools.SAVE), 85).any { it.name == MemTools.SAVE })
        assertFalse(planTools(all, small, setOf(MemTools.SAVE), 250).any { it.name == MemTools.SAVE })

        for (ctx in listOf(131_072, 200_000, 1_000_000)) {
            val b = Budget.forCtx(ctx)
            val shape = ToolShape.of(all, b)
            assertEquals("$ctx base tools", 45, shape.tools.size)
            assertEquals("$ctx base cost", 9_353, shape.base)
            assertEquals("$ctx more cost", 121, shape.more)
            assertEquals("$ctx margin", 592, ToolRoom.margin(all, b))
            assertEquals("$ctx room", if (ctx == 131_072) 16_384 else 24_000, b.toolTokens)
            assertTrue("$ctx save in base", MemTools.SAVE in shape.tools.map { it.name })
            assertEquals("$ctx remaining offered", 6, shape.listed.size)
        }
    }

    /** With all tools of the phone on, a window of 64k had no way to ask for more, and neither the folders nor a service came in. */
    @Test fun theFoldersAndServicesComeBeforeThePhoneToolsInASmallWindow() {
        val folder = app.caboose.folders.FolderTool.def
        val server = (1..5).map { i -> ToolDef("home__t$i", "Home/t$i", "Does job $i for the person. ".repeat(8), buildJsonObject { put("type", "object") }, "remote", "ask", "Home") { _, _ -> "" } }
        val every = all.filter { it.name != folder.name } + folder + server
        for (ctx in listOf(61_440, 65_536, 100_000)) {
            val b = Budget.forCtx(ctx); val shape = ToolShape.of(every, b); val there = (shape.tools + shape.listed).map { it.name }
            assertTrue("$ctx", b.allBuiltIn); assertNotNull("$ctx", shape.spec)
            assertTrue("$ctx: $there", there.containsAll(server.map { it.name } + folder.name))
            assertTrue("$ctx: nothing is lost", there.containsAll(every.map { it.name }))
            assertTrue("$ctx", shape.tools.map { it.name }.containsAll(listOf("web_search", "memory_save", "skill")))
            val plan = planTools(every, b, setOf(folder.name, "home__t3"), 0).map { it.name }
            assertTrue("$ctx: $plan", folder.name in plan && "home__t3" in plan)
            assertEquals("the same start each time", shape.tools.map { it.name }, ToolShape.of(every, b).tools.map { it.name })
        }
    }

    @Test fun servicesOfOneOrTwoToolsJoinTheBaseAndThreeDoNot() {
        for (n in 1..3) {
            val server = (1..n).map { i -> ToolDef("home__t$i", "Home/t$i", "Does job $i for the person. ".repeat(8), buildJsonObject { put("type", "object") }, "remote", "ask", "Home") { _, _ -> "" } }
            val b = Budget.forCtx(131_072)
            val shape = ToolShape.of(Builtins.all + server, b)
            val cost = estTokens(ToolRegistry.render(server, b.tier).toString())
            if (n <= 2) {
                assertTrue("$n joins: $shape", n == 1 && cost == 88 && shape.tools.size == 44 || n == 2 && cost == 176 && shape.tools.size == 45)
                assertNull("$n all offered are in base", shape.spec)
            } else {
                assertEquals(43, shape.tools.size)
                assertEquals(9_195, shape.base)
                assertNotNull(shape.spec)
            }
        }
    }
}
