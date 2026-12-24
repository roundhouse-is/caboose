package app.caboose.folders

import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/** The rules for a name the person gives a folder, see docs/design/folder-rename.md. */
object FolderName {
    const val LIMIT = 60
    const val COUNTER_FROM = 45
    const val EMPTY = "Give the folder a name."
    const val DUPLICATE = "Another folder is called this. Pick a different name."

    /** Control signs go, and runs of spaces and line breaks become one space. A trailing space stays while typing. */
    private fun clean(raw: String): String {
        val out = StringBuilder()
        var space = false
        for (c in raw) {
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> if (!space && out.isNotEmpty()) { out.append(' '); space = true }
                c.isISOControl() -> Unit
                else -> { out.append(c); space = false }
            }
        }
        return out.toString()
    }

    /** At most [LIMIT] signs, and never half of one that is made of several, as an emoji is. */
    private fun cut(s: String): String {
        if (s.length <= LIMIT) return s
        val signs = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(s) }
        return s.take(if (signs.isBoundary(LIMIT)) LIMIT else signs.preceding(LIMIT))
    }

    /** What typing in the field keeps: no more than [LIMIT] signs. */
    fun typed(raw: String): String = cut(clean(raw))

    /** The name as it is saved: trimmed at both ends, and at most [LIMIT] signs. */
    fun normalized(raw: String): String = cut(clean(raw).trim())

    /** Without case and accents, for names that look alike. */
    fun key(raw: String): String = Normalizer.normalize(normalized(raw), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)

    /** Why [raw] cannot be saved, or null. [others] are the shown names of all other folders, open or closed. */
    fun problem(raw: String, others: List<String>): String? {
        val name = normalized(raw)
        if (name.isEmpty()) return EMPTY
        if (others.any { key(it) == key(name) }) return DUPLICATE
        return null
    }

    /** The field holds the name shown now. */
    fun sameAsNow(raw: String, folder: Folder): Boolean = normalized(raw) == folder.shown

    /** Save is on whenever the trimmed name is valid and differs from the name shown now. */
    fun canSave(raw: String, folder: Folder, others: List<String>): Boolean = !sameAsNow(raw, folder) && problem(raw, others) == null

    /** The counter, shown from [COUNTER_FROM] signs on. */
    fun counter(raw: String): String? { val n = typed(raw).length; return if (n >= COUNTER_FROM) "$n of $LIMIT" else null }


    /** A name for a new folder made from picked mails or entries, from the newest mail's subject or the newest entry's words. */
    fun of(mails: List<FolderMail>, entries: List<FolderEntry> = emptyList()): String {
        val raw = mails.filter { !it.isPaper }.maxByOrNull { it.at }?.subject
            ?: mails.maxByOrNull { it.at }?.subject
            ?: entries.maxByOrNull { it.at }?.words
            ?: ""
        val clean = normalized((if (mails.isNotEmpty() || entries.isEmpty()) "" else "") + raw.replace(Regex("^(?:(?:re|fwd?|aw|wg|sv|vs|tr|rv|ref|odp|r|i)\\s*(?:\\[\\d+])?:\\s*)+", RegexOption.IGNORE_CASE), "").trim())
        return clean.ifEmpty { "New folder" }
    }

    /** What `given` holds for [raw]: empty when that is the app's own name or no name at all. */
    fun givenFor(raw: String, folder: Folder): String {
        val name = normalized(raw)
        return if (name.isEmpty() || name == folder.name) "" else name
    }
}
