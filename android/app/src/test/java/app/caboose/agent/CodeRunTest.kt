package app.caboose.agent

import app.caboose.net.RhException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    /** `code-run.json` has the cases that the iPhone app runs too. */
    @Test fun theIphoneAppSaysTheSame() {
        val all = Json.parseToJsonElement(javaClass.getResource("/code-run.json")!!.readText()).jsonObject
        fun cases(k: String) = all[k]!!.jsonArray.map { it.jsonObject }
        fun JsonObject.word(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        fun JsonObject.yes(k: String) = getValue(k).jsonPrimitive.boolean
        fun JsonObject.number(k: String) = getValue(k).jsonPrimitive.int
        for (c in cases("language")) assertEquals("$c", c.yes("js"), runCatching { CodeRun.lang(args(lang = c.word("asked"))) }.getOrNull() == CodeLang.Js)
        for (c in cases("code")) assertEquals("$c", c.yes("runs"), runCatching { CodeRun.code(args("x".repeat(c.number("length")))) }.isSuccess)
        for (c in cases("shape")) assertEquals(c.word("told"), CodeRun.shape(c.word("out").orEmpty(), c.word("err").orEmpty(), c.word("value").orEmpty()))
        for (c in cases("cut")) assertEquals("$c", c.yes("cut"), CodeRun.shape("x".repeat(c.number("length")), "", "").endsWith("[output cut at 4000 characters]"))
        for (c in cases("run")) assertEquals(c.word("told"), Builtins.runJs(c.word("code")!!, c.word("text")))
    }
}
