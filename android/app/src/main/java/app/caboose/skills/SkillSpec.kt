package app.caboose.skills

import java.security.MessageDigest

/** Every limit from docs/architecture/skills.md in one place. */
object SkillLimits {
    const val SKILLS = 100
    const val NAME = 64
    const val DESC_HARD = 1024
    const val DESC_LONG = 240
    const val DESC_INDEX = 100
    const val BODY_HARD = 20_000
    const val WHY = 300
    const val FILES = 20
    const val FILE_BYTES = 32 * 1024
    const val TOTAL_BYTES = 256 * 1024
    const val DEPTH = 3
    const val ZIP_BYTES = 2 * 1024 * 1024
    const val ZIP_ENTRIES = 200
    const val DRAFTS_REPLY = 1
    const val DRAFTS_CHAT = 3
    const val VERSIONS = 20
    const val USES = 50
    const val USE_DAYS = 180
    val FILE_EXT = setOf("md", "txt", "js", "json", "csv", "yaml", "yml")
}

data class SkillFileData(val path: String, val kind: String, val text: String) {
    val bytes get() = text.toByteArray(Charsets.UTF_8).size
    companion object {
        fun kindOf(path: String) = when {
            path.startsWith("scripts/") -> "SCRIPT"
            path.startsWith("assets/") -> "ASSET"
            else -> "REF"
        }
    }
}

/** What one version of a skill holds, before it is stored or after it is read back. [extra] keeps frontmatter keys Caboose does not use, as written. */
data class SkillContent(
    val name: String,
    val description: String,
    val body: String,
    val allowedTools: List<String> = emptyList(),
    val extra: List<Pair<String, String>> = emptyList(),
    val files: List<SkillFileData> = emptyList(),
) {
    /** The canonical SKILL.md. The hash and the export both use exactly this text. */
    fun skillMd(): String = buildString {
        append("---\n")
        append("name: ").append(name).append('\n')
        append("description: ").append(quote(description)).append('\n')
        if (allowedTools.isNotEmpty()) append("allowed-tools: ").append(quote(allowedTools.joinToString(" "))).append('\n')
        extra.forEach { (k, v) -> append(k).append(':').append(if (v.startsWith("\n")) v else " $v").append('\n') }
        append("---\n")
        append(body)
    }

    /** sha-256 over the canonical SKILL.md and every file in path order. */
    fun hash(): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(skillMd().toByteArray(Charsets.UTF_8))
        files.sortedBy { it.path }.forEach { f -> md.update(0); md.update(f.path.toByteArray(Charsets.UTF_8)); md.update(0); md.update(f.text.toByteArray(Charsets.UTF_8)) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun quote(s: String) = buildString {
        append('"')
        s.forEach { c -> when (c) { '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t"); else -> append(c) } }
        append('"')
    }
}

/** A problem found in a skill. [code] is the import or save-check code from the architecture page. */
data class Finding(val code: String, val field: String, val message: String)

/** Written as a code point so the source holds no invisible character. */
private val BOM = String(Character.toChars(0xFEFF))

class FrontmatterException(val code: String, message: String) : Exception(message)

/** Reads and writes the frontmatter of an Agent Skills `SKILL.md`. A small YAML subset: scalar keys, quoted strings, block scalars, and indented children kept as written. */
object Frontmatter {
    data class Parsed(val fields: Map<String, String>, val extra: List<Pair<String, String>>, val allowedIsString: Boolean, val body: String)

    private val keyRe = Regex("^([A-Za-z0-9_.-]+)\\s*:(.*)$")

    fun parse(raw: String): Parsed {
        val text = raw.removePrefix(BOM).replace("\r\n", "\n")
        if (!text.startsWith("---\n")) throw FrontmatterException("fm.parse", "Frontmatter is missing.")
        val lines = text.substring(4).split("\n")
        val close = lines.indexOfFirst { it.trimEnd() == "---" }
        if (close < 0) throw FrontmatterException("fm.parse", "Frontmatter is not closed by ---.")
        val head = lines.subList(0, close)
        val body = lines.drop(close + 1).joinToString("\n")
        // Group each top-level key with the indented or blank lines that follow it.
        val blocks = mutableListOf<Pair<String, MutableList<String>>>()
        for (ln in head) {
            if (ln.isBlank() || ln.trimStart().startsWith("#")) { blocks.lastOrNull()?.second?.add(ln); continue }
            if (ln.startsWith(" ") || ln.startsWith("\t") || ln.startsWith("- ")) {
                if (ln.startsWith("\t")) throw FrontmatterException("fm.parse", "Tabs cannot indent YAML.")
                (blocks.lastOrNull() ?: throw FrontmatterException("fm.parse", "Indented line before any key.")).second.add(ln); continue
            }
            val m = keyRe.matchEntire(ln) ?: throw FrontmatterException("fm.parse", "Not a key: value line.")
            blocks += m.groupValues[1] to mutableListOf(m.groupValues[2])
        }
        val fields = LinkedHashMap<String, String>()
        val extra = mutableListOf<Pair<String, String>>()
        var allowedStr = true
        for ((k, ls) in blocks) {
            val first = ls.first().trim()
            val rest = ls.drop(1)
            val trimmedRest = rest.dropLastWhile { it.isBlank() }
            when (k) {
                "name", "description", "allowed-tools" -> {
                    val scalar = scalar(first, trimmedRest)
                    if (scalar == null) { if (k == "allowed-tools") allowedStr = false else fields[k] = "" }
                    else fields[k] = scalar
                }
                else -> extra += k to when {
                    trimmedRest.isEmpty() -> first
                    first.isEmpty() -> "\n" + trimmedRest.joinToString("\n")
                    else -> first + "\n" + trimmedRest.joinToString("\n")
                }
            }
        }
        return Parsed(fields, extra, allowedStr, body)
    }

    /** A plain, quoted or block scalar. Null when the value is a list or a map. */
    private fun scalar(first: String, rest: List<String>): String? {
        if (first == "|" || first == ">" || first == "|-" || first == ">-") {
            val indent = rest.firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' }?.length ?: return ""
            val ls = rest.map { if (it.length >= indent) it.substring(indent) else it.trim() }
            return if (first.startsWith("|")) ls.joinToString("\n").trimEnd() else ls.joinToString(" ") { it.trim() }.replace(Regex(" +"), " ").trim()
        }
        if (rest.any { it.isNotBlank() }) {
            // A plain scalar may continue on indented lines. A list or a map may not.
            if (rest.any { it.trimStart().startsWith("- ") || Regex("^\\s*[A-Za-z0-9_.-]+\\s*:(\\s|$)").containsMatchIn(it) } || first.isEmpty()) return null
            return (listOf(first) + rest.map { it.trim() }.filter { it.isNotEmpty() }).joinToString(" ")
        }
        if (first.startsWith("[") || first.startsWith("{")) return null
        if (first.startsWith("\"")) {
            if (first.length < 2 || !first.endsWith("\"") || first.endsWith("\\\"") && !first.endsWith("\\\\\"")) throw FrontmatterException("fm.parse", "Unclosed quote.")
            val sb = StringBuilder(); var i = 1
            while (i < first.length - 1) {
                val c = first[i]
                if (c == '\\' && i + 1 < first.length - 1) { i++; when (val e = first[i]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); '"' -> sb.append('"'); '\\' -> sb.append('\\'); else -> sb.append('\\').append(e) } }
                else if (c == '"') throw FrontmatterException("fm.parse", "Stray quote.")
                else sb.append(c)
                i++
            }
            return sb.toString()
        }
        if (first.startsWith("'")) {
            if (first.length < 2 || !first.endsWith("'")) throw FrontmatterException("fm.parse", "Unclosed quote.")
            return first.substring(1, first.length - 1).replace("''", "'")
        }
        if (first.isEmpty()) return ""
        return first.substringBefore(" #").trim()
    }
}

/** The rules every name, description and body must meet before a version is written. */
object SkillRules {
    private val nameRe = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    fun nameOk(n: String) = n.length in 1..SkillLimits.NAME && nameRe.matches(n)
    fun nameError() = "lowercase letters, digits and hyphens."
    fun descOk(d: String) = d.isNotEmpty() && d.length <= SkillLimits.DESC_HARD && '<' !in d && '>' !in d

    private fun cls(vararg r: IntRange) = r.joinToString("", "[", "]") { "\\x{" + Integer.toHexString(it.first) + "}-\\x{" + Integer.toHexString(it.last) + "}" }
    private val zeroWidth = Regex(cls(0x200B..0x200D, 0x2060..0x2060, 0xFEFF..0xFEFF))
    private val bidi = Regex(cls(0x202A..0x202E, 0x2066..0x2069, 0x200E..0x200F, 0x061C..0x061C))
    private val control = Regex("[\u0000-\u0008\u000B-\u001F\u007F]")
    private val secrets = listOf(
        Regex("\\bBearer\\s+[A-Za-z0-9._~+/=-]{16,}"),
        Regex("\\bsk-[A-Za-z0-9_-]{16,}"),
        Regex("\\b(ghp|gho|ghu|ghs)_[A-Za-z0-9]{20,}"), Regex("\\bgithub_pat_[A-Za-z0-9_]{20,}"),
        Regex("\\bxox[abprs]-[A-Za-z0-9-]{10,}"), Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        Regex("-----BEGIN [A-Z ]*-----"),
        Regex("(?i)(key|token|secret)[\"']?\\s*[:=]?\\s*[\"']?(?=[A-Za-z0-9+/=_-]*\\d)[A-Za-z0-9+/=_-]{41,}"),
    )
    val urlRe = Regex("https?://[^\\s)>\\]\"']+")
    private fun emailLocal(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "._%+-"
    private fun label(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-'
    private fun letter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    /**
     * True when the text holds an address: a local character, "@", a label, then dot-separated labels where one after the first starts with two letters.
     * Walks each "@" forward once. A regex with an open-ended local part rescans the whole run from every start, which is quadratic on long text.
     */
    fun hasEmail(t: String): Boolean {
        var at = t.indexOf('@')
        while (at >= 0) {
            if (at > 0 && emailLocal(t[at - 1]) && domainOk(t, at + 1)) return true
            at = t.indexOf('@', at + 1)
        }
        return false
    }

    private fun domainOk(t: String, from: Int): Boolean {
        var i = from
        var first = true
        while (true) {
            val start = i
            while (i < t.length && label(t[i])) i++
            if (i == start) return false
            if (!first && i - start >= 2 && letter(t[start]) && letter(t[start + 1])) return true
            first = false
            if (i < t.length && t[i] == '.') i++ else return false
        }
    }
    private val phoneRe = Regex("(?<![\\w.])\\+?\\d[\\d ().-]{7,}\\d(?![\\w])")

    fun looksSecret(t: String) = secrets.any { it.containsMatchIn(t) }
    fun hasHidden(t: String) = zeroWidth.containsMatchIn(t)
    fun stripHidden(t: String) = zeroWidth.replace(t, "")
    fun hosts(t: String) = urlRe.findAll(t).map { it.value.substringAfter("://").substringBefore('/').substringBefore('?') }.distinct().toList()
    private fun phone(t: String) = phoneRe.findAll(t).any { m -> m.value.count { it.isDigit() } in 9..15 }

    /**
     * The save check. Errors block a save. Warnings are shown on the review screen. [toolState] says what the user's registry holds for a name.
     * [fieldsOnly] skips the checks for the body (used for the trigger box).
     */
    fun check(c: SkillContent, toolState: (String) -> ToolState = { ToolState.Ok }): Pair<List<Finding>, List<Finding>> {
        val err = mutableListOf<Finding>(); val warn = mutableListOf<Finding>()
        if (!nameOk(c.name)) err += Finding("fm.name", "name", "The name: ${nameError()}")
        if (!descOk(c.description)) err += Finding("fm.description", "description", "When to use it: at least 1 and at most ${SkillLimits.DESC_HARD} letters, without < and >.")
        if (c.body.length > SkillLimits.BODY_HARD) err += Finding("body.limit", "body", "The steps are longer than 20,000 letters. Move detail to a file.")
        if (c.files.size > SkillLimits.FILES) err += Finding("file.count", "files", "A skill has at most ${SkillLimits.FILES} files.")
        c.files.forEach { f -> if (f.bytes > SkillLimits.FILE_BYTES) err += Finding("file.size", f.path, "${f.path}: over 32 KB.") }
        if (c.body.toByteArray().size + c.files.sumOf { it.bytes } > SkillLimits.TOTAL_BYTES) err += Finding("file.size", "files", "The files are larger than 256 KB together.")
        val all = listOf("name" to c.name, "description" to c.description, "body" to c.body) + c.files.map { it.path to it.text } +
            c.extra.map { it.first to it.second } + listOf("allowed-tools" to c.allowedTools.joinToString(" "))
        if (all.any { looksSecret(it.second) }) err += Finding("save.secret", all.first { looksSecret(it.second) }.first, "Looks like a secret. Remove it.")
        if (all.any { control.containsMatchIn(it.second) || bidi.containsMatchIn(it.second) }) err += Finding("save.control", all.first { control.containsMatchIn(it.second) || bidi.containsMatchIn(it.second) }.first, "Contains control or direction characters.")
        if (all.any { hasHidden(it.second) }) warn += Finding("save.hidden", "body", "Hidden characters were removed.")
        val hosts = all.flatMap { hosts(it.second) }.distinct()
        if (hosts.isNotEmpty()) warn += Finding("save.link", "body", "Links: ${hosts.joinToString(", ")}. Check before saving.")
        if (all.any { hasEmail(it.second) || phone(it.second) }) warn += Finding("save.personal", "body", "Contains personal details.")
        c.allowedTools.filter { toolState(it) == ToolState.Missing }.forEach { warn += Finding("save.tool", "allowed-tools", "Not available here: $it") }
        return err to warn
    }

    /** The text as it will be stored: hidden characters removed. */
    fun sanitize(c: SkillContent) = c.copy(
        name = stripHidden(c.name), description = stripHidden(c.description), body = stripHidden(c.body),
        extra = c.extra.map { it.first to stripHidden(it.second) }, files = c.files.map { it.copy(text = stripHidden(it.text)) },
    )
}

enum class ToolState { Ok, Off, Missing }
