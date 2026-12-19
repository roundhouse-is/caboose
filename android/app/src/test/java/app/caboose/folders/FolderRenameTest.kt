package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** A name the person gives a folder, see docs/design/folder-rename.md. The iPhone has the same tests. */
class FolderRenameTest {
    private fun folder(id: Long = 1, name: String = "Employment contract", given: String = "") = Folder(id = id, name = name, given = given, state = Folder.KEPT, createdAt = 10, checkedAt = 10)
    private fun work(dao: FakeFolders) = FolderWork(dao, { emptyList() }, { FolderModel(4_000) { _, _ -> "" } }, { 100L }, ZoneId.of("UTC"))

    @Test fun givenWinsOverLaterNaming() {
        assertEquals("Laptop repair", folder(given = "Laptop repair").shown)
        assertEquals("Employment contract", folder().shown)
        // A later naming writes name only and never shows over the person's name.
        val later = folder(given = "Laptop repair").copy(name = "Employment contract, second reading")
        assertEquals("Laptop repair", later.shown)
        assertEquals("Employment contract, second reading", later.name)
    }

    @Test fun renameKeepsTheAppsNameAndLaterReadingLeavesIt() = runBlocking {
        val dao = FakeFolders(); val id = dao.insert(folder()); val w = work(dao)
        val old = w.rename(id, "  Laptop   repair ")
        assertEquals("", old)
        val saved = dao.one(id)!!
        assertEquals("Laptop repair", saved.given); assertEquals("Employment contract", saved.name); assertEquals("Laptop repair", saved.shown)
        // A later reading and a new name of the app leave what the person gave.
        w.read(id)
        dao.folders[id] = dao.one(id)!!.copy(name = "A later model name")
        assertEquals("Laptop repair", dao.one(id)!!.given)
        assertEquals("Laptop repair", dao.one(id)!!.shown)
    }

    @Test fun aTitleTypedAtTheStartIsKept() = runBlocking {
        val dao = FakeFolders()
        val w = FolderWork(dao, { emptyList() }, { FolderModel(4_000) { _, _ -> "{\"name\":\"Trip\",\"search\":[\"rentacar\"]}" } }, { 100L }, ZoneId.of("UTC"))
        for (boxes in listOf(emptySet(), setOf("1"))) {
            val id = w.begin("Townname Trip December 2026", FolderWork.Reach(boxes))
            val f = dao.one(id)!!
            assertEquals("Townname Trip December 2026", f.shown)
            // The app's own name stays behind it, for Use Caboose's name.
            assertEquals("Trip", f.name)
            dao.folders.remove(id)
        }
    }

    @Test fun clearingGivesTheAppsNameAndUndoRestoresTheGiven() = runBlocking {
        val dao = FakeFolders(); val id = dao.insert(folder()); val w = work(dao)
        w.rename(id, "Laptop repair")
        val old = w.rename(id, null)
        assertEquals("Laptop repair", old)
        assertEquals("", dao.one(id)!!.given); assertEquals("Employment contract", dao.one(id)!!.shown)
        w.restoreGiven(id, old!!)
        assertEquals("Laptop repair", dao.one(id)!!.shown)
        // Saving the app's own name counts as going back.
        assertEquals("", FolderName.givenFor("Employment contract", dao.one(id)!!))
        assertEquals("Laptop repair", FolderName.givenFor("Laptop repair", dao.one(id)!!))
    }

    @Test fun lengthsSpacesControlSignsAndDuplicates() {
        assertNotNull(FolderName.problem("", emptyList()))
        assertEquals(FolderName.EMPTY, FolderName.problem("   \n\t ", emptyList()))
        assertNull(FolderName.problem("A", emptyList()))
        assertNull(FolderName.problem("A".repeat(60), emptyList()))
        assertEquals(60, FolderName.normalized("A".repeat(61)).length)
        assertEquals(60, FolderName.typed("A".repeat(61)).length)
        assertEquals("Laptop repair", FolderName.normalized("  Laptop \n  repair  "))
        assertEquals("Laptop repair", FolderName.normalized("Laptop\u0007 repair"))
        assertNull(FolderName.counter("x".repeat(44)))
        assertEquals("45 of 60", FolderName.counter("x".repeat(45)))
        assertEquals("60 of 60", FolderName.counter("x".repeat(60)))
        // Without case and accents.
        assertEquals(FolderName.DUPLICATE, FolderName.problem("EMPLOYMENT CONTRACT", listOf("Employment contract")))
        assertEquals(FolderName.DUPLICATE, FolderName.problem("Cafe", listOf("Café")))
        assertNull(FolderName.problem("Laptop repair", listOf("Employment contract")))
        assertTrue(FolderName.sameAsNow("  Laptop   repair ", folder(given = "Laptop repair")))
        assertFalse(FolderName.sameAsNow("Employment contract", folder(given = "Laptop repair")))
        // Save is on for a valid name that differs, also with spaces around it; off for the same, empty or duplicate.
        val f = folder(given = "Laptop repair")
        assertTrue(FolderName.canSave("  Ledger  ", f, listOf("Employment contract")))
        assertFalse(FolderName.canSave("  Laptop   repair ", f, listOf("Employment contract")))
        assertFalse(FolderName.canSave("   ", f, listOf("Employment contract")))
        assertFalse(FolderName.canSave("employment contract", f, listOf("Employment contract")))
    }

    @Test fun backupCarriesBothAndAnOlderOneHasNoGiven() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val copy = FolderCopy(listOf(folder(given = "Laptop repair")), emptyList(), emptyList())
        val back = json.decodeFromString<FolderCopy>(json.encodeToString(copy))
        assertEquals("Laptop repair", back.folders.single().given)
        assertEquals("Employment contract", back.folders.single().name)
        assertEquals("Laptop repair", back.folders.single().shown)
        val old = """{"folders":[{"id":1,"name":"Employment contract","state":"kept","createdAt":10,"checkedAt":10}],"mails":[],"entries":[]}"""
        val older = json.decodeFromString<FolderCopy>(old)
        assertEquals("", older.folders.single().given)
        assertEquals("Employment contract", older.folders.single().shown)
    }
}
