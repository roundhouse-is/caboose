package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

/** Numbers that an earlier version read are held to the person's own matter once, and what the person said about them stays. */
class NumbersAgainTest {
    private val dao = FakeFolders()
    private val asked = ArrayList<String>()
    /** What the decision model says of a number: not in the map when it has no answer. */
    private var mine = mapOf("LK-4471" to true, "HRB 20931" to false, "0800 5550199" to false, "TX-118" to true)
    private fun text(o: JsonObject, k: String) = o.getValue(k).jsonPrimitive.content
    private fun work(before: Long = 100) = FolderWork(dao, { emptyList() }, { error("no reading") }, clock = { 9_000 }, zone = ZoneOffset.UTC, numbersBefore = { before },
        generic = { o -> asked += text(o, "name"); text(o, "name") == "Terms" }, personal = { o -> asked += text(o, "number"); mine[text(o, "number")] })
    private suspend fun folder() = dao.insert(Folder(name = "Kestrel Cars", state = Folder.KEPT, createdAt = 1, said = Folder.NONE))
    private suspend fun mail(f: Long, id: Long, read: Long, paper: Boolean = false, name: String = "Mail $id") = dao.insertMail(FolderMail(id = id, folderId = f, account = "1", box = "all", uid = id, messageId = "<$id@cars.example>", sender = "help@cars.example",
        subject = name, at = id, text = "LK-4471 HRB 20931", place = FolderMail.IN, readAt = read, paper = if (paper) FolderMail.SHARED else ""))
    private suspend fun number(f: Long, mail: Long, value: String, fix: String = "", confirmed: Boolean = false) =
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "number", label = "other", words = "Number", value = value, quote = value, sourceId = mail, at = mail, fix = fix, confirmed = confirmed)))
    private suspend fun numbers(f: Long) = dao.entriesOnce(f).filter { it.kind == "number" }.map { it.value }.sorted()

    @Test fun `old numbers of nobody's matter go once, and what the person said stays`() = runBlocking {
        val f = folder(); mail(f, 1, 50); mail(f, 2, 60, paper = true, name = "Terms"); mail(f, 3, 500)
        number(f, 1, "LK-4471"); number(f, 1, "HRB 20931"); number(f, 1, "0800 5550199", confirmed = true); number(f, 1, "HRB 1", fix = FolderEntry.MINE)
        number(f, 2, "TX-118"); number(f, 3, "0800 5550199")
        work().read(f)
        assertEquals("the terms paper gives none, the new mail is not asked about", listOf("0800 5550199", "0800 5550199", "HRB 1", "LK-4471"), numbers(f))
        assertEquals(listOf("HRB 20931", "LK-4471", "Terms"), asked.sorted())
        work().read(f); assertEquals("nothing is asked twice", 3, asked.size)
    }

    @Test fun `without an answer it waits, and goes on where it stopped`() = runBlocking {
        val f = folder(); mail(f, 1, 50); mail(f, 2, 60); number(f, 1, "HRB 20931"); number(f, 2, "0800 5550199")
        val all = mine; mine = mapOf("0800 5550199" to false)
        work().read(f)
        assertEquals("the newest mail goes first", listOf("HRB 20931"), numbers(f))
        asked.clear(); mine = all; work().read(f)
        assertEquals("only what is left is asked", listOf("HRB 20931"), asked); assertEquals(emptyList<String>(), numbers(f))
    }

    @Test fun `a folder read by this version is left alone`() = runBlocking {
        val f = folder(); mail(f, 1, 500); number(f, 1, "HRB 20931"); work().read(f); work(before = 0).read(f)
        assertEquals(emptyList<String>(), asked); assertEquals(listOf("HRB 20931"), numbers(f))
    }

    @Test fun `a mail that was gone through is not asked again in another folder`() = runBlocking {
        val f = folder(); mail(f, 1, 50); number(f, 1, "LK-4471"); work().read(f); asked.clear()
        val r = work().moveNew(f, listOf(1), name = "Another car")!!
        work().read(r.to); assertEquals(emptyList<String>(), asked)
    }
}
