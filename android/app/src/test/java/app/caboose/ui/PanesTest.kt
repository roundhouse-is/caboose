package app.caboose.ui

import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.ClipTool
import app.caboose.agent.SavedList
import app.caboose.agent.ToolGroups
import app.caboose.data.Automation
import app.caboose.data.McpServer
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.RhModel
import app.caboose.speech.EarCan
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class PanesTest {
    private val friday = ZonedDateTime.parse("2026-12-11T12:00:00Z")
    private fun run(kind: String, enabled: Boolean = true, onceAt: Long = 0) = Automation(1, "n", "p", kind, 7, 30, onceAt, enabled)

    @Test fun nextFiveRunsSkipTheWeekendAndNeverRepeat() {
        val r = nextRuns(run("weekdays"), friday)
        assertEquals(listOf(14, 15, 16, 17, 18), r.map { it.dayOfMonth })
    }

    @Test fun aOneOffHasOneRunAndAPausedRunHasNone() {
        assertEquals(1, nextRuns(run("once", onceAt = friday.plusDays(1).toInstant().toEpochMilli()), friday).size)
        assertTrue(nextRuns(run("daily", enabled = false), friday).isEmpty())
    }

    @Test fun auditFollowsTheUsersChoiceAndTheServerSwitch() {
        val search = Builtins.all.first { it.name == "web_search" }; val timer = Builtins.all.first { it.name == "timer_set" }
        val on = McpServer(1, "Notes", "u"); val off = McpServer(2, "Old", "u", enabled = false)
        val s = Settings(toolOn = mapOf("web_search" to false), toolPerm = mapOf("notes__read" to "auto"))
        val a = permissionAudit(s, listOf(search, timer), listOf(on to listOf("read", "write"), off to listOf("read")))
        assertEquals(listOf("Notes/read"), a["auto"])
        assertEquals(listOf(timer.label, "Notes/write"), a["ask"])
        assertEquals(listOf(search.label, "Old/read"), a["off"])
    }

    @Test fun settingsListKeepsScreenOrderWhateverOrderSectionsArrive() {
        assertEquals(listOf("Connections", "Models", "Look", "Something new", "About"), SettingsIndex.order(listOf("About", "Something new", "Look", "Models", "Connections", "Look")))
    }

    @Test fun settingsListDropsMovedMemAndWebSearchSections() {
        assertEquals(listOf("Models", "Web search", "Nowledge Mem", "About"), SettingsIndex.order(listOf("About", "Web search", "Models", "Nowledge Mem")))
    }

    @Test fun splitSettingsSkipsPointerSectionWhenPickingDefault() {
        val ix = SettingsIndex("")
        ix.found += listOf("Connections", "Models", "Look")
        ix.info["Connections"] = SectionInfo("All on · in Tools", green = true, open = {})
        ix.beside = true
        assertEquals("Models", ix.shown)
    }

    @Test fun aSectionTheServerTookAwayFallsBackToTheFirst() {
        val ix = SettingsIndex("Messages"); ix.found += listOf("Look", "Models")
        assertEquals("Models", ix.shown)
        ix.found += "Messages"
        assertEquals("Messages", ix.shown)
    }

    @Test fun aPhoneShowsTheListUntilASectionIsPicked() {
        val ix = SettingsIndex(""); ix.found += listOf("Look", "Models"); ix.beside = false
        assertEquals("", ix.shown)
        ix.selected = "Look"; assertEquals("Look", ix.shown)
        // A section this server does not offer leads back to the list, not to another section.
        ix.selected = "Messages"; assertEquals("", ix.shown)
    }

    @Test fun everySectionHasAGroupAndAnUnknownOneIsStillListed() {
        assertEquals("On this phone", SettingsIndex.group("Calls")); assertEquals("App", SettingsIndex.group("Something new"))
        assertEquals("App", SettingsIndex.group("Suggestions"))
        assertEquals(listOf("Suggestions", "Look", "Backup", "About"), SettingsIndex.order(listOf("About", "Backup", "Look", "Suggestions")))
    }

    @Test fun toolsScreenHidesImageAndClipWithoutBackingModels() {
        val textOnly = mapOf(ModelServer.FIRST to SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true))))
        val caps = Caps.of(one(), textOnly, phone = false, ear = EarCan.No)
        val shown = visibleBuiltins(caps)
        assertFalse("image_generate must be hidden without image model", shown.any { it.name == "image_generate" })
        assertFalse("clip_make must be hidden without speech model", shown.any { it.name == ClipTool.NAME })
        val groups = ToolGroups.of(ToolGroups.builtin, shown).map { it.first }
        assertFalse("Draw an image group must be hidden", "Draw an image" in groups)
        assertFalse("Make an audio clip group must be hidden", "Make an audio clip" in groups)
        val audit = permissionAudit(Settings(), shown, emptyList()).values.flatten()
        assertFalse("image.generate must be absent from audit", "image.generate" in audit)
        assertFalse("clip.make must be absent from audit", ClipTool.LABEL in audit)
    }

    @Test fun toolsScreenHidesNothingBeforeModelListLoads() {
        val caps = Caps.of(emptyList(), Settings())
        val shown = visibleBuiltins(caps)
        assertTrue(shown.any { it.name == "image_generate" })
        assertTrue(shown.any { it.name == ClipTool.NAME })
    }

    @Test fun toolsScreenShowsImageAndClipWhenModelsExist() {
        val full = mapOf(
            ModelServer.FIRST to SavedList(
                listOf(
                    RhModel("auto", "text", "auto", alias = true, tools = true),
                    RhModel("img", "image_generation", "img", alias = false),
                    RhModel("tts", "speech", "tts", alias = false),
                ),
            ),
        )
        val caps = Caps.of(one(), full, phone = false, ear = EarCan.No)
        val shown = visibleBuiltins(caps)
        assertTrue(shown.any { it.name == "image_generate" })
        assertTrue(shown.any { it.name == ClipTool.NAME })
    }
}
