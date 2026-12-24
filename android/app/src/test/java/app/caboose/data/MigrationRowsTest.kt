package app.caboose.data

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

    private fun insertMail(old: SQLiteDatabase, text: String) {
        old.execSQL(
            "INSERT INTO folder_mails (id, folderId, account, box, uid, messageId, refs, sender, senderName, subject, at, text, hosts, own, newsletter, failed, fits, number, place, why, byPerson, readAt, foundAt, data, filesAt, paper, part, file, auto, reader, look, title, termsAt, termsWhy) " +
                "VALUES (1, 1, '1', 'all', 1, '', '', 'rail@example', 'Rail', 'Ticket', 100, '$text', '', 0, 0, 0, '', '', 'in', '', 0, 90, 0, '', 0, '', 0, 0, 0, '', '', '', 0, '')",
        )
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
