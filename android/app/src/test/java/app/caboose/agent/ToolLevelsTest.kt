package app.caboose.agent

import app.caboose.data.Settings
import org.junit.Assert.*
import org.junit.Test

class ToolLevelsTest {
    @Test fun remoteToolsDefaultToAskNeverAuto() {
        assertEquals("ask", ToolLevels.defaultPerm("auto"))
        assertEquals("ask", ToolLevels.defaultPerm("ask"))
        assertEquals("off", ToolLevels.defaultPerm("off"))
        assertEquals("ask", ToolLevels.level(Settings(), "x__t", "auto"))
    }
    @Test fun offHidesWithoutLosingTheLevel() {
        val s = ToolLevels.set(ToolLevels.set(Settings(), "a__t", "auto"), "a__t", "off")
        assertEquals("off", ToolLevels.level(s, "a__t"))
        assertEquals("auto", s.toolPerm["a__t"])
        assertEquals("ask", ToolLevels.level(ToolLevels.set(s, "a__t", "ask"), "a__t"))
    }
    @Test fun allToolsLevelAndUniform() {
        val names = listOf("a__x", "a__y")
        assertEquals("ask", ToolLevels.uniform(Settings(), names))
        val s = ToolLevels.setAll(Settings(), names, "auto")
        assertEquals("auto", ToolLevels.uniform(s, names))
        assertNull(ToolLevels.uniform(ToolLevels.set(s, "a__y", "off"), names))
        assertNull(ToolLevels.uniform(Settings(), emptyList()))
    }
    @Test fun namesAreCappedAndCycleOrderIsAutoAskOff() {
        assertEquals("alphaxiv__get", ToolLevels.toolName("alphaXiv", "get"))
        assertEquals(64, ToolLevels.toolName("s", "t".repeat(100)).length)
        assertEquals(listOf("ask", "off", "auto"), listOf("auto", "ask", "off").map { ToolLevels.next(it) })
    }
    @Test fun settingsToStringHidesTheMemKey() {
        assertFalse(Settings(memKey = "nmem_secret").toString().contains("nmem_secret"))
    }
}
