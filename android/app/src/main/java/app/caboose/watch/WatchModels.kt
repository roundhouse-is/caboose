package app.caboose.watch

import app.caboose.shop.WatchRules
import kotlinx.serialization.Serializable

object WatchType {
    const val PAGE = "page"
    const val TOPIC = "topic"
    const val COMPOUND = "compound"
    const val ENTITY = "entity"
    const val PRICE = "price"

    val nonPrice = setOf(PAGE, TOPIC, COMPOUND, ENTITY)
    val all = setOf(PAGE, TOPIC, COMPOUND, ENTITY, PRICE)

    fun label(type: String): String = when (type) {
        PAGE -> "Page"
        TOPIC -> "Topic"
        COMPOUND -> "Compound"
        ENTITY -> "Entity"
        PRICE -> "Price"
        else -> "Page"
    }
}

object WatchState {
    const val DRAFT = "draft"
    const val READING = "reading"
    const val ON = "on"
    const val ON_OPEN = "on_open"
    const val NEW = "new"
    const val NEEDS_YOU = "needs_you"
    const val PAUSED = "paused"
    const val SNOOZED = "snoozed"
    const val BLOCKED = "blocked"
    const val FAILED = "failed"
    const val ENDED = "ended"
    const val ARCHIVED = "archived"

    val activeCapStates = setOf(READING, ON, ON_OPEN, NEW, NEEDS_YOU, SNOOZED, BLOCKED, FAILED)
    val nonPollingStates = setOf(DRAFT, PAUSED, ENDED, ARCHIVED, ON_OPEN, BLOCKED)
    val yourTurnStates = setOf(NEEDS_YOU, BLOCKED, FAILED)
    val terminalStates = setOf(ENDED, ARCHIVED)

    fun lampWord(state: String): String = when (state) {
        DRAFT -> "DRAFT"
        READING -> "READING"
        ON -> "ON"
        ON_OPEN -> "ON OPEN"
        NEW -> "NEW"
        NEEDS_YOU -> "ACTION"
        PAUSED -> "PAUSED"
        SNOOZED -> "SNOOZED"
        BLOCKED -> "BLOCKED"
        FAILED -> "FAILED"
        ENDED -> "ENDED"
        ARCHIVED -> "PAST"
        else -> "ON"
    }
}

object WatchSourceSlot {
    const val OFFICIAL = "official"
    const val FEED = "feed"
    const val EXTERNAL = "external"
}

object WatchSourceState {
    const val ON = "on"
    const val ON_OPEN = "on_open"
    const val BLOCKED = "blocked"
    const val FAILED = "failed"
    const val ENDED = "ended"
}

object WatchEventKind {
    const val BASELINE = "baseline"
    const val FYI = "fyi"
    const val ACTION = "action"
    const val BLOCKED = "blocked"
    const val FAILED = "failed"
    const val ENDED = "ended"
    const val CHECK_IN = "check_in"
}

object WatchSourceKind {
    const val OFFICIAL = "official"
    const val EXTERNAL = "external"
    const val MAIL = "mail"
}

object WatchNotifyPolicy {
    const val ESSENTIAL = "essential"
    const val ACTION_ONLY = "action_only"
    const val QUIET = "quiet"
}

object WatchFollowUpMode {
    const val REPORT = "report"
    const val REPORT_DEEP = "report_deep"
}

object WatchTerminal {
    const val LANDED = "landed"
    const val FINAL = "final"
    const val CANCELLED = "cancelled"
    const val GONE = "gone"
    const val STOPPED = "stopped"

    val entityEnded = setOf(LANDED, FINAL, CANCELLED)
}

object WatchFault {
    const val ROBOTS = "robots"
    const val CLOSED = "closed"
    const val THIN_SPA = "thin_spa"
    const val LOGIN = "login"
    const val PAYWALL = "paywall"
    const val CAPTCHA = "captcha"
    const val GONE = "gone"
    const val OFFLINE = "offline"
    const val HTTP_ERROR = "http_error"

    val blockedFaults = setOf(LOGIN, PAYWALL, CAPTCHA)
    val onOpenFaults = setOf(ROBOTS, CLOSED, THIN_SPA)
}

object WatchLimits {
    const val MAX_ACTIVE_NON_PRICE = 15
    const val MAX_DIFF_BYTES = 30 * 1024
    const val MAX_SNAPSHOT_BYTES = 64 * 1024
    const val MAX_SECTION_HASHES_BYTES = 64 * 1024
    const val MAX_NEW_PAGES_PER_SEARCH = 3
    const val MAX_TOLD_SUMMARIES = 20
    const val MAX_SEEN_URLS = 200
    const val MAX_SEEN_FINGERPRINTS = 200
    const val MAX_SEEN_ITEMS = 200
    const val MAX_QUOTE_CHARS = 400
    const val MAX_QUERY_CHARS = 400
    const val MAX_FOLLOW_UP_PAGES = 3
    const val MAX_FOLLOW_UP_SEARCHES = 1
    const val MAX_FOLLOW_UP_SUMMARY_CHARS = 300
    const val MAX_MAIL_SUBJECT_CHARS = 160
    const val MAX_MAIL_BODY_CHARS = 1000
    const val STILL_QUIET_MONTHS = 3L
    const val STILL_AGE_MONTHS = 6L
    const val MAX_ENTITY_FACTS = 3
    const val MAX_ENTITY_FACT_LABEL_CHARS = 24
    const val MAX_ENTITY_FACT_VALUE_CHARS = 48
    const val THIN_TEXT_CHARS = 200
    const val MAX_TRANSIENT_FAILURES = 3
    const val FAILED_AFTER_MS = 48L * 3_600_000L
    const val GONE_CONSECUTIVE_DAYS = 2
    const val QUIET_START_HOUR = 22
    const val QUIET_END_HOUR = 7
    const val DEFAULT_OPEN_REFRESH_MS = 12L * 3_600_000L
    const val DAILY_POLL_MS = 20L * 3_600_000L
    const val EVENT_DAY_INTERVAL_HOURS = 3
    const val EVENT_DAY_INTERVAL_MS = EVENT_DAY_INTERVAL_HOURS * 3_600_000L
    const val EVENT_END_GRACE_MS = 24L * 3_600_000L
    const val ARCHIVE_AFTER_MS = 7L * 86_400_000L
    const val SEMANTIC_GOAL_THRESHOLD = WatchRules.SURE
    const val SAME_EVENT_THRESHOLD = 0.7
    const val FINGERPRINT_HAMMING_LIMIT = 4
    const val TITLE_JACCARD_LIMIT = 0.85
    const val IOS_ROUND_ROBIN_MIN = 3
    const val IOS_ROUND_ROBIN_MAX = 5
    const val IOS_PLANNED_NOTICES_CEILING = 64
    const val RUN_TIMES_KIND_WATCHING = "watching"
    const val ON_TIME_MINUTES = 15
    const val RUN_TIMES_KEPT_DAYS = 30
    const val RUN_TIMES_MOST = 4_000
}

@Serializable
data class WatchSummary(
    val id: Long,
    val title: String,
    val goal: String,
    val kind: String,
    val state: String,
    val notifyPolicy: String = WatchNotifyPolicy.ESSENTIAL,
    val followUpMode: String = WatchFollowUpMode.REPORT,
    val externalEnabled: Boolean = false,
    val snoozeUntil: Long = 0,
    val eventStartAt: Long = 0,
    val eventEndAt: Long = 0,
    val eventDayChecks: Boolean = false,
    val terminalState: String = "",
    val chatId: String? = null,
    val folderId: Long = 0,
    val stillAt: Long = 0,
    val createdAt: Long = 0,
    val lastAttemptedAt: Long = 0,
    val lastCheckedAt: Long = 0,
    val endedAt: Long = 0,
    val consecutiveFailures: Int = 0,
    val firstFailureAt: Long = 0,
    val entityStatus: WatchEntityStatus? = null,
)

@Serializable
data class WatchEntityFact(
    val label: String,
    val value: String,
)

@Serializable
data class WatchEntityStatus(
    val facts: List<WatchEntityFact> = emptyList(),
    val checkedAt: Long = 0L,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun of(raw: String): WatchEntityStatus? {
            if (raw.isBlank()) return null
            val parsed = runCatching { json.decodeFromString(serializer(), raw) }.getOrNull() ?: return null
            val clean = WatchEntityFacts.sanitize(parsed.facts)
            return if (clean.isEmpty()) null else WatchEntityStatus(facts = clean, checkedAt = parsed.checkedAt.coerceAtLeast(0L))
        }
    }
}

@Serializable
data class WatchSourceSummary(
    val id: Long,
    val watchId: Long,
    val slot: String,
    val url: String = "",
    val query: String = "",
    val discoveredFeedUrl: String = "",
    val discoveredIndexUrl: String = "",
    val state: String = WatchSourceState.ON,
    val etag: String = "",
    val lastModified: String = "",
    val contentHash: String = "",
    val lastFault: String = "",
    val goneSinceDay: String = "",
    val consecutiveFailures: Int = 0,
    val firstFailureAt: Long = 0,
    val lastCheckedAt: Long = 0,
    val lastAttemptedAt: Long = 0,
)

@Serializable
data class WatchFollowUp(
    val mode: String = WatchFollowUpMode.REPORT_DEEP,
    val ranAt: Long = 0L,
    val pagesChecked: List<String> = emptyList(),
    val searchQuery: String = "",
    val summary: String = "",
    val actionUrl: String = "",
    val actionUrlLabel: String = "",
    val dueDay: String = "",
    val mailTo: String = "",
    val mailSubject: String = "",
    val mailBody: String = "",
    val skippedReason: String = "",
) {
    val hasMailDraft: Boolean get() = mailSubject.isNotBlank() || mailBody.isNotBlank()
    val hasNextStep: Boolean get() = actionUrl.isNotBlank() || dueDay.isNotBlank() || hasMailDraft
    val hasContent: Boolean get() = skippedReason.isNotBlank() || summary.isNotBlank() || hasNextStep
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun of(raw: String): WatchFollowUp? =
            if (raw.isBlank()) null else runCatching { json.decodeFromString(serializer(), raw) }.getOrNull()
    }
}

@Serializable
data class WatchEventSummary(
    val id: Long = 0,
    val watchId: Long,
    val sourceId: Long = 0,
    val kind: String,
    val sourceKind: String,
    val title: String,
    val quote: String = "",
    val actionQuote: String = "",
    val url: String = "",
    val host: String = "",
    val pageDate: String = "",
    val checkedAt: Long,
    val dueDay: String = "",
    val dedupKey: String = "",
    val fingerprint: String = "",
    val morningKey: String = "",
    val readAt: Long = 0,
    val doneAt: Long = 0,
    val notifiedAt: Long = 0,
    val followUp: WatchFollowUp? = null,
    val entityFacts: List<WatchEntityFact> = emptyList(),
)
