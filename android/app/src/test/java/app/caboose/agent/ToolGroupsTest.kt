package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.mail.MailTools
import app.caboose.ui.builtinLevel
import org.junit.Assert.*
import org.junit.Test

class ToolGroupsTest {
    private val groups = ToolGroups.of(ToolGroups.builtin, (Builtins.all + app.caboose.computer.ComputerTools.all).filter { it.name != "skill" }).toMap()
    private fun level(s: Settings, l: List<ToolDef>) = ToolLevels.one(l.map { builtinLevel(s, it) })

    @Test fun everyToolIsInOneGroupAndNoNameIsMisspelled() {
        assertEquals((Builtins.all + app.caboose.computer.ComputerTools.all).map { it.name }.filter { it != "skill" }.sorted(), groups.values.flatten().map { it.name }.sorted())
        (ToolGroups.builtin + ToolGroups.mail).flatMap { it.tools }.let { l -> assertEquals(l.size, l.toSet().size); assertEquals(emptySet<String>(), l.toSet() - (Builtins.all + app.caboose.computer.ComputerTools.all + MailTools.all + app.caboose.folders.FolderTool.def).map { it.name }.toSet()) }
        assertEquals(setOf("Draw an image", "Research a question", "Make an audio clip", "Read out a page or file", "Watch a page or topic"), groups.keys - ToolGroups.builtin.map { it.name }.toSet())
    }

    @Test fun whatSendsPaysOrChangesAsksUntilThePersonSaysOtherwise() {
        val s = Settings()
        assertEquals("ask", level(s, groups.getValue("Do things on this phone"))); assertEquals("ask", level(s, groups.getValue("Research a question")))
        assertEquals(listOf("auto", "ask"), ToolGroups.of(ToolGroups.mail, MailTools.all).map { level(s, it.second) })
        // Opening asks by itself for a site that is not on the list, the rest works on the page that is open.
        assertEquals(listOf("Use web pages", "About Caboose"), groups.filter { level(s, it.value) == null }.keys.toList())
    }

    @Test fun choicesThatDifferStayUntilTheGroupIsChanged() {
        val phone = groups.getValue("Do things on this phone"); val names = phone.map { it.name }
        val was = Settings(toolPerm = mapOf("timer_set" to "auto"), toolOn = mapOf("maps_open" to false))
        assertNull(level(was, phone))
        assertEquals(mapOf("auto" to 1, "off" to 1, "ask" to 5), phone.groupingBy { builtinLevel(was, it) }.eachCount())
        val asks = ToolLevels.setAll(was, names, "ask")
        assertEquals("ask", level(asks, phone)); assertEquals("only this group", "auto", level(asks, groups.getValue("About me and past chats")))
        assertEquals("off", level(ToolLevels.setAll(was, names, "off"), phone))
    }

    @Test fun aServerThatIsOffReadsOffWhateverItsToolsHave() {
        val s = Settings(toolPerm = mapOf("a__t" to "auto"))
        assertEquals("off", ToolLevels.uniform(s, listOf("a__t", "a__u"), "off")); assertNull(ToolLevels.uniform(s, listOf("a__t", "a__u")))
    }
}
