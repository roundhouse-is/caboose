package app.caboose.data

import app.caboose.folders.ENTRY_ABOUT_MOVE
import app.caboose.folders.ENTRY_ABOUT_SINCE
import app.caboose.folders.PRIVATE_NOTES_MOVE
import app.caboose.folders.PRIVATE_NOTES_SINCE
import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomOpenDelegate
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.caboose.folders.MIGRATION_41_42
import app.caboose.folders.MIGRATION_42_43
import app.caboose.folders.MIGRATION_43_44
import app.caboose.folders.MIGRATION_44_45
import app.caboose.folders.MIGRATION_PRIVATE_PAPERS
import app.caboose.shop.MIGRATION_WAITING
import app.caboose.shop.WaitingDesk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy

/** Opens a version 42, 41 or 40 database with rows, migrates it to 43 and reads the rows back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MigrationRowsTest {
    private fun created(): List<String> {
        val sql = mutableListOf<String>()
        val statement = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteStatement::class.java)) { _, m, _ -> if (m.name == "step") false else null } as SQLiteStatement
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteConnection::class.java)) { _, m, a ->
            if (m.name == "prepare") { sql += a[0] as String; statement } else null
        } as SQLiteConnection
        val open = AppDb_Impl::class.java.getDeclaredMethod("createOpenDelegate").apply { isAccessible = true }.invoke(AppDb_Impl()) as RoomOpenDelegate
        open.createAllTables(db)
        return sql
    }

    private fun schema(version: Int): List<String> {
        val out = mutableListOf<String>()
        for (raw in created()) {
            var sql = raw
            if (version < 45 && listOf("`mail_spans`", "`mail_heads`", "`mail_senders`").any { it in sql }) continue
            if (sql.startsWith("CREATE TABLE IF NOT EXISTS `folder_mails`")) {
                if (version < 45) sql = sql.replace(", `codes` TEXT NOT NULL DEFAULT ''", "")
                if (version < 44) sql = sql.replace(", `photoBy` TEXT NOT NULL DEFAULT ''", "")
                if (version < 43) sql = sql.replace(", `photoKind` TEXT NOT NULL DEFAULT '', `shows` TEXT NOT NULL DEFAULT '', `lookedAt` INTEGER NOT NULL DEFAULT 0", "")
                if (version < 42) sql = sql.replace(", `hintAt` INTEGER NOT NULL DEFAULT 0", "")
            }
            if (version < ENTRY_ABOUT_SINCE && sql.startsWith("CREATE TABLE IF NOT EXISTS `folder_entries`")) sql = sql.replace(ABOUT, "")
            if (version < 46 && sql.startsWith("CREATE TABLE IF NOT EXISTS `shop_gifts`")) sql = sql.replace(", `look` TEXT NOT NULL DEFAULT ''", "")
            if (version < 50) sql = sql.replace(", `key` TEXT NOT NULL DEFAULT '', `counted` TEXT NOT NULL DEFAULT '', `fresh` INTEGER NOT NULL DEFAULT 0", "")
            if (version < 48) sql = sql.replace(", `never` INTEGER NOT NULL DEFAULT 0, `neverAt` INTEGER NOT NULL DEFAULT 0, `topic` TEXT NOT NULL DEFAULT '', `chat` TEXT NOT NULL DEFAULT '', `said` INTEGER NOT NULL DEFAULT 0", "").replace(", `forgot` INTEGER NOT NULL DEFAULT 0", "")
            if (version < 47 && sql.contains("CREATE TABLE IF NOT EXISTS `private_papers`")) continue
            if (version < 53 && "`work_steps`" in sql) continue
            if (version < 54 && listOf("`watches`", "`watch_sources`", "`watch_events`").any { it in sql }) continue
            if (version < 55 && sql.startsWith("CREATE TABLE IF NOT EXISTS `watch_events`")) sql = sql.replace(", `followUpJson` TEXT NOT NULL DEFAULT ''", "")
            if (version < PRIVATE_NOTES_SINCE && "`people_private`" in sql) continue
            if (version < 49) {
                if ("price_watches" in sql) continue
                if (listOf("shop_watches", "shop_prices", "shop_deals").any { it in sql }) sql = sql.replace(", `piecesKnown` INTEGER NOT NULL DEFAULT 0", "").replace(", `foundAt` INTEGER NOT NULL DEFAULT 0", "").replace(", `note` TEXT NOT NULL DEFAULT ''", "").replace(", `takesUsed` INTEGER NOT NULL DEFAULT -1", "").replace(", `sold` INTEGER NOT NULL DEFAULT 0", "").replace(", `lowCents` INTEGER NOT NULL DEFAULT -1", "")
            }
            if (version < 41 && sql.contains("CREATE TABLE IF NOT EXISTS `waiting`")) {
                continue
            } else if (version < 41 && sql.contains("CREATE TABLE IF NOT EXISTS `shop_pages`")) {
                out += sql.replace(", `receiptKey` TEXT NOT NULL DEFAULT ''", "")
            } else {
                out += sql
            }
        }
        return out
    }

    /** The end of the table of the entries since [ENTRY_ABOUT_SINCE]. */
    private val ABOUT = ", `about` INTEGER NOT NULL DEFAULT 0"

    private fun insertMail(old: SQLiteDatabase, text: String) {
        old.execSQL(
            "INSERT INTO folder_mails (id, folderId, account, box, uid, messageId, refs, sender, senderName, subject, at, text, hosts, own, newsletter, failed, fits, number, place, why, byPerson, readAt, foundAt, data, filesAt, paper, part, file, auto, reader, look, title, termsAt, termsWhy) " +
                "VALUES (1, 1, '1', 'all', 1, '', '', 'rail@example', 'Rail', 'Ticket', 100, '$text', '', 0, 0, 0, '', '', 'in', '', 0, 90, 0, '', 0, '', 0, 0, 0, '', '', '', 0, '')",
        )
    }

    private val giftLook = object : Migration(45, 46) {
        override fun migrate(db: SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_GIFT_LOOK.forEach { db.execSQL(it) } }
    }
    private val privatePapers = object : Migration(46, 47) {
        override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_PRIVATE_PAPERS.forEach { db.execSQL(it) } }
    }
    private val aboutMe = object : Migration(47, 48) {
        override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_ABOUT_ME.forEach { db.execSQL(it) } }
    }
    private val priceWatches = object : Migration(48, 49) {
        override fun migrate(db: SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_PRICE_WATCHES.forEach { db.execSQL(it) } }
    }

    /** Version 48 watches pages, some of them in a group. Each group, and each page alone, becomes a watch that looks for no other shops. */
    @Test fun everyWatchOfAVersion48DatabaseGoesOnUnderItsNumber() = everyWatchGoesOn(48, *newest)

    /** The released version goes over all steps at once. */
    @Test fun everyWatchOfAVersion47DatabaseGoesOnUnderItsNumber() = everyWatchGoesOn(47, *newest)

    private fun everyWatchGoesOn(version: Int, vararg steps: Migration) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-watches-$version-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(version)) old.execSQL(sql)
        assertTrue(old.rawQuery("PRAGMA table_info(shop_watches)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList() }.let { "groupId" in it && "piecesKnown" !in it })
        fun page(id: Int, title: String, state: String, group: Int, mark: Int = -1, order: Int = 0, made: Int = 10 * id) = old.execSQL("INSERT INTO shop_watches (id, folderId, url, host, title, currency, markCents, state, createdAt, checkedAt, etag, modified, fault, faultSince, groupId, orderId, pieces, unit, stillAt) " +
            "VALUES ($id, 3, 'https://shop$id.example/p', 'shop$id.example', '$title', 'EUR', $mark, '$state', $made, 0, '', '', '', 0, $group, $order, ${if (order > 0) 6 else 1}, '', 0)")
        page(1, "Tern NV2 2 TB", "on", 1, mark = 9000); page(2, "Tern NV2 2 TB", "stopped", 1, mark = 9000); page(3, "Tern NV2 2 TB", "on", 1, mark = 9000)
        page(4, "Glass teapot Café 東京 🫖", "on", 0); page(5, "Merino socks", "stopped", 0, order = 9)
        old.execSQL("INSERT INTO shop_gifts (id, folderId, occasion, title, day, eventKey, person, idea, price, link, state, watchId, createdAt, look) VALUES (1, 3, 'birthday', 'Mia', '', '', 'Mia', 'Teapot', '', '', 'idea', 4, 5, ''), (2, 3, 'birthday', 'Mia', '', '', 'Mia', 'Disk', '', '', 'idea', 3, 5, ''), (3, 3, 'birthday', 'Mia', '', '', 'Mia', 'None', '', '', 'idea', 0, 5, '')")
        old.execSQL("INSERT INTO shop_prices (id, watchId, at, cents, deliveryCents, listCents, currency, source, stated30Cents) VALUES (1, 4, 7, 3690, 0, -1, 'EUR', 'page', -1)")
        // A model read the 30th of December as a delivery price: the page is read again, also when it did not change.
        old.execSQL("UPDATE shop_watches SET currency = 'USD', etag = 'e1', modified = 'm' WHERE id IN (3, 4, 5)")
        old.execSQL("INSERT INTO shop_prices (id, watchId, at, cents, deliveryCents, listCents, currency, source, stated30Cents) VALUES (2, 5, 7, 4399, 3000, -1, 'EUR', 'model', -1)")
        // Its copies on days without a change, and what the browser gave, can have it too. What the shop's data said stays.
        for (row in listOf("3, 5, 8, 4399, 3000, -1, 'EUR', 'same'", "4, 5, 9, 4399, 499, -1, 'EUR', 'page'", "5, 5, 10, 4399, 499, -1, 'EUR', 'same'", "6, 4, 8, 3690, 3000, -1, 'EUR', 'browser'", "7, 4, 9, 3690, 0, -1, 'EUR', 'same'"))
            old.execSQL("INSERT INTO shop_prices (id, watchId, at, cents, deliveryCents, listCents, currency, source, stated30Cents) VALUES ($row, -1)")
        old.version = version; old.close()
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*steps).allowMainThreadQueries().build()
        try {
            val dao = db.shop()
            val all = runBlocking { dao.priceWatches() }.associateBy { it.id }
            assertEquals(setOf(1L, 4L, 5L), all.keys)
            assertEquals(listOf("on", "on", "stopped"), listOf(1L, 4L, 5L).map { all.getValue(it).state }); assertEquals(listOf(9000L, -1L), listOf(1L, 4L).map { all.getValue(it).targetCents })
            assertEquals("Glass teapot Café 東京 🫖", all.getValue(4).name); assertTrue(all.values.none { it.more }); assertEquals(setOf("one"), all.values.map { it.kind }.toSet())
            assertEquals(listOf(1L, 2L, 3L), runBlocking { dao.pagesOf(1) }.map { it.id }); assertEquals(listOf(4L), runBlocking { dao.pagesOf(4) }.map { it.id })
            assertEquals(listOf("EUR", "USD"), listOf(1L, 4L).map { all.getValue(it).targetCurrency }); assertEquals(listOf("e1", "", ""), runBlocking { listOf(dao.watch(4)!!.etag, dao.watch(5)!!.etag, dao.watch(5)!!.modified) })
            assertEquals(listOf(4L, 1L, 0L), runBlocking { dao.allGiftsOnce() }.sortedBy { it.id }.map { it.watchId })
            assertEquals(true to 6, runBlocking { dao.watch(5) }!!.let { it.piecesKnown to it.pieces }); assertEquals(3690L, runBlocking { dao.pricesOnce(4) }.first().cents)
            assertEquals(listOf(-1L, -1L, 499L, 499L) to listOf(0L, -1L, -1L), runBlocking { dao.pricesOnce(5).map { it.deliveryCents } to dao.pricesOnce(4).map { it.deliveryCents } })
            assertEquals(-1, runBlocking { dao.watch(4) }!!.takesUsed)
        } finally { db.close(); file.delete() }
    }
    private val insights = object : Migration(49, 50) {
        override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_INSIGHTS.forEach { db.execSQL(it) } }
    }

    private val newest = arrayOf(aboutMe, priceWatches, insights, ENTRY_ABOUT_MOVE, PRIVATE_NOTES_MOVE, WORK_STEPS_MOVE, app.caboose.watch.WATCH_MOVE, app.caboose.watch.WATCH_FOLLOW_UP_MOVE, app.caboose.watch.WATCH_ENTITY_FACTS_MOVE)

    @Test fun theStepsOfWorkHaveTheirPlaceInADatabaseOfEachVersionSince47() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        for (version in 47..52) {
            val file = File(ctx.cacheDir, "migration-rows-steps-$version-${System.nanoTime()}.db")
            val old = SQLiteDatabase.openOrCreateDatabase(file, null)
            for (sql in schema(version)) old.execSQL(sql)
            old.execSQL("INSERT INTO automations (id, name, prompt, kind, hour, minute, onceAt, enabled, lastRun, lastStatus, lastResult) VALUES (7, 'Ferns', 'Water the ferns', 'daily', 7, 30, 0, 1, 0, '', '')")
            old.version = version; old.close()
            val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*newest).allowMainThreadQueries().build()
            try {
                val step = runBlocking { assertEquals("Ferns", db.dao().automation(7)!!.name); db.workSteps().begin("run:a", "0.0", WorkStep.BEGUN, "", 5); db.workSteps().begin("run:a", "0.0", WorkStep.BEGUN, "", 6) }
                assertEquals("$version", listOf(step.copy(tries = 2, at = 6)), runBlocking { db.workSteps().of("run:a") })
            } finally { db.close(); file.delete() }
        }
    }

    @Test fun anEntryOfAnOlderDatabaseIsAboutNobody() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-about-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(ENTRY_ABOUT_SINCE - 1)) old.execSQL(sql)
        assertTrue("about" !in old.rawQuery("PRAGMA table_info(folder_entries)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList() })
        old.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said, seenAt, told, filed, given, kind, boxes, trip, recipe) VALUES (1, 'Boiler repair', 'kept', 1, 1, '', 0, '', '', '', '', '', '', '')")
        old.execSQL("INSERT INTO folder_entries (id, folderId, kind, label, words, value, who, due, quote, source, sourceId, at, doubt, confirmed, fix, fixedAt, was, plan, reply, options, place) VALUES (4, 1, 'event', '', 'The boiler was repaired', '', '', '', 'q', 'mail', 1, 9, '', 0, '', 0, '', '', 0, '', '')")
        old.version = ENTRY_ABOUT_SINCE - 1
        old.close()
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*newest).allowMainThreadQueries().build()
        try { assertEquals(listOf(4L to 0L), runBlocking { db.folders().entriesOnce(1) }.map { it.id to it.about }) } finally { db.close(); file.delete() }
    }

    /** Version 47 is the one of the last release with Memory. */
    @Test fun everyMemoryOfAVersion47DatabaseStaysAndAPinnedOneCountsAlways() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-47-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(47)) old.execSQL(sql)
        assertTrue(old.rawQuery("PRAGMA table_info(memories)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList() } == listOf("id", "text", "source", "pinned", "createdAt"))
        old.execSQL("INSERT INTO conversations (id, title, createdAt, updatedAt, pinned, sys, summary, summaryUpTo, model, epoch, folder, closedAt) VALUES ('c1', 'Trains', 1, 2, 0, '', '', 0, '', 0, 0, 0)")
        old.execSQL("INSERT INTO memories (id, text, source, pinned, createdAt) VALUES (3, 'Eats no meat', 'you', 1, 30), (4, 'Wohnt in der Lange Straße 🚉', 'learned', 0, 40)")
        old.version = 47
        old.close()
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*newest).allowMainThreadQueries().build()
        try {
            val all = runBlocking { db.dao().memoriesOnce() }
            assertEquals(listOf(Memory(3, "Eats no meat", "you", true, 30), Memory(4, "Wohnt in der Lange Straße 🚉", "learned", false, 40)), all)
            assertEquals(listOf(app.caboose.agent.AboutMe.ALWAYS, app.caboose.agent.AboutMe.FITS), all.map(app.caboose.agent.AboutMe::lever))
            assertEquals(listOf("", "", false), all.last().let { listOf(it.key, it.counted, it.fresh) })
            assertEquals("Trains" to false, runBlocking { db.dao().conversation("c1")!! }.let { it.title to it.forgot })
        } finally { db.close(); file.delete() }
    }
    /** Version 48 had About me already. Its words and what the person set stay over all steps, from the version before and after the price watches. */
    @Test fun everyThingOfAVersion48DatabaseStaysAsItWasSet() = everyThingStays(48)
    @Test fun everyThingOfAVersion49DatabaseStaysAsItWasSet() = everyThingStays(49)

    private fun everyThingStays(version: Int) {
        val ctx = ApplicationProvider.getApplicationContext<Context>(); val file = File(ctx.cacheDir, "migration-rows-things-$version-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null); for (sql in schema(version)) old.execSQL(sql)
        assertTrue(old.rawQuery("PRAGMA table_info(memories)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList() }.let { "topic" in it && "counted" !in it })
        old.execSQL("INSERT INTO memories (id, text, source, pinned, createdAt, never, neverAt, topic, chat, said) VALUES (3, 'Isst kein Fleisch 🥕', 'learned', 1, 30, 0, 0, 'food', 'c1', 1), (4, 'Likes loud hostels', 'you', 0, 40, 1, 50, 'travel', '', 0)")
        old.version = version; old.close()
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*newest).allowMainThreadQueries().build()
        try {
            assertEquals(listOf(Memory(3, "Isst kein Fleisch 🥕", "learned", true, 30, topic = "food", chat = "c1", said = true), Memory(4, "Likes loud hostels", "you", false, 40, never = true, neverAt = 50, topic = "travel")), runBlocking { db.dao().memoriesOnce() }.sortedBy { it.id })
        } finally { db.close(); file.delete() }
    }
    private val billsLook = object : Migration(44, 45) {
        override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_44_45.forEach { db.execSQL(it) } }
    }

    /** Version 44 is the one of release 0.18.1. */
    @Test fun theGiftIdeasOfAVersion44DatabaseStayAndHaveNoLookYet() = giftIdeasStay(44, billsLook, giftLook)

    @Test fun theGiftIdeasAndTheBillsLookOfAVersion45DatabaseStay() = giftIdeasStay(45, giftLook)

    private fun giftIdeasStay(version: Int, vararg migrations: Migration) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-$version-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(version)) old.execSQL(sql)
        for ((id, name) in listOf(1 to "Your bills", 3 to "Your shopping")) old.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said, seenAt, told, filed, given, kind, boxes, trip, recipe) VALUES ($id, '$name', 'kept', 10, 10, '', 0, '', '', '', '', '', '', '')")
        insertMail(old, "A bill kept from version $version")
        old.execSQL("INSERT INTO bills (id, payee, account, amount, currency, reference, due, paidOn, at, chat) VALUES (7, 'Millstreet Power', 'account 1', '42.00', 'EUR', 'R-1', '2027-01-04', '', 100, 'c1')")
        if (version >= 45) {
            old.execSQL("UPDATE folder_mails SET codes = 'kept'")
            old.execSQL("INSERT INTO mail_spans (folderId, boxId, uidValidity, doneAt, open, `left`, moved) VALUES (1, 'box', 11, 200, 1, 4, 2)")
            old.execSQL("INSERT INTO mail_heads (folderId, boxId, uid, sender, name, subject, at, listed, done, asked) VALUES (1, 'box', 5, 'power@millstreet.example', 'Millstreet Power', 'Your bill', 150, 1, 0, 1)")
            old.execSQL("INSERT INTO mail_senders (folderId, sender, chance) VALUES (1, 'power@millstreet.example', 0.75)")
        }
        assertTrue(old.rawQuery("PRAGMA table_info(shop_gifts)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList() }.let { "watchId" in it && "look" !in it })
        old.execSQL("INSERT INTO shop_watches (id, folderId, url, host, title, currency, markCents, state, createdAt, checkedAt, etag, modified, fault, faultSince) VALUES (9, 3, 'https://millstreet.example/lumi', 'millstreet.example', 'Lumi', 'EUR', -1, 'on', 5, 0, '', '', '', 0)")
        for ((id, state) in listOf(1 to "idea", 2 to "bought")) old.execSQL("INSERT INTO shop_gifts (id, folderId, occasion, title, day, eventKey, person, idea, price, link, state, watchId, createdAt) VALUES ($id, 3, 'birthday', 'Mia''s birthday', '2027-01-16', 'cal1:mia', 'Mia', 'Glass teapot', '30 to 70 EUR', 'https://millstreet.example/lumi', '$state', 9, 100)")
        old.version = version
        old.close()
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*migrations, privatePapers, *newest).allowMainThreadQueries().build()
        try {
            val idea = app.caboose.shop.ShopGift(1, 3, "birthday", "Mia's birthday", "2027-01-16", "cal1:mia", "Mia", "Glass teapot", "30 to 70 EUR", "https://millstreet.example/lumi", "idea", 9, 100)
            assertEquals(listOf(idea, idea.copy(id = 2, state = "bought")), runBlocking { db.shop().giftsOnce(3) })
            runBlocking { db.shop().setGiftLook(1, app.caboose.shop.GiftLook(words = "teapot", tried = 5).encode()) }
            assertEquals("teapot", app.caboose.shop.GiftLook.of(runBlocking { db.shop().gift(1) }!!.look).words)
            val was45 = version >= 45
            assertEquals(listOf("A bill kept from version $version" to if (was45) "kept" else ""), runBlocking { db.folders().mailsOnce(1) }.map { it.text to it.codes })
            assertEquals(listOf("Millstreet Power" to "42.00"), runBlocking { db.bills().allOnce() }.map { it.payee to it.amount })
            assertEquals(if (was45) listOf(app.caboose.folders.MailBoxSpan(1, "box", 11, 200, true, 4, 2)) else emptyList(), runBlocking { db.mailHeads().spans(1) })
            assertEquals(if (was45) listOf(app.caboose.folders.MailHead(1, "box", 5, "power@millstreet.example", "Millstreet Power", "Your bill", 150, true, false, true)) else emptyList(), runBlocking { db.mailHeads().heads(1) })
            assertEquals(if (was45) listOf(app.caboose.folders.MailSenderSaid(1, "power@millstreet.example", 0.75)) else emptyList(), runBlocking { db.mailHeads().senders(1) })
            assertEquals("nothing is private that nobody made private", emptyList<app.caboose.folders.PrivatePaper>(), runBlocking { db.privatePapers().once() })
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test fun aVersion41DatabaseWithWaitingAndMailMigratesAndReadsBack() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-41-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(41)) old.execSQL(sql)
        old.execSQL("PRAGMA user_version = 41")
        old.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said, seenAt, told, filed, given, kind, boxes, trip, recipe) VALUES (1, 'Old trip', 'kept', 10, 10, '', 0, '', '', '', 'trip', '', '', '')")
        insertMail(old, "A mail kept before hintAt")
        old.execSQL("INSERT INTO waiting (id, kind, ref, key, since, failures, nextAt, lastAt) VALUES (1, '${WaitingDesk.RECEIPT}', 1, 'k', 100, 1, 200, 150)")
        old.version = 41
        old.close()

        val migrations = arrayOf<Migration>(
            object : Migration(41, 42) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_41_42.forEach { db.execSQL(it) } }
            },
            object : Migration(42, 43) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_42_43.forEach { db.execSQL(it) } }
            },
            object : Migration(43, 44) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_43_44.forEach { db.execSQL(it) } }
            },
            object : Migration(44, 45) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_44_45.forEach { db.execSQL(it) } }
            },
            giftLook, privatePapers, *newest,
        )
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*migrations).allowMainThreadQueries().build()
        try {
            val mails = runBlocking { db.folders().mailsOnce(1) }
            assertEquals(1, mails.size)
            assertEquals("A mail kept before hintAt", mails.single().text)
            assertEquals("Ticket", mails.single().subject)
            assertEquals(0L, mails.single().hintAt)
            assertEquals("", mails.single().photoKind)
            assertEquals("", mails.single().shows)
            assertEquals(0L, mails.single().lookedAt)
            assertEquals("", mails.single().photoBy)
            val waiting = runBlocking { db.shop().allWaiting() }
            assertEquals(1, waiting.size)
            assertEquals(WaitingDesk.RECEIPT, waiting.single().kind)
            assertEquals(1L, waiting.single().ref)
            assertEquals("k", waiting.single().key)
            assertEquals(1, waiting.single().failures)
            assertEquals(200L, waiting.single().nextAt)
            assertEquals(150L, waiting.single().lastAt)
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test fun aVersion40DatabaseWithRowsMigratesThroughBothSteps() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-40-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(40)) old.execSQL(sql)
        old.execSQL("PRAGMA user_version = 40")
        old.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said, seenAt, told, filed, given, kind, boxes, trip, recipe) VALUES (1, 'Old trip', 'kept', 10, 10, '', 0, '', '', '', 'trip', '', '', '')")
        insertMail(old, "A mail kept from version 40")
        old.execSQL("INSERT INTO shop_pages (`folderId`, `role`, `parentId`, `number`, `shop`, `findAsked`, `paused`, `receivedAt`, `keepingAt`, `foundAt`, `trackId`, `missingAt`, `lateAt`, `kind`, `kindBy`, `kindAt`, `sender`, `sortedAt`) VALUES (1, 'shopping', 0, '', '', 0, 0, 0, 0, 0, 0, 0, 0, 'order', '', 0, '', 0)")
        old.version = 40
        old.close()

        val migrations = arrayOf<Migration>(
            object : Migration(40, 41) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_WAITING.forEach { db.execSQL(it) } }
            },
            object : Migration(41, 42) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_41_42.forEach { db.execSQL(it) } }
            },
            object : Migration(42, 43) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_42_43.forEach { db.execSQL(it) } }
            },
            object : Migration(43, 44) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_43_44.forEach { db.execSQL(it) } }
            },
            object : Migration(44, 45) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_44_45.forEach { db.execSQL(it) } }
            },
            giftLook, privatePapers, *newest,
        )
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*migrations).allowMainThreadQueries().build()
        try {
            val mails = runBlocking { db.folders().mailsOnce(1) }
            assertEquals(1, mails.size)
            assertEquals("A mail kept from version 40", mails.single().text)
            assertEquals(0L, mails.single().hintAt)
            assertEquals(0L, mails.single().lookedAt)
            assertEquals("", mails.single().photoBy)
            assertTrue(runBlocking { db.shop().allWaiting().isEmpty() })
            val page = runBlocking { db.shop().page(1) }
            assertEquals("shopping", page?.role)
            assertEquals("", page?.receiptKey)
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test fun aVersion42DatabaseWithMailMigratesAndKeepsTheRow() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = File(ctx.cacheDir, "migration-rows-42-${System.nanoTime()}.db")
        val old = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in schema(42)) old.execSQL(sql)
        old.execSQL("PRAGMA user_version = 42")
        old.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said, seenAt, told, filed, given, kind, boxes, trip, recipe) VALUES (1, 'Old trip', 'kept', 10, 10, '', 0, '', '', '', 'trip', '', '', '')")
        insertMail(old, "A mail kept before the picture look")
        old.version = 42
        old.close()

        val migrations = arrayOf<Migration>(
            object : Migration(42, 43) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_42_43.forEach { db.execSQL(it) } }
            },
            object : Migration(43, 44) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_43_44.forEach { db.execSQL(it) } }
            },
            object : Migration(44, 45) {
                override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_44_45.forEach { db.execSQL(it) } }
            },
            giftLook, privatePapers, *newest,
        )
        val db = Room.databaseBuilder(ctx, AppDb::class.java, file.absolutePath).addMigrations(*migrations).allowMainThreadQueries().build()
        try {
            val mails = runBlocking { db.folders().mailsOnce(1) }
            assertEquals(1, mails.size)
            assertEquals("A mail kept before the picture look", mails.single().text)
            assertEquals("Ticket", mails.single().subject)
            assertEquals("", mails.single().photoKind)
            assertEquals("", mails.single().shows)
            assertEquals(0L, mails.single().lookedAt)
            assertEquals("", mails.single().photoBy)
        } finally {
            db.close()
            file.delete()
        }
    }
}
