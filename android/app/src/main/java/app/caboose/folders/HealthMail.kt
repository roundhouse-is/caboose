package app.caboose.folders

import java.time.LocalDate

/** Pure helpers for health folder mail searches. No fixed word list: only the folder's own kept names. */
object HealthMail {
    /** Distinct non-blank names for searching mail: folder name, kept practice, and other non-patient people. */
    fun searchTerms(folderName: String, entries: List<FolderEntry>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        fun add(raw: String) {
            val clean = raw.trim()
            if (clean.isEmpty()) return
            if (seen.add(clean.lowercase())) out.add(clean)
        }
        add(folderName)
        for (e in entries) {
            if (e.gone) continue
            if (e.kind == "person" && e.label != "patient") add(e.value)
        }
        return out
    }

    /** Always looks back 2 calendar years on a health folder's first mail search (design review 2). */
    fun sinceDate(today: LocalDate): LocalDate = today.minusYears(2)
}
