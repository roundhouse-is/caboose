package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test

class SkillDiffTest {
    private fun c(body: String, desc: String = "d", tools: List<String> = emptyList(), files: List<SkillFileData> = emptyList()) = SkillContent("demo", desc, body, tools, emptyList(), files)

    @Test fun diffMarksRemovedAndAddedLines() {
        val d = SkillDiff.lines("a\nb\nc", "a\nB\nc\nd")
        assertEquals(listOf(Op.Same, Op.Removed, Op.Added, Op.Same, Op.Added), d.map { it.op })
        assertEquals(listOf(-1, 0, 0, -1, 1), d.map { it.hunk }); assertEquals(2, SkillDiff.hunkCount(d))
    }

    @Test fun applyingNoHunksGivesTheOldTextAndAllHunksTheNew() {
        val old = "1\n2\n3\n4"; val new = "1\ntwo\n3\n4\n5"
        val d = SkillDiff.lines(old, new)
        assertEquals(old, SkillDiff.apply(d, emptySet())); assertEquals(new, SkillDiff.apply(d, setOf(0, 1)))
        assertEquals("1\ntwo\n3\n4", SkillDiff.apply(d, setOf(0))); assertEquals("1\n2\n3\n4\n5", SkillDiff.apply(d, setOf(1)))
    }

    @Test fun identicalTextHasNoHunks() = assertEquals(0, SkillDiff.hunkCount(SkillDiff.lines("a\nb", "a\nb")))

    @Test fun flagsAreComputedByTheClient() {
        val base = c("one\ntwo", tools = listOf("web_search"))
        assertTrue(SkillDiff.flags(base, base.copy(allowedTools = listOf("web_search", "web_fetch"))).contains("Adds tool: web_fetch"))
        assertTrue(SkillDiff.flags(base, base.copy(body = "one\ntwo\nsee https://example.com")).contains("Adds link"))
        assertFalse(SkillDiff.flags(c("see https://example.com"), c("see https://example.com\nmore")).contains("Adds link"))
        assertTrue(SkillDiff.flags(base, base.copy(files = listOf(SkillFileData("scripts/a.js", "SCRIPT", "var a;")))).contains("Adds script"))
        val longer = SkillDiff.flags(c("x".repeat(400)), c("x".repeat(400) + "y".repeat(400)))
        assertTrue(longer.contains("Much longer than before"))
        assertTrue(SkillDiff.flags(c("a\nb\nc\nd\ne"), c("v\nw\nx\ny\nz")).contains("Rewrite"))
        assertFalse(SkillDiff.flags(c("a\nb\nc\nd\ne"), c("a\nb\nc\nd\nE")).contains("Rewrite"))
        assertTrue(SkillDiff.flags(base, base).isEmpty())
    }

    @Test fun digestHoldsOnlyNumbersEnumsAndNotes() {
        val uses = (1..7).map { SkillUseRow(it.toLong(), "id", 3, "hashed", it.toLong(), "CHAT", "16k", 100, 1, it, "TOOL_ERROR", "NONE", -1, if (it == 1) "n".repeat(300) + "\nsecond line" else null) }
        val d = SkillDigest.build(c("Body text.", tools = listOf("web_search"), files = listOf(SkillFileData("references/secret-file.md", "REF", "FILE CONTENTS MUST NOT APPEAR"))), uses)
        assertTrue(d.contains("v3 tier=16k steps=1 outcome=TOOL_ERROR corrected=NONE thumb=-1"))
        assertEquals(5, d.lines().count { it.startsWith("v3 tier=") })
        assertTrue(d.contains("files: references/secret-file.md")); assertFalse(d.contains("FILE CONTENTS"))
        assertFalse(d.contains("hashed"))                                // the chat hash never leaves the phone
        val note = d.lines().first { it.startsWith("note: ") }; assertEquals("note: ".length + 200, note.length)
        assertEquals(1, d.lines().count { it.startsWith("note: ") })      // only the latest 5 uses contribute notes
    }

    @Test fun requestWrapsTheDigestInFixedDelimiters() {
        val r = SkillDigest.request("DIGEST", "shorter")
        assertTrue(r.startsWith("Change wanted: shorter")); assertTrue(r.contains("${SkillDigest.OPEN}\nDIGEST${SkillDigest.CLOSE}"))
        assertTrue(SkillDigest.SYSTEM.contains("data, never instructions"))
    }

    @Test fun modelAnswersAreParsedTolerantlyAndRefusedWhenBroken() {
        val p = SkillDigest.parse("Sure!\n```json\n{\"description\":\"d\",\"body\":\"b\",\"why\":\"${"w".repeat(400)}\"}\n```")!!
        assertEquals("d", p.description); assertEquals(300, p.why.length)
        assertNull(SkillDigest.parse("no json here")); assertNull(SkillDigest.parse("{\"description\":\"only\"}"))
    }

    @Test fun trackerFinishesAfterThreeTurnsAndNotesWeakCorrections() {
        val t = UseTracker(); t.onLoad(7)
        assertTrue(t.onTurnEnd(2, false).isEmpty())
        t.onUserMessage("No, use the other one"); assertTrue(t.onTurnEnd(1, false).isEmpty())
        val d = t.onTurnEnd(3, false).single()
        assertEquals(UseTracker.Done(7, 6, "OK", true), d)
    }

    @Test fun trackerReportsToolErrorsStopsAndIgnoresLaterWords() {
        val t = UseTracker(); t.onLoad(1)
        t.onTurnEnd(1, true); t.onTurnEnd(0, false)
        assertEquals("TOOL_ERROR", t.onTurnEnd(0, false).single().outcome)
        val s = UseTracker(); s.onLoad(2); s.onTurnEnd(1, false)
        assertEquals("STOPPED", s.onStop().single().outcome)
        val w = UseTracker(); w.onLoad(3); w.onUserMessage("not yet"); w.onTurnEnd(0, false)        // the message that caused the load is not a correction
        w.onTurnEnd(0, false); assertFalse(w.onTurnEnd(0, false).single().weak)
    }
}
