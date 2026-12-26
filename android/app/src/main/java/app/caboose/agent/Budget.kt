package app.caboose.agent

import kotlinx.coroutines.flow.MutableStateFlow

enum class Tier { Minimal, Compact, Full }

/**
 * What one turn may spend, derived from the model's window. It is about room and says nothing about the model. A small window gets fewer tools, a shorter
 * system prompt, smaller tool results and earlier compaction. Everything here is a pure function of
 * the window so the same model always gets the same prefix bytes.
 */
data class Budget(
    val tier: Tier,
    val ctx: Int,
    /** The most tools a chat may ever carry, however it came by them. */
    val maxTools: Int,
    /** Estimated prompt tokens at which the chat is compacted: 70% of the window. In a very large one, and where a model reads slowly, it comes earlier, see [ReadSpeed]. */
    val compactAt: Int,
    val keepLast: Int,
    val toolResultChars: Int,
    val memories: Int,
    val maxOut: Int?,
    val summaryWords: Int,
    val maxRounds: Int,
    /** A chat starts with every built-in tool. Only where the window is large and the model is known to call tools. */
    val allBuiltIn: Boolean = false,
    /** True when an unrestrained model with a decision model starts with no tools until [Sensor] adds them. */
    val emptyBase: Boolean = false,
) {
    /**
     * Estimated prompt tokens the tool block may take: an eighth of the window. A server's tools can be long. From 128k on the
     * ceiling is 24k instead of 16k: the measured base is 7,697 tokens and 40 picked tools fill another 3,320, so 24k keeps room
     * for a large server while a longer block is also read more slowly.
     */
    val toolTokens: Int get() = minOf(ctx / 8, if (ctx >= 128_000) 24_000 else 16_000)

    /**
     * Estimated tokens that the files of one message may take whole, and that what tools said may take in the chat. It does not grow with
     * [compactAt]: the words of people are to have the rest, and a file can still be read page by page.
     */
    val part: Int get() = minOf(ctx * 7 / 30, when { ctx <= 8_192 -> 1_400; ctx <= 16_384 -> 2_800; ctx <= 32_768 -> 5_600; ctx <= 131_072 -> 15_000; else -> 22_000 })

    /** After the answer is out: the chat has outgrown its working size. */
    fun overCompactPoint(est: Int) = est > compactAt

    /** Estimated prompt tokens a request may take: 85% of the window, and never so much that the answer has no room. */
    val hard: Int get() = hardLimit(ctx, maxOut ?: 0)

    /** Before sending: the turn would pass [hard], so compact first. */
    fun overHardLimit(est: Int) = est > hard

    companion object {
        /** 70% of a window of 128k. A larger one is filled further only once it is known how fast the model reads, since a chat is now and then read anew. */
        private const val UNKNOWN = 92_000

        /** A server that states its raw window counts the answer in it, so the prompt leaves [maxOut] free. */
        fun hardLimit(ctx: Int, maxOut: Int) = minOf(ctx * 85 / 100, ctx - maxOut)

        fun forCtx(ctx: Int, toolsUnknown: Boolean = false, seen: List<ReadSpeed.Seen> = emptyList()): Budget {
            val c = if (ctx <= 0) 8_192 else ctx
            val b = (c * 0.7).toInt().let { at -> when {
                c <= 8_192 -> Budget(Tier.Minimal, c, 10, at, 4, 1_500, 3, 1_024, 120, 3)
                c <= 16_384 -> Budget(Tier.Minimal, c, 12, at, 6, 3_000, 8, 2_048, 160, 4)
                c <= 32_768 -> Budget(Tier.Compact, c, 16, at, 8, 6_000, 20, 4_096, 200, 6)
                c <= 131_072 -> Budget(Tier.Full, c, 40, at, 10, 12_000, 40, 8_192, 300, 6, allBuiltIn = true)
                else -> Budget(Tier.Full, c, 40, at, 12, 16_000, 40, 16_384, 300, 6, allBuiltIn = true)
            } }.let { it.copy(compactAt = minOf(it.hard, ReadSpeed.point(seen, usual = minOf(it.compactAt, UNKNOWN), least = it.part * 3, most = it.compactAt))) }
            return if (toolsUnknown) b.copy(maxTools = minOf(b.maxTools, 12), allBuiltIn = false) else b
        }
    }
}

/** The tokens a model may think before a short answer. */
private const val THOUGHT = 4_096

/**
 * The limit to send for an answer of at most [words] tokens. A model that thinks first spends the same limit on that, and nothing says beforehand
 * that it does, so every model gets the room on top. One that does not think stops by itself. Both together take at most half of a
 * [window], so that what is asked still fits. A [window] of 0 is not known.
 */
fun roomy(words: Int, window: Int): Int = if (window > 0) maxOf(words, minOf(words + minOf(THOUGHT, window / 8), window / 2)) else words + THOUGHT

/**
 * Rounds for a turn whose every step returns a page or a screen of up to [chars] characters. Such a task is many small steps, so the
 * ordinary limit is too low; half the window divided by the size of one step keeps a small window from filling up.
 */
fun stepRounds(ctx: Int, resultChars: Int, chars: Int): Int = (ctx.coerceAtLeast(8_192) / 2 / (minOf(resultChars, chars) * 10 / 36 + 60)).coerceIn(4, 30)

/**
 * What one part of a job has room for, by the window of its model. [rounds] and [tokens] only stop one that would never end: work that
 * gets on does not meet them. Past [window] tokens it has read enough and answers.
 */
data class SubBudget(val rounds: Int, val tokens: Int, val answerChars: Int, val resultChars: Int, val maxOut: Int, val window: Int, val tier: Tier,
    /** The same once it uses the browser, where each step is a page. */ val pageRounds: Int = rounds, val pageChars: Int = resultChars) {
    companion object {
        fun of(b: Budget) = SubBudget(
            rounds = 12,
            tokens = 500_000,
            answerChars = 1_200,
            resultChars = minOf(b.toolResultChars, 6_000),
            maxOut = minOf(b.maxOut ?: 1_024, 1_024),
            // One more result and the answer, with the thoughts before it, still fit behind it.
            window = minOf(b.compactAt, b.ctx - roomy(minOf(b.maxOut ?: 1_024, 1_024), b.ctx) - minOf(b.toolResultChars, 6_000) * 10 / 36),
            tier = if (b.tier == Tier.Full) Tier.Compact else b.tier,
            pageRounds = maxOf(12, app.caboose.browser.BrowserTools.rounds(app.caboose.browser.BrowserTools.OPEN, b.ctx, b.toolResultChars)),
            pageChars = b.toolResultChars,
        )
        const val MAX_AGENTS = 3
    }
}

/** What one research run may spend: sources, parallelism, wall time and tokens across every call it makes. */
data class ResearchBudget(
    val maxQueries: Int = 6,
    val perQuery: Int = 2,
    val avenuesPerLine: Int = 3,
    val maxSources: Int = 8,
    val concurrency: Int = 3,
    val timeMs: Long = 5 * 60_000L,
    /** Kept back from the clock for the writing pass. */
    val writeReserveMs: Long = 90_000L,
    val tokens: Int = 120_000,
    val pageChars: Int = 6_000,
    val noteWords: Int = 120,
)

/** Cheap token estimate. Errs high so compaction is never late. */
fun estTokens(s: String): Int = s.length * 10 / 36 + 1

data class TurnStats(val model: String, val prompt: Int, val cached: Int, val completion: Int, val tools: Int, val tier: Tier, val at: Long,
    /** What chose the newest tools, see [SensorPlan.by]. */
    val plan: String = SensorPlan.WINDOW,
    /** How much the model can read at once. */
    val room: Int = 0)

/** What the last turn cost, shown in Settings so prefix reuse can be seen rather than assumed. */
object Telemetry {
    val last = MutableStateFlow<TurnStats?>(null)
}
