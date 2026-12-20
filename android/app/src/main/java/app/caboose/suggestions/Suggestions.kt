package app.caboose.suggestions

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

enum class SuggestionKind(val id: String) {
    Search("search"),
    Mail("mail"),
    Notices("notices"),
    Backup("backup"),
    Second("second"),
    Folder("folder"),
    Voice("voice"),
    Gifts("gifts"),
    ;

    companion object {
        fun of(id: String): SuggestionKind? = entries.firstOrNull { it.id == id }
    }
}

enum class SuggestionStatus(val id: String) {
    Shown("shown"),
    Accepted("accepted"),
    Declined("declined"),
}

enum class SuggestionSurface(val id: String) {
    Chat("chat"),
    Live("live"),
    ScheduledRun("scheduled_run"),
    Notice("notice"),
    Widget("widget"),
    ;

    companion object {
        fun of(id: String): SuggestionSurface? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
data class SuggestionRecord(
    val kind: String,
    val offeredAt: Long,
    val chatId: String = "",
    val messageId: String = "",
    val status: String = SuggestionStatus.Shown.id,
)

/**
 * Single ledger of every suggestion kind offered on this phone.
 * Rules match shared test vectors in `offers.json`.
 */
@Serializable
data class SuggestionLedger(
    val records: List<SuggestionRecord> = emptyList(),
) {
    fun record(kind: String): SuggestionRecord? = records.firstOrNull { it.kind == kind }

    fun hasKind(kind: String): Boolean = records.any { it.kind == kind }

    fun consecutiveDeclines(): Int {
        var streak = 0
        for (r in records.sortedBy { it.offeredAt }.asReversed()) {
            when (r.status) {
                SuggestionStatus.Declined.id -> streak++
                SuggestionStatus.Accepted.id -> break
            }
        }
        return streak
    }

    fun weeklyLimit(): Int =
        if (consecutiveDeclines() >= 2) SuggestionRules.REDUCED_WEEKLY_LIMIT else SuggestionRules.WEEKLY_LIMIT

    fun offeredToday(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return records.any { Instant.ofEpochMilli(it.offeredAt).atZone(zone).toLocalDate() == today }
    }

    fun offeredInLastSevenDays(nowMs: Long): Int =
        records.count { it.offeredAt <= nowMs && nowMs - it.offeredAt < SuggestionRules.SEVEN_DAYS_MS }

    fun recordShown(kind: String, offeredAt: Long, chatId: String, messageId: String): SuggestionLedger {
        if (hasKind(kind)) return this
        return copy(records = records + SuggestionRecord(kind, offeredAt, chatId, messageId, SuggestionStatus.Shown.id))
    }

    fun decline(kind: String, nowMs: Long, chatId: String = "", messageId: String = ""): SuggestionLedger =
        updateStatus(kind, SuggestionStatus.Declined.id, nowMs, chatId, messageId)

    fun accept(kind: String, nowMs: Long, chatId: String = "", messageId: String = ""): SuggestionLedger =
        updateStatus(kind, SuggestionStatus.Accepted.id, nowMs, chatId, messageId)

    private fun updateStatus(kind: String, status: String, nowMs: Long, chatId: String, messageId: String): SuggestionLedger {
        val existing = record(kind)
        val next = if (existing == null) {
            records + SuggestionRecord(kind, nowMs, chatId, messageId, status)
        } else {
            records.map { if (it.kind == kind) it.copy(status = status) else it }
        }
        return copy(records = next)
    }
}

data class SuggestionContext(
    val suggestionsEnabled: Boolean = true,
    val relevant: Boolean,
    val alreadySetUp: Boolean,
    val canWork: Boolean,
    val isNewestAnswer: Boolean,
    val hasCompletedFirstAnswer: Boolean,
    val temporary: Boolean,
    val surface: SuggestionSurface = SuggestionSurface.Chat,
    val answering: Boolean = false,
    val approvalWaiting: Boolean = false,
    val researchRunning: Boolean = false,
    val runGoing: Boolean = false,
    val composerTextNotEmpty: Boolean = false,
    val composerFocused: Boolean = false,
    val chatId: String = "",
    val messageId: String = "",
    val alreadyHasCardOnAnswer: Boolean = false,
)

data class SuggestionDecision(
    val shown: Boolean,
    val countsAsNewOffer: Boolean,
)

object SuggestionRules {
    const val DAILY_LIMIT = 1
    const val WEEKLY_LIMIT = 2
    const val REDUCED_WEEKLY_LIMIT = 1
    const val SEVEN_DAYS_MS = 7L * 86_400_000L

    fun isCounted(itemKind: String): Boolean = SuggestionKind.of(itemKind) != null

    fun mayConsider(
        ledger: SuggestionLedger,
        kind: SuggestionKind,
        suggestionsEnabled: Boolean,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!suggestionsEnabled) return false
        if (ledger.hasKind(kind.id)) return false
        if (ledger.offeredToday(nowMs, zone)) return false
        return ledger.offeredInLastSevenDays(nowMs) < ledger.weeklyLimit()
    }

    fun evaluate(
        ledger: SuggestionLedger,
        kind: SuggestionKind,
        ctx: SuggestionContext,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SuggestionDecision {
        if (!ctx.suggestionsEnabled || !ctx.relevant || ctx.alreadySetUp || !ctx.canWork) {
            return SuggestionDecision(shown = false, countsAsNewOffer = false)
        }
        if (!ctx.isNewestAnswer || !ctx.hasCompletedFirstAnswer || ctx.temporary || ctx.surface != SuggestionSurface.Chat) {
            return SuggestionDecision(shown = false, countsAsNewOffer = false)
        }
        if (ctx.answering || ctx.approvalWaiting || ctx.researchRunning || ctx.runGoing || ctx.composerTextNotEmpty || ctx.composerFocused) {
            return SuggestionDecision(shown = false, countsAsNewOffer = false)
        }
        val existing = ledger.record(kind.id)
        if (existing != null) {
            val keepUnderAnswer = existing.status == SuggestionStatus.Shown.id &&
                existing.chatId == ctx.chatId &&
                existing.messageId == ctx.messageId &&
                !ctx.alreadyHasCardOnAnswer
            return SuggestionDecision(shown = keepUnderAnswer, countsAsNewOffer = false)
        }
        if (ctx.alreadyHasCardOnAnswer) return SuggestionDecision(shown = false, countsAsNewOffer = false)
        if (ctx.chatId.isNotEmpty() && ctx.messageId.isNotEmpty() && ledger.records.any {
                it.chatId == ctx.chatId && it.messageId == ctx.messageId && it.status == SuggestionStatus.Shown.id
            }
        ) {
            return SuggestionDecision(shown = false, countsAsNewOffer = false)
        }
        if (ledger.offeredToday(nowMs, zone)) return SuggestionDecision(shown = false, countsAsNewOffer = false)
        if (ledger.offeredInLastSevenDays(nowMs) >= ledger.weeklyLimit()) {
            return SuggestionDecision(shown = false, countsAsNewOffer = false)
        }
        return SuggestionDecision(shown = true, countsAsNewOffer = true)
    }
}
