package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Health folder screens at light and dark, normal and largest text, with invented data only. */
class HealthUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = inst.targetContext.applicationContext as Application
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        AppDb.get(ctx).queue().allOnce().forEach { AppDb.get(ctx).queue().delete(it.id) }
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true) }
        AppLock.unlock(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        AppDb.get(ctx).queue().allOnce().forEach { AppDb.get(ctx).queue().delete(it.id) }
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
    }

    private fun seedHealth(kind: String = Folder.HEALTH): Long = runBlocking {
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = kind))
        id
    }

    private fun show(theme: String, scale: Float, what: @androidx.compose.runtime.Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { what() } }
    }

    @Test fun stepOneStartsYourHealthAndThenOpensIt() {
        show("light", 2f) { NewFolderHost() }
        page.runOnIdle { FolderDesk.start.value = FolderStart() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Your health").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Your health").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.START_TEXT).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Start").performClick()
        page.waitUntil(10_000) { FolderDesk.start.value == null && runBlocking { dao.allOnce().any { it.kind == Folder.HEALTH } } }
        assertTrue(runBlocking { dao.allOnce().single { it.kind == Folder.HEALTH }.name == HealthWords.TITLE })
        page.runOnIdle { FolderDesk.start.value = FolderStart() }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.OPEN_START).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.OPEN_START).assertExists()
    }

    @Test fun theStartCardEndsWithTheLockLineForThePhoneState() {
        assertNull("a phone with a screen lock and the switch off says nothing", AppLock.startLine(hasScreenLock = true, on = false))
        assertEquals(HealthWords.START_LOCK_ON, AppLock.startLine(hasScreenLock = true, on = true))
        assertEquals(HealthWords.START_NO_LOCK, AppLock.startLine(hasScreenLock = false, on = true))
        show("light", 1f) { NewFolderHost() }
        page.runOnIdle { FolderDesk.start.value = FolderStart(healthCard = true) }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.START_TEXT).fetchSemanticsNodes().isNotEmpty() }
        if (AppLock.hasScreenLock(ctx)) page.onNodeWithText(HealthWords.START_LOCK_ON).assertExists()
        else page.onNodeWithText(HealthWords.START_NO_LOCK).assertExists()
        page.onAllNodesWithText("Lock this folder?").assertCountEquals(0)
    }

    @Test fun oldPerFolderLockFileIsGoneAtTheStart() {
        ctx.getSharedPreferences("folder_lock", android.content.Context.MODE_PRIVATE).edit().putBoolean("locked:1", true).commit()
        assertTrue(ctx.getSharedPreferences("folder_lock", android.content.Context.MODE_PRIVATE).getBoolean("locked:1", false))
        AppLock.install(ctx)
        assertTrue(ctx.getSharedPreferences("folder_lock", android.content.Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test fun theWhomToCallCardStacksEveryCallBelowItsLabelAtLargeText() {
        show("light", 2f) {
            Box(Modifier.width(320.dp).testTag("card")) {
                ExplainCard(null, "DE", onCall = {}, onOpenReport = null)
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.WHOM_TO_CALL).fetchSemanticsNodes().isNotEmpty() }
        val card = page.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        val dp = ctx.resources.displayMetrics.density
        for ((label, button) in listOf(HealthWords.ROW_EMERGENCY to HealthWords.call("112"), HealthWords.ROW_OUT_OF_HOURS to HealthWords.call("116117"))) {
            val l = page.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            val b = page.onNode(hasText(button) and hasClickAction()).fetchSemanticsNode().boundsInRoot
            assertTrue("$button stands under $label", b.top >= l.bottom - 1f)
            assertTrue("$button is full width: ${b.width} of ${card.width}", b.width >= card.width - 30f * dp)
        }
    }

    @Test fun aHealthPageHasNoSentencesOnTop() {
        seedHealth()
        runBlocking { dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", words = "Kontrolle", quote = "x", source = FolderEntry.ADDED, sourceId = 0, at = System.currentTimeMillis(), fix = FolderEntry.MINE))) }
        // Text that would have been on top in an ordinary folder.
        runBlocking { dao.setSaid(id, "These sentences must not be on top.") }
        show("dark", 2f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("MEDICINES").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("WHERE IT STANDS").assertCountEquals(0)
        page.onAllNodesWithText("These sentences must not be on top.").assertCountEquals(0)
        page.onNodeWithText("DIAGNOSES").performScrollTo().assertExists()
    }

    @Test fun addMedicineByHandThenOrderNowAndIOrderedMakesItCollect() {
        seedHealth()
        show("light", 1f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("Add a medicine").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Add a medicine").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Name").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Name").performTextReplacement("Ramipril")
        page.onNodeWithContentDescription("Strength").performTextReplacement("5 mg")
        page.onNodeWithContentDescription("How many a day").performTextReplacement("1")
        page.onNodeWithContentDescription("In a full pack").performTextReplacement("28")
        page.onNodeWithText("Save").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Order by", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Order now").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("I ordered").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Copy").assertExists()
        page.onNodeWithText("I ordered").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Collect by", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Collect by", substring = true).assertExists()
        val e = runBlocking { dao.entriesOnce(id).single { it.kind == "medicine" } }
        assertEquals("collect", HealthOrders.parseInfo(e).stage)
        assertEquals(LocalDate.now().toString(), HealthOrders.parseInfo(e).ordered)
    }

    @Test fun keepingAWaitingItemMovesItIntoMedicines() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            val paper = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Dr. Beispiel\nRamipril 5 mg 1-0-0").copy(readAt = now, filesAt = now))
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0", source = FolderEntry.MAIL, sourceId = paper, at = now,
                doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = LocalDate.now().toString())))))
        }
        show("light", 2f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("CHECK THESE").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Keep").performClick()
        page.waitUntil(10_000) { runBlocking { dao.entriesOnce(id).single { it.kind == "medicine" }.confirmed } }
        page.waitForIdle()
        page.onAllNodesWithText("CHECK THESE").assertCountEquals(0)
        page.onNodeWithText("Ramipril 5 mg").performScrollTo().assertExists()
    }

    @Test fun explainThisReportOpensAChatWithThePaper() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen: Arterielle Hypertonie I10.90 G").copy(readAt = now, filesAt = now))
        }
        lateinit var chat: ChatVm
        page.runOnIdle { chat = ChatVm(app, SavedStateHandle()) }
        show("light", 1f) { FolderPage(id, onExplain = { paper, files -> chat.explainPaper(id, paper, files) }, onBack = {}) }
        page.waitUntil(5_000) { page.onAllNodesWithText("Arztbrief").fetchSemanticsNodes().isNotEmpty() }
        // The paper row carries its own Explain button, under the fold of the page.
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.EXPLAIN_REPORT).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.EXPLAIN_REPORT).performScrollTo().performClick()
        page.waitUntil(10_000) { runBlocking { AppDb.get(ctx).dao().allConversations().any { it.title == HealthWords.explainTitle("Arztbrief") } } }
        val c = runBlocking { AppDb.get(ctx).dao().allConversations().single { it.title == HealthWords.explainTitle("Arztbrief") } }
        // The first message is stored with the paper attached, or waits in the queue with the same bytes.
        val msgs = runBlocking { AppDb.get(ctx).dao().messagesOnce(c.id) }
        val queued = runBlocking { AppDb.get(ctx).queue().allOnce().firstOrNull { it.conversationId == c.id } }
        val sent = msgs.any { it.role == "user" && it.content.startsWith(HealthWords.EXPLAIN_ASK) && "[attached:" in it.content } ||
            queued?.content?.let { it.startsWith(HealthWords.EXPLAIN_ASK) && "[attached:" in it } == true
        assertTrue("the sent message carries the paper", sent)
    }

    @Test fun theFixedCardStandsUnderAnExplainAnswer() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            val paper = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Dr. Beispiel").copy(readAt = now, filesAt = now))
            val cid = "ui-explain"
            AppDb.get(ctx).dao().upsert(Conversation(cid, HealthWords.explainTitle("Arztbrief"), now - 60_000, now))
            AppDb.get(ctx).dao().insert(Message(conversationId = cid, role = "user", content = HealthWords.EXPLAIN_ASK, createdAt = now - 50_000))
            AppDb.get(ctx).dao().insert(Message(conversationId = cid, role = "assistant", content = "1. The paper\nA doctor's letter from Praxis Dr. Beispiel.\n\n5. What the report says about urgency\nThe report does not say how urgent this is. Your doctor can.", createdAt = now - 40_000))
            ExplainChats.record(ctx, cid, ExplainInfo(id, paper, HealthWords.TITLE, "Arztbrief"))
        }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle {
            vmApp = AppVm(app)
            vmChat = ChatVm(app, SavedStateHandle())
        }
        show("light", 2f) {
            Box(Modifier.fillMaxSize()) {
                ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0))
            }
        }
        page.runOnIdle { vmChat.open("ui-explain") }
        page.waitUntil(10_000) { page.onAllNodesWithText(HealthWords.WHOM_TO_CALL).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.WHOM_TO_CALL).performScrollTo().assertExists()
        page.onNodeWithText(HealthWords.EXPLAIN_NOTE, substring = true).assertExists()
        page.onNodeWithText(HealthWords.OPEN_THE_REPORT).assertExists()
    }

    @Test fun aLockedHealthFolderSaysLockedInTheLibrary() {
        seedHealth()
        AppLock.forgetOpen()
        show("light", 1f) { FolderShelf() }
        if (AppLock.applies(ctx)) {
            page.waitUntil(5_000) { page.onAllNodesWithContentDescription(HealthWords.LOCKED_LIBRARY).fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithContentDescription(HealthWords.LOCKED_LIBRARY).assertExists()
        } else {
            page.waitUntil(5_000) { page.onAllNodesWithContentDescription("${HealthWords.TITLE}. ", substring = true).fetchSemanticsNodes().isNotEmpty() }
            page.onAllNodesWithContentDescription(HealthWords.LOCKED_LIBRARY).assertCountEquals(0)
        }
        page.runOnIdle { AppLock.unlock(ctx) }
        page.waitForIdle()
        page.waitUntil(5_000) {
            page.onAllNodesWithContentDescription(HealthWords.LOCKED_LIBRARY).fetchSemanticsNodes().isEmpty() &&
                page.onAllNodesWithContentDescription(HealthWords.TITLE, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        page.onAllNodesWithContentDescription(HealthWords.TITLE, substring = true)[0].assertExists()
    }

    @Test fun aLockedHealthFolderShowsNoContent() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = LocalDate.now().toString())))))
        }
        AppLock.forgetOpen()
        show("light", 2f) { FolderPage(id) {} }
        if (AppLock.applies(ctx)) {
            page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.LOCKED_TITLE).fetchSemanticsNodes().isNotEmpty() }
            page.onAllNodesWithText("Ramipril").assertCountEquals(0)
            page.onAllNodesWithText("MEDICINES").assertCountEquals(0)
        } else {
            page.waitUntil(5_000) { page.onAllNodesWithText("MEDICINES").fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithText("Ramipril 5 mg").assertExists()
        }
    }
}
