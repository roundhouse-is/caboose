package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import app.caboose.agent.Catalog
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
import app.caboose.mail.MailHub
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
        // Other tests of a run may leave a mailbox, which adds a step, or a model list, which hides the reading of pictures.
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        Catalog.forget(ModelServer.FIRST)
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
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.MEDICINES).fetchSemanticsNodes().isNotEmpty() || page.onAllNodesWithText(HealthWords.ADD_MEDICINE).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("WHERE IT STANDS").assertCountEquals(0)
        page.onAllNodesWithText("These sentences must not be on top.").assertCountEquals(0)
        page.onNodeWithText(HealthWords.EMPTY_HEALTH_INTRO).assertExists()
    }

    @Test fun addMedicineByHandThenOrderNowAndIOrderedMakesItCollect() {
        seedHealth()
        show("light", 1f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("Add a medicine").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Add a medicine").performScrollTo().performClick()
        // The model list is not loaded here, so reading a picture is offered too.
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.MED_TYPE).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.MED_TAKE_PHOTO).assertExists()
        page.onNodeWithText(HealthWords.MED_CHOOSE).assertExists()
        page.onNodeWithText(HealthWords.MED_TYPE).performClick()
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
            val paper = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Dr. Beispiel\nRamipril 5 mg 1-0-0\nBefund: LWK 4/5 Bulging links").copy(readAt = now, filesAt = now))
            dao.insertEntries(listOf(
                FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0", source = FolderEntry.MAIL, sourceId = paper, at = now,
                    doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = LocalDate.now().toString(), course = HealthOrders.COURSE_ONGOING))),
                FolderEntry(folderId = id, kind = "finding", value = "LWK 4/5 Bulging links", words = "Lower back disc bulge", quote = "Befund: LWK 4/5 Bulging links", source = FolderEntry.MAIL, sourceId = paper, at = now,
                    doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeFinding(FindingInfo(side = "links", area = "LWK 4/5", paper_kind = "imaging"))),
            ))
        }
        show("light", 2f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.reviewBanner(2, 1)).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.reviewBanner(2, 1)).performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Translation: Lower back disc bulge").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.SKIP_REST).assertExists()
        page.onNodeWithText(HealthWords.addSelected(0)).assertExists()
        page.onNodeWithText("Ramipril 5 mg 1 a day").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.addSelected(1)).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.addSelected(1)).performClick()
        page.waitUntil(10_000) { runBlocking { dao.entriesOnce(id).single { it.kind == "medicine" }.confirmed } }
        page.onNodeWithText("Undo").assertExists()
    }

    @Test fun explainThisReportOpensAChatWithThePaper() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen: Arterielle Hypertonie I10.90 G").copy(readAt = now, filesAt = now))
        }
        lateinit var chat: ChatVm
        page.runOnIdle { chat = ChatVm(app, SavedStateHandle()).withPage() }
        show("light", 1f) { FolderPage(id, at = "documents", onExplain = { paper, files -> chat.explainPaper(id, paper, files) }, onBack = {}) }
        page.waitUntil(5_000) { page.onAllNodesWithText("Arztbrief").fetchSemanticsNodes().isNotEmpty() }
        // The paper row carries its own Explain button, under the fold of the page.
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.EXPLAIN_REPORT).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.EXPLAIN_REPORT).performScrollTo().performClick()
        page.waitUntil(10_000) { runBlocking { AppDb.get(ctx).dao().allConversations().any { it.title == HealthWords.explainTitle("Arztbrief") } } }
        val c = runBlocking { AppDb.get(ctx).dao().allConversations().single { it.title == HealthWords.explainTitle("Arztbrief") } }
        // The first message is stored with the paper attached, or waits in the queue with the same bytes. Either comes after the chat itself.
        fun carries(t: String?) = t != null && t.startsWith(HealthWords.EXPLAIN_ASK) && "[attached:" in t
        page.waitUntil("the sent message carries the paper", 10_000) {
            runBlocking { AppDb.get(ctx).dao().messagesOnce(c.id).any { it.role == "user" && carries(it.content) } || AppDb.get(ctx).queue().allOnce().any { it.conversationId == c.id && carries(it.content) } }
        }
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
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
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

    @Test fun explainV2CardShowsSummaryFirstDisclosuresAndUrgentStrip() {
        val sample = """
            ## Bottom line
            A lower back disc bulges slightly to the left.

            ## At a glance
            - **Stands out:** Small bulge near a nerve path.
            - **Not seen in this report:** No fracture noted.

            ## Questions for your doctor
            - Does this match my symptoms?

            ## Reading notes
            - Check on the paper: the side on line 4 was partly cut off.
        """.trimIndent()
        val info = ExplainInfo(folderId = 7L, paperId = 42L, name = HealthWords.TITLE, paperName = "MRI lower back")
        show("light", 1f) {
            ExplainReportCard(
                messageKey = "test-v2",
                rawText = sample,
                info = info,
                paper = null,
                region = "DE",
                onCall = {},
                onOpenReport = {},
                onCopy = {},
                onSaveToPaper = {},
            )
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Bottom line").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("At a glance", ignoreCase = true).assertExists()
        page.onNodeWithText(HealthWords.EXPLAIN_CHECK_PAPER).assertExists()
        page.onNodeWithText("Does this match my symptoms?").assertDoesNotExist()
        page.onNodeWithText("Questions for your doctor (1)").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Does this match my symptoms?").fetchSemanticsNodes().isNotEmpty() }

        val urgent = "Urgent: report asks for same-day evaluation.\n\n## Bottom line\nPrompt review requested."
        show("dark", 2f) {
            ExplainReportCard(
                messageKey = "test-urgent",
                rawText = urgent,
                info = info,
                paper = null,
                region = "DE",
                onCall = {},
                onOpenReport = {},
                onCopy = {},
            )
        }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.EXPLAIN_URGENT_TITLE.uppercase()).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText(HealthWords.WHOM_TO_CALL).assertCountEquals(0)
        page.onNodeWithText(HealthWords.EXPLAIN_NOTE).assertExists()
        page.onNodeWithText(HealthWords.OPEN_THE_REPORT).assertExists()
        page.onAllNodesWithText(HealthWords.call("112")).assertCountEquals(1)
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
            page.waitUntil(5_000) { page.onAllNodesWithText("Medicines").fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithText("Ramipril", substring = true).assertExists()
        }
    }

    @Test fun overviewHubSectionsStackWithoutOverlap() {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val ep1Date = today.minusDays(1)
        val ep2Date = today.minusDays(3)
        val pastDate = today.minusDays(30)
        val mails = listOf(
            FolderPapers.added(1L, FolderMail.DOC, "ER summary", ms(ep1Date), "ER summary").copy(id = 10L, readAt = ms(ep1Date), filesAt = ms(ep1Date)),
            FolderPapers.added(1L, FolderMail.DOC, "Scan summary", ms(ep2Date), "Scan summary").copy(id = 20L, readAt = ms(ep2Date), filesAt = ms(ep2Date)),
            FolderPapers.added(1L, FolderMail.DOC, "Blood panel", ms(pastDate), "Blood panel").copy(id = 30L, readAt = ms(pastDate), filesAt = ms(pastDate)),
        )
        val entries = listOf(
            FolderEntry(id = 1L, folderId = 1L, kind = "medicine", value = "Kitepril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = ms(ep1Date), fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(20).toString(), course = HealthOrders.COURSE_ONGOING))),
            FolderEntry(id = 2L, folderId = 1L, kind = "finding", value = "Clear chest", words = "No issue seen", quote = "Clear chest", source = FolderEntry.MAIL, sourceId = 10L, at = ms(ep1Date), doubt = FolderEntry.AWAITS,
                plan = HealthOrders.encodeFinding(FindingInfo(date = ep1Date.toString(), paper_kind = "er_report"))),
            FolderEntry(id = 3L, folderId = 1L, kind = "finding", value = "Mild strain", words = "Muscle strain", quote = "Mild strain", source = FolderEntry.MAIL, sourceId = 10L, at = ms(ep1Date), fix = FolderEntry.MINE,
                plan = HealthOrders.encodeFinding(FindingInfo(date = ep1Date.toString(), paper_kind = "er_report"))),
            FolderEntry(id = 4L, folderId = 1L, kind = "finding", value = "Normal joint", words = "Within range", quote = "Normal joint", source = FolderEntry.MAIL, sourceId = 20L, at = ms(ep2Date), fix = FolderEntry.MINE,
                plan = HealthOrders.encodeFinding(FindingInfo(date = ep2Date.toString(), paper_kind = "imaging"))),
            FolderEntry(id = 5L, folderId = 1L, kind = "finding", value = "Normal iron", words = "Within range", quote = "Normal iron", source = FolderEntry.MAIL, sourceId = 30L, at = ms(pastDate), fix = FolderEntry.MINE,
                plan = HealthOrders.encodeFinding(FindingInfo(date = pastDate.toString(), paper_kind = "lab"))),
        )
        val state = FolderState(mails, entries)
        val told = FolderTold(archivedEpisodes = listOf(30L))
        val ep1Title = HealthHub.paperTitle(mails[0], "er_report", ep1Date)
        val ep2Title = HealthHub.paperTitle(mails[1], "imaging", ep2Date)

        show("light", 1f) {
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                Box {
                    HealthOverviewHub(
                        state = state,
                        told = told,
                        region = "DE",
                        today = today,
                        files = emptyList(),
                        trips = emptyList(),
                        closed = emptyList(),
                        onOpenView = {},
                        onAddMedicine = {},
                        onAddPapers = {},
                        onAddPractice = {},
                        onOrderNow = {},
                        onCollected = {},
                        onMarkBooked = {},
                        onAdminDone = {},
                        onAdminReply = {},
                        onArchiveEpisode = {},
                        onKeepEpisodeActive = {},
                        onOpenPaper = {},
                        onHideSafetyNet = { _, _ -> },
                    )
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.MEDICINES).fetchSemanticsNodes().isNotEmpty() }

        fun span(label: String, node: androidx.compose.ui.semantics.SemanticsNode): Triple<String, Float, Float> {
            assertTrue("$label must have positive height (got ${node.size.height})", node.size.height > 0)
            val top = node.positionInRoot.y
            return Triple(label, top, top + node.size.height)
        }
        val ordered = listOf(
            span("review banner", page.onNodeWithText(HealthWords.reviewBanner(1, 1)).fetchSemanticsNode()),
            span("today and next", page.onNodeWithText(HealthWords.TODAY_AND_NEXT.uppercase()).fetchSemanticsNode()),
            span("order card", page.onNodeWithText("Kitepril", substring = true).fetchSemanticsNode()),
            span("active episode", page.onNodeWithText(ep1Title).fetchSemanticsNode()),
            span("overview medicines", page.onNodeWithText(HealthWords.MEDICINES).fetchSemanticsNode()),
            span("overview documents", page.onNodeWithText(HealthWords.DOCUMENTS).fetchSemanticsNode()),
            span("care episodes", page.onNodeWithText(HealthWords.CARE_EPISODES.uppercase()).fetchSemanticsNode()),
            span("second episode", page.onNodeWithText(ep2Title).fetchSemanticsNode()),
            span("past episodes", page.onNodeWithText("${HealthWords.PAST_EPISODES} (1)").fetchSemanticsNode()),
        )
        for (i in 0 until ordered.lastIndex) {
            val (aName, _, aBottom) = ordered[i]
            val (bName, bTop, _) = ordered[i + 1]
            assertTrue("$aName (bottom=$aBottom) must sit above $bName (top=$bTop)", aBottom <= bTop + 1f)
        }
    }
}
