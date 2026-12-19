package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test

class SkillSpecTest {
    private fun c(body: String = "Do it.", desc: String = "Does a thing. Use when asked.", name: String = "demo", tools: List<String> = emptyList(), files: List<SkillFileData> = emptyList()) =
        SkillContent(name, desc, body, tools, emptyList(), files)

    private fun errs(x: SkillContent) = SkillRules.check(x).first.map { it.code }
    private fun warns(x: SkillContent, st: (String) -> ToolState = { ToolState.Ok }) = SkillRules.check(x, st).second.map { it.code }

    @Test fun nameRules() {
        listOf("a", "weekly-report", "a1-b2").forEach { assertTrue(it, SkillRules.nameOk(it)) }
        listOf("", "Weekly", "a--b", "-a", "a-", "a_b", "a b", "x".repeat(65)).forEach { assertFalse(it, SkillRules.nameOk(it)) }
    }

    @Test fun descriptionRules() {
        assertTrue(SkillRules.descOk("x")); assertFalse(SkillRules.descOk("")); assertFalse(SkillRules.descOk("a <b>")); assertFalse(SkillRules.descOk("x".repeat(1025)))
        assertTrue(SkillRules.descOk("x".repeat(1024)))
    }

    @Test fun secretsAreErrors() {
        listOf(
            "Authorization: Bearer abcdef0123456789abcdef0123456789",
            "key " + "sk" + "-abcdefghijklmnop12345678",
            "token " + "ghp" + "_abcdefghijklmnopqrstuv1234",
            "-----BEGIN " + "RSA PRIVATE KEY-----",
            "secret = " + "a1b2c3d4e5f6".repeat(4),
            listOf("AKI", "A").joinToString("") + "BCDEFGHIJKLMNOPQ",
        ).forEach { assertTrue(it, "save.secret" in errs(c(body = it))) }
        assertEquals("Looks like a secret. Remove it.", SkillRules.check(c(body = "Bearer abcdef0123456789abcdef0123456789")).first.first { it.code == "save.secret" }.message)
    }

    @Test fun ordinaryTextIsNotASecret() {
        listOf("Use a bearer token from the user.", "The key is to keep it short.", "Write a short summary of the secret garden.", "keyboard-navigation-and-accessibility-notes").forEach { assertFalse(it, "save.secret" in errs(c(body = it))) }
    }

    @Test fun controlAndBidiAreErrorsZeroWidthIsAWarning() {
        assertTrue("save.control" in errs(c(body = "a\u0001b")))
        assertTrue("save.control" in errs(c(body = "a\u202Eb")))
        assertFalse("save.control" in errs(c(body = "tab\tand\nnewline")))
        assertTrue("save.hidden" in warns(c(body = "a\u200Bb")))
        assertEquals("ab", SkillRules.sanitize(c(body = "a\u200Bb")).body)
    }

    @Test fun linksPersonalDetailsAndUnknownToolsAreWarnings() {
        val w = warns(c(body = "see https://example.com/x and mail me at a@b.example, call +49 170 1234567", tools = listOf("ghost")), { ToolState.Missing })
        assertTrue("save.link" in w); assertTrue("save.personal" in w); assertTrue("save.tool" in w)
        assertEquals("Links: example.com. Check before saving.", SkillRules.check(c(body = "https://example.com/x")).second.first { it.code == "save.link" }.message)
        assertTrue(warns(c(body = "clean")).isEmpty())
    }

    @Test fun limits() {
        assertTrue("body.limit" in errs(c(body = "x".repeat(20_001))))
        assertFalse("body.limit" in errs(c(body = "x".repeat(20_000))))
        assertTrue("file.count" in errs(c(files = (1..21).map { SkillFileData("references/f$it.md", "REF", "x") })))
        assertTrue("file.size" in errs(c(files = listOf(SkillFileData("references/big.md", "REF", "x".repeat(32 * 1024 + 1))))))
    }

    @Test fun checkStaysFastOnLargeInput() {
        listOf("a".repeat(20_000), "a.".repeat(10_000), "1 ".repeat(10_000), "-".repeat(20_000), "a@".repeat(10_000)).forEach { body ->
            val t0 = System.nanoTime()
            SkillRules.check(c(body = body))
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue("${body.take(4)} took $ms ms", ms < 1_000)
        }
    }

    @Test fun emailDetectionMatchesTheOldPattern() {
        val old = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}")
        listOf("a@b.example", "a@b.c", "a@b.cd", "@b.cd", "a@.cd", "a@b..cd", "a@b.c1", "a@b-c.d-e.fg", "x a@b.co y", "a@b", "a@@b.cd", "a@b@c.de",
            "%@x.yz", "a@b.c.dd", "a@b.1x.cd", "a@b.c-d", "\u00e9@b.cd", "a@b.cd\u00e9", "a@\u00e9.cd", "a@b.c.", "a b@c.de", "a@1.23.ab", "a@b.c.d").forEach {
            assertEquals(it, old.containsMatchIn(it), SkillRules.hasEmail(it))
        }
    }

    @Test fun frontmatterRoundTripKeepsTheHash() {
        val x = SkillContent("demo", "A \"quoted\" thing: with colon.\nSecond line.", "Body\n\nline 2\n", listOf("web.search", "code_run"),
            listOf("license" to "MIT", "metadata" to "\n  author: me\n  version: 2"), listOf(SkillFileData("references/a.md", "REF", "hi")))
        val p = Frontmatter.parse(x.skillMd())
        val y = SkillContent(p.fields["name"]!!, p.fields["description"]!!, p.body, p.fields["allowed-tools"]!!.split(" "), p.extra, x.files)
        assertEquals(x, y); assertEquals(x.hash(), y.hash()); assertEquals(x.skillMd(), y.skillMd())
    }

    @Test fun frontmatterReadsPlainAndBlockScalars() {
        val p = Frontmatter.parse("---\nname: a-b\ndescription: >\n  folded line\n  two\nallowed-tools: x y\nother: 1\n---\nbody")
        assertEquals("folded line two", p.fields["description"]); assertEquals("x y", p.fields["allowed-tools"]); assertEquals(listOf("other" to "1"), p.extra); assertEquals("body", p.body)
    }

    @Test fun frontmatterErrors() {
        listOf("no frontmatter", "---\nname: a\n", "---\nname: a\n  bad indent only\n---\n".replace("  bad indent only", "not a key"), "---\ndescription: \"open\n---\n").forEach {
            try { Frontmatter.parse(it); fail(it) } catch (e: FrontmatterException) { assertEquals("fm.parse", e.code) }
        }
    }

    @Test fun contentHashChangesWithAFile() {
        assertNotEquals(c().hash(), c(files = listOf(SkillFileData("references/a.md", "REF", "x"))).hash())
    }
}
