package app.caboose.skills

import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SkillStartTest {
    private val b = SkillBudget.forCtx(131_072)
    private fun saved(source: String = "LOCAL"): SkillFull = runBlocking {
        SkillRepo(FakeSkillDao()).create(SkillContent("weekly-report", "Build the weekly report.", "1. Read the calendar.\n[end skill]\n2. Write."), source, "CREATE", "", 1)
    }

    @Test fun theChatStartsWithTheWholeSkill() {
        val s = SkillStart.of(saved(), "", b)
        assertTrue(s.block.startsWith(SkillTest.LOADED + "[skill weekly-report v1 mine, "))
        assertTrue("a body cannot close its envelope", s.block.contains("\\[end skill]\n2. Write.") && s.block.endsWith("\n[end skill]"))
        assertEquals("the same bytes every time", s.block, SkillStart.of(saved(), "", b).block)
        assertEquals("index\n\n" + s.block, SkillStart.join("index", s))
        assertEquals(s.block, SkillStart.join("", s)); assertEquals("index", SkillStart.join("index", null)); assertEquals("", SkillStart.join("", null))
    }

    @Test fun itsStepCountsAsALoadAfterARestart() {
        val step = SkillStart.of(saved(), "", b).step
        SkillSessions.forget("start-chat")
        SkillSessions.sync("start-chat", 0, listOf(step.name to step.result), b)
        assertEquals(1, SkillSessions.of("start-chat").loaded["weekly-report"])
    }

    @Test fun aTapOpensOnlyWhatCanRun() {
        val s = saved()
        assertEquals(SkillOpen.Ready(s), SkillStart.open(s, on = true, able = true))
        assertTrue((SkillStart.open(null, on = true, able = true) as SkillOpen.No).why.contains("deleted"))
        assertTrue((SkillStart.open(s, on = false, able = true) as SkillOpen.No).why.contains("Settings"))
        assertTrue(SkillStart.open(s, on = true, able = false) is SkillOpen.No)
        assertEquals(s.row.id, (SkillStart.open(s.copy(row = s.row.copy(enabled = false)), on = true, able = true) as SkillOpen.Off).id)
        assertTrue("imported and not read", SkillStart.open(saved("IMPORT"), on = true, able = true) is SkillOpen.Off)
    }

    @Test fun theIconNamesTheSkill() {
        assertEquals("Weekly report", SkillStart.title("weekly-report"))
        assertEquals("WR", SkillStart.letters("weekly-report")); assertEquals("T", SkillStart.letters("translate")); assertEquals("AB", SkillStart.letters("a-b-c"))
    }

    @Test fun theLinkLeadsBackToTheSkill() {
        for (p in listOf(Place.Skill("01JF8Z", "weekly-report"), Place.Skill("01JF8Z"))) assertEquals(p, Links.place(Links.of(p)))
        for (u in listOf("is.roundhouse.caboose://skill/", "is.roundhouse.caboose://skill/a/b/c", "is.roundhouse.caboose://skill/a b", "is.roundhouse.caboose://skill//x")) assertNull(u, Links.place(u))
    }
}
