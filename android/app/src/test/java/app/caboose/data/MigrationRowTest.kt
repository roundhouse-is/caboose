package app.caboose.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.folders.MIGRATION_13_14
import app.caboose.folders.MIGRATION_15_16
import app.caboose.folders.MIGRATION_16_17
import app.caboose.folders.MIGRATION_17_18
import app.caboose.folders.MIGRATION_18_19
import app.caboose.folders.MIGRATION_19_20
import app.caboose.folders.MIGRATION_20_21
import app.caboose.folders.MIGRATION_21_22
import app.caboose.folders.MIGRATION_23_24
import app.caboose.folders.MIGRATION_25_26
import app.caboose.folders.MIGRATION_28_29
import app.caboose.folders.MIGRATION_30_31
import app.caboose.folders.MIGRATION_32_33
import app.caboose.folders.MIGRATION_33_34
import app.caboose.folders.MIGRATION_34_35
import app.caboose.folders.MIGRATION_41_42
import app.caboose.folders.MIGRATION_42_43
import app.caboose.folders.MIGRATION_43_44
import app.caboose.folders.MIGRATION_PAPER_READER
import app.caboose.folders.MIGRATION_RECIPE
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** The 42 to 43 migration on a table with rows of 42 and of the last release: the three picture columns get their defaults and nothing else changes. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MigrationRowTest {
    @Test fun thePictureColumnsAreAddedToAnExistingRow() {
        val ctx: Application = ApplicationProvider.getApplicationContext()
        val file = File(ctx.cacheDir, "migration-row-${System.nanoTime()}.db")
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            MIGRATION_13_14.forEach { db.execSQL(it) }
            val alters = (MIGRATION_15_16 + MIGRATION_16_17 + MIGRATION_17_18 + MIGRATION_18_19 + MIGRATION_19_20 + MIGRATION_20_21 + MIGRATION_21_22 +
                MIGRATION_23_24 + MIGRATION_25_26 + MIGRATION_PAPER_READER + MIGRATION_28_29 + MIGRATION_30_31 + MIGRATION_RECIPE + MIGRATION_32_33 +
                MIGRATION_33_34 + MIGRATION_34_35 + MIGRATION_41_42).filter { it.startsWith("ALTER TABLE `folder_mails`") }
            alters.forEach { db.execSQL(it) }
            db.execSQL("INSERT INTO folders (id, name, state, createdAt, checkedAt, said) VALUES (1, 'Repair', 'kept', 1, 1, '')")
            db.execSQL("INSERT INTO folder_mails (folderId, account, box, uid, messageId, refs, sender, senderName, subject, at, text, hosts, own, newsletter, failed, fits, number, place, why, byPerson, readAt, hintAt) " +
                "VALUES (1, '1', 'INBOX', 7, '<photo@example>', '', 'office@example.test', 'Office', 'A photo', 9, 'old words', '', 0, 0, 0, '', '', 'in', '', 0, 1, 5)")
            MIGRATION_42_43.forEach { db.execSQL(it) }
            MIGRATION_43_44.forEach { db.execSQL(it) }
            db.rawQuery("SELECT subject, text, hintAt, photoKind, shows, lookedAt, photoBy FROM folder_mails WHERE id = 1", null).use { c ->
                assertEquals(true, c.moveToFirst())
                assertEquals("A photo", c.getString(0))
                assertEquals("old words", c.getString(1))
                assertEquals(5L, c.getLong(2))
                assertEquals("", c.getString(3))
                assertEquals("", c.getString(4))
                assertEquals(0L, c.getLong(5))
                assertEquals("", c.getString(6))
            }
        } finally {
            db.close(); file.delete()
        }
    }
}
