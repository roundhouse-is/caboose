package app.caboose.watch

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Standing watch persistence tables (`watches`, `watch_sources`, `watch_events`).
 * Backups export config, URLs, compact hashes, and short quotes only (never raw HTML or [WatchSourceRow.baselineSnapshot]).
 */
@Entity(
    tableName = "watches",
    indices = [Index("state"), Index("folderId")],
)
@Serializable
data class WatchRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val goal: String,
    val kind: String = WatchType.PAGE,
    val state: String = WatchState.DRAFT,
    @ColumnInfo(defaultValue = "essential") val notifyPolicy: String = WatchNotifyPolicy.ESSENTIAL,
    @ColumnInfo(defaultValue = "report") val followUpMode: String = WatchFollowUpMode.REPORT,
    @ColumnInfo(defaultValue = "0") val externalEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "0") val snoozeUntil: Long = 0,
    @ColumnInfo(defaultValue = "0") val eventStartAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val eventEndAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val eventDayChecks: Boolean = false,
    @ColumnInfo(defaultValue = "") val terminalState: String = "",
    val chatId: String? = null,
    @ColumnInfo(defaultValue = "0") val folderId: Long = 0,
    @ColumnInfo(defaultValue = "0") val stillAt: Long = 0,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val lastAttemptedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val lastCheckedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val endedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val lastRunState: String = "",
    @ColumnInfo(defaultValue = "0") val consecutiveFailures: Int = 0,
    @ColumnInfo(defaultValue = "0") val firstFailureAt: Long = 0,
    @ColumnInfo(defaultValue = "[]") val toldSummariesJson: String = "[]",
    @ColumnInfo(defaultValue = "[]") val seenUrlsJson: String = "[]",
    @ColumnInfo(defaultValue = "[]") val seenFingerprintsJson: String = "[]",
    /** Optional latest verified entity status snapshot JSON (`facts` + `checkedAt`). */
    @ColumnInfo(defaultValue = "") val entityStatusJson: String = "",
) {
    fun toSummary(): WatchSummary = WatchSummary(
        id = id,
        title = title,
        goal = goal,
        kind = kind,
        state = state,
        notifyPolicy = notifyPolicy,
        followUpMode = followUpMode,
        externalEnabled = externalEnabled,
        snoozeUntil = snoozeUntil,
        eventStartAt = eventStartAt,
        eventEndAt = eventEndAt,
        eventDayChecks = eventDayChecks,
        terminalState = terminalState,
        chatId = chatId,
        folderId = folderId,
        stillAt = stillAt,
        createdAt = createdAt,
        lastAttemptedAt = lastAttemptedAt,
        lastCheckedAt = lastCheckedAt,
        endedAt = endedAt,
        consecutiveFailures = consecutiveFailures,
        firstFailureAt = firstFailureAt,
        entityStatus = WatchEntityStatus.of(entityStatusJson),
    )
}

@Entity(
    tableName = "watch_sources",
    foreignKeys = [ForeignKey(entity = WatchRow::class, parentColumns = ["id"], childColumns = ["watchId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("watchId")],
)
@Serializable
data class WatchSourceRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long,
    val slot: String,
    @ColumnInfo(defaultValue = "") val url: String = "",
    @ColumnInfo(defaultValue = "") val query: String = "",
    @ColumnInfo(defaultValue = "") val discoveredFeedUrl: String = "",
    @ColumnInfo(defaultValue = "") val discoveredIndexUrl: String = "",
    @ColumnInfo(defaultValue = "on") val state: String = WatchSourceState.ON,
    @ColumnInfo(defaultValue = "") val etag: String = "",
    @ColumnInfo(defaultValue = "") val lastModified: String = "",
    @ColumnInfo(defaultValue = "") val contentHash: String = "",
    @ColumnInfo(defaultValue = "{}") val sectionHashesJson: String = "{}",
    /** Local-only normalized text snapshot (<=64 KB). Cleared in backups so restore triggers silent re-baseline + last-20 check. */
    @ColumnInfo(defaultValue = "") val baselineSnapshot: String = "",
    @ColumnInfo(defaultValue = "[]") val seenItemIdsJson: String = "[]",
    @ColumnInfo(defaultValue = "") val goneSinceDay: String = "",
    @ColumnInfo(defaultValue = "0") val consecutiveFailures: Int = 0,
    @ColumnInfo(defaultValue = "0") val firstFailureAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val lastCheckedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val lastAttemptedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val lastFault: String = "",
) {
    fun toSummary(): WatchSourceSummary = WatchSourceSummary(
        id = id,
        watchId = watchId,
        slot = slot,
        url = url,
        query = query,
        discoveredFeedUrl = discoveredFeedUrl,
        discoveredIndexUrl = discoveredIndexUrl,
        state = state,
        etag = etag,
        lastModified = lastModified,
        contentHash = contentHash,
        lastFault = lastFault,
        goneSinceDay = goneSinceDay,
        consecutiveFailures = consecutiveFailures,
        firstFailureAt = firstFailureAt,
        lastCheckedAt = lastCheckedAt,
        lastAttemptedAt = lastAttemptedAt,
    )
}

@Entity(
    tableName = "watch_events",
    foreignKeys = [ForeignKey(entity = WatchRow::class, parentColumns = ["id"], childColumns = ["watchId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("watchId")],
)
@Serializable
data class WatchEventRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long,
    @ColumnInfo(defaultValue = "0") val sourceId: Long = 0,
    val kind: String,
    val sourceKind: String,
    val title: String,
    @ColumnInfo(defaultValue = "") val quote: String = "",
    @ColumnInfo(defaultValue = "") val actionQuote: String = "",
    @ColumnInfo(defaultValue = "") val url: String = "",
    @ColumnInfo(defaultValue = "") val host: String = "",
    @ColumnInfo(defaultValue = "") val pageDate: String = "",
    val checkedAt: Long,
    @ColumnInfo(defaultValue = "") val dueDay: String = "",
    @ColumnInfo(defaultValue = "") val dedupKey: String = "",
    @ColumnInfo(defaultValue = "") val fingerprint: String = "",
    @ColumnInfo(defaultValue = "") val morningKey: String = "",
    @ColumnInfo(defaultValue = "0") val readAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val doneAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val notifiedAt: Long = 0,
    /** Optional bounded read-only follow-up preparation stored as JSON (no raw HTML). */
    @ColumnInfo(defaultValue = "") val followUpJson: String = "",
    /** Optional verified entity status facts JSON array (`[{"label":"...","value":"..."}]`). */
    @ColumnInfo(defaultValue = "") val entityFactsJson: String = "",
) {
    fun toSummary(): WatchEventSummary = WatchEventSummary(
        id = id,
        watchId = watchId,
        sourceId = sourceId,
        kind = kind,
        sourceKind = sourceKind,
        title = title,
        quote = quote,
        actionQuote = actionQuote,
        url = url,
        host = host,
        pageDate = pageDate,
        checkedAt = checkedAt,
        dueDay = dueDay,
        dedupKey = dedupKey,
        fingerprint = fingerprint,
        morningKey = morningKey,
        readAt = readAt,
        doneAt = doneAt,
        notifiedAt = notifiedAt,
        followUp = WatchFollowUp.of(followUpJson),
        entityFacts = WatchEntityFacts.of(entityFactsJson),
    )
}

@Serializable
data class WatchCopy(
    val watches: List<WatchRow> = emptyList(),
    val sources: List<WatchSourceRow> = emptyList(),
    val events: List<WatchEventRow> = emptyList(),
) {
    companion object {
        /** Strips local-only baseline snapshots, caps section hashes and quotes, and never carries raw HTML. */
        fun sanitize(
            watches: List<WatchRow>,
            sources: List<WatchSourceRow>,
            events: List<WatchEventRow>,
        ): WatchCopy {
            val ids = watches.mapTo(HashSet()) { it.id }
            val cleanWatches = watches.map { w ->
                w.copy(
                    toldSummariesJson = WatchTextNorm.encodeStringList(
                        WatchTextNorm.decodeStringList(w.toldSummariesJson),
                        WatchLimits.MAX_TOLD_SUMMARIES,
                    ),
                    seenUrlsJson = WatchTextNorm.encodeStringList(
                        WatchTextNorm.decodeStringList(w.seenUrlsJson),
                        WatchLimits.MAX_SEEN_URLS,
                    ),
                    seenFingerprintsJson = WatchTextNorm.encodeStringList(
                        WatchTextNorm.decodeStringList(w.seenFingerprintsJson),
                        WatchLimits.MAX_SEEN_FINGERPRINTS,
                    ),
                    entityStatusJson = WatchEntityStatus.of(w.entityStatusJson)?.encode().orEmpty(),
                )
            }
            val cleanSources = sources.filter { it.watchId in ids }.map { s ->
                s.copy(
                    baselineSnapshot = "",
                    sectionHashesJson = WatchTextNorm.encodeSectionHashes(
                        WatchTextNorm.decodeSectionHashes(s.sectionHashesJson),
                    ),
                    seenItemIdsJson = WatchTextNorm.encodeStringList(
                        WatchTextNorm.decodeStringList(s.seenItemIdsJson),
                        WatchLimits.MAX_SEEN_ITEMS,
                    ),
                )
            }
            val cleanEvents = events.filter { it.watchId in ids }.map { e ->
                val cleanFollowUp = WatchFollowUp.of(e.followUpJson)?.let { f ->
                    f.copy(
                        pagesChecked = f.pagesChecked.take(WatchLimits.MAX_FOLLOW_UP_PAGES),
                        searchQuery = f.searchQuery.take(WatchLimits.MAX_QUERY_CHARS),
                        summary = f.summary.take(WatchLimits.MAX_FOLLOW_UP_SUMMARY_CHARS),
                        actionUrl = f.actionUrl.take(500),
                        actionUrlLabel = f.actionUrlLabel.take(60),
                        mailTo = f.mailTo.take(200),
                        mailSubject = f.mailSubject.take(WatchLimits.MAX_MAIL_SUBJECT_CHARS),
                        mailBody = f.mailBody.take(WatchLimits.MAX_MAIL_BODY_CHARS),
                        skippedReason = f.skippedReason.take(200),
                    ).encode()
                }.orEmpty()
                e.copy(
                    title = e.title.take(200),
                    quote = e.quote.take(WatchLimits.MAX_QUOTE_CHARS),
                    actionQuote = e.actionQuote.take(WatchLimits.MAX_QUOTE_CHARS),
                    followUpJson = cleanFollowUp,
                    entityFactsJson = WatchEntityFacts.encode(WatchEntityFacts.of(e.entityFactsJson)),
                )
            }
            return WatchCopy(cleanWatches, cleanSources, cleanEvents)
        }
    }
}

@Dao
interface WatchDao {
    @Query("SELECT * FROM watches ORDER BY createdAt DESC, id DESC")
    fun watchesFlow(): Flow<List<WatchRow>>
    @Query("SELECT * FROM watches ORDER BY createdAt DESC, id DESC")
    suspend fun allWatches(): List<WatchRow>
    @Query("SELECT * FROM watches WHERE id = :id")
    suspend fun watch(id: Long): WatchRow?
    @Query("SELECT * FROM watches WHERE id = :id")
    fun watchFlow(id: Long): Flow<WatchRow?>
    @Query("SELECT COUNT(*) FROM watches WHERE kind != 'price' AND state IN ('reading', 'on', 'on_open', 'new', 'needs_you', 'snoozed', 'blocked', 'failed')")
    suspend fun activeNonPriceCount(): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWatch(w: WatchRow): Long
    @Update
    suspend fun updateWatch(w: WatchRow)
    @Query("UPDATE watches SET state = :state, updatedAt = :at WHERE id = :id")
    suspend fun setState(id: Long, state: String, at: Long)
    @Query("UPDATE watches SET state = :state, snoozeUntil = :until, updatedAt = :at WHERE id = :id")
    suspend fun setSnooze(id: Long, state: String, until: Long, at: Long)
    @Query("UPDATE watches SET chatId = :chatId, updatedAt = :at WHERE id = :id")
    suspend fun linkChat(id: Long, chatId: String, at: Long)
    @Query("UPDATE watches SET lastAttemptedAt = :at WHERE id = :id")
    suspend fun markAttempted(id: Long, at: Long)
    @Query("UPDATE watches SET followUpMode = :mode, updatedAt = :at WHERE id = :id")
    suspend fun setFollowUpMode(id: Long, mode: String, at: Long)
    @Query("UPDATE watches SET stillAt = :stillAt, updatedAt = :at WHERE id = :id")
    suspend fun setStillAt(id: Long, stillAt: Long, at: Long)
    @Query("DELETE FROM watches WHERE id = :id")
    suspend fun deleteWatch(id: Long)
    @Query("DELETE FROM watches")
    suspend fun clearWatches()

    @Query("SELECT * FROM watch_sources WHERE watchId = :watchId ORDER BY id")
    suspend fun sourcesOf(watchId: Long): List<WatchSourceRow>
    @Query("SELECT * FROM watch_sources WHERE watchId = :watchId ORDER BY id")
    fun sourcesOfFlow(watchId: Long): Flow<List<WatchSourceRow>>
    @Query("SELECT * FROM watch_sources ORDER BY id")
    suspend fun allSources(): List<WatchSourceRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSource(s: WatchSourceRow): Long
    @Update
    suspend fun updateSource(s: WatchSourceRow)
    @Query("DELETE FROM watch_sources WHERE watchId = :watchId")
    suspend fun deleteSourcesFor(watchId: Long)
    @Query("DELETE FROM watch_sources")
    suspend fun clearSources()

    @Query("SELECT * FROM watch_events WHERE watchId = :watchId ORDER BY checkedAt DESC, id DESC")
    suspend fun eventsOf(watchId: Long): List<WatchEventRow>
    @Query("SELECT * FROM watch_events WHERE watchId = :watchId ORDER BY checkedAt DESC, id DESC")
    fun eventsOfFlow(watchId: Long): Flow<List<WatchEventRow>>
    @Query("SELECT * FROM watch_events ORDER BY checkedAt DESC, id DESC")
    suspend fun allEvents(): List<WatchEventRow>
    @Query("SELECT * FROM watch_events WHERE notifiedAt = 0 ORDER BY checkedAt ASC, id ASC")
    suspend fun unnotifiedEvents(): List<WatchEventRow>
    @Query("SELECT * FROM watch_events WHERE kind = 'action' AND doneAt = 0 ORDER BY checkedAt DESC, id DESC")
    suspend fun openActionEvents(): List<WatchEventRow>
    @Query("SELECT * FROM watch_events WHERE kind = 'check_in' AND doneAt = 0 ORDER BY checkedAt DESC, id DESC")
    suspend fun openCheckInEvents(): List<WatchEventRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(e: WatchEventRow): Long
    @Query("UPDATE watch_events SET followUpJson = :json WHERE id = :id")
    suspend fun setFollowUp(id: Long, json: String)
    @Query("UPDATE watch_events SET readAt = :at WHERE watchId = :watchId AND readAt = 0")
    suspend fun markAllRead(watchId: Long, at: Long)
    @Query("UPDATE watch_events SET doneAt = :at, readAt = CASE WHEN readAt = 0 THEN :at ELSE readAt END WHERE id = :id")
    suspend fun markDone(id: Long, at: Long)
    @Query("UPDATE watch_events SET notifiedAt = :at WHERE id IN (:ids)")
    suspend fun markNotified(ids: List<Long>, at: Long)
    @Query("DELETE FROM watch_events")
    suspend fun clearEvents()

    @Transaction
    suspend fun copy(): WatchCopy = WatchCopy.sanitize(allWatches(), allSources(), allEvents())

    @Transaction
    suspend fun replace(copy: WatchCopy) {
        val clean = WatchCopy.sanitize(copy.watches, copy.sources, copy.events)
        clearEvents()
        clearSources()
        clearWatches()
        clean.watches.forEach { insertWatch(it) }
        clean.sources.forEach { insertSource(it) }
        clean.events.forEach { insertEvent(it) }
    }
}

/** The 53 to 54 migration. Matches what Room generates for [WatchRow], [WatchSourceRow], and [WatchEventRow]. */
internal val MIGRATION_WATCHES = listOf(
    "CREATE TABLE IF NOT EXISTS `watches` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `goal` TEXT NOT NULL, `kind` TEXT NOT NULL, `state` TEXT NOT NULL, `notifyPolicy` TEXT NOT NULL DEFAULT 'essential', `followUpMode` TEXT NOT NULL DEFAULT 'report', `externalEnabled` INTEGER NOT NULL DEFAULT 0, `snoozeUntil` INTEGER NOT NULL DEFAULT 0, `eventStartAt` INTEGER NOT NULL DEFAULT 0, `eventEndAt` INTEGER NOT NULL DEFAULT 0, `eventDayChecks` INTEGER NOT NULL DEFAULT 0, `terminalState` TEXT NOT NULL DEFAULT '', `chatId` TEXT, `folderId` INTEGER NOT NULL DEFAULT 0, `stillAt` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `lastAttemptedAt` INTEGER NOT NULL DEFAULT 0, `lastCheckedAt` INTEGER NOT NULL DEFAULT 0, `endedAt` INTEGER NOT NULL DEFAULT 0, `lastRunState` TEXT NOT NULL DEFAULT '', `consecutiveFailures` INTEGER NOT NULL DEFAULT 0, `firstFailureAt` INTEGER NOT NULL DEFAULT 0, `toldSummariesJson` TEXT NOT NULL DEFAULT '[]', `seenUrlsJson` TEXT NOT NULL DEFAULT '[]', `seenFingerprintsJson` TEXT NOT NULL DEFAULT '[]')",
    "CREATE INDEX IF NOT EXISTS `index_watches_state` ON `watches` (`state`)",
    "CREATE INDEX IF NOT EXISTS `index_watches_folderId` ON `watches` (`folderId`)",
    "CREATE TABLE IF NOT EXISTS `watch_sources` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `slot` TEXT NOT NULL, `url` TEXT NOT NULL DEFAULT '', `query` TEXT NOT NULL DEFAULT '', `discoveredFeedUrl` TEXT NOT NULL DEFAULT '', `discoveredIndexUrl` TEXT NOT NULL DEFAULT '', `state` TEXT NOT NULL DEFAULT 'on', `etag` TEXT NOT NULL DEFAULT '', `lastModified` TEXT NOT NULL DEFAULT '', `contentHash` TEXT NOT NULL DEFAULT '', `sectionHashesJson` TEXT NOT NULL DEFAULT '{}', `baselineSnapshot` TEXT NOT NULL DEFAULT '', `seenItemIdsJson` TEXT NOT NULL DEFAULT '[]', `goneSinceDay` TEXT NOT NULL DEFAULT '', `consecutiveFailures` INTEGER NOT NULL DEFAULT 0, `firstFailureAt` INTEGER NOT NULL DEFAULT 0, `lastCheckedAt` INTEGER NOT NULL DEFAULT 0, `lastAttemptedAt` INTEGER NOT NULL DEFAULT 0, `lastFault` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`watchId`) REFERENCES `watches`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_watch_sources_watchId` ON `watch_sources` (`watchId`)",
    "CREATE TABLE IF NOT EXISTS `watch_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `sourceId` INTEGER NOT NULL DEFAULT 0, `kind` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `title` TEXT NOT NULL, `quote` TEXT NOT NULL DEFAULT '', `actionQuote` TEXT NOT NULL DEFAULT '', `url` TEXT NOT NULL DEFAULT '', `host` TEXT NOT NULL DEFAULT '', `pageDate` TEXT NOT NULL DEFAULT '', `checkedAt` INTEGER NOT NULL, `dueDay` TEXT NOT NULL DEFAULT '', `dedupKey` TEXT NOT NULL DEFAULT '', `fingerprint` TEXT NOT NULL DEFAULT '', `morningKey` TEXT NOT NULL DEFAULT '', `readAt` INTEGER NOT NULL DEFAULT 0, `doneAt` INTEGER NOT NULL DEFAULT 0, `notifiedAt` INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(`watchId`) REFERENCES `watches`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_watch_events_watchId` ON `watch_events` (`watchId`)",
)

internal val WATCH_MOVE = object : Migration(53, 54) {
    override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_WATCHES.forEach { db.execSQL(it) } }
}

/** The 54 to 55 migration: stores optional bounded follow-up results directly on watch_events. */
internal val MIGRATION_WATCHES_54_55 = listOf(
    "ALTER TABLE `watch_events` ADD COLUMN `followUpJson` TEXT NOT NULL DEFAULT ''",
)

internal val WATCH_FOLLOW_UP_MOVE = object : Migration(54, 55) {
    override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_WATCHES_54_55.forEach { db.execSQL(it) } }
}

/** The 55 to 56 migration: stores optional verified entity status facts and watch snapshot. */
internal val MIGRATION_WATCHES_55_56 = listOf(
    "ALTER TABLE `watches` ADD COLUMN `entityStatusJson` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `watch_events` ADD COLUMN `entityFactsJson` TEXT NOT NULL DEFAULT ''",
)

internal val WATCH_ENTITY_FACTS_MOVE = object : Migration(55, 56) {
    override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_WATCHES_55_56.forEach { db.execSQL(it) } }
}
