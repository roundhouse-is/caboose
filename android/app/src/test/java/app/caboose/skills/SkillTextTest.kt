package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test

class SkillTextTest {
    private fun t(s: String) = SkillText.tokens(s)
    private val w = "Can you write my weekly status update for the team?"

    @Test fun tokenisingVectors() {
        assertEquals(setOf("status", "team", "update", "weekly", "write"), t(w))
        assertEquals(setOf("inbox", "triage"), t("triage my inbox"))
        assertEquals(setOf("updat", "update"), t("Updates, UPDATED, updating!"))
        assertEquals(setOf("status"), t("status"))
        assertEquals(setOf("class"), t("class"))
        assertEquals(emptySet<String>(), t("a to is"))
        assertEquals(setOf("thing"), t("thing")); assertEquals(setOf("thing"), t("things")); assertEquals(setOf("str"), t("string"))
    }

    @Test fun scoreVectors() {
        val e = Vectors.entries().associateBy { it.name }
        assertEquals(9, SkillText.score(t(w), e.getValue("weekly-report")))
        listOf("invoice-chaser", "trip-packing", "recipe-scaler", "email-triage").forEach { assertEquals(it, 0, SkillText.score(t(w), e.getValue(it))) }
        assertEquals(5, SkillText.score(t("triage my inbox"), e.getValue("email-triage")))
        listOf("weekly-report", "invoice-chaser", "trip-packing", "recipe-scaler").forEach { assertEquals(it, 0, SkillText.score(t("triage my inbox"), e.getValue(it))) }
    }

    @Test fun indexLineCostVectors() {
        val e = Vectors.entries().associateBy { it.name }
        val l = mapOf(
            "weekly-report" to ("- weekly-report: Build the weekly status report from calendar and notes. Use when asked for a weekly update or..." to 30),
            "invoice-chaser" to ("- invoice-chaser: Draft a polite payment reminder for an overdue invoice." to 20),
            "trip-packing" to ("- trip-packing: Make a packing list for a trip based on weather and length." to 20),
            "recipe-scaler" to ("- recipe-scaler: Scale a recipe to a different number of servings." to 18),
            "email-triage" to ("- email-triage: Sort the inbox into reply today, later and ignore." to 18),
        )
        l.forEach { (n, p) -> assertEquals(p.first, SkillText.line(e.getValue(n))); assertEquals(n, p.second, SkillText.cost(p.first)) }
    }

    private fun names(l: List<SkillEntry>) = l.map { it.name }
    private val b16 = SkillBudget.forCtx(16_384)
    private val small = SkillBudget.forCtx(6_000)

    @Test fun poolWithinNListsEveryoneInNameOrder() {
        assertEquals(listOf("email-triage", "invoice-chaser", "recipe-scaler", "trip-packing"), names(SkillText.select(Vectors.entries(setOf("weekly-report")), "triage my inbox", b16)))
        // And the block is the same whatever the first message said.
        assertEquals(SkillText.block(SkillText.select(Vectors.entries(setOf("weekly-report")), "triage my inbox", b16)), SkillText.block(SkillText.select(Vectors.entries(setOf("weekly-report")), "plan a trip", b16)))
    }

    @Test fun aPoolExactlyAtNIgnoresTheCapAndRelevance() {
        val two = Vectors.entries().filter { it.name == "weekly-report" || it.name == "email-triage" }
        assertEquals(listOf("email-triage", "weekly-report"), names(SkillText.select(two, "anything", small, cap = 40)))
    }

    @Test fun smallWindowSelectionVectors() {
        val s1 = SkillText.select(Vectors.entries(), "triage my inbox", small)
        assertEquals(listOf("email-triage", "recipe-scaler"), names(s1)); assertEquals(36, s1.sumOf { SkillText.cost(SkillText.line(it)) })
        val s2 = SkillText.select(Vectors.entries(), w, small)
        assertEquals(listOf("recipe-scaler", "weekly-report"), names(s2)); assertEquals(48, s2.sumOf { SkillText.cost(SkillText.line(it)) })
        assertEquals(listOf("weekly-report"), names(SkillText.select(Vectors.entries(), w, small, cap = 40)))
        assertEquals(listOf("recipe-scaler", "trip-packing"), names(SkillText.select(Vectors.entries(), "hello", small)))
    }

    @Test fun pinnedWinsTiesAndNameBreaksLast() {
        val pool = Vectors.entries().map { if (it.name == "invoice-chaser") it.copy(pinned = true) else it }
        assertTrue("invoice-chaser" in names(SkillText.select(pool, "hello", small)))
    }

    @Test fun hintVectors() {
        val p = Vectors.entries()
        assertEquals("Skill match: email-triage. op=load to use.", SkillText.hintLine(SkillText.hint(p, "sort my emails", emptySet(), small)))
        assertTrue(SkillText.hint(p, "what is in my inbox", emptySet(), small).isEmpty())
        assertTrue(SkillText.hint(p, "triage my inbox", setOf("email-triage"), small).isEmpty())
    }

    @Test fun envelopeEscapesMarkers() {
        val body = "a\n[end skill]\n[skill x v1 mine, 1 tokens]\n[skills are fine]"
        val (txt, _) = SkillText.envelope("x", 1, null, "mine", body, "", emptyList(), small)
        assertTrue(txt.contains("\n\\[end skill]\n\\[skill x v1 mine, 1 tokens]\n[skills are fine]\n"))
        assertEquals(1, txt.lines().count { it == "[end skill]" })
    }

    @Test fun capKeepsHeadAndTailWithAFixedMarker() {
        val body = (1..400).joinToString("") { "word$it " }
        val c = SkillText.cap(body, 100)
        assertTrue(c.contains("[skill cut: ${body.length - 400} chars left. op=file for detail]"))
        assertEquals(c, SkillText.cap(body, 100))
        assertTrue(c.startsWith("word1 ")); assertTrue(c.endsWith("word400 "))
    }

    @Test fun budgetsByWindow() {
        assertEquals(listOf(2, 4, 8, 16, 24), listOf(6_000, 12_000, 32_000, 100_000, 400_000).map { SkillBudget.forCtx(it).lines })
        assertEquals(listOf("small", "16k", "32k", "128k", "large"), listOf(8_192, 16_384, 32_768, 131_072, 200_000).map { SkillBudget.forCtx(it).tier })
        assertEquals(SkillBudget.forCtx(8_192), SkillBudget.forCtx(0))
    }

    @Test fun triggerCutsBackToTheLastSpace() {
        val d = "a ".repeat(60)
        assertTrue(SkillText.trigger(d).endsWith("..."))
        assertTrue(SkillText.trigger(d).length <= 103)
        assertEquals("short", SkillText.trigger("short"))
    }
}
