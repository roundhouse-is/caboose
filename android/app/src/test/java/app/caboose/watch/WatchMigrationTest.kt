package app.caboose.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Verifies Room migration 53 -> 54 SQL hygiene and [WatchCopy] backup invariants without raw HTML. */
class WatchMigrationTest {
    @Test
    fun migrationCreatesOnlyExpectedTablesAndNeverDrops() {
        val creates = MIGRATION_WATCHES.filter { it.startsWith("CREATE TABLE") }
        assertEquals(3, creates.size)
        val tables = creates.map { Regex("`(\\w+)`").find(it)!!.groupValues[1] }
        assertEquals(listOf("watches", "watch_sources", "watch_events"), tables)
        assertTrue(MIGRATION_WATCHES.all { it.startsWith("CREATE ") && "IF NOT EXISTS" in it })
        assertTrue(MIGRATION_WATCHES.none { "DROP" in it || "DELETE FROM" in it })
        assertTrue(MIGRATION_WATCHES.any { "FOREIGN KEY(`watchId`) REFERENCES `watches`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" in it })
    }

    @Test
    fun dbIsBumpedToVersion55WithWatchMoves() {
        val src = File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(src.contains("version = 55,"))
        assertTrue(src.contains("app.caboose.watch.WATCH_MOVE"))
        assertTrue(src.contains("app.caboose.watch.WATCH_FOLLOW_UP_MOVE"))
        assertTrue(src.contains("app.caboose.watch.WatchRow::class"))
        assertTrue(src.contains("app.caboose.watch.WatchSourceRow::class"))
        assertTrue(src.contains("app.caboose.watch.WatchEventRow::class"))
        assertFalse(src.contains("fallbackToDestructiveMigration("))
    }

    @Test
    fun migration54To55OnlyAddsFollowUpColumn() {
        assertEquals(listOf("ALTER TABLE `watch_events` ADD COLUMN `followUpJson` TEXT NOT NULL DEFAULT ''"), MIGRATION_WATCHES_54_55)
        assertTrue(MIGRATION_WATCHES_54_55.none { "DROP" in it || "DELETE FROM" in it })
    }

    @Test
    fun backupCopySanitizesSnapshotsQuotesAndSummaries() {
        val watch = WatchRow(
            id = 1L,
            title = "Müller Café Straße 東京",
            goal = "Hours",
            createdAt = 1L,
            updatedAt = 1L,
            toldSummariesJson = WatchTextNorm.encodeStringList((1..30).map { "Summary $it" }, 30),
        )
        val src = WatchSourceRow(
            id = 1L,
            watchId = 1L,
            slot = WatchSourceSlot.OFFICIAL,
            url = "https://kestrel.example/log/winter",
            contentHash = "a".repeat(64),
            baselineSnapshot = "<h1>Large local snapshot</h1>",
        )
        val ev = WatchEventRow(
            id = 1L,
            watchId = 1L,
            kind = WatchEventKind.FYI,
            sourceKind = WatchSourceKind.OFFICIAL,
            title = "Update",
            quote = "x".repeat(WatchLimits.MAX_QUOTE_CHARS + 50),
            actionQuote = "y".repeat(WatchLimits.MAX_QUOTE_CHARS + 50),
            checkedAt = 1L,
            followUpJson = WatchFollowUp(
                pagesChecked = listOf("1", "2", "3", "4"),
                summary = "s".repeat(WatchLimits.MAX_FOLLOW_UP_SUMMARY_CHARS + 50),
                mailSubject = "m".repeat(WatchLimits.MAX_MAIL_SUBJECT_CHARS + 50),
                mailBody = "b".repeat(WatchLimits.MAX_MAIL_BODY_CHARS + 50),
            ).encode(),
        )
        val copy = WatchCopy.sanitize(listOf(watch), listOf(src), listOf(ev))
        assertEquals("", copy.sources.single().baselineSnapshot)
        assertEquals(WatchLimits.MAX_TOLD_SUMMARIES, WatchTextNorm.decodeStringList(copy.watches.single().toldSummariesJson).size)
        assertEquals(WatchLimits.MAX_QUOTE_CHARS, copy.events.single().quote.length)
        assertEquals(WatchLimits.MAX_QUOTE_CHARS, copy.events.single().actionQuote.length)
        val cleanFollowUp = WatchFollowUp.of(copy.events.single().followUpJson)!!
        assertEquals(WatchLimits.MAX_FOLLOW_UP_PAGES, cleanFollowUp.pagesChecked.size)
        assertEquals(WatchLimits.MAX_FOLLOW_UP_SUMMARY_CHARS, cleanFollowUp.summary.length)
        assertEquals(WatchLimits.MAX_MAIL_SUBJECT_CHARS, cleanFollowUp.mailSubject.length)
        assertEquals(WatchLimits.MAX_MAIL_BODY_CHARS, cleanFollowUp.mailBody.length)
    }
}
