package app.caboose.folders

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the sheets offer that put something into a folder: the mail picker, the papers, the card of a bill, "Move some" and joining two. */
class FolderPickTest {
    private fun f(id: Long, name: String, kind: String = "", state: String = Folder.KEPT) = Folder(id = id, name = name, kind = kind, state = state, createdAt = id)
    private val all = listOf(f(1, "Boiler repair"), f(2, "Your bills", Folder.BILLS), f(3, "Your health", Folder.HEALTH), f(4, "Your people", Folder.PEOPLE), f(5, "Old flat", state = Folder.CLOSED),
        f(6, "People of old", Folder.PEOPLE, Folder.CLOSED), f(7, "Lumi order"), f(8, "Gone", state = Folder.REMOVED))

    @Test fun `no sheet offers Your people`() {
        assertEquals(listOf(1L, 2L, 3L, 7L), FolderPick.add(all).map { it.id })
        assertEquals(listOf(2L, 3L, 5L), FolderPick.move(all, 1, setOf(7)) { false }.map { it.id })
        assertEquals(listOf(2L, 5L), FolderPick.join(all, 1, setOf(7)).map { it.id })
    }
    @Test fun `a locked folder takes nothing in from another one`() = assertEquals(listOf(2L, 5L), FolderPick.move(all, 1, setOf(7)) { it.kind == Folder.HEALTH }.map { it.id })
}
