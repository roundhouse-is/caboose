package app.caboose.folders

/** What a second reading of a health paper does to the values that the first one gave. Pure, see health-again.json, which the iPhone app runs too. */
object HealthAgain {
    private fun named(e: FolderEntry, name: String): Boolean = name.trim().let { n -> n.isNotEmpty() && (e.value.trim().equals(n, true) || e.was.trim().equals(n, true)) }
    /** The strength of a medicine is in its words, and one reading writes "5mg" where the other has "5 mg". */
    private fun strength(e: FolderEntry): String = e.words.filterNot(Char::isWhitespace).replace(',', '.').lowercase()
    private fun strong(a: FolderEntry, b: FolderEntry): Boolean = strength(a) == strength(b)
    private fun quoted(a: FolderEntry, b: FolderEntry): Boolean = a.quote.isNotBlank() && a.quote == b.quote

    /** How an old entry is found for a new one, the surest way first. */
    private val ways: List<(FolderEntry, FolderEntry) -> Boolean> = listOf(
        { old, new -> quoted(old, new) && named(old, new.value) && strong(old, new) },
        { old, new -> quoted(old, new) && named(old, new.value) },
        { old, new -> named(old, new.value) && strong(old, new) },
        // Taken out at 5 mg, a medicine says nothing of the same one at 10 mg.
        { old, new -> named(old, new.value) && (!old.gone || old.kind != "medicine" || strength(old).isEmpty() || strength(new).isEmpty()) },
        ::quoted,
    )

    /**
     * For each of [news] the entry of [had] that it gives again, or null: of the same paper and kind, with the same name now or before the person
     * changed it, or with the same sentence. An entry answers for one new value, so a second dose of a medicine is a value of its own. One that
     * was removed answers for as many as have its name, and of a medicine only for its own strength.
     */
    fun known(had: List<FolderEntry>, news: List<FolderEntry>): List<FolderEntry?> {
        val out = arrayOfNulls<FolderEntry>(news.size); val met = HashSet<Long>()
        for (way in ways) for ((i, new) in news.withIndex()) if (out[i] == null) {
            val hits = had.filter { it.kind == new.kind && it.label == new.label && it.source == FolderEntry.MAIL && it.sourceId == new.sourceId && (it.id !in met || it.gone && named(it, new.value)) && way(it, new) }
            out[i] = (hits.firstOrNull { !it.gone } ?: hits.firstOrNull())?.also { met += it.id }
        }
        for (i in news.indices) if (out[i] == null) out[i] = out[first(news, i)]
        return out.toList()
    }

    /** Where the value at [i] stands first in [news]: twice in one answer is one value. A dose is the same with another sentence too. */
    fun first(news: List<FolderEntry>, i: Int): Int = news[i].let { new ->
        news.indexOfFirst { it.kind == new.kind && it.label == new.label && (it.value == new.value && it.words == new.words && it.quote == new.quote || new.kind == "medicine" && named(it, new.value) && strong(it, new)) }
    }

    /** [old] as [new] has it, while the person has done nothing with it yet. Null when it stays as it is. */
    fun renewed(old: FolderEntry, new: FolderEntry): FolderEntry? {
        if (old.gone || old.mine || old.confirmed || old.doubt != FolderEntry.AWAITS || !named(old, new.value)) return null
        val byPerson = when (old.kind) {
            "medicine" -> HealthOrders.parseInfo(old).links.any { it.by == "person" }
            "diagnosis" -> HealthOrders.parseDiagnosis(old).chronic == "person"
            else -> false
        }
        return if (byPerson) null else old.copy(value = new.value, words = new.words, quote = new.quote, at = new.at, plan = new.plan).takeIf { it != old }
    }
}
