package app.caboose.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolNamesTest {
    @Test fun everyBuiltInToolHasAPlainName() {
        val bare = Builtins.all.map { it.label }.filterNot(ToolNames::known)
        assertTrue("no plain name for $bare", bare.isEmpty()); assertTrue(ToolNames.known(MoreTools.LABEL)); assertEquals("", ToolNames.did(MoreTools.LABEL))
    }

    @Test fun aServersToolKeepsItsOwnName() = assertEquals("acme/tool", ToolNames.plain("acme/tool"))

    @Test fun aCallReadsWithoutItsJson() {
        assertEquals("title: Dinner, start: Sat 19 Dec, 19:30", ToolNames.args("""{"title":"Dinner","start":"2026-12-19T19:30"}"""))
        assertEquals("", ToolNames.args("{}")); assertEquals("cut off", ToolNames.args("cut off"))
    }

    @Test fun timesReadLikeTheRestOfTheApp() {
        assertEquals("Sat 19 Dec, 19:30", ToolNames.time("2026-12-19T19:30"))
        assertEquals("tomorrow", ToolNames.time("tomorrow")); assertEquals("", ToolNames.time(null))
        assertEquals("20 minute", ToolNames.duration(1200)); assertEquals("90 second", ToolNames.duration(90)); assertEquals("1 hour", ToolNames.duration(3600))
    }
}
