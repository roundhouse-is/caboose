package app.caboose.ui

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.actions.ActionsStore
import app.caboose.actions.DayDesk
import app.caboose.agent.AgentEvent
import app.caboose.agent.OpenGate
import app.caboose.agent.ToolStep
import app.caboose.browser.BrowserTask
import app.caboose.browser.BrowserUi
import app.caboose.browser.Mode
import app.caboose.browser.nameOf
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.HealthChats
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.turns.Away
import app.caboose.work.Notif
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderTool
import app.caboose.folders.HealthOrders
import app.caboose.folders.HealthWords
import app.caboose.folders.MedicineInfo
import app.caboose.folders.PracticeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What a shut lock hides and what is there again after the unlock, on a phone with a screen lock. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LockKeepsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val saved = prefs.value
    private val clock = AppLock.clock
    private val chat = "lock-keeps"

    @Before fun up() {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true) }
        AppLock.forgetOpen(); AppLock.unlock(ctx)
        runBlocking { AppDb.get(ctx).reminders().clear() }
    }
    @After fun down(): Unit = runBlocking {
        AppLock.clock = clock; AppLock.forgetOpen(); FolderChats.forget(ctx, chat); FolderDesk.dao(ctx).clear(); AppDb.get(ctx).dao().deleteConversation(chat); prefs.update { saved }
    }

    private fun show(what: @Composable () -> Unit) { rule.setContent { CabooseTheme("light") { Column { what() } } }; rule.waitForIdle() }
    /** The app was away for six minutes. */
    private fun shut() = rule.runOnIdle { AppLock.background(ctx); val c = AppLock.clock; AppLock.clock = { c() + 6 * 60_000L }; AppLock.look() }
    private fun unlock() = rule.runOnIdle { AppLock.unlock(ctx) }
    private fun there(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun health(kind: String = Folder.HEALTH): Long = runBlocking {
        val dao = FolderDesk.dao(ctx)
        val id = dao.insert(Folder(name = "Beispiel", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE, kind = kind))
        FolderChats.mark(ctx, chat, FolderTool.card(dao.one(id)!!)); id
    }

    @Test fun theWordsTypedForAWaitingMessageAreThereAfterTheUnlock() {
        show { AppLockUi.UnderLock(true) { WriteDialog("Edit message", "Message", "The old words", onClose = {}) {} } }
        rule.onNode(hasSetTextAction()).performTextReplacement("Half a new sentence")
        shut(); check(!there("Half a new sentence")) { "the words are seen without the lock" }
        unlock(); check(there("Half a new sentence")) { "the typed words are lost" }
    }
    @Test fun theDayTypedOnALetterIsThereAfterTheUnlock() {
        show { AppLockUi.UnderLock(true) { PaperTyped("due", "The day on the letter", "", {}) {} } }
        rule.onNode(hasSetTextAction()).performTextReplacement("28.12.2")
        shut(); check(!there("28.12.2")) { "the day is seen without the lock" }
        unlock(); check(there("28.12.2")) { "the typed day is lost" }
    }
    private fun practice(i: PracticeInfo) = FolderEntry(id = 7, folderId = 1, kind = "practice", value = "Praxis Beispiel", quote = "", at = 1, plan = HealthOrders.encodePractice(i))
    @Test fun theWebPageTypedForAPracticeIsThereAfterTheUnlock() {
        val saved = practice(PracticeInfo(phone = "0221 5550100", page = "https://alt.example"))
        show { AppLockUi.UnderLock(true) { PracticeSheet(onClose = {}, current = saved, canSearch = false, onSaved = { _, _ -> }) } }
        rule.onNodeWithContentDescription(HealthWords.ITS_PAGE).performScrollTo().performTextReplacement("https://neu.example")
        shut(); check(!there("neu.example")) { "the page is seen without the lock" }
        unlock(); check(there("https://neu.example")) { "the typed page went back to the saved one" }
    }
    @Test fun anotherWayChosenForAPracticeIsKept() {
        val saved = practice(PracticeInfo(phone = "0221 5550100", page = "https://alt.example", ways = listOf("form"), way_quote = "Bitte das Formular nutzen."))
        var kept: PracticeInfo? = null
        show { AppLockUi.UnderLock(true) { PracticeSheet(onClose = {}, current = saved, canSearch = false, onSaved = { _, i -> kept = i }) } }
        rule.onNodeWithText(HealthWords.ANOTHER_WAY).performScrollTo().performClick()
        rule.onNodeWithText(HealthWords.wayLabel("in_person")).performScrollTo().performClick()
        shut(); unlock()
        rule.onNodeWithText(HealthWords.SAVE).performClick()
        rule.runOnIdle { check(kept?.ways == listOf("in_person")) { "saved with ${kept?.ways}" } }
    }

    @Test fun aReplyBehindTheLockSaysThatItWaits() {
        show { ReplyWaits(); AppLockUi.UnderLock(true) { Text("Guten Tag") } }
        check(!there(HealthWords.REPLY_WAITS)) { "it says so while the reply is on view" }
        shut(); check(there(HealthWords.REPLY_WAITS) && there(HealthWords.UNLOCK)) { "a plain page and no word of the reply" }
        unlock(); check(!there(HealthWords.REPLY_WAITS) && there("Guten Tag")) { "the reply is not there after the unlock" }
    }

    private var caption by mutableStateOf("Der Befund ist da")
    private var asks by mutableStateOf(false)
    private fun talk(kind: String) {
        health(kind)
        show { LiveWords(liveHealth(chat, ""), asks) { Text(caption) } }
        rule.waitUntil("the words of the talk", 10_000) { there("Der Befund ist da") }
    }
    @Test fun theWordsOfATalkOnAHealthFolderAreHiddenAndAllThereAfterTheUnlock() {
        talk(Folder.HEALTH)
        shut(); check(!there("Befund")) { "the words are seen without the lock" }
        check(there(HealthWords.LIVE_HIDDEN) && there(HealthWords.UNLOCK)) { "nothing says that they are hidden" }
        rule.runOnIdle { caption = "Der Befund ist da. Er ist gut."; asks = true }
        check(there(HealthWords.LIVE_HIDDEN_ASKS)) { "nothing says that a question waits" }
        unlock(); check(there("Er ist gut.")) { "the words from the time in between are missing" }
        check(!there(HealthWords.LIVE_HIDDEN)) { "the line stays after the unlock" }
    }
    /** The notice that [ask] shows while nobody looks at the chat: every word of it, and where a tap leads, null for the app as it was left. */
    private fun notice(ask: suspend () -> Unit): Pair<String, Place?> {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS); nm.cancelAll(); Notif.channels(ctx); Away.attach(ctx)
        runBlocking { AppDb.get(ctx).dao().upsert(Conversation(chat, "Arztbrief", 1, 1)) }
        val job = CoroutineScope(Dispatchers.Default).launch { ask() }
        fun words() = nm.activeNotifications.flatMap { n -> listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_BIG_TEXT).mapNotNull { n.notification.extras.getCharSequence(it)?.toString() } }.joinToString("\n")
        try {
            rule.waitUntil("the notice", 10_000) { words().isNotEmpty() }
            return words() to Links.place(shadowOf(nm.activeNotifications.last { it.notification.contentIntent != null }.notification.contentIntent).savedIntent.dataString)
            // It takes its notice away as it ends. After the test there is no app to take it from, and the next test would get that fault.
        } finally { runBlocking { job.cancelAndJoin() } }
    }
    /** The question of a tool, in the chat or in the talk about it. */
    private fun asked(live: Boolean = false): Pair<String, Place?> {
        val gate = AgentEvent.Gate(ToolStep("c1", "email_send", "{}"), "Send the blood values\nTo: praxis@post.example", CompletableDeferred())
        return notice { Away.ask(gate, flowOf(true), chat, false, live) }
    }
    @Test fun aQuestionOfAHealthChatIsNotReadInItsNotice() {
        health(); val (said, to) = asked()
        check("Caboose needs your OK" in said && "Open the chat to answer." in said) { "the notice says: $said" }
        check("Arztbrief" !in said && "blood" !in said && "praxis" !in said) { "the notice says: $said" }
        check(to == Place.Chat(chat)) { "a tap leads to $to" }
    }
    /** The question is on the screen of the talk, and opening the chat would take that away. */
    @Test fun theNoticeOfATalkLeadsBackToTheTalk() {
        health(); val (said, to) = asked(live = true)
        check("Caboose needs your OK" in said && "Arztbrief" !in said && "blood" !in said) { "the notice says: $said" }
        check(to == null) { "a tap leads to $to" }
    }
    /** The browser asks for a chat too, with the site and what it would press. */
    private fun browses(): Pair<String, Place?> {
        val task = BrowserTask(ctx, chat, temporary = false, attended = true).apply { debugSeed(BrowserUi(mode = Mode.Running, url = "https://termine.example/labor", title = "Labor")) }
        return notice { task.permit(ctx, "Send the blood values") }
    }
    @Test fun aQuestionOfTheBrowserInAHealthChatIsNotReadInItsNotice() {
        health(); val (said, to) = browses()
        check("Caboose needs your OK" in said) { "the notice says: $said" }
        check("Arztbrief" !in said && "blood" !in said && "termine" !in said) { "the notice says: $said" }
        check(to is Place.Page && to.chat == chat) { "a tap leads to $to" }
    }
    @Test fun aQuestionOfTheBrowserInAnyOtherChatIs() {
        health(""); val (said, _) = browses()
        check("Send the blood values" in said && "Arztbrief" in said) { "the notice says: $said" }
    }
    @Test fun aQuestionOfAnyOtherChatIs() {
        health(""); val (said, _) = asked()
        check("Send the blood values" in said && "Arztbrief" in said) { "the notice says: $said" }
    }
    /** Your turn with the question of the chat, as the store reads it. */
    private fun yourTurn() {
        val gate = OpenGate("g", chat, "Arztbrief", isRun = false, temporary = false, at = 1, gate = AgentEvent.Gate(ToolStep("c1", "email_send", "{}"), "Send the blood values", CompletableDeferred()))
        val board = runBlocking { ActionsStore.snapshot(ctx, gates = listOf(gate), mailAccounts = emptyList()) }
        show { DaySection(app.caboose.actions.DayDesk.Known(board).at(java.time.ZonedDateTime.now()), java.time.ZonedDateTime.now(), listOf(gate), Win(400, 800, 1f), BookingActs({}, {}, {}), StepActs()) }
    }
    @Test fun yourTurnNamesNeitherALockedChatNorWhatItAsks() {
        health(); yourTurn()
        check(there("Send the blood values") && there("Arztbrief")) { "the question is not there while the lock is open" }
        shut()
        check(!there("blood") && !there("Arztbrief") && !there("Allow")) { "the question is read without the lock" }
        check(there("is locked") && there("Open the chat")) { "nothing says that a question waits" }
        unlock(); check(there("Send the blood values")) { "the question did not come back" }
    }
    @Test fun yourTurnShowsTheQuestionOfAnyOtherChat() {
        health(""); yourTurn(); shut()
        check(there("Send the blood values")) { "the question of another chat is hidden" }
    }
    @Test fun aBrowserTaskDoesNotNameItsLockedChat() {
        health(); runBlocking { AppDb.get(ctx).dao().upsert(Conversation(chat, "Arztbrief", 1, 1)) }
        val task = BrowserTask(ctx, chat, temporary = false, attended = true)
        show { Text(nameOf(task)) }
        rule.waitUntil("the name of the chat", 10_000) { there("Arztbrief") }
        shut(); check(!there("Arztbrief") && there("is locked")) { "the chat is named without the lock" }
    }
    /** Red while only the name of the chat was hidden. */
    @Test fun theListOfBrowserTasksSaysNothingOfALockedChat() {
        health(); runBlocking { AppDb.get(ctx).dao().upsert(Conversation(chat, "Arztbrief", 1, 1)) }
        val task = BrowserTask(ctx, chat, temporary = false, attended = true); val job = CoroutineScope(Dispatchers.Default).launch { kotlinx.coroutines.awaitCancellation() }
        fun read(t: String) = there(t) || rule.onAllNodesWithContentDescription(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        try {
            task.begin(job); val doing = task.ui.value.doing()
            show { app.caboose.browser.ListedTask(task) }
            rule.waitUntil("what the task does", 10_000) { read(doing) && read("Arztbrief") }
            shut(); check(!read(doing) && !read("Arztbrief") && read("is locked")) { "the task is read without the lock" }
            check(read(HealthWords.UNLOCK) && read("Stop")) { "nothing can be done with it" }
            unlock(); check(read(doing)) { "the task did not come back" }
        } finally { job.cancel() }
    }
    /** The Timetable has all of it, what is late, of today, of tomorrow and of later, and names nothing either. */
    @Test fun theTimetableNamesNothingThatIsToDoInAHealthFolder() {
        val id = health(); val now = java.time.ZonedDateTime.now(); val day = now.toLocalDate()
        val known = runBlocking {
            FolderDesk.dao(ctx).insertEntries(listOf(-1L to "Send the blood values", 0L to "Call the heart clinic", 1L to "Order Ramipril", 9L to "Ask about Metformin").map { (n, w) ->
                FolderEntry(folderId = id, kind = "step", who = "person", words = w, quote = "", due = "${day.plusDays(n)}", source = FolderEntry.ADDED, at = 2 + n, fix = FolderEntry.MINE) })
            DayDesk.Known(ActionsStore.snapshot(ctx, now = now, gates = emptyList(), mailAccounts = emptyList()), read = true)
        }
        show { Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { DaySection(known.at(now), now, emptyList(), Win(400, 800, 1f), BookingActs({}, {}, {}), StepActs()) } }
        val names = listOf("blood", "clinic", "Ramipril", "Metformin")
        fun said(t: String) = there(t) || rule.onAllNodesWithContentDescription(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        rule.onNodeWithText("Show all", useUnmergedTree = true).performScrollTo().performClick(); rule.waitForIdle()
        for (n in names) check(said(n)) { "$n is not there with the lock open" }
        shut()
        for (n in names) check(!said(n)) { "$n is read without the lock" }
        for (w in listOf("1 thing today", "1 thing tomorrow", "1 thing later")) check(rule.onAllNodesWithText(w, substring = true).fetchSemanticsNodes().size == 1) { "$w is not there once" }
        check(there("Next: ") && there(HealthWords.UNLOCK))
        unlock(); for (n in names) check(said(n)) { "$n did not come back" }
    }

    /** The list by day on Chats, out of the store. */
    @Test fun chatsNamesNothingThatIsToDoInAHealthFolder() {
        val id = health(); val now = java.time.ZonedDateTime.now(); val day = now.toLocalDate()
        val known = runBlocking {
            FolderDesk.dao(ctx).insertEntries(listOf(
                FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, at = 1, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "${day.minusDays(40)}", needs = "5", stage = "order"))),
                FolderEntry(folderId = id, kind = "step", who = "person", words = "Send the blood values", quote = "", due = "$day", source = FolderEntry.ADDED, at = 2, fix = FolderEntry.MINE)))
            DayDesk.Known(ActionsStore.snapshot(ctx, now = now, gates = emptyList(), mailAccounts = emptyList()), read = true)
        }
        show { DaySection(known.at(now), now, emptyList(), Win(400, 800, 1f), BookingActs({}, {}, {}), StepActs(), limit = 3) }
        fun said(t: String) = there(t) || rule.onAllNodesWithContentDescription(t, substring = true).fetchSemanticsNodes().isNotEmpty()
        check(said("Order Ramipril") && said("Send the blood values")) { "the steps are not there with the lock open" }
        shut()
        check(!said("Ramipril") && !said("blood") && !said("Done")) { "a step is read without the lock" }
        check(rule.onAllNodesWithText("1 thing today", substring = true).fetchSemanticsNodes().size == 1 && there("Beispiel")) { "nothing says that something waits, or it says how much" }
        var asked = 0; val prompt = AppLockUi.prompt
        try {
            AppLockUi.prompt = { _, _, _, done -> asked++; done(true) }
            rule.onNodeWithText(HealthWords.UNLOCK).performClick(); rule.waitForIdle()
        } finally { AppLockUi.prompt = prompt }
        check(asked == 1 && said("Order Ramipril") && said("Send the blood values") && !there("1 thing today")) { "asked $asked times, and the steps did not come back" }
    }
    @Test fun nothingOfAHealthChatIsSpokenWhileTheLockIsShut() {
        health(); fun quiet() = runBlocking { HealthChats.shut(ctx, chat) }
        check(!quiet()) { "it is quiet while the chat is on view" }
        shut(); check(quiet()) { "it is spoken over the lock" }
        unlock(); check(!quiet()) { "it stays quiet after the unlock" }
    }
    @Test fun theWordsOfAnyOtherTalkStay() {
        talk("")
        shut(); check(there("Der Befund ist da")) { "another talk is hidden" }
        check(!there(HealthWords.UNLOCK)) { "another talk asks for the lock" }
    }
    @Test fun aTalkThatLetsGoOfItsChatKeepsItsWordsHidden() {
        health(); var now by mutableStateOf<String?>(chat)
        show { LiveWords(liveHealth(now, ""), false) { Text("Der Befund ist da") } }
        rule.waitUntil("the words of the talk", 10_000) { there("Der Befund ist da") }
        shut(); rule.runOnIdle { now = null }; rule.waitForIdle()
        check(!there("Befund")) { "the words flash while the screen closes" }
    }
}
