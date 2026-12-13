package app.caboose.agent

import app.caboose.net.RhException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CodeRunTest {
    private fun args(code: String? = "1", lang: String? = null) = buildJsonObject {
        if (code != null) put("code", code)
        if (lang != null) put("language", lang)
    }

    @Test fun languageDefaultsToJs() {
        assertEquals(CodeLang.Js, CodeRun.lang(args()))
        assertEquals(CodeLang.Js, CodeRun.lang(args(lang = " JavaScript ")))
    }

    @Test fun pythonAliases() {
        for (n in listOf("python", "PY", "python3")) assertEquals(CodeLang.Python, CodeRun.lang(args(lang = n)))
    }

    @Test fun unknownLanguageIsRefused() {
        try { CodeRun.lang(args(lang = "ruby")); fail() } catch (e: RhException) { assertTrue(e.message!!.contains("js or python")) }
    }

    @Test fun codeMustBePresentAndBounded() {
        for (bad in listOf(null, "", "   ", "x".repeat(CodeRun.MAX_CODE + 1))) {
            try { CodeRun.code(args(bad)); fail() } catch (_: RhException) {}
        }
        assertEquals("x".repeat(CodeRun.MAX_CODE), CodeRun.code(args("x".repeat(CodeRun.MAX_CODE))))
    }

    @Test fun shapeJoinsChannels() {
        assertEquals("a\nb", CodeRun.shape("a\nb\n", "", ""))
        assertEquals("a\n[stderr]\nwarn\n=> 3", CodeRun.shape("a\n", "warn\n", "3"))
        assertEquals("=> 3", CodeRun.shape("", "", "3"))
        assertEquals("(no output)", CodeRun.shape("", "  ", ""))
    }

    @Test fun shapeCutsAndSaysSo() {
        val s = CodeRun.shape("x".repeat(10_000), "", "")
        assertTrue(s.startsWith("x".repeat(CodeRun.MAX_OUT)))
        assertTrue(s.endsWith("[output cut at ${CodeRun.MAX_OUT} characters]"))
        assertFalse(CodeRun.shape("x".repeat(CodeRun.MAX_OUT), "", "").contains("cut"))
    }

    @Test fun jsLiteralSurvivesAwkwardSource() {
        assertEquals("\"a\\\"b\\\\n\\n\"", CodeRun.jsLiteral("a\"b\\n\n"))
        assertTrue(CodeRun.jsLiteral("a b").contains("\\u2028"))
        assertFalse(CodeRun.jsLiteral("print('</script>')\n").contains('\n'))
    }

    @Test fun pinsAreComplete() {
        assertTrue(PyPins.items.all { it.sha256.length == 64 && it.sha256.all { c -> c in "0123456789abcdef" } && it.size > 0 })
        assertTrue(PyPins.BASE.contains("@${PyPins.VERSION}/"))
        assertEquals(setOf("pyodide.js", "pyodide.asm.mjs", "pyodide.asm.wasm", "python_stdlib.zip", "pyodide-lock.json"), PyPins.items.map { it.name }.toSet())
    }

    @Test fun pinsRejectAnyOtherFile() {
        val w = PyPins.item("pyodide.asm.wasm")!!
        assertTrue(PyPins.matches(w, w.size, w.sha256.uppercase()))
        assertFalse(PyPins.matches(w, w.size + 1, w.sha256))
        assertFalse(PyPins.matches(w, w.size, "0".repeat(64)))
        assertEquals(null, PyPins.item("../index.html"))
        assertEquals("00ff", PyPins.hex(byteArrayOf(0, -1)))
    }

    /** A step is marked as failed by this first word. A traceback without it had a green lamp. */
    @Test fun aScriptThatStopsSaysSoFirst() {
        val r = CodeRun.failed("3\n", "", "Traceback (most recent call last):\nModuleNotFoundError: No module named 'matplotlib'")
        assertTrue(r, r.startsWith("Error: the code stopped before its end. Only the standard library is here.")); assertTrue(r, "matplotlib" in r); assertTrue(r, "3" in r)
        assertFalse(CodeRun.failed("", "", "ZeroDivisionError: division by zero").contains("standard library"))
    }
    @Test fun aScriptPrintsInAnyOfTheUsualWays() {
        assertEquals("1 2 3 4\n5\n6 x\n7", Builtins.runJs("console.log(1, 2, 3, 4); print(5); print(6, 'x'); console.log.apply(console, [7])"))
        assertEquals("=> 8", Builtins.runJs("4 + 4"))
    }
}
