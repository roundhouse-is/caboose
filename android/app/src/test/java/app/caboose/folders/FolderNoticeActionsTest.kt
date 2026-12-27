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

    @Test fun otherFolderNoticesKeepDoneLaterAndClose() {
        assertEquals(
            listOf("Done" to FolderWatch.ACTION_DONE, "Later" to FolderWatch.ACTION_LATER, "Close folder" to FolderWatch.ACTION_CLOSE),
            FolderWatch.noticeActions(Nudge.Kind.Turn, "step", canMove = true),
        )
    }

    /** It says only that something is there, so nobody can say that it is done. */
    @Test fun aNoticeOfALockedHealthFolderHasOnlyLater() {
        for (k in listOf(Nudge.Kind.Medicine, Nudge.Kind.Turn)) {
            assertEquals(listOf("Later" to FolderWatch.ACTION_LATER), FolderWatch.noticeActions(k, "step", canMove = true, shut = true))
            assertEquals(emptyList<Pair<String, String>>(), FolderWatch.noticeActions(k, "step", canMove = false, shut = true))
        }
    }
}
