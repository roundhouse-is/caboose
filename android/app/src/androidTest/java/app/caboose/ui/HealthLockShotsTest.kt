package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.*
import app.caboose.surfaces.Links
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale

/** Pictures of the lock screens and states, light and dark, normal and largest text. */
class HealthLockShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis()
    private val chatId = "lock-shot-chat"
    private val ANSWERS = "lock-shot-answers"
    private var folderId = 0L
    private var state by mutableStateOf("start")
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private lateinit var vmApp: AppVm
    private lateinit var vmChat: ChatVm

    @Before fun clean() = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
        dao.clear(); FolderDesk.start.value = null; Links.wanted.value = null
        ExplainChats.forget(ctx, chatId); FolderChats.forget(ctx, chatId)
        AppLock.install(ctx)
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true, chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        FolderDesk.start.value = null
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
        dao.clear(); ExplainChats.forget(ctx, chatId); FolderChats.forget(ctx, chatId)
        prefs.update { it.copy(lockOn = true, theme = "system") }
    }

    private fun resetData() {
        runBlocking {
            AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
            dao.clear(); ExplainChats.forget(ctx, chatId); FolderChats.forget(ctx, chatId)
        }
        FolderDesk.start.value = null
    }

    private fun seedHealth(explain: Boolean = false) {
        resetData()
        runBlocking {
            val fid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            folderId = fid
            dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-11-24", needs = "5", stage = "order")))))
            if (explain) {
                val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "Arztbrief", now - 60_000, "Praxis Dr. Beispiel\nKöln, 03.11.2026").copy(readAt = now - 60_000, filesAt = now - 60_000))
                AppDb.get(app).dao().upsert(Conversation(chatId, HealthWords.explainTitle("Arztbrief"), now - 60_000, now))
                AppDb.get(app).dao().insert(Message(conversationId = chatId, role = "user", content = HealthWords.EXPLAIN_ASK, createdAt = now - 50_000))
                AppDb.get(app).dao().insert(Message(conversationId = chatId, role = "assistant", content = "1. The paper\nA doctor's letter from Praxis Dr. Beispiel.", createdAt = now - 40_000))
                ExplainChats.record(ctx, chatId, ExplainInfo(fid, paper, HealthWords.TITLE, "Arztbrief"))
            }
        }
    }

    private fun openFeed() {
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (state) {
                        "start" -> NewFolderHost()
                        "settings" -> SettingsPanes(Win(360, 800, scale), vmApp, start = HealthWords.LOCK_SECTION, onBack = {}, onServer = {})
                        "library" -> Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().padding(16.dp)) { Column(Modifier.fillMaxSize()) { FolderShelf() } }
                        "locked-page" -> LockedScreen(title = HealthWords.lockedTitle(HealthWords.TITLE), bar = HealthWords.TITLE, onUnlock = {}, hasScreenLock = true, onSettings = {}, onBack = {}, backLabel = "Back")
                        "chat-locked", "chat-answers" -> ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
                        "chats-locked", "chats-open" -> Column(Modifier.fillMaxSize().background(C.bg)) { Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) } }
                        "health-page" -> FolderPage(folderId) {}
                        "timetable" -> TimetableScreen(vmApp, Win(411, 900, scale), onSettings = {}, onOpenChat = {})
                    }
                }
            }
        }
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        // Two frames, so that the picture is of what the state says and not of the one before.
        repeat(2) { val drawn = java.util.concurrent.CountDownLatch(1); inst.runOnMainSync { android.view.Choreographer.getInstance().postFrameCallback { drawn.countDown() } }; drawn.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitForState(s: String) {
        val timeout = 8_000L
        fun shown(): Boolean = when (s) {
            "start" -> page.onAllNodesWithText(HealthWords.START_TEXT).fetchSemanticsNodes().isNotEmpty()
            "settings" -> page.onAllNodesWithText(if (AppLock.hasScreenLock(ctx)) HealthWords.LOCK_SWITCH else HealthWords.SET_LOCK_FIRST).fetchSemanticsNodes().isNotEmpty()
            "library" -> page.onAllNodesWithContentDescription(HealthWords.TITLE, substring = true).fetchSemanticsNodes().isNotEmpty()
            "locked-page" -> page.onAllNodesWithText(HealthWords.LOCKED_TITLE).fetchSemanticsNodes().isNotEmpty()
            "chat-locked" -> page.onAllNodesWithText(HealthWords.LOCKED_TITLE).fetchSemanticsNodes().isNotEmpty() && page.onAllNodesWithText(HealthWords.lockedChat(HealthWords.TITLE)).fetchSemanticsNodes().isNotEmpty()
            "chat-answers" -> page.onAllNodesWithText("penicillin", substring = true).fetchSemanticsNodes().isNotEmpty()
            "chats-locked" -> page.onAllNodesWithText(HealthWords.EXPLAIN_PLACEHOLDER).fetchSemanticsNodes().isNotEmpty()
            "chats-open" -> page.onAllNodesWithText(HealthWords.explainTitle("Arztbrief"), substring = true).fetchSemanticsNodes().isNotEmpty()
            "health-page" -> page.onAllNodesWithText(HealthWords.MEDICINES).fetchSemanticsNodes().isNotEmpty() && page.onAllNodesWithText("Ramipril", substring = true).fetchSemanticsNodes().isNotEmpty()
            else -> true
        }
        page.waitUntil(timeout) { shown() }
    }

    private fun shoot(label: String) {
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitForIdle()
            waitForState(state)
            capture("lock-$label-$th-$tag")
        }
    }

    private fun prepare(s: String, on: Boolean = true) {
        page.runOnIdle { state = s; prefs.update { it.copy(lockOn = on) }; theme = "light"; scale = 1f }
        page.waitForIdle()
    }

    @Test fun secureStates() {
        if (!AppLock.hasScreenLock(ctx)) return
        openFeed()

        // The start card with the lock line, and the switch off with no line.
        runBlocking { prefs.update { it.copy(lockOn = true) } }
        FolderDesk.start.value = FolderStart(healthCard = true)
        prepare("start", on = true)
        shoot("start-on")
        runOnIdlePrefer { prefs.update { it.copy(lockOn = false) } }
        page.waitForIdle()
        shoot("start-off")

        // Settings Lock, on and off.
        prepare("settings", on = true)
        shoot("settings-on")
        runOnIdlePrefer { prefs.update { it.copy(lockOn = false) } }
        page.waitForIdle()
        shoot("settings-off")

        // The locked page has a back arrow, like every pushed page.
        prepare("locked-page", on = true)
        waitForState("locked-page")
        check(page.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()) { "the locked page needs a back arrow" }
        shoot("locked-page")

        // Library row locked, its long press menu, and open.
        seedHealth()
        AppLock.forgetOpen()
        prepare("library", on = true)
        shoot("library-locked")
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitForIdle(); waitForState("library")
            page.onAllNodesWithContentDescription(HealthWords.LOCKED_LIBRARY).fetchSemanticsNodes().let { if (it.isNotEmpty()) page.onNodeWithContentDescription(HealthWords.LOCKED_LIBRARY) else error("no locked row") }.performTouchInput { longClick() }
            page.waitForIdle()
            page.waitUntil(5_000) { page.onAllNodesWithText("Unlock").fetchSemanticsNodes().isNotEmpty() }
            capture("lock-library-menu-$th-$tag")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            page.waitForIdle()
        }
        page.runOnIdle { AppLock.unlock(ctx) }
        page.waitForIdle()
        shoot("library-open")

        // Chats list: Explain title hidden while shut, shown when open.
        seedHealth(explain = true)
        AppLock.forgetOpen()
        prepare("chats-locked", on = true)
        waitForState("chats-locked")
        check(page.onAllNodesWithText("Explain: locked report").fetchSemanticsNodes().isNotEmpty()) { "the locked Explain chat says locked report" }
        shoot("chats-locked")
        page.runOnIdle { AppLock.unlock(ctx) }
        page.waitForIdle()
        page.runOnIdle { state = "chats-open" }
        shoot("chats-open")

        // A chat on it shows the locked screen.
        seedHealth(explain = true)
        AppLock.forgetOpen()
        page.runOnIdle { vmChat.open(chatId) }
        prepare("chat-locked", on = true)
        shoot("chat-locked")

        // Any other chat answers from it while it is locked, and names it without what is in it.
        runBlocking {
            AppDb.get(app).dao().upsert(Conversation(ANSWERS, "An allergy", now - 60_000, now))
            AppDb.get(app).dao().insert(Message(conversationId = ANSWERS, role = "user", content = "What am I allergic to?", createdAt = now - 50_000))
            AppDb.get(app).dao().insert(Message(conversationId = ANSWERS, role = "assistant", content = "According to your allergy pass of 25 December you are allergic to **penicillin** and **hazelnuts**.", createdAt = now - 40_000,
                toolJson = SavedSteps.encode(listOf(ToolStep("1", FolderTool.NAME, "{\"action\":\"read\",\"name\":\"Your health\"}", "done", "about allergies")))))
            AppDb.get(app).dao().insert(Message(conversationId = ANSWERS, role = "system", kind = FolderTool.KIND, content = FolderTool.card(dao.one(folderId)!!), createdAt = now - 39_000))
        }
        page.runOnIdle { vmChat.open(ANSWERS) }
        prepare("chat-answers", on = true)
        check(AppLock.shut(ctx)) { "the folder is locked here" }
        shoot("chat-answers")
    }

    /** The Timetable names no medicine, doctor or paper while the lock is shut, for no day. */
    @Test fun theTimetableUnderTheLock() {
        if (!AppLock.hasScreenLock(ctx)) return
        openFeed(); seedHealth()
        val day = java.time.LocalDate.now()
        runBlocking { dao.insertEntries(listOf(0L to "Call the heart clinic", 1L to "Send the blood values", 9L to "Ask about Metformin").map { (n, w) ->
            FolderEntry(folderId = folderId, kind = "step", who = "person", words = w, quote = "", due = "${day.plusDays(n)}", source = FolderEntry.ADDED, at = now + n, fix = FolderEntry.MINE) }) }
        AppLock.forgetOpen()
        prepare("timetable", on = true)
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitUntil(8_000) { page.onAllNodesWithText("1 thing today", substring = true).fetchSemanticsNodes().isNotEmpty() }
            for (w in listOf("Ramipril", "clinic", "blood", "Metformin")) check(page.onAllNodesWithText(w, substring = true).fetchSemanticsNodes().isEmpty()) { "$w is read without the lock" }
            capture("lock-timetable-$th-$tag")
        }
        page.runOnIdle { AppLock.unlock(ctx) }
        page.waitUntil(8_000) { page.onAllNodesWithText("clinic", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun noLockStates() {
        if (AppLock.hasScreenLock(ctx)) return
        openFeed()

        FolderDesk.start.value = FolderStart(healthCard = true)
        prepare("start", on = true)
        shoot("start-no-lock")

        prepare("settings", on = true)
        waitForState("settings")
        check(page.onAllNodesWithText(HealthWords.LOCK_SWITCH).fetchSemanticsNodes().isEmpty()) { "the switch is hidden without a screen lock" }
        check(page.onAllNodesWithText(HealthWords.SET_LOCK_FIRST).fetchSemanticsNodes().isNotEmpty()) { "the line says to set a screen lock" }
        check(page.onAllNodesWithText(HealthWords.OPEN_SETTINGS).fetchSemanticsNodes().isNotEmpty()) { "Open settings stands in its place" }
        shoot("settings-no-lock")

        seedHealth()
        AppLock.forgetOpen()
        prepare("library", on = true)
        shoot("library-no-lock")

        page.runOnIdle { state = "health-page" }
        page.waitForIdle()
        shoot("health-no-lock")
    }

    private fun runOnIdlePrefer(block: () -> Unit) { page.runOnIdle(block) }
}
