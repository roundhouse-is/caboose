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
    /** Estimated prompt tokens at which the chat is compacted: 70% of [practicalCap], not of the window. */
    val compactAt: Int,
    val keepLast: Int,
    val toolResultChars: Int,
    val memories: Int,
    val maxOut: Int?,
    val summaryWords: Int,
    val maxRounds: Int,
    /** A chat starts with every built-in tool. Only where the window is large and the model is known to call tools. */
    val allBuiltIn: Boolean = false,
) {
    /** Estimated prompt tokens the tool block may take: an eighth of the window. A server's tools can be long. */
    val toolTokens: Int get() = minOf(ctx / 8, 16_000)

    /** After the answer is out: the chat has outgrown its working size. */
    fun overCompactPoint(est: Int) = est > compactAt

    /** Before sending: the turn would pass 85% of the window, so compact first. */
    fun overHardLimit(est: Int) = est > (ctx * 0.85).toInt()

    companion object {
        /** A long prompt takes longer to read and costs more, whatever the model, so a chat is tidied before its window is full. */
        fun practicalCap(ctx: Int) = minOf(ctx, when { ctx <= 8_192 -> 6_000; ctx <= 16_384 -> 12_000; ctx <= 32_768 -> 24_000; ctx <= 131_072 -> 64_000; else -> 96_000 })

        fun forCtx(ctx: Int, toolsUnknown: Boolean = false): Budget {
            val c = if (ctx <= 0) 8_192 else ctx
            val at = (practicalCap(c) * 0.7).toInt()
            val b = when {
                c <= 8_192 -> Budget(Tier.Minimal, c, 10, at, 4, 1_500, 3, 1_024, 120, 3)
                c <= 16_384 -> Budget(Tier.Minimal, c, 12, at, 6, 3_000, 8, 2_048, 160, 4)
                c <= 32_768 -> Budget(Tier.Compact, c, 16, at, 8, 6_000, 20, 4_096, 200, 6)
                c <= 131_072 -> Budget(Tier.Full, c, 40, at, 10, 12_000, 40, 8_192, 300, 6, allBuiltIn = true)
                else -> Budget(Tier.Full, c, 40, at, 12, 16_000, 40, 16_384, 300, 6, allBuiltIn = true)
            }
            return if (toolsUnknown) b.copy(maxTools = minOf(b.maxTools, 12), allBuiltIn = false) else b
        }
    }
}

/**
 * Rounds for a turn whose every step returns a page or a screen of up to [chars] characters. Such a task is many small steps, so the
 * ordinary limit is too low; half the window divided by the size of one step keeps a small window from filling up.
 */
fun stepRounds(ctx: Int, resultChars: Int, chars: Int): Int = (ctx.coerceAtLeast(8_192) / 2 / (minOf(resultChars, chars) * 10 / 36 + 60)).coerceIn(4, 30)

/** What one delegated sub-agent may spend. Derived from the parent's budget so a small window gives a small worker. */
data class SubBudget(val rounds: Int, val tokens: Int, val answerChars: Int, val resultChars: Int, val maxOut: Int) {
    companion object {
        fun of(b: Budget) = SubBudget(
            rounds = minOf(b.maxRounds, 4),
            tokens = minOf(b.compactAt * 2, 40_000),
            answerChars = 1_200,
            resultChars = minOf(b.toolResultChars, 6_000),
            maxOut = minOf(b.maxOut ?: 1_024, 1_024),
        )
        const val MAX_AGENTS = 3
    }
}

/** What one research run may spend: sources, parallelism, wall time and tokens across every call it makes. */
data class ResearchBudget(
    val maxQueries: Int = 6,
    val perQuery: Int = 2,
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
