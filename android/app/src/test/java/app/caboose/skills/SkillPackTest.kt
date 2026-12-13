package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillPackTest {
    private fun md(name: String = "my-skill", desc: String = "Does it. Use when asked.", body: String = "Step 1.\n") = "---\nname: $name\ndescription: $desc\n---\n$body"
    private fun zip(vararg e: Pair<String, String>): ByteArray {
        val o = ByteArrayOutputStream()
        ZipOutputStream(o).use { z -> e.forEach { (p, t) -> z.putNextEntry(ZipEntry(p)); z.write(t.toByteArray()); z.closeEntry() } }
        return o.toByteArray()
    }
    private fun one(vararg e: Pair<String, String>) = SkillPack.fromZip(zip(*e)).also { assertNull(it.rejected) }.skills.single()
    private fun code(s: ImportedSkill) = s.errors.first().code

    @Test fun aGoodSkillImports() {
        val s = one("my-skill/SKILL.md" to md(), "my-skill/references/r.md" to "ref")
        assertNotNull(s.content); assertEquals("my-skill", s.content!!.name); assertEquals(listOf("references/r.md"), s.content!!.files.map { it.path })
    }

    @Test fun zipPathEscapeRejectsTheWholeZip() {
        val r = SkillPack.fromZip(zip("good/SKILL.md" to md("good"), "../evil/SKILL.md" to md("evil")))
        assertEquals("zip.path", r.rejected?.code); assertTrue(r.skills.isEmpty())
    }

    @Test fun otherBadPaths() {
        listOf("/abs/SKILL.md", "a/../../x/SKILL.md", "a\\b/SKILL.md", "C:/x/SKILL.md").forEach { assertEquals(it, "zip.path", SkillPack.fromZip(zip(it to "x")).rejected?.code) }
    }

    @Test fun symlinkEntriesAreRejected() {
        val b = zip("a/SKILL.md" to md("a"), "a/link" to "x")
        // Mark the second central directory entry as a unix symlink: made-by host 3, mode 0120777.
        val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var p = (b.size - 22 downTo 0).first { bb.getInt(it) == 0x06054b50 }.let { bb.getInt(it + 16) }
        p += 46 + bb.getShort(p + 28) + bb.getShort(p + 30) + bb.getShort(p + 32)
        bb.putShort(p + 4, (3 shl 8 or 20).toShort()); bb.putInt(p + 38, (0xA1FF shl 16))
        assertEquals("zip.path", SkillPack.fromZip(b).rejected?.code)
    }

    @Test fun sizeAndCountLimits() {
        assertEquals("zip.size", SkillPack.fromZip(ByteArray(2 * 1024 * 1024 + 1)).rejected?.code)
        val many = (1..201).map { "s/f$it.md" to "x" }.toTypedArray()
        assertEquals("zip.size", SkillPack.fromZip(zip(*many)).rejected?.code)
        assertEquals("zip.bad", SkillPack.fromZip(ByteArray(100)).rejected?.code)
    }

    @Test fun missingSkillMd() = assertEquals("skill.missing", code(one("s/readme.md" to "x")))
    @Test fun skillMdIsCaseExact() = assertEquals("skill.missing", code(one("s/skill.md" to md("s"))))

    @Test fun frontmatterErrors() {
        assertEquals("fm.parse", code(one("a/SKILL.md" to "no front")))
        assertEquals("fm.parse", code(one("a/SKILL.md" to "---\nname: a\ndescription: x\n")))
        assertEquals("fm.name", code(one("weekly_report/SKILL.md" to md("Weekly_Report"))))
        assertEquals("fm.name", code(one("a/SKILL.md" to "---\ndescription: x\n---\n")))
        assertEquals("fm.description", code(one("a/SKILL.md" to "---\nname: a\ndescription:\n---\n")))
        assertEquals("fm.description", code(one("a/SKILL.md" to md("a", desc = "has <tag>"))))
        assertEquals("fm.description", code(one("a/SKILL.md" to md("a", desc = "x".repeat(1025)))))
        assertEquals("fm.allowed", code(one("a/SKILL.md" to "---\nname: a\ndescription: x\nallowed-tools:\n  - one\n  - two\n---\n")))
        assertEquals("fm.allowed", code(one("a/SKILL.md" to "---\nname: a\ndescription: x\nallowed-tools: [one, two]\n---\n")))
    }

    @Test fun folderNameMismatchOffersARename() {
        val s = one("my-skill/SKILL.md" to md("other-skill"))
        assertEquals("fm.name.folder", code(s)); assertEquals("my-skill", s.renameTo)
        assertNull(one("My_Skill/SKILL.md" to md("other-skill")).renameTo)
    }

    @Test fun fileTypeSizeDepthEncoding() {
        val s = one("a/SKILL.md" to md("a"), "a/references/model.bin" to "x", "a/scripts/run.py" to "print(1)", "a/references/ok.md" to "fine",
            "a/references/1/2/3/4/deep.md" to "x")
        assertEquals(listOf("references/ok.md"), s.content!!.files.map { it.path })
        assertEquals(listOf("file.type", "file.type", "file.depth"), s.warnings.map { it.code })
        assertTrue(s.warnings.any { it.message == "Not supported: scripts/run.py" })
        assertEquals("file.size", code(one("a/SKILL.md" to md("a"), "a/references/big.md" to "x".repeat(32 * 1024 + 1))))
        val bad = SkillPack.fromFiles(listOf("a/SKILL.md" to md("a").toByteArray(), "a/references/bin.md" to byteArrayOf(0xC3.toByte(), 0x28))).skills.single()
        assertEquals(listOf("file.encoding"), bad.warnings.map { it.code }); assertTrue(bad.content!!.files.isEmpty())
    }

    @Test fun es5ScriptWarning() {
        val s = one("a/SKILL.md" to md("a"), "a/scripts/a.js" to "const x = () => 1;", "a/scripts/b.js" to "var x = function () { return 1; };")
        assertEquals(listOf("script.es5"), s.warnings.map { it.code }); assertEquals("Will not run here: scripts/a.js", s.warnings.single().message)
        assertEquals(2, s.content!!.files.size)
    }

    @Test fun es5Detector() {
        listOf("var a = 1;", "function f(x) { return x + 1; }", "for (var i in {a:1}) {}").forEach { assertTrue(it, SkillPack.es5(it)) }
        listOf("let a = 1;", "const a = 1;", "var f = x => x;", "var s = `t`;", "for (var a of [1]) {}", "var = ;").forEach { assertFalse(it, SkillPack.es5(it)) }
    }

    @Test fun bodyOverTheLimit() = assertEquals("body.limit", code(one("a/SKILL.md" to md("a", body = "x".repeat(20_001)))))

    @Test fun secretInTheBodyFailsTheSaveCheck() =
        assertEquals("save.check", code(one("a/SKILL.md" to md("a", body = "Authorization: Bearer abcdef0123456789abcdef0123456789"))))

    @Test fun existingNameIsMarked() {
        val r = SkillPack.fromZip(zip("a/SKILL.md" to md("a")), existing = setOf("a"))
        assertTrue(r.skills.single().exists)
    }

    @Test fun oneBadSkillDoesNotStopTheOthers() {
        val r = SkillPack.fromZip(zip("a/SKILL.md" to md("a"), "b/SKILL.md" to "junk", "c/SKILL.md" to md("c")))
        assertEquals(listOf(true, false, true), r.skills.map { it.content != null })
    }

    @Test fun singleSkillMdFile() {
        val s = SkillPack.fromSkillMd(md("solo").toByteArray()).skills.single()
        assertEquals("solo", s.content!!.name)
    }

    @Test fun crlfAndBomAreNormalised() {
        val s = SkillPack.fromSkillMd(("\uFEFF" + md("crlf").replace("\n", "\r\n")).toByteArray()).skills.single()
        assertEquals("crlf", s.content!!.name); assertFalse(s.content!!.body.contains('\r'))
    }

    @Test fun exportThenImportGivesTheSameHash() {
        val x = SkillContent("weekly-report", "Build the report: \"now\". Use when asked.", "1. Do a.\n2. Do b.\n", listOf("web_search"),
            listOf("license" to "MIT", "metadata" to "\n  owner: me"), listOf(SkillFileData("references/rates.md", "REF", "r\n"), SkillFileData("scripts/s.js", "SCRIPT", "var a = 1;")))
        val y = SkillContent("trip-packing", "Pack.", "Body")
        val back = SkillPack.fromZip(SkillPack.toZip(listOf(x, y)))
        assertNull(back.rejected)
        assertEquals(listOf(x.hash(), y.hash()).sorted(), back.skills.map { it.content!!.hash() }.sorted())
        assertEquals(x, back.skills.first { it.content!!.name == x.name }.content)
    }

    @Test fun exportIsDeterministic() {
        val x = SkillContent("a", "d", "b", files = listOf(SkillFileData("references/z.md", "REF", "1"), SkillFileData("references/a.md", "REF", "2")))
        assertArrayEquals(SkillPack.toZip(listOf(x)), SkillPack.toZip(listOf(x)))
    }
}
