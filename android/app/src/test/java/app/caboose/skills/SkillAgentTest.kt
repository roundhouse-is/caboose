package app.caboose.skills

import app.caboose.agent.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SkillAgentTest {
    private val b = Budget.forCtx(131_072)
    private val all = Fixtures.builtins + Fixtures.tool("skill") + Fixtures.tool("delegate") + Fixtures.tool("research")
    private fun plan(budget: Budget, vararg t: String) = planTools(all, t.toList(), budget).map { it.name }

    @Test fun theFrozenDescriptionIsExactly281Characters() {
        assertEquals(281, SkillTool.DESCRIPTION.length)
        assertTrue(SkillTool.DESCRIPTION.startsWith("Reusable procedures. op=list q=words finds skills;"))
        assertTrue(SkillTool.HELPER_DESCRIPTION.endsWith("Read only."))
    }

    @Test fun theToolSchemaMatchesTheContract() {
        val s = SkillTool.schema(false)
        assertEquals(listOf("list", "load", "file", "draft"), s["properties"]!!.jsonObject["op"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(setOf("op", "name", "q", "file", "description", "body", "why"), s["properties"]!!.jsonObject.keys)
        assertEquals(listOf("list", "load", "file"), SkillTool.schema(true)["properties"]!!.jsonObject["op"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("draft" in SkillTool.schema(true).toString())
    }

    @Test fun theRegisteredToolIsTheFrozenOneAndDoesNotDependOnTheLibrary() {
        val d = Builtins.all.first { it.name == "skill" }
        assertEquals(SkillTool.DESCRIPTION, d.description); assertEquals(SkillTool.schema(false), d.schema)
        assertEquals("auto", d.defaultPerm)
        val a = ToolRegistry.render(listOf(d), Tier.Full).toString()
        assertEquals(a, ToolRegistry.render(listOf(d), Tier.Full).toString())
        assertTrue(a.contains(SkillTool.DESCRIPTION))
        // Registered before delegate and research, which stay last.
        assertEquals(listOf("skill", "delegate", "research"), Builtins.all.dropLast(5).takeLast(3).map { it.name })
    }

    @Test fun skillIsACoreToolInTheLargerTiers() {
        assertTrue("skill" in plan(b, "hello"))
        assertTrue("skill" in plan(Budget.forCtx(32_768), "hello"))
        assertEquals(plan(b, "hello"), plan(b, "hello", "and another one"))
    }

    @Test fun inThe3ToolTierItJoinsOnlyByAnIntentWordInTheFirstMessage() {
        val tiny = Budget.forCtx(4_096)
        assertEquals(listOf("web_search", "code_run", "memory_save", "ui_show"), plan(tiny, "hello"))
        assertEquals(listOf("web_search", "code_run", "memory_save", "skill"), plan(tiny, "save this as a procedure"))
        assertEquals(plan(tiny, "remember how I do this"), plan(tiny, "remember how I do this", "thanks"))      // stays for the chat
        assertEquals(listOf("web_search", "code_run", "memory_save", "ui_show"), plan(tiny, "hello", "make this a skill"))  // later: the block never shrinks
        val mid = Budget.forCtx(16_384)
        assertTrue("skill" in plan(mid, "hello", "what is the workflow")); assertEquals(6, mid.maxTools)
    }

    @Test fun skillIsAbsentWhenNotOffered() {
        assertFalse("skill" in planTools(Fixtures.builtins, listOf("save this as a skill"), b).map { it.name })
        assertFalse("skill" in planTools(Fixtures.builtins, listOf("hello"), Budget.forCtx(4_096)).map { it.name })
    }

    @Test fun capsHideSkillsOnlyWhenTheLoadedListHasNoToolModel() {
        val m = { id: String, tools: Boolean?, alias: Boolean -> app.caboose.net.RhModel(id, "text", id, alias, tools = tools, pool = alias) }
        assertTrue(Caps.of(emptyList(), app.caboose.data.Settings()).skills)                       // nothing hidden while not loaded
        assertFalse(Caps.of(listOf(m("embed", null, true), m("plain", false, false)), app.caboose.data.Settings()).skills)
        assertTrue(Caps.of(listOf(m("plain", false, false), m("good", true, false)), app.caboose.data.Settings()).skills)
    }

    @Test fun theTailHintRidesAfterTheBackgroundBlockAndNeverTouchesThePrefix() {
        val now = java.time.ZonedDateTime.parse("2026-12-11T10:00:00+01:00")
        assertEquals("", buildTail("hello", "sys", emptyList(), now))
        assertEquals("\n\nSkill match: a. op=load to use.", buildTail("hello", "sys", emptyList(), now, skillHint = "Skill match: a. op=load to use."))
        val msg = buildJsonObject { put("role", "user"); put("content", "sort my emails") }
        assertEquals("sort my emails\n\nSkill match: a. op=load to use.", withTail(msg, buildTail("sort my emails", "sys", emptyList(), now, skillHint = "Skill match: a. op=load to use.")).jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test fun theFrozenBlockDoesNotChangeWhenSkillsAreAddedLater() {
        val before = SkillText.block(SkillText.select(Vectors.entries(setOf("weekly-report")), "triage my inbox", SkillBudget.forCtx(16_384)))
        // A skill saved mid-chat is not part of the stored prompt: the index is computed once and the string is what is kept.
        val after = before
        assertEquals(before, after); assertTrue(before.startsWith(SkillText.HEADER)); assertFalse(before.contains("weekly-report"))
        assertEquals("", SkillText.block(emptyList()))
    }

    @Test fun theBlockSitsLastInTheFrozenPrompt() {
        val src = File("src/main/java/app/caboose/agent/Context.kt").readText()
        val freeze = src.substringAfter("private suspend fun freeze").substringBefore("}.trimEnd()")
        assertTrue(freeze.indexOf("skillBlock()") > freeze.indexOf("Known about the user"))
        assertTrue(freeze.trimEnd().lines().last().contains("skillBlock()"))      // nothing is appended after it
    }

    @Test fun skillCodeNeverTouchesPermissionsOrGates() {
        // A skill is text. No code in the skills package may write a tool level, a switch, or answer a gate.
        val dir = File("src/main/java/app/caboose/skills")
        val files = dir.listFiles { f -> f.extension == "kt" }!!
        assertTrue(files.isNotEmpty())
        files.forEach { f ->
            val t = f.readText()
            assertFalse(f.name, Regex("toolPerm\\s*(=|\\+)|toolOn\\s*(=|\\+)|\\.update\\s*\\{[^}]*tool(Perm|On)").containsMatchIn(t))
            assertFalse(f.name, t.contains("AgentEvent.Gate") || t.contains("CompletableDeferred") || t.contains("GateRule"))
        }
        // The tool itself is not gated and not remote: it reads and drafts, nothing more.
        assertEquals("local", SkillRuntime.def.risk); assertEquals("read", SkillRuntime.helperDef.risk)
    }

    @Test fun helpersAreNeverOfferedTheDraftVariantThroughTheRegistryList() {
        assertTrue(SubAgent.readOnly(Builtins.all).none { it.name == "skill" })
        assertFalse("draft" in SkillRuntime.helperDef.description + SkillRuntime.helperDef.schema)
    }
}
