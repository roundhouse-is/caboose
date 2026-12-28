package app.caboose.folders

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderNoticeActionsTest {
    @Test fun aMedicineNoticeOffersOnlyIOrderedAndLater() {
        assertEquals(
            listOf("I ordered" to FolderWatch.ACTION_MEDICINE, "Later" to FolderWatch.ACTION_LATER),
            FolderWatch.noticeActions(Nudge.Kind.Medicine, null, canMove = true),
        )
    }

    /** A thing to do is no reason to close its folder, and of several only Later is about all. */
    @Test fun aThingToDoOffersDoneAndLaterAndNewsStillClose() {
        val done = "Done" to FolderWatch.ACTION_DONE; val later = "Later" to FolderWatch.ACTION_LATER
        assertEquals(listOf(done, later), FolderWatch.noticeActions(Nudge.Kind.Turn, "step", canMove = true))
        assertEquals(listOf("I paid it" to FolderWatch.ACTION_DONE, later), FolderWatch.noticeActions(Nudge.Kind.Turn, "step", canMove = true, bill = true))
        assertEquals(listOf(later), FolderWatch.noticeActions(Nudge.Kind.Turn, "step", canMove = true, several = true))
        assertEquals(listOf(done, later, "Close folder" to FolderWatch.ACTION_CLOSE), FolderWatch.noticeActions(Nudge.Kind.Change, "step", canMove = true))
    }

    /** It says only that something is there, so nobody can say that it is done. */
    @Test fun aNoticeOfALockedHealthFolderHasOnlyLater() {
        for (k in listOf(Nudge.Kind.Medicine, Nudge.Kind.Turn)) {
            assertEquals(listOf("Later" to FolderWatch.ACTION_LATER), FolderWatch.noticeActions(k, "step", canMove = true, shut = true))
            assertEquals(emptyList<Pair<String, String>>(), FolderWatch.noticeActions(k, "step", canMove = false, shut = true))
        }
    }
}
