package app.caboose.data

import androidx.room.RoomOpenHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

/** Room refuses to open a database whose migrated tables differ from its own, so the migration is held to what Room writes for a new one. */
class MigrationTest {
    /** The statements Room runs to create the current schema, read from its generated code. */
    private fun created(): List<String> {
        val sql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, m, a -> if (m.name == "execSQL") sql += a[0] as String; null } as SupportSQLiteDatabase
        val c = Class.forName("app.caboose.data.AppDb_Impl\$1").declaredConstructors.single().apply { isAccessible = true }
        val d = c.newInstance(*c.parameterTypes.map { if (it == Int::class.javaPrimitiveType) 5 else null }.toTypedArray()) as RoomOpenHelper.Delegate
        d.createAllTables(db)
        return sql
    }

    @Test fun theQueueTableIsTheOneRoomExpects() {
        val want = created().filter { "send_queue" in it }.toSet()
        assertEquals(2, want.size)
        assertEquals(want, MIGRATION_4_5.filter { it.startsWith("CREATE") }.toSet())
    }
    @Test fun theTilesColumnIsTheOneRoomExpects() {
        val messages = created().single { it.startsWith("CREATE TABLE") && "`messages`" in it }
        assertTrue(messages.endsWith(", `tiles` TEXT)"))
        assertTrue("ALTER TABLE `messages` ADD COLUMN `tiles` TEXT" in MIGRATION_4_5)
    }
    @Test fun nothingExistingIsDropped() = assertTrue(MIGRATION_4_5.none { "DROP" in it || "DELETE FROM" in it })
}
