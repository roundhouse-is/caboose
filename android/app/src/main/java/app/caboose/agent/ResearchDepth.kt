package app.caboose.agent

import app.caboose.data.ModelServer
import app.caboose.net.Price
import java.util.Locale

/** How deep a research run goes, chosen by the person on the plan card. */
enum class ResearchDepth(
    val key: String,
    val label: String,
    val maxLines: Int,
    val avenuesPerLine: Int,
    val maxPages: Int,
    val shownMinutes: Int,
    val hardStopMinutes: Int,
    val maxTokens: Int,
    val approxInK: Int,
    val approxOutK: Int,
    val otherSideScope: String,
) {
    Quick("quick", "Quick", maxLines = 3, avenuesPerLine = 2, maxPages = 10, shownMinutes = 3, hardStopMinutes = 6, maxTokens = 80_000, approxInK = 40, approxOutK = 5, otherSideScope = "verdict"),
    Normal("normal", "Normal", maxLines = 5, avenuesPerLine = 3, maxPages = 24, shownMinutes = 8, hardStopMinutes = 15, maxTokens = 200_000, approxInK = 110, approxOutK = 12, otherSideScope = "load_bearing"),
    Deep("deep", "Deep", maxLines = 8, avenuesPerLine = 4, maxPages = 48, shownMinutes = 20, hardStopMinutes = 35, maxTokens = 450_000, approxInK = 280, approxOutK = 30, otherSideScope = "all");

    fun budget(homeProgram: Boolean = false): ResearchBudget = ResearchBudget(
        maxQueries = maxLines,
        perQuery = 3,
        avenuesPerLine = avenuesPerLine,
        maxSources = maxPages,
        concurrency = if (homeProgram) 1 else 3,
        timeMs = hardStopMinutes * 60_000L,
        writeReserveMs = 90_000L,
        tokens = maxTokens,
    )

    fun estimate(historyMinutes: List<Int> = emptyList()): String {
        val recent = historyMinutes.filter { it > 0 }.takeLast(5).sorted()
        val timeWords = when {
            recent.isEmpty() -> "About $shownMinutes min"
            recent.last() - recent.first() >= 3 -> "${recent.first()} to ${recent.last()} min"
            else -> "About ${recent[recent.size / 2]} min"
        }
        return "$timeWords, up to $maxPages pages."
    }

    fun priceEstimate(price: Price?): String {
        val p = price ?: return ""
        val cost = (approxInK * 1_000.0 * p.input + approxOutK * 1_000.0 * (p.output ?: p.input)) / 1_000_000.0
        if (cost <= 0.0) return "Free on this server"
        return String.format(Locale.ENGLISH, "About $%.2f on this server", cost)
    }

    companion object {
        fun of(key: String?): ResearchDepth = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: Normal

        /** Quick for plans of one or two lines; Normal otherwise. Deep is never the default. */
        fun defaultFor(lineCount: Int): ResearchDepth = if (lineCount <= 2) Quick else Normal

        fun next(d: ResearchDepth): ResearchDepth? = when (d) {
            Quick -> Normal
            Normal -> Deep
            Deep -> null
        }

        fun historyKey(depth: ResearchDepth, server: ModelServer, model: String): String =
            "${depth.key}|${server.url.trimEnd('/')}|$model"
    }
}
