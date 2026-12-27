package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

/** Lines of what to bring that were kept before are asked about once, and what the person confirmed stays. The same case on the iPhone. */
class BringAgainTest {
    private val dao = FakeFolders()
    private val asked = ArrayList<String>()
    private val said = mutableMapOf("The cabin crew is trained for this." to false)
    private fun work() = FolderWork(dao, { emptyList() }, { error("no reading") }, clock = { 9_000 }, zone = ZoneOffset.UTC, brings = { l -> asked += l; said[l] })
    private fun line(f: Long, t: String, confirmed: Boolean = false) = FolderEntry(folderId = f, kind = TermFact.KIND, words = t, value = t, quote = t, source = FolderEntry.MAIL, sourceId = 1, at = 1, confirmed = confirmed,
        plan = TermFact(agreement_kind = "flight", topic = "bring", summary = t, quote = t).text())
    private suspend fun lines(f: Long) = dao.entriesOnce(f).mapNotNull(TermFact::of).filter { it.topic == "bring" }.map { it.summary }.sorted()

    @Test fun `kept lines are asked about once`() = runBlocking {
        val f = dao.insert(Folder(name = "Lisbon", state = Folder.KEPT, createdAt = 1, said = Folder.NONE))
        dao.insertEntries(listOf(line(f, "The cabin crew is trained for this."), line(f, "A printed voucher"), line(f, "Keep the ticket until you arrive", confirmed = true)))
        work().bringAgain(f)
        assertEquals(listOf("The cabin crew is trained for this.", "A printed voucher"), asked); assertEquals(listOf("A printed voucher", "Keep the ticket until you arrive"), lines(f))
        said["A printed voucher"] = true; asked.clear()
        work().bringAgain(f); work().bringAgain(f)
        assertEquals("without an answer it waits, and with one it is not asked again", listOf("A printed voucher"), asked); assertEquals(listOf("A printed voucher", "Keep the ticket until you arrive"), lines(f))
    }
}
