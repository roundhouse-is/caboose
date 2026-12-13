package app.caboose.skills

import org.mozilla.javascript.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One skill found in an import. [content] is null when the skill failed; [errors] then says why (first error only). */
data class ImportedSkill(
    val folder: String,
    val content: SkillContent?,
    val errors: List<Finding>,
    val warnings: List<Finding>,
    /** Set when only the folder name disagrees with `name`: a valid name to offer. */
    val renameTo: String? = null,
    val exists: Boolean = false,
    /** SKILL.md exactly as read, for the unrendered view on the import review. */
    val raw: String = "",
)

data class ImportResult(val skills: List<ImportedSkill>, val rejected: Finding? = null)

/** Reads and writes the Agent Skills folder layout. A zip, a picked folder or a single SKILL.md all end in [fromFiles]. */
object SkillPack {
    private const val MAX_UNPACKED = 8 * 1024 * 1024

    // ---- import --------------------------------------------------------------------------------

    fun fromZip(bytes: ByteArray, existing: Set<String> = emptySet()): ImportResult {
        if (bytes.size > SkillLimits.ZIP_BYTES) return rejected("zip.size", "The zip is over 2 MB.")
        val central = centralDirectory(bytes) ?: return rejected("zip.bad", "That is not a readable zip.")
        if (central.size > SkillLimits.ZIP_ENTRIES) return rejected("zip.size", "The zip has more than ${SkillLimits.ZIP_ENTRIES} entries.")
        central.forEach { e -> badPath(e.name, e.symlink)?.let { return rejected("zip.path", it) } }
        val files = mutableListOf<Pair<String, ByteArray>>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    badPath(e.name, false)?.let { return rejected("zip.path", it) }
                    if (e.isDirectory) continue
                    val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
                    while (true) { val n = z.read(buf); if (n < 0) break; total += n; if (total > MAX_UNPACKED) return rejected("zip.size", "The zip unpacks to more than 8 MB."); out.write(buf, 0, n) }
                    files += e.name to out.toByteArray()
                }
            }
        } catch (e: java.io.IOException) { return rejected("zip.bad", "That is not a readable zip.") }
        return fromFiles(files, existing)
    }

    private fun rejected(code: String, msg: String) = ImportResult(emptyList(), Finding(code, "zip", msg))

    private fun badPath(p: String, symlink: Boolean): String? = when {
        symlink -> "A link inside the zip: $p"
        p.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(p) -> "An absolute path: $p"
        '\\' in p || '\u0000' in p -> "A path with a backslash or NUL: $p"
        p.split('/').any { it == ".." } -> "A path outside its folder: $p"
        else -> null
    }

    private class Central(val name: String, val symlink: Boolean)

    /** Reads entry names and unix modes from the zip's central directory, which the stream reader hides. Null when the zip is damaged. */
    private fun centralDirectory(b: ByteArray): List<Central>? {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var eocd = -1
        for (i in b.size - 22 downTo maxOf(0, b.size - 22 - 65_535)) if (bb.getInt(i) == 0x06054b50) { eocd = i; break }
        if (eocd < 0) return null
        val count = bb.getShort(eocd + 10).toInt() and 0xffff
        var p = bb.getInt(eocd + 16)
        val out = mutableListOf<Central>()
        repeat(count) {
            if (p < 0 || p + 46 > b.size || bb.getInt(p) != 0x02014b50) return null
            val made = bb.getShort(p + 4).toInt() and 0xffff
            val nameLen = bb.getShort(p + 28).toInt() and 0xffff
            val extraLen = bb.getShort(p + 30).toInt() and 0xffff
            val comLen = bb.getShort(p + 32).toInt() and 0xffff
            val attrs = bb.getInt(p + 38)
            if (p + 46 + nameLen > b.size) return null
            val name = String(b, p + 46, nameLen, Charsets.UTF_8)
            val unix = (made shr 8) == 3
            out += Central(name, unix && ((attrs ushr 16) and 0xF000) == 0xA000)
            p += 46 + nameLen + extraLen + comLen
        }
        return out
    }

    fun fromSkillMd(bytes: ByteArray, existing: Set<String> = emptySet()): ImportResult = fromFiles(listOf("SKILL.md" to bytes), existing)

    /** [entries] are paths relative to the picked folder or zip root. Each top-level folder is one skill; a root SKILL.md is one skill named by its frontmatter. */
    fun fromFiles(entries: List<Pair<String, ByteArray>>, existing: Set<String> = emptySet()): ImportResult {
        val clean = entries.filter { (p, _) -> !p.startsWith("__MACOSX/") && !p.endsWith(".DS_Store") && p.isNotEmpty() }
        val byFolder = LinkedHashMap<String, MutableList<Pair<String, ByteArray>>>()
        for ((p, b) in clean) {
            val folder = if (p.contains('/')) p.substringBefore('/') else ""
            val rel = if (folder.isEmpty()) p else p.substringAfter('/')
            byFolder.getOrPut(folder) { mutableListOf() } += rel to b
        }
        // Loose files beside folders belong to a root skill only when SKILL.md is among them.
        val skills = byFolder.map { (folder, fs) -> readSkill(folder, fs, existing) }
        return ImportResult(skills)
    }

    private fun fail(folder: String, code: String, msg: String, rename: String? = null, warns: List<Finding> = emptyList()) =
        ImportedSkill(folder, null, listOf(Finding(code, "skill", msg)), warns, rename)

    private fun readSkill(folder: String, files: List<Pair<String, ByteArray>>, existing: Set<String>): ImportedSkill {
        val md = files.firstOrNull { it.first == "SKILL.md" } ?: return fail(folder, "skill.missing", "No SKILL.md in ${folder.ifEmpty { "the file" }}.")
        val warns = mutableListOf<Finding>()
        val text = decode(md.second) ?: return fail(folder, "file.encoding", "SKILL.md is not valid UTF-8.")
        val fm = try { Frontmatter.parse(text) } catch (e: FrontmatterException) { return fail(folder, e.code, e.message ?: "Frontmatter is not valid.") }
        val name = fm.fields["name"].orEmpty()
        if (!SkillRules.nameOk(name)) return fail(folder, "fm.name", "The name: ${SkillRules.nameError()}")
        if (folder.isNotEmpty() && name != folder) return fail(folder, "fm.name.folder", "name $name differs from the folder $folder.", rename = if (SkillRules.nameOk(folder)) folder else null)
        val desc = fm.fields["description"].orEmpty()
        if (!SkillRules.descOk(desc)) return fail(folder, "fm.description", "Its description has at least 1 and at most ${SkillLimits.DESC_HARD} letters, without < and >.")
        if (!fm.allowedIsString) return fail(folder, "fm.allowed", "allowed-tools must be a space-separated string.")
        val kept = mutableListOf<SkillFileData>()
        for ((path, bytes) in files) {
            if (path == "SKILL.md") continue
            val ext = path.substringAfterLast('.', "").lowercase()
            if (ext !in SkillLimits.FILE_EXT) { warns += Finding("file.type", path, "Not supported: $path"); continue }
            if (bytes.size > SkillLimits.FILE_BYTES) return fail(folder, "file.size", "$path is over 32 KB.", warns = warns)
            val t = decode(bytes)
            if (t == null) { warns += Finding("file.encoding", path, "Not supported: $path"); continue }
            if (path.count { it == '/' } > SkillLimits.DEPTH) { warns += Finding("file.depth", path, "Too deep: $path"); continue }
            if (ext == "js" && !es5(t)) warns += Finding("script.es5", path, "Will not run here: $path")
            kept += SkillFileData(path, SkillFileData.kindOf(path), t.replace("\r\n", "\n"))
        }
        if (fm.body.length > SkillLimits.BODY_HARD) return fail(folder, "body.limit", "Its steps are longer than 20,000 letters.", warns = warns)
        val c = SkillContent(name, desc, fm.body, fm.fields["allowed-tools"].orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }, fm.extra, kept.sortedBy { it.path })
        val (err, w) = SkillRules.check(c)
        // Unknown tools are not an import problem: the review screen reports them against the live registry.
        val warnings = warns + w.filter { it.code != "save.tool" }
        if (err.isNotEmpty()) return ImportedSkill(folder, null, listOf(err.first().copy(code = if (err.first().code.startsWith("save.")) "save.check" else err.first().code)), warnings)
        return ImportedSkill(folder, c, emptyList(), warnings, exists = name in existing, raw = text)
    }

    private fun decode(b: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    } catch (_: CharacterCodingException) { null }

    /**
     * True when the script is ES5. Rhino's default mode also accepts arrow functions, let, const and template strings, which the code.run
     * tool text forbids, so the syntax tree is checked for them as well.
     */
    fun es5(src: String): Boolean = try {
        val env = org.mozilla.javascript.CompilerEnvirons().apply { languageVersion = Context.VERSION_DEFAULT }
        val root = org.mozilla.javascript.Parser(env).parse(src, "skill", 1)
        var ok = true
        root.visit { n ->
            if ((n is org.mozilla.javascript.ast.FunctionNode && n.functionType == org.mozilla.javascript.ast.FunctionNode.ARROW_FUNCTION) ||
                (n is org.mozilla.javascript.ast.VariableDeclaration && (n.isConst || n.isLet)) ||
                n is org.mozilla.javascript.ast.TemplateLiteral ||
                (n is org.mozilla.javascript.ast.ForInLoop && n.isForOf)) ok = false
            ok
        }
        ok
    } catch (_: org.mozilla.javascript.RhinoException) { false }

    // ---- export --------------------------------------------------------------------------------

    /** One folder per skill, zipped. The same input always gives the same bytes. */
    fun toZip(skills: List<SkillContent>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for (s in skills.sortedBy { it.name }) {
                put(z, "${s.name}/SKILL.md", s.skillMd())
                s.files.sortedBy { it.path }.forEach { put(z, "${s.name}/${it.path}", it.text) }
            }
        }
        return out.toByteArray()
    }

    private fun put(z: ZipOutputStream, path: String, text: String) {
        val e = ZipEntry(path); e.time = 315532800000L   // 1980-01-01, so the bytes do not depend on the clock
        z.putNextEntry(e); z.write(text.toByteArray(Charsets.UTF_8)); z.closeEntry()
    }
}
