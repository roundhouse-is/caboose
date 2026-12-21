package app.caboose.notforme

import android.content.Context
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Which place of an answer's sources a held chip belongs to, for the Not for me row of its sheet. */
object NotForMeChip {
    /** The source a chip is of: its title and address. */
    data class Source(val title: String, val url: String) {
        fun place(chip: String, isAddress: Boolean, isPhone: Boolean) =
            NotForMe.Place(NotForMe.titleName(title), if (isAddress) chip.trim() else "", NotForMe.host(url), if (isPhone) chip.trim() else "")
    }

    /** A pick of the decision model counts only above this. */
    private const val AT = 0.6
    private const val NONE = "none"

    /** Code first; when code cannot tell, the decision model picks among the titles or none. Null means no row: nothing rather than a guess. */
    suspend fun find(ctx: Context, chip: String, answer: String, sources: List<Source>): Source? {
        if (sources.isEmpty()) return null
        NotForMe.chipSource(chip, sources.map { it.title to it.url })?.let { return sources[it] }
        val s = Prefs.get(ctx).value
        if (Decide.model(s) == null) return null
        val options = LinkedHashMap<String, String>()
        sources.take(12).forEachIndexed { i, src -> options["s$i"] = src.title.take(120) }
        options[NONE] = "None of these: the text is not of a place one of these pages is about"
        val q = buildJsonObject { put("source", Decide.choice("The person holds the text \"${chip.take(160)}\" in this answer. Which page found for the answer is about the place, business or person this text belongs to?", options)) }
        val state = buildJsonObject { put("text", chip.take(160)); put("answer", answer.take(1_500)) }
        val r = Decide.of(s).scores(q, state, 3_000L, "interactive") as? Scored.Of ?: return null
        val best = r.odds("source")?.maxByOrNull { it.value } ?: return null
        if (best.key == NONE || best.value < AT) return null
        return best.key.removePrefix("s").toIntOrNull()?.let { sources.getOrNull(it) }
    }
}
