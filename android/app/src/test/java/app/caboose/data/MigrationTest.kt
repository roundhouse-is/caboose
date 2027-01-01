package app.caboose.data

import app.caboose.agent.MIGRATION_6_7
import androidx.room.RoomOpenDelegate
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

/** Room refuses to open a database whose migrated tables differ from its own, so the migration is held to what Room writes for a new one. */
class MigrationTest {
    /** The statements Room runs to create the current schema, read from its generated code. */
    private fun created(): List<String> {
        val sql = mutableListOf<String>()
        val statement = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteStatement::class.java)) { _, m, _ -> if (m.name == "step") false else null } as SQLiteStatement
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteConnection::class.java)) { _, m, a -> if (m.name == "prepare") { sql += a[0] as String; statement } else null } as SQLiteConnection
        val open = AppDb_Impl::class.java.getDeclaredMethod("createOpenDelegate").apply { isAccessible = true }.invoke(AppDb_Impl()) as RoomOpenDelegate
        open.createAllTables(db)
        return sql
    }

    @Test fun theQueueTableIsTheOneRoomExpects() {
        val want = created().filter { "send_queue" in it }.toSet()
        assertEquals(2, want.size)
        assertEquals(want, MIGRATION_4_5.filter { it.startsWith("CREATE") }.toSet())
    }
    @Test fun theImageColumnsAreTheOnesRoomExpects() {
        val messages = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `messages`") }
        assertTrue(messages.endsWith(", `tiles` TEXT, `made` TEXT, `cost` REAL)"))
        assertTrue("ALTER TABLE `messages` ADD COLUMN `tiles` TEXT" in MIGRATION_4_5)
        assertEquals(listOf("ALTER TABLE `messages` ADD COLUMN `made` TEXT"), MIGRATION_6_7)
        assertEquals(listOf("ALTER TABLE `messages` ADD COLUMN `cost` REAL"), MIGRATION_7_8)
    }
    @Test fun theNotSuggestedTableIsTheOneRoomExpects() {
        assertEquals(created().filter { "`not_suggested`" in it }.toSet(), app.caboose.notforme.MIGRATION_NOT_SUGGESTED.toSet())
    }
    @Test fun theRunsTableIsTheOneRoomExpects() {
        val want = created().filter { "automation_runs" in it }.toSet()
        assertEquals(2, want.size)
        assertEquals(want, MIGRATION_5_6.filter { it.startsWith("CREATE") }.toSet())
    }
    @Test fun theBillsTableIsTheOneRoomExpects() = assertEquals(created().filter { "`bills`" in it }.toSet(), app.caboose.bills.MIGRATION_BILLS.toSet())
    @Test fun theTurnLogIsTheOneRoomExpects() {
        val want = created().filter { "turn_log" in it }.toSet()
        assertEquals(2, want.size)
        assertEquals(want, MIGRATION_8_9.toSet())
    }
    @Test fun theDocumentTablesAreTheOnesRoomExpects() {
        val want = created().filter { ("`documents`" in it || "`document_versions`" in it) && "`meanings`" !in it }.toSet()
        assertEquals(4, want.size)
        assertEquals(want, MIGRATION_9_10.toSet())
    }
    @Test fun theMeaningsAreTheOnesRoomExpectsAndGoWithWhatTheyAreAbout() {
        val want = created().filter { "`meanings`" in it }.toSet()
        assertEquals(4, want.size); assertEquals(want, MIGRATION_11_12.filter { it.startsWith("CREATE") }.toSet())
        for (t in listOf("messages", "documents", "memories")) assertTrue(t, "REFERENCES `$t`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" in MIGRATION_11_12.first())
    }
    @Test fun theRemindersAreTheOnesRoomExpects() = assertEquals(created().filter { "`reminders`" in it }, app.caboose.remind.MIGRATION_12_13)
    @Test fun theMeaningsOfChatsMoveBeforeTheirTableGoes() {
        val (move, drop) = MIGRATION_11_12.filterNot { it.startsWith("CREATE") }
        assertTrue(move.startsWith("INSERT INTO `meanings`") && move.endsWith("FROM `talk_meanings`")); assertEquals("DROP TABLE `talk_meanings`", drop)
        assertTrue("as the app names it", "'${Subject.talk(0).key.dropLast(1)}' || `messageId`" in move)
    }
    @Test fun theShopTablesAreTheOnesRoomExpects() {
        val want = created().filter { "`shop_" in it }.toSet()
        assertEquals(13, want.size)
        val made = (app.caboose.shop.MIGRATION_22_23 + app.caboose.shop.MIGRATION_SHOP_1B.filter { it.startsWith("CREATE") } + app.caboose.shop.MIGRATION_SHOP_GIFTS).toMutableList()
        applyAlters(made, app.caboose.shop.MIGRATION_SHOP_1A)
        applyAlters(made, app.caboose.shop.MIGRATION_SHOP_1B)
        applyAlters(made, app.caboose.shop.MIGRATION_SHOP_SPEND)
        applyAlters(made, app.caboose.shop.MIGRATION_WAITING)
        applyAlters(made, app.caboose.shop.MIGRATION_SHOP_GIFT_LOOK)
        applyAlters(made, app.caboose.shop.MIGRATION_PRICE_WATCHES.filter { it.startsWith("ALTER") })
        val watches = app.caboose.shop.MIGRATION_PRICE_WATCHES.filter { it.startsWith("CREATE") }
        assertEquals(created().filter { "`price_watches`" in it }.toSet(), watches.toSet())
        assertEquals(want, made.toSet())
    }
    @Test fun theShop1AColumnsAreTheOnesRoomExpects() {
        assertEquals(listOf(
            "ALTER TABLE `shop_pages` ADD COLUMN `trackId` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `shop_pages` ADD COLUMN `missingAt` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `shop_pages` ADD COLUMN `lateAt` INTEGER NOT NULL DEFAULT 0",
        ), app.caboose.shop.MIGRATION_SHOP_1A)
        val pages = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `shop_pages`") }
        assertTrue(pages.contains(", `trackId` INTEGER NOT NULL DEFAULT 0, `missingAt` INTEGER NOT NULL DEFAULT 0, `lateAt` INTEGER NOT NULL DEFAULT 0, "))
    }
    @Test fun theShop1BColumnsAreTheOnesRoomExpects() {
        for (a in app.caboose.shop.MIGRATION_SHOP_1B.filter { it.startsWith("ALTER") }) {
            val (table, column) = Regex("ALTER TABLE (`\\w+`) ADD COLUMN (.+)").matchEntire(a)!!.destructured
            val made = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS $table") }
            assertTrue(a, made.contains(", $column"))
        }
        val alerts = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `shop_alerts`") }
        assertEquals("CREATE TABLE IF NOT EXISTS `shop_alerts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `watchId` INTEGER NOT NULL, `mailKey` TEXT NOT NULL, `sender` TEXT NOT NULL, `title` TEXT NOT NULL, `currency` TEXT NOT NULL, `state` TEXT NOT NULL, `cents` INTEGER NOT NULL, `at` INTEGER NOT NULL)", alerts)
        assertTrue(app.caboose.shop.MIGRATION_SHOP_1B.contains("CREATE INDEX IF NOT EXISTS `index_shop_alerts_watchId` ON `shop_alerts` (`watchId`)"))
    }
    @Test fun theQuestionsOfAFolderAreColumnsRoomExpects() {
        val chats = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `conversations`") }
        for (a in MIGRATION_EXCHANGES) {
            val (table, column) = Regex("ALTER TABLE (`\\w+`) ADD COLUMN (.+)").matchEntire(a)!!.destructured
            assertEquals("`conversations`", table); assertTrue(a, chats.contains(", $column"))
        }
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(36, 37\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*MIGRATION_EXCHANGES""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(38, 39\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app.caboose.notforme.MIGRATION_NOT_SUGGESTED""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(39, 40\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app.caboose.shop.MIGRATION_SHOP_SPEND""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(40, 41\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_WAITING""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(41, 42\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_41_42""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(42, 43\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_42_43""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(43, 44\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_43_44""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(44, 45\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_44_45""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(45, 46\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_SHOP_GIFT_LOOK""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(46, 47\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_PRIVATE_PAPERS""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(47, 48\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*MIGRATION_ABOUT_ME""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(48, 49\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_PRICE_WATCHES""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(49, 50\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*MIGRATION_INSIGHTS""").containsMatchIn(src))
        assertTrue(src.contains("app.caboose.folders.ENTRY_ABOUT_MOVE, app.caboose.folders.PRIVATE_NOTES_MOVE, WORK_STEPS_MOVE, app.caboose.watch.WATCH_MOVE, app.caboose.watch.WATCH_FOLLOW_UP_MOVE, app.caboose.watch.WATCH_ENTITY_FACTS_MOVE)"))
        assertTrue(src.contains("version = 56,"))
    }
    @Test fun theTablesOfTheBillsLookAreTheOnesRoomExpects() {
        val want = created().filter { s -> listOf("`mail_spans`", "`mail_heads`", "`mail_senders`").any { it in s } }.toSet()
        assertEquals(3, want.size)
        assertEquals(want, app.caboose.folders.MIGRATION_44_45.filter { it.startsWith("CREATE") }.toSet())
    }
    @Test fun thePrivatePapersTableIsTheOneRoomExpects() = assertEquals(created().filter { "`private_papers`" in it }.toSet(), app.caboose.folders.MIGRATION_PRIVATE_PAPERS.toSet())
    @Test fun theStepsOfWorkAreTheOnesRoomExpects() = assertEquals(created().filter { "`work_steps`" in it }, MIGRATION_WORK_STEPS)
    @Test fun theWatchTablesAreTheOnesRoomExpects() {
        val made = app.caboose.watch.MIGRATION_WATCHES.toMutableList()
        applyAlters(made, app.caboose.watch.MIGRATION_WATCHES_54_55 + app.caboose.watch.MIGRATION_WATCHES_55_56)
        assertEquals(created().filter { s -> listOf("`watches`", "`watch_sources`", "`watch_events`").any { it in s } }.toSet(), made.toSet())
    }
    @Test fun thePrivateNotesTableIsTheOneRoomExpects() = assertEquals(created().filter { "`people_private`" in it }.toSet(), app.caboose.folders.MIGRATION_PRIVATE_NOTES.toSet())
    @Test fun theWaitingTableIsTheOneRoomExpects() {
        val want = created().filter { "`waiting`" in it }.toSet()
        assertEquals(1, want.size)
        assertEquals(want, app.caboose.shop.MIGRATION_WAITING.filter { it.startsWith("CREATE") }.toSet())
        assertEquals(listOf("ALTER TABLE `shop_pages` ADD COLUMN `receiptKey` TEXT NOT NULL DEFAULT ''"), app.caboose.shop.MIGRATION_WAITING.filter { it.startsWith("ALTER") })
    }
    @Test fun theFoldersAreTheOnesRoomExpects() {
        val want = created().filter { ("`folders`" in it || "`folder_" in it) && "`shop_" !in it && "`mail_" !in it && "`price_watches`" !in it && "`people_private`" !in it }.toSet()
        assertEquals(9, want.size)
        // A column that was added stands at the end of the table, also in the class, so both ways lead to the same statement.
        val made = app.caboose.folders.MIGRATION_13_14.toMutableList().apply { addAll((app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19).filter { it.startsWith("CREATE") }) }
        for (a in (app.caboose.folders.MIGRATION_15_16 + app.caboose.folders.MIGRATION_16_17 + app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19 + app.caboose.folders.MIGRATION_19_20 + app.caboose.folders.MIGRATION_20_21 + app.caboose.folders.MIGRATION_21_22 + app.caboose.folders.MIGRATION_23_24 + app.caboose.folders.MIGRATION_25_26 + app.caboose.folders.MIGRATION_PAPER_READER + app.caboose.folders.MIGRATION_28_29 + app.caboose.folders.MIGRATION_30_31 + app.caboose.folders.MIGRATION_RECIPE + app.caboose.folders.MIGRATION_32_33 + app.caboose.folders.MIGRATION_33_34 + app.caboose.folders.MIGRATION_34_35 + app.caboose.folders.MIGRATION_41_42 + app.caboose.folders.MIGRATION_42_43 + app.caboose.folders.MIGRATION_43_44 + app.caboose.folders.MIGRATION_44_45 + app.caboose.folders.MIGRATION_ENTRY_ABOUT).filter { it.startsWith("ALTER") }) {
            val (table, column) = Regex("ALTER TABLE (`\\w+`) ADD COLUMN (.+)").matchEntire(a)!!.destructured
            val i = made.indexOfFirst { it.startsWith("CREATE TABLE IF NOT EXISTS $table") }
            made[i] = made[i].let { c -> (c.indexOf(", FOREIGN KEY").takeIf { it > 0 } ?: c.lastIndexOf(')')).let { c.substring(0, it) + ", " + column + c.substring(it) } }
        }
        assertEquals(want, made.toSet())
        assertTrue((app.caboose.folders.MIGRATION_15_16 + app.caboose.folders.MIGRATION_16_17 + app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19 + app.caboose.folders.MIGRATION_19_20 + app.caboose.folders.MIGRATION_20_21 + app.caboose.folders.MIGRATION_21_22 + app.caboose.folders.MIGRATION_23_24 + app.caboose.folders.MIGRATION_25_26 + app.caboose.folders.MIGRATION_PAPER_READER + app.caboose.folders.MIGRATION_28_29 + app.caboose.folders.MIGRATION_32_33 + app.caboose.folders.MIGRATION_33_34 + app.caboose.folders.MIGRATION_34_35 + app.caboose.folders.MIGRATION_41_42 + app.caboose.folders.MIGRATION_42_43 + app.caboose.folders.MIGRATION_43_44 + app.caboose.folders.MIGRATION_44_45).none { "DROP" in it || "DELETE FROM" in it })
    }
    @Test fun theMigrationsFrom21Through23MatchRoom() {
        val at21 = app.caboose.folders.MIGRATION_13_14.toMutableList().apply { addAll((app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19).filter { it.startsWith("CREATE") }) }
        applyAlters(at21, app.caboose.folders.MIGRATION_15_16 + app.caboose.folders.MIGRATION_16_17 + app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19 + app.caboose.folders.MIGRATION_19_20 + app.caboose.folders.MIGRATION_20_21)
        val at22 = at21.toMutableList().also { applyAlters(it, app.caboose.folders.MIGRATION_21_22) }
        val at23 = at22 + app.caboose.shop.MIGRATION_22_23.filter { it.startsWith("CREATE") }
        val at24 = at22.toMutableList().also { applyAlters(it, app.caboose.folders.MIGRATION_23_24) }
        val at25 = at23.toMutableList().also { applyAlters(it, app.caboose.shop.MIGRATION_SHOP_1A) }
        val at30 = (at25 + app.caboose.shop.MIGRATION_SHOP_1B.filter { it.startsWith("CREATE") }).toMutableList().also { applyAlters(it, app.caboose.shop.MIGRATION_SHOP_1B) }
        val at40 = (at30 + app.caboose.shop.MIGRATION_SHOP_GIFTS).toMutableList().also { applyAlters(it, app.caboose.shop.MIGRATION_SHOP_SPEND) }
        val at41 = at40.toMutableList().also { applyAlters(it, app.caboose.shop.MIGRATION_WAITING + app.caboose.shop.MIGRATION_SHOP_GIFT_LOOK + app.caboose.shop.MIGRATION_PRICE_WATCHES.filter { a -> a.startsWith("ALTER") }) }
        val at26 = at24.toMutableList().also { applyAlters(it, app.caboose.folders.MIGRATION_25_26) }
        val at27 = at26.toMutableList().also { applyAlters(it, app.caboose.folders.MIGRATION_PAPER_READER + app.caboose.folders.MIGRATION_28_29 + app.caboose.folders.MIGRATION_30_31 + app.caboose.folders.MIGRATION_RECIPE + app.caboose.folders.MIGRATION_32_33 + app.caboose.folders.MIGRATION_33_34 + app.caboose.folders.MIGRATION_34_35 + app.caboose.folders.MIGRATION_41_42 + app.caboose.folders.MIGRATION_42_43 + app.caboose.folders.MIGRATION_43_44 + app.caboose.folders.MIGRATION_44_45 + app.caboose.folders.MIGRATION_ENTRY_ABOUT) }
        val folders = created().filter { ("`folders`" in it || "`folder_" in it) && "`shop_" !in it && "`mail_" !in it && "`price_watches`" !in it && "`people_private`" !in it }.toSet()
        val shops = created().filter { "`shop_" in it }.toSet()
        assertEquals(folders, at27.toSet())
        assertEquals(shops, at41.filter { "`shop_" in it }.toSet())
        assertTrue((app.caboose.folders.MIGRATION_21_22 + app.caboose.folders.MIGRATION_23_24 + app.caboose.folders.MIGRATION_25_26 + app.caboose.folders.MIGRATION_PAPER_READER + app.caboose.folders.MIGRATION_28_29 + app.caboose.shop.MIGRATION_22_23 + app.caboose.shop.MIGRATION_SHOP_1A + app.caboose.shop.MIGRATION_SHOP_1B + app.caboose.shop.MIGRATION_SHOP_GIFTS + app.caboose.folders.MIGRATION_RECIPE + app.caboose.folders.MIGRATION_32_33 + app.caboose.folders.MIGRATION_33_34 + app.caboose.folders.MIGRATION_34_35 + app.caboose.folders.MIGRATION_41_42 + app.caboose.folders.MIGRATION_42_43 + app.caboose.folders.MIGRATION_43_44 + app.caboose.folders.MIGRATION_44_45).none { "DROP" in it || "DELETE FROM" in it })
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(21, 22\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_21_22""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(22, 23\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_22_23""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(23, 24\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_23_24""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(25, 26\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_25_26""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(26, 27\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_PAPER_READER""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(24, 25\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_SHOP_1A""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(25, 26\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_25_26""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(29, 30\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_SHOP_1B""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(31, 32\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_RECIPE""").containsMatchIn(src))
    }

    private fun applyAlters(made: MutableList<String>, alters: List<String>) {
        for (a in alters.filter { it.startsWith("ALTER") }) {
            val (table, column) = Regex("ALTER TABLE (`\\w+`) ADD COLUMN (.+)").matchEntire(a)!!.destructured
            val i = made.indexOfFirst { it.startsWith("CREATE TABLE IF NOT EXISTS $table") }
            made[i] = made[i].let { c -> (c.indexOf(", PRIMARY KEY").takeIf { it > 0 } ?: c.indexOf(", FOREIGN KEY").takeIf { it > 0 } ?: c.lastIndexOf(')')).let { c.substring(0, it) + ", " + column + c.substring(it) } }
        }
    }

    @Test fun theMailReadsAreTheOnesRoomExpects() = assertEquals(created().filter { "`mail_reads`" in it }.toSet(), app.caboose.folders.MIGRATION_27_28.toSet())
    @Test fun theMigrationsFrom21Through29MatchRoom() {
        val at26 = app.caboose.folders.MIGRATION_13_14.toMutableList().apply { addAll((app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19).filter { it.startsWith("CREATE") }) }
        applyAlters(at26, app.caboose.folders.MIGRATION_15_16 + app.caboose.folders.MIGRATION_16_17 + app.caboose.folders.MIGRATION_17_18 + app.caboose.folders.MIGRATION_18_19 + app.caboose.folders.MIGRATION_19_20 + app.caboose.folders.MIGRATION_20_21 + app.caboose.folders.MIGRATION_21_22)
        val at28 = at26.toMutableList().also { applyAlters(it, app.caboose.folders.MIGRATION_23_24 + app.caboose.folders.MIGRATION_25_26 + app.caboose.folders.MIGRATION_PAPER_READER + app.caboose.folders.MIGRATION_28_29 + app.caboose.folders.MIGRATION_30_31 + app.caboose.folders.MIGRATION_RECIPE + app.caboose.folders.MIGRATION_32_33 + app.caboose.folders.MIGRATION_33_34 + app.caboose.folders.MIGRATION_34_35 + app.caboose.folders.MIGRATION_41_42 + app.caboose.folders.MIGRATION_42_43 + app.caboose.folders.MIGRATION_43_44 + app.caboose.folders.MIGRATION_44_45 + app.caboose.folders.MIGRATION_ENTRY_ABOUT) }
        val folders = created().filter { ("`folders`" in it || "`folder_" in it) && "`shop_" !in it && "`mail_" !in it && "`price_watches`" !in it && "`people_private`" !in it }.toSet()
        assertEquals(folders, at28.toSet())
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(27, 28\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_27_28""").containsMatchIn(src))
        assertTrue(Regex("""Migration\(28, 29\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_28_29""").containsMatchIn(src))
    }

    @Test fun theFolderBoxesAreTheOnesRoomExpects() = assertEquals(listOf("ALTER TABLE `folders` ADD COLUMN `boxes` TEXT NOT NULL DEFAULT ''"), app.caboose.folders.MIGRATION_28_29)
    @Test fun theTripOfAFolderComesWithVersion31() {
        assertEquals(listOf("ALTER TABLE `folders` ADD COLUMN `trip` TEXT NOT NULL DEFAULT ''"), app.caboose.folders.MIGRATION_30_31)
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(30, 31\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_30_31""").containsMatchIn(src))
    }
    @Test fun theHealthKindMatchesTheMigration() {
        val folders = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `folders`") }
        assertTrue(folders.endsWith(", `kind` TEXT NOT NULL DEFAULT '', `boxes` TEXT NOT NULL DEFAULT '', `trip` TEXT NOT NULL DEFAULT '', `recipe` TEXT NOT NULL DEFAULT '')"))
        assertEquals(listOf("ALTER TABLE `folders` ADD COLUMN `kind` TEXT NOT NULL DEFAULT ''"), app.caboose.folders.MIGRATION_21_22)
    }
    @Test fun versionsGoWithTheirDocument() = assertTrue("REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" in MIGRATION_9_10[2])
    @Test fun whatAToolSaidGoesWithItsMessage() = assertTrue("REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" in MIGRATION_8_9.first())
    @Test fun runsGoWithTheirSchedule() = assertTrue("REFERENCES `automations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" in MIGRATION_5_6.first())
    @Test fun theShopGiftsTableIsTheOneRoomExpects() {
        val gifts = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `shop_gifts`") }
        assertEquals("CREATE TABLE IF NOT EXISTS `shop_gifts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `occasion` TEXT NOT NULL, `title` TEXT NOT NULL, `day` TEXT NOT NULL, `eventKey` TEXT NOT NULL, `person` TEXT NOT NULL, `idea` TEXT NOT NULL, `price` TEXT NOT NULL, `link` TEXT NOT NULL, `state` TEXT NOT NULL, `watchId` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, `look` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )", gifts)
        assertTrue(app.caboose.shop.MIGRATION_SHOP_GIFTS.contains("CREATE INDEX IF NOT EXISTS `index_shop_gifts_folderId` ON `shop_gifts` (`folderId`)"))
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(35, 36\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.shop\.MIGRATION_SHOP_GIFTS""").containsMatchIn(src))
    }
    @Test fun theMailLookComesWithVersion33() {
        assertEquals(listOf("ALTER TABLE `folder_mails` ADD COLUMN `look` TEXT NOT NULL DEFAULT ''"), app.caboose.folders.MIGRATION_32_33)
        val mails = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `folder_mails`") }
        assertTrue(mails.contains(", `reader` TEXT NOT NULL DEFAULT '', `look` TEXT NOT NULL DEFAULT '', `title` TEXT NOT NULL DEFAULT '', `termsAt` INTEGER NOT NULL DEFAULT 0, `termsWhy` TEXT NOT NULL DEFAULT '', `hintAt` INTEGER NOT NULL DEFAULT 0, `photoKind` TEXT NOT NULL DEFAULT '', `shows` TEXT NOT NULL DEFAULT '', `lookedAt` INTEGER NOT NULL DEFAULT 0, `photoBy` TEXT NOT NULL DEFAULT '', `codes` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`folderId`)"))
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(32, 33\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_32_33""").containsMatchIn(src))
    }
    @Test fun thePaperTitleComesWithVersion34() {
        assertEquals(listOf("ALTER TABLE `folder_mails` ADD COLUMN `title` TEXT NOT NULL DEFAULT ''"), app.caboose.folders.MIGRATION_33_34)
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(33, 34\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_33_34""").containsMatchIn(src))
    }
    @Test fun theTermsColumnsComeWithVersion35() {
        assertEquals(listOf(
            "ALTER TABLE `folder_mails` ADD COLUMN `termsAt` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `folder_mails` ADD COLUMN `termsWhy` TEXT NOT NULL DEFAULT ''",
        ), app.caboose.folders.MIGRATION_34_35)
        val mails = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `folder_mails`") }
        assertTrue(mails.contains(", `title` TEXT NOT NULL DEFAULT '', `termsAt` INTEGER NOT NULL DEFAULT 0, `termsWhy` TEXT NOT NULL DEFAULT '', `hintAt` INTEGER NOT NULL DEFAULT 0, `photoKind` TEXT NOT NULL DEFAULT '', `shows` TEXT NOT NULL DEFAULT '', `lookedAt` INTEGER NOT NULL DEFAULT 0, `photoBy` TEXT NOT NULL DEFAULT '', `codes` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`folderId`)"))
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(34, 35\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_34_35""").containsMatchIn(src))
    }
    @Test fun theHintColumnComesWithVersion42() {
        assertEquals(listOf("ALTER TABLE `folder_mails` ADD COLUMN `hintAt` INTEGER NOT NULL DEFAULT 0"), app.caboose.folders.MIGRATION_41_42)
        val mails = created().single { it.startsWith("CREATE TABLE IF NOT EXISTS `folder_mails`") }
        assertTrue(mails.contains(", `termsWhy` TEXT NOT NULL DEFAULT '', `hintAt` INTEGER NOT NULL DEFAULT 0, `photoKind` TEXT NOT NULL DEFAULT '', `shows` TEXT NOT NULL DEFAULT '', `lookedAt` INTEGER NOT NULL DEFAULT 0, `photoBy` TEXT NOT NULL DEFAULT '', `codes` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`folderId`)"))
        val src = java.io.File("src/main/java/app/caboose/data/Db.kt").readText()
        assertTrue(Regex("""Migration\(41, 42\)\s*\{\s*override fun migrate\([^)]*\)\s*\{\s*app\.caboose\.folders\.MIGRATION_41_42""").containsMatchIn(src))
    }
    @Test fun nothingExistingIsDropped() = assertTrue((MIGRATION_4_5 + MIGRATION_5_6 + MIGRATION_6_7 + MIGRATION_7_8 + MIGRATION_8_9 + MIGRATION_9_10 + MIGRATION_10_11).none { "DROP" in it || "DELETE FROM" in it })
}
