package app.caboose.shop

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomOpenDelegate
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.AppDb
import app.caboose.data.MIGRATION_ABOUT_ME
import app.caboose.data.MIGRATION_INSIGHTS
import app.caboose.folders.ENTRY_ABOUT_MOVE
import app.caboose.data.WORK_STEPS_MOVE
import app.caboose.folders.PRIVATE_NOTES_MOVE
import app.caboose.folders.MIGRATION_ENTRY_ABOUT
import app.caboose.folders.MIGRATION_41_42
import app.caboose.folders.MIGRATION_42_43
import app.caboose.folders.MIGRATION_43_44
import app.caboose.folders.MIGRATION_44_45
import app.caboose.folders.MIGRATION_PRIVATE_PAPERS
import app.caboose.watch.WATCH_ENTITY_FACTS_MOVE
import app.caboose.watch.WATCH_FOLLOW_UP_MOVE
import app.caboose.watch.WATCH_MOVE
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** Opens a real version 40 database with rows, migrates it to 42, and reads the rows back. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ShopMigrationTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val name = "old40.db"

    private fun created(): List<String> {
        val sql = mutableListOf<String>()
        val statement = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteStatement::class.java)) { _, m, _ -> if (m.name == "step") false else null } as SQLiteStatement
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SQLiteConnection::class.java)) { _, m, a -> if (m.name == "prepare") { sql += a[0] as String; statement } else null } as SQLiteConnection
        val open = Class.forName("app.caboose.data.AppDb_Impl").getDeclaredMethod("createOpenDelegate").apply { isAccessible = true }.invoke(Class.forName("app.caboose.data.AppDb_Impl").getDeclaredConstructor().newInstance()) as RoomOpenDelegate
        open.createAllTables(db)
        return sql
    }

    @Before fun clean() {
        app.deleteDatabase(name)
    }

    @After fun tidy() {
        app.deleteDatabase(name)
    }

    @Test fun aVersion40DatabaseWithRowsMigratesAndKeepsThem() {
        val file = app.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (sql in created()) {
            if (sql.contains("CREATE TABLE IF NOT EXISTS `waiting`") || "`people_private`" in sql || listOf("`watches`", "`watch_sources`", "`watch_events`").any { it in sql }) continue
            val v40 = if (sql.contains("CREATE TABLE IF NOT EXISTS `shop_pages`")) {
                sql.replace(", `receiptKey` TEXT NOT NULL DEFAULT ''", "")
            } else if (sql.contains("CREATE TABLE IF NOT EXISTS `folder_mails`")) {
                sql.replace(", `hintAt` INTEGER NOT NULL DEFAULT 0", "").replace(", `photoKind` TEXT NOT NULL DEFAULT '', `shows` TEXT NOT NULL DEFAULT '', `lookedAt` INTEGER NOT NULL DEFAULT 0, `photoBy` TEXT NOT NULL DEFAULT '', `codes` TEXT NOT NULL DEFAULT ''", "")
            } else if (sql.contains("CREATE TABLE IF NOT EXISTS `shop_gifts`")) {
                sql.replace(", `look` TEXT NOT NULL DEFAULT ''", "")
            } else (MIGRATION_ABOUT_ME + MIGRATION_INSIGHTS + MIGRATION_ENTRY_ABOUT).filter { sql.contains("CREATE TABLE IF NOT EXISTS ${it.split(" ")[2]} ") }.fold(sql) { s, add -> s.replace(", " + add.substringAfter("ADD COLUMN "), "") }
            if ("price_watches" !in v40) raw.execSQL(listOf("`piecesKnown` INTEGER NOT NULL DEFAULT 0", "`foundAt` INTEGER NOT NULL DEFAULT 0", "`note` TEXT NOT NULL DEFAULT ''", "`takesUsed` INTEGER NOT NULL DEFAULT -1", "`sold` INTEGER NOT NULL DEFAULT 0", "`lowCents` INTEGER NOT NULL DEFAULT -1")
                .fold(v40) { s, c -> if ("shop_watches" in v40 || "shop_prices" in v40 || "shop_deals" in v40) s.replace(", $c", "") else s })
        }
        raw.execSQL("INSERT INTO `folders` (`id`, `name`, `state`, `createdAt`, `checkedAt`, `said`, `seenAt`, `told`, `filed`, `given`, `kind`, `boxes`, `trip`, `recipe`) VALUES (5, 'Your shopping', 'kept', 100, 100, '', 0, '', '', '', '', '', '', '')")
        raw.execSQL("INSERT INTO `shop_pages` (`folderId`, `role`, `parentId`, `number`, `shop`, `findAsked`, `paused`, `receivedAt`, `keepingAt`, `foundAt`, `trackId`, `missingAt`, `lateAt`, `kind`, `kindBy`, `kindAt`, `sender`, `sortedAt`) VALUES (5, 'shopping', 0, '', '', 0, 0, 0, 0, 0, 0, 0, 0, 'order', '', 0, '', 0)")
        raw.version = 40
        raw.close()

        val opened = Room.databaseBuilder(app, AppDb::class.java, name)
            .addMigrations(
                object : Migration(40, 41) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_WAITING.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(41, 42) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_41_42.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(42, 43) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_42_43.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(43, 44) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_43_44.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(44, 45) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_44_45.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(45, 46) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_SHOP_GIFT_LOOK.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(46, 47) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_PRIVATE_PAPERS.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(47, 48) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_ABOUT_ME.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(48, 49) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_PRICE_WATCHES.forEach { db.execSQL(it) }
                    }
                },
                object : Migration(49, 50) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        MIGRATION_INSIGHTS.forEach { db.execSQL(it) }
                    }
                },
                ENTRY_ABOUT_MOVE,
                PRIVATE_NOTES_MOVE,
                WORK_STEPS_MOVE,
                WATCH_MOVE,
                WATCH_FOLLOW_UP_MOVE,
                WATCH_ENTITY_FACTS_MOVE,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val folder = runBlocking { opened.folders().one(5) }
            assertEquals("Your shopping", folder?.name)
            val page = runBlocking { opened.shop().page(5) }
            assertEquals("shopping", page?.role)
            assertEquals("", page?.receiptKey)
            assertTrue(runBlocking { opened.shop().allWaiting().isEmpty() })
            val id = runBlocking {
                opened.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = 5, key = "k", since = 200, nextAt = 200))
            }
            assertTrue(id > 0)
        } finally {
            opened.close()
        }
    }
}
