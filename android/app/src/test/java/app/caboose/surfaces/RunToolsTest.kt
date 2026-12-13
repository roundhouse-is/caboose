package app.caboose.surfaces

import app.caboose.agent.Budget
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.MoreTools
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolKit
import app.caboose.agent.ToolRegistry
import app.caboose.agent.planTools
import org.junit.Assert.*
import org.junit.Test

class RunToolsTest {
    private val all = Builtins.all
    private fun tool(n: String) = all.first { it.name == n }
    private fun planned(only: Set<String>?, ctx: Int = 131_072) = planTools(RunTools.hold(all, only), Budget.forCtx(ctx), only.orEmpty()).map { it.name }

    @Test fun aRunGetsOnlyTheToolsItsDraftShowed() {
        assertTrue("alarm_set" in planned(null))
        assertEquals(listOf("web_search"), planned(setOf("web_search")))
        assertEquals(emptyList<String>(), planned(emptySet()))
    }

    @Test fun nothingCanAddAToolTheDraftDidNotShow() {
        for (ctx in listOf(8_192, 131_072)) {
            val b = Budget.forCtx(ctx)
            val kit = ToolKit(RunTools.hold(all, setOf("web_search", "calendar_add")), b, setOf("web_search", "calendar_add")) { ToolRegistry.render(it, b.tier) }
            kit.next(); assertFalse("alarm_set" in kit.spec.toString()); assertFalse(kit.takes("alarm_set"))
            kit.answer(MoreTools.NAME, """{"names":["alarm_set","Phone"]}"""); kit.next()
            assertEquals(setOf("web_search", "calendar_add"), kit.defs.map { it.name }.toSet())
        }
    }

    @Test fun aRunGetsEveryToolItsDraftShowedOnASmallWindowToo() { assertTrue("calendar_add" in planned(setOf("calendar_add", "web_search"), 8_192)) }

    @Test fun theListBelongsToOnePrompt() {
        val raw = RunTools.write("Brief me", setOf("web_search"))
        assertEquals(setOf("web_search"), RunTools.read(raw, "Brief me")); assertNull(RunTools.read(raw, "Delete my mail")); assertNull(RunTools.read("junk", "Brief me"))
        assertEquals(emptySet<String>(), RunTools.read(RunTools.write("p", emptySet()), "p"))
    }

    @Test fun aRunFromBeforeKeepsTheWebOfItsHelpers() {
        // As the version before wrote it: helpers had the web whatever the list said.
        fun old(vararg n: String) = RunTools.read("""{"prompt":${"p".hashCode()},"tools":[${n.joinToString { "\"$it\"" }}]}""", "p")
        assertEquals(setOf("delegate", "web_search", "web_fetch"), old("delegate"))
        assertEquals("a run without helpers stays as it is", setOf("web_search"), old("web_search"))
        assertEquals("what the person took out since then stays out", setOf("delegate"), RunTools.read(RunTools.write("p", setOf("delegate")), "p"))
    }

    private val level: (ToolDef) -> String = { it.defaultPerm }
    private fun access(vararg n: String, auto: Boolean = false, lv: (ToolDef) -> String = level) = RunTools.access(n.map(::tool), lv, auto)

    @Test fun theTextSaysWhatWillHappen() {
        assertEquals("Read only. No sending.", access()); assertEquals("Read only. No sending.", access("web_search", auto = true))
        assertEquals("Reads, and saves to this phone.", access("web_search", "memory_save"))
        assertTrue(access("alarm_set").endsWith("Each action asks first in a notification."))
        assertTrue(access("alarm_set", auto = true).endsWith("Auto mode is on, so nothing asks first."))
        assertTrue(access("alarm_set", lv = { "auto" }).endsWith("Runs without asking: Set an alarm."))
        // image.generate asks nothing by default, so "each action asks first" was never true for it.
        assertTrue(access("alarm_set", "image_generate").endsWith("Runs without asking: Draw an image. Everything else asks first in a notification."))
        assertTrue(RunTools.access(null, level, false).startsWith("Any tool"))
    }

    @Test fun aRunIsOfferedNothingItCannotHave() {
        val n = RunTools.available(all, Caps(), { if (it.name == "web_search") "off" else "ask" }).map { it.name }
        assertFalse("web_search" in n); assertFalse("ui_show" in n); assertTrue("alarm_set" in n)
        assertFalse("image_generate" in RunTools.available(all, Caps(image = false), level).map { it.name })
    }

    @Test fun aDraftThatSearchesMayAlsoReadThePagesItFinds() {
        val all = setOf("web_search", "web_fetch", "alarm_set")
        assertEquals(setOf("web_search", "web_fetch"), RunTools.drafted(listOf("web_search", "made_up"), all))
        assertEquals("nothing else is added", setOf("alarm_set"), RunTools.drafted(listOf("alarm_set"), all))
        assertEquals("helpers alone could look nothing up", setOf("delegate", "web_search", "web_fetch"), RunTools.drafted(listOf("delegate"), all + "delegate"))
        assertEquals("and never a tool that is off", setOf("web_search"), RunTools.drafted(listOf("web_search"), all - "web_fetch"))
    }
}
