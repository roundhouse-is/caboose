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
    fun dbIsBumpedToVersion56WithWatchMoves() {
        val src = File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(src.contains("version = 56,"))
        assertTrue(src.contains("app.caboose.watch.WATCH_MOVE"))
        assertTrue(src.contains("app.caboose.watch.WATCH_FOLLOW_UP_MOVE"))
        assertTrue(src.contains("app.caboose.watch.WATCH_ENTITY_FACTS_MOVE"))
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
    fun migration55To56OnlyAddsEntityStatusAndFactsColumns() {
        assertEquals(
            listOf(
                "ALTER TABLE `watches` ADD COLUMN `entityStatusJson` TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE `watch_events` ADD COLUMN `entityFactsJson` TEXT NOT NULL DEFAULT ''",
            ),
            MIGRATION_WATCHES_55_56,
        )
        assertTrue(MIGRATION_WATCHES_55_56.none { "DROP" in it || "DELETE FROM" in it })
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
            entityStatusJson = WatchEntityStatus(
                facts = listOf(
                    WatchEntityFact("Gate", "Gate B14"),
                    WatchEntityFact("Status", "Landed"),
                    WatchEntityFact("Arrival", "17:42"),
                    WatchEntityFact("Terminal", "Terminal 1"),
                    WatchEntityFact("Extra", "Dropped"),
                ),
                checkedAt = 1_700_000_000_000L,
            ).encode(),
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
            entityFactsJson = "[{\"label\":\"Belt\",\"value\":\"Belt 4\"},{\"label\":\"Status\",\"value\":\"Final\"},{\"label\":\"Score\",\"value\":\"2-1\"}]",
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
        val cleanStatus = WatchEntityStatus.of(copy.watches.single().entityStatusJson)!!
        assertEquals(
            listOf(
                WatchEntityFact("Status", "Landed"),
                WatchEntityFact("Arrival", "17:42"),
                WatchEntityFact("Terminal", "Terminal 1"),
            ),
            cleanStatus.facts,
        )
        assertEquals(
            listOf(
                WatchEntityFact("Status", "Final"),
                WatchEntityFact("Score", "2-1"),
            ),
            WatchEntityFacts.of(copy.events.single().entityFactsJson),
        )

        // Legacy backup JSON without entityStatusJson/entityFactsJson decodes cleanly.
        val legacyJson = """{"watches":[{"id":2,"title":"NV 412","goal":"Status","createdAt":1,"updatedAt":1}],"sources":[],"events":[{"id":3,"watchId":2,"kind":"fyi","sourceKind":"external","title":"Update","checkedAt":1}]}"""
        val decoded = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(WatchCopy.serializer(), legacyJson)
        assertEquals("", decoded.watches.single().entityStatusJson)
        assertEquals("", decoded.events.single().entityFactsJson)
    }
}
