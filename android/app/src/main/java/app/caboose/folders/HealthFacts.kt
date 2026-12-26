package app.caboose.folders

import app.caboose.mail.MailText
import app.caboose.scan.PictureLook

/**
 * What a chat gets from a folder about health besides its entries: the medicines, what its papers say about allergies, and the diagnoses. They have
 * their own places on the page of the folder and are no entries there. The iPhone app has the same lines, and both read health-facts.json.
 */
object HealthFacts {
    /** An allergy is no entry of the folder. Its papers say it in these words, in the languages that the app reads. */
    private val allergy = Regex("allerg|alerg|unvertr[äa]glich|intoleran|anaphyla|anafila", RegexOption.IGNORE_CASE)
    private const val MOST = 8
    private const val LINE = 300
    const val CUT = "[More about the user's health is left out here]"
    const val NO_ALLERGY = "Allergies: nothing in here says that there is one, or that there is none."

    /** The open folder about the user's own health, once it holds something. The folder of somebody else is not it. */
    fun own(all: List<FolderWhole>): FolderWhole? = all.firstOrNull { it.folder.kind == Folder.HEALTH && it.folder.state == Folder.KEPT && it.state.patient.isBlank() && (it.entries.isNotEmpty() || it.mails.isNotEmpty()) }
    private val self = Regex("""\b(?:my|mine|i|meine?[mnrs]?|ich|mir|mich|mes|mon|ma|je|mis?|yo|miei|mio|mia|io|mijn|ik|meus?|minhas?|eu)\b""", RegexOption.IGNORE_CASE)
    private val health = Regex("""medic|medik|tablet|pills?\b|pillen|allerg|alerg|unvertr[äa]g|intoleran|diagnos|doctor|\barzt|[äa]rzt|appointment|termin\b|prescri|rezept|dosis|dosage|m[ée]dicament|pastill|cita\b|farmac|medicijn|blood test|bluttest|n[üu]chtern""", RegexOption.IGNORE_CASE)
    /** Whether the user may eat, drink or take something. */
    private val may = Regex("""\b(?:may|can|could|should) i (?:\w+ )?(?:eat|drink|take)\b|\bam i allowed to (?:eat|drink|have|take)\b|\b(?:ok|okay|safe|all right|fine) for me\b|\b(?:darf|kann|soll|sollte) ich\b.*(?:essen|trinken|nehmen)\b|\bvertrage? ich\b|f[üu]r mich (?:ok|in ordnung|sicher|unbedenklich)|\bpuis-je (?:manger|boire|prendre)\b|\bpuedo (?:comer|beber|tomar)\b|\bposso (?:mangiare|bere|prendere|comer|beber|tomar)\b|\bmag ik\b.*(?:eten|drinken|nemen)\b""", RegexOption.IGNORE_CASE)
    /** Whether the user asks about their own health, by its words: only where the decision model did not say it. */
    fun asked(text: String) = may.containsMatchIn(text) || self.containsMatchIn(text) && health.containsMatchIn(text)
    /** A medicine of the folder [w] stands in the message. */
    fun names(w: FolderWhole, text: String): Boolean {
        val said = word.findAll(text.lowercase()).map { it.value }.toSet()
        return w.state.health.any { e -> e.kind == "medicine" && e.replacedBy == null && word.find(e.value.lowercase())?.value?.let { it.length >= 4 && it in said } == true }
    }
    private val word = Regex("[\\p{L}\\p{N}]+")
    /** For the tail of the first message of a chat: where the health of the user stands, in their folder [name]. The question says seldom that a folder has the answer. */
    fun hint(name: String) = "\n\n[The user keeps their own medicines, allergies, diagnoses and doctor's appointments in their folder ${MailText.header(name)}. When the answer depends on them, also for what the user may eat, drink or take, read that folder with the folder tool before you answer. For anything else leave it closed.]"

    /** At most [room] characters, whole lines. The sentences of the papers go first when it is short of room. */
    fun lines(w: FolderWhole, room: Int): List<String> {
        if (w.folder.kind != Folder.HEALTH) return emptyList()
        val full = all(w, true); if (size(full) <= room) return full
        val bare = all(w, false); if (size(bare) <= room) return bare
        val out = ArrayList<String>(); var left = room - CUT.length - 1
        for (l in bare) { left -= l.length + 1; if (left < 0) break; out += l }
        return out + CUT
    }
    private fun size(l: List<String>) = l.sumOf { it.length + 1 }

    private fun all(w: FolderWhole, quotes: Boolean): List<String> {
        val kept = w.state.health.filter { it.replacedBy == null }
        val meds = kept.filter { it.kind == "medicine" }; val found = allergies(w)
        return listOfNotNull(w.state.patient.takeIf { it.isNotBlank() }?.let { "This folder is about ${MailText.header(it)}." }) +
            meds.map { medicine(w, it, quotes) } + found.ifEmpty { if (kept.any { it.kind == "diagnosis" && says(it) }) emptyList() else listOf(NO_ALLERGY) } + kept.filter { it.kind == "diagnosis" }.map { diagnosis(w, it, quotes) }
    }

    private fun medicine(w: FolderWhole, e: FolderEntry, quotes: Boolean): String {
        val i = HealthOrders.parseInfo(e)
        val dose = if (i.as_needed) "only when needed" + (if (i.per_day.isBlank()) "" else ", at most ${i.per_day} a day") else if (i.per_day.isBlank()) "how many a day is not known" else "${i.per_day} a day"
        return "- medicine: " + listOf(MailText.header(e.value), MailText.header(e.words).ifBlank { "strength not known" }, dose).joinToString(", ") + end(w, e, quotes)
    }

    private fun diagnosis(w: FolderWhole, e: FolderEntry, quotes: Boolean): String {
        val said = MailText.header(e.value.ifBlank { e.words }); val plain = MailText.header(e.words)
        return "- diagnosis: " + said + (if (plain.isBlank() || plain == said) "" else " ($plain)") + HealthRead.certaintyWords(HealthOrders.parseDiagnosis(e).certainty).lowercase().let { if (it.isEmpty()) "" else ", $it" } + end(w, e, quotes)
    }

    private fun end(w: FolderWhole, e: FolderEntry, quotes: Boolean) = " [${FolderAsk.source(w, e)}]" + (if (e.sure) "" else " NOT CONFIRMED: read from a paper, and the user has not checked it.") +
        if (quotes && e.quote.isNotBlank() && e.quote != HealthWords.ADDED_BY_YOU) " Sentence: \"${MailText.header(e.quote)}\"" else ""

    private fun says(e: FolderEntry) = allergy.containsMatchIn("${e.words} ${e.value}")

    /** What the user said or typed, and then the lines of the papers and mails that say something of an allergy, newest first. A line that ends with a colon brings the next one along. */
    private fun allergies(w: FolderWhole): List<String> {
        val seen = HashSet<Long>(); val out = LinkedHashSet<String>()
        for (e in w.entries.sortedWith(compareByDescending<FolderEntry> { it.at }.thenByDescending { it.id })) if (!e.gone && e.replacedBy == null && !FolderState.health(e) && says(e)) {
            val t = listOf(e.words, e.value).filter { it.isNotBlank() }.distinct().joinToString(": ")
            if (!MailText.suspicious(t)) out += "- about allergies: \"${MailText.header(t.take(LINE))}\" [${FolderAsk.source(w, e)}]" + if (e.sure) "" else " NOT CONFIRMED"
        }
        for (m in (w.state.inside + w.state.papers).map { if (it.isPaper) FolderPapers.speaker(it, w.state.mails) else it }.filter { seen.add(it.id) }.sortedWith(compareByDescending<FolderMail> { it.at }.thenByDescending { it.id })) {
            if (m.isPaper && !PictureLook.usesWords(m.photoKind)) continue
            val l = FolderRead.fresh(m.text).lines().map { it.trim() }.filter { it.isNotEmpty() }
            l.forEachIndexed { i, s ->
                if (!allergy.containsMatchIn(s)) return@forEachIndexed
                val whole = if (s.endsWith(":")) s + " " + l.getOrNull(i + 1).orEmpty() else s
                if (!MailText.suspicious(whole)) out += "- about allergies: \"${MailText.header(whole.trim().take(LINE))}\" [${SourceLabel.of(m, w.zone)}]"
            }
        }
        return out.take(MOST)
    }
}
