package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * An invented new job folder: the earlier contract step is open and a later mail asks whether the person joins onboarding in Hamburg or wants
 * hardware sent to Munich. Changing only the newer entry to the person's turn keeps the contract open and unstruck. With `shots` the page is
 * kept before and after the edit in light and dark, normal and largest text.
 */
class FolderTurnEditUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.of("Europe/Berlin")
    private val theme = mutableStateOf("light")
    private val scale = mutableStateOf(1f)
    private var id = 0L

    private fun ms(s: String) = Instant.parse(s).toEpochMilli()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.busy.value = emptyMap(); FolderDesk.start.value = null
        Prefs.get(ctx).update { it.copy(saidIn = PersonLanguage.name("")) }
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "New job", state = Folder.KEPT, createdAt = ms("2026-12-16T08:00:00+01:00"),
            checkedAt = now, seenAt = now, said = Folder.NONE, told = FolderTold.write(FolderTold(off = true))))
        val contractText = "Please e-sign the employment contract by Wednesday 31 December 2026."
        val question = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time."
        val contract = FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<contract@mail.example>",
            sender = "hr@northwind-jobs.example", senderName = "Northwind", subject = "Your employment contract",
            at = ms("2026-12-16T09:00:00+01:00"), text = contractText, place = FolderMail.IN, fits = "yes",
            readAt = now - 1000)
        val asking = FolderMail(folderId = id, account = "1", box = "all", uid = 2, messageId = "<onboarding@mail.example>",
            sender = "hr@northwind-jobs.example", senderName = "Northwind", subject = "Onboarding in Hamburg or hardware in Munich",
            at = ms("2026-12-18T09:00:00+01:00"), text = question, place = FolderMail.IN, fits = "yes",
            readAt = now - 1000)
        dao.insertMails(listOf(contract, asking))
        val l = listOf(
            FolderEntry(id = 1, folderId = id, kind = "step", words = "E-sign the employment contract", who = "person",
                due = "2026-12-31", quote = contractText, sourceId = contract.id, at = contract.at),
            FolderEntry(id = 2, folderId = id, kind = "step", words = "Let them know about onboarding or hardware", who = "them",
                due = "2026-12-19", quote = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?", sourceId = asking.id, at = asking.at),
        )
        dao.insertEntries(FolderState.settle(l, dao.mailsOnce(id), zone))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show() = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale.value)) { CabooseTheme(theme.value) { FolderPage(id) {} } }
    }

    private fun look(tag: String, scroll: String? = null) {
        page.waitForIdle()
        for ((name, t, s) in listOf(
            Triple("light-normal", "light", 1f), Triple("dark-normal", "dark", 1f),
            Triple("light-largest", "light", 2f), Triple("dark-largest", "dark", 2f),
        )) {
            page.runOnUiThread { theme.value = t; scale.value = s }
            page.waitForIdle()
            if (scroll != null) { page.onAllNodesWithText(scroll).onFirst().performScrollTo(); page.waitForIdle() }
            shot("turn-$tag-$name")
        }
    }

    @Test fun editKeepsOtherStep() {
        show()
        page.onAllNodesWithText("Let them know about onboarding or hardware").onFirst().assertExists()
        look("before")
        page.runOnUiThread { theme.value = "light"; scale.value = 1f }
        page.waitForIdle()

        page.onNodeWithContentDescription("More for Let them know about onboarding or hardware").performScrollTo().performClick()
        page.onNodeWithText("Not right").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("What is right?", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Yours", ignoreCase = true).performClick()
        page.onNodeWithText("Save").performClick()
        page.waitUntil(10_000) {
            runBlocking { dao.entriesOnce(id).any { it.id == 2L && it.who == "person" && it.fix == FolderEntry.MINE } }
        }
        // There is no model server in the UI test: clear the sentence retry fault so the shots show the folder.
        page.waitUntil(5_000) { FolderDesk.busy.value[id] != null }
        FolderDesk.busy.value = emptyMap()
        runBlocking { dao.setSaid(id, Folder.NONE) }
        page.waitUntil(15_000) { page.onAllNodesWithText("Saved").fetchSemanticsNodes().isEmpty() }

        val state = runBlocking { FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone) }
        assertTrue("the answer is the person's turn", state.next!!.yours)
        assertEquals("the edited task is next", "Let them know about onboarding or hardware", state.next!!.words)
        assertEquals("both open steps stay open", setOf("E-sign the employment contract", "Let them know about onboarding or hardware"), state.openSteps.map { it.words }.toSet())
        assertNull("the edit took nothing else's place", state.before(state.timeline.first { it.id == 2L }))

        page.onAllNodesWithText("E-sign the employment contract").onFirst().performScrollTo().assertExists()
        page.onAllNodesWithContentDescription("Before: E-sign the employment contract", useUnmergedTree = true).assertCountEquals(0)
        page.onAllNodesWithText("Let them know about onboarding or hardware").onFirst().performScrollTo().assertExists()
        page.onAllNodesWithText("WHERE IT STANDS").onFirst().performScrollTo()
        look("after")
        look("after-timeline", scroll = "E-sign the employment contract")
    }
}
