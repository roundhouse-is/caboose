package app.caboose.ui

import android.os.StrictMode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Opening a folder reads nothing from disk on the main thread: the mail accounts and the rest come in on IO and the page draws first. */
class FolderMainThreadUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private var id = 0L
    private val seen = CopyOnWriteArrayList<String>()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    @Test fun openingAFolderReadsNoDiskOnTheMainThread() {
        inst.runOnMainSync {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().penaltyListener(Executors.newSingleThreadExecutor()) { v ->
                seen += v.stackTrace.map { it.toString() }.filter { it.startsWith("app.caboose.") && !it.contains("FolderMainThreadUiTest") }.take(6).joinToString(" < ")
            }.build())
        }
        page.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        page.waitForIdle()
        Thread.sleep(500)
        page.waitForIdle()
        inst.runOnMainSync { StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX) }
        assertTrue("main thread disk reads: " + seen.filter { it.isNotBlank() }.joinToString("\n"), seen.none { it.isNotBlank() })
    }
}
