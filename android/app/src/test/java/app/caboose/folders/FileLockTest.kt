package app.caboose.folders

import app.caboose.data.AppLock
import app.caboose.share.ShareFiles
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Files of a health folder, page pictures and shared PDFs, and the app switcher. */
class FileLockTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyFolderPaperNamesAreManagedInMedia() {
        assertTrue(FolderFiles.managedName("901.pdf"))
        assertTrue(FolderFiles.managedName("12.jpg"))
        assertTrue(FolderFiles.managedName("3.png"))
        assertTrue(FolderFiles.managedName("4.pkpass"))
        assertFalse(FolderFiles.managedName("up_1.jpg"))
        assertFalse(FolderFiles.managedName("doc-abc.txt"))
        assertFalse(FolderFiles.managedName("letter_1.txt"))
    }

    @Test fun oldFolderPapersMoveIntoMedia() {
        val from = tmp.newFolder("folders"); val to = tmp.newFolder("media")
        File(from, "901.pdf").writeText("health paper")
        File(to, "902.pdf").writeText("existing")
        FolderFiles.moveOld(from, to)
        assertTrue(File(to, "901.pdf").isFile)
        assertEquals("health paper", File(to, "901.pdf").readText())
        assertTrue(File(to, "902.pdf").isFile)
        assertFalse(File(from, "901.pdf").exists())
    }

    @Test fun pagePictureDirsAreDeletedAtStartAndOtherCacheStays() {
        val cache = tmp.newFolder("cache")
        val old = File(cache, "folder-pages-123").apply { mkdirs(); File(this, "0.jpg").writeText("x") }
        val other = File(cache, "keep").apply { mkdirs(); File(this, "x").writeText("x") }
        FolderPdf.clearPages(cache)
        assertFalse(old.exists())
        assertTrue(other.exists())
    }

    @Test fun shareFilesGoInShareAndAreDeletedAtStart() {
        val cache = tmp.newFolder("cache")
        assertEquals("share", ShareFiles.FOLDER)
        val f = File(cache, "share").apply { mkdirs() }.resolve("a.pdf").apply { writeText("x") }
        ShareFiles.clear(cache)
        assertFalse(f.exists())
    }

    @Test fun aShareFileIsDeletedWhenTheSheetReturns() {
        val f = tmp.newFile("a.pdf").apply { writeText("x") }
        ShareFiles.discard(f)
        assertFalse(f.exists())
    }

    @Test fun recentsAreHiddenOnlyOnAndroid13AndLaterUnderTheLock() {
        assertFalse(AppLock.recentsHidden(32, protected = true))
        assertTrue(AppLock.recentsHidden(33, protected = true))
        assertFalse(AppLock.recentsHidden(34, protected = false))
    }
}
