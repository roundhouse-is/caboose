package app.caboose.agent

import app.caboose.net.RhException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The languages code_run accepts. The tool text is frozen, so the choice lives in the `language` parameter. */
enum class CodeLang { Js, Python }

/** Pure parts of code_run: reading the arguments and shaping the output. */
object CodeRun {
    const val MAX_OUT = 4000
    const val MAX_CODE = 20_000

    fun lang(a: JsonObject): CodeLang {
        val raw = a["language"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        return when (raw) {
            "", "js", "javascript" -> CodeLang.Js
            "python", "py", "python3" -> CodeLang.Python
            else -> throw RhException("Unknown language \"${raw.take(20)}\". Use js or python.")
        }
    }

    fun code(a: JsonObject): String {
        val c = (a["code"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (c.isBlank()) throw RhException("There is no code to run.")
        if (c.length > MAX_CODE) throw RhException("The code is longer than $MAX_CODE characters.")
        return c
    }

    /**
     * One reply from the three channels. stderr follows stdout under a marker, the result of the last expression follows as "=> value",
     * and the whole reply is cut at [max] with a visible note, so the model knows output was lost.
     */
    fun shape(stdout: String, stderr: String, result: String, max: Int = MAX_OUT): String {
        val sb = StringBuilder(stdout)
        if (stderr.isNotBlank()) { if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n'); sb.append("[stderr]\n").append(stderr) }
        if (result.isNotEmpty()) { if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n'); sb.append("=> ").append(result) }
        val s = sb.toString().trim()
        if (s.isEmpty()) return "(no output)"
        return if (s.length <= max) s else s.take(max) + "\n[output cut at $max characters]"
    }

    /** A script that did not end well. The first word marks the step as failed, for the user and for the model. */
    fun failed(stdout: String, stderr: String, why: String): String =
        "Error: the code stopped before its end." + (if (MODULE.containsMatchIn(why)) " Only the standard library is here." else "") + "\n" +
            shape(stdout, (stderr.trimEnd() + "\n" + why).trim(), "")
    private val MODULE = Regex("ModuleNotFoundError|ImportError")

    /** The script wanted the words of a file, and the call did not say which. */
    fun noText(out: String) = out.startsWith("Error") && NO_TEXT.containsMatchIn(out)
    private val NO_TEXT = Regex("""["']text["'] is not defined""")

    /** A JavaScript string literal for [s]: JSON is a subset of it, and the serializer escapes quotes, backslashes and controls. */
    fun jsLiteral(s: String): String = JsonPrimitive(s).toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
}

/**
 * The Pyodide build the python path downloads on first use. Version and every checksum are pinned: a file that does not match is
 * thrown away, so the app never runs a runtime it did not pin. Files come from the npm package of the same version on jsDelivr;
 * the sums match the files in the project's own release archive.
 */
object PyPins {
    const val VERSION = "314.0.8"
    const val BASE = "https://cdn.jsdelivr.net/npm/pyodide@$VERSION/"

    class Item(val name: String, val sha256: String, val size: Long)

    val items = listOf(
        Item("pyodide.js", "d4e1e0f06c29162eadf0c3f323c746884242b257d1faa94760442a4ac929e9a1", 18_726),
        Item("pyodide.asm.mjs", "22514b8be6980e28a02c8b1d6387ce8dfe666fc4edf8d547cff5dce29ff4d972", 1_250_259),
        Item("pyodide.asm.wasm", "e14d49ceca9b4a0e274ea918f3a898de2d3880b6e5573a6cfe1a2267ecc70329", 9_597_892),
        Item("python_stdlib.zip", "2bd3394a145bfbbe5bbc9d9d6ab9136abbb986c6fef6c142b3a2962227aa5c28", 2_545_550),
        Item("pyodide-lock.json", "5dc2fc119108bc148c7457dc86e7675b5c87e1cafd420b9c34c1eaef7b36c010", 119_077),
    )

    fun item(name: String): Item? = items.firstOrNull { it.name == name }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun matches(item: Item, size: Long, sha256: String): Boolean = size == item.size && sha256.equals(item.sha256, ignoreCase = true)
}
