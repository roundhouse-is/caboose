package app.caboose.ui

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.agent.Meaning
import app.caboose.agent.PastChats
import app.caboose.agent.ToolEnv
import app.caboose.audio.Listen
import app.caboose.audio.ListenService
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.documents.DocKind
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.folders.HealthWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The places that list, find or name chats and papers, with a chat that was begun on a health folder and one that was not. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h1800dp")
class LockedListsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val saved = prefs.value
    private val clock = AppLock.clock
    private val db = AppDb.get(ctx)
    private val now = System.currentTimeMillis()
    private var papers = emptyList<Long>()

    @Before fun up(): Unit = runBlocking {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true, chatSeen = mapOf("h" to Long.MAX_VALUE, "b" to Long.MAX_VALUE)) }
        AppLock.forgetOpen(); AppLock.unlock(ctx)
        val folders = FolderDesk.dao(ctx); folders.clear()
        fun folder(name: String, kind: String) = Folder(name = name, state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE, kind = kind)
        val health = folders.insert(folder("Beispiel", Folder.HEALTH)); val boiler = folders.insert(folder("Boiler", ""))
        for ((id, title, on) in listOf(Triple("h", "Ferritin value", health), Triple("b", "Boiler quote", boiler))) {
            db.dao().upsert(Conversation(id, title, now, now)); FolderChats.mark(ctx, id, FolderTool.card(folders.one(on)!!))
            db.dao().insert(Message(conversationId = id, role = "user", content = "What about the $title?", createdAt = now))
            db.dao().insert(Message(conversationId = id, role = "assistant", content = "It says 14 in the $title.", createdAt = now))
            papers = papers + db.documents().insert(Document(conversationId = id, name = "Paper on the $title", kind = DocKind.MARKDOWN, createdAt = now, updatedAt = now))
            db.documents().insert(DocVersion(documentId = papers.last(), number = 1, text = "All of the $title.", createdAt = now))
        }
        db.dao().upsert(Conversation("e", "Explain: Laborbericht", now, now)); ExplainChats.record(ctx, "e", ExplainInfo(folderId = health))
    }
    @After fun down(): Unit = runBlocking {
        Listen.now.value = null; AppLock.clock = clock; AppLock.forgetOpen()
        for (id in listOf("h", "b", "e")) { FolderChats.forget(ctx, id); db.documents().deleteOf(id); db.dao().deleteConversation(id) }
        db.dao().clearMessages(); db.documents().clear(); FolderDesk.dao(ctx).clear(); prefs.update { saved }
    }

    private fun show(what: @Composable () -> Unit) { rule.setContent { CabooseTheme("light") { what() } }; rule.waitForIdle() }
    private fun there(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun words(n: SemanticsNode): List<String> = n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + n.children.flatMap(::words)
    private fun waits(t: String, there: Boolean = true) = try { rule.waitUntil(10_000) { there(t) == there } } catch (e: ComposeTimeoutException) {
        throw AssertionError("\"$t\" is ${if (there) "not " else ""}there: ${rule.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::words)}", e)
    }
    /** The app was away for six minutes. */
    private fun shut() = rule.runOnIdle { AppLock.background(ctx); val c = AppLock.clock; AppLock.clock = { c() + 6 * 60_000L }; AppLock.look() }
    /** The last page under the lock was closed almost five minutes ago. Nothing tells the page on view when they end. */
    private fun ending() = rule.runOnIdle { AppLock.background(ctx); val c = AppLock.clock; AppLock.clock = { c() + AppLock.AWAY_MS - 500 }; AppLock.look() }
    private fun vm(): ChatVm { lateinit var v: ChatVm; rule.runOnUiThread { v = ChatVm(ctx, SavedStateHandle()) }; return v }
    private fun chats() = vm().let { v -> show { ChatsScreen(v, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}, closest = { _, _ -> Meaning.Near(listOf("h", "e", "b"), papers.map { "p$it" }, emptyList()) }) } }

    @Test fun whatIsSimilarLeavesWhenTheLockShuts() {
        chats(); rule.onNode(hasSetTextAction()).performTextInput("zebra")
        waits("This comes closest"); assertTrue(there("Ferritin value") && there("It says 14 in the Ferritin"))
        ending(); waits("Ferritin", false)
        assertFalse("the name of its paper", there("Laborbericht")); waits("Boiler quote"); waits("Paper on the Boiler quote")
    }
    @Test fun theListOfChatsShowsNoAnswerOfALockedOne() {
        chats(); waits("It says 14 in the Ferritin value"); waits("2 kept")
        ending(); waits("It says 14 in the Ferritin", false)
        waits("It says 14 in the Boiler quote"); waits("1 kept"); assertTrue(there("Ferritin value"))
    }
    @Test fun filesOfALockedChatAreNotListed() {
        vm().let { v -> show { FilesPage(v, onBack = {}, onDocument = {}, onOpenChat = {}) } }; waits("Paper on the Ferritin")
        ending(); waits("Ferritin", false); waits("Paper on the Boiler quote")
    }
    @Test fun thePaletteDoesNotFindALockedChat() {
        show { Palette(live = false, skills = false, onRun = {}, onClose = {}) }
        rule.onNode(hasSetTextAction()).performTextInput("Ferritin"); waits("Ferritin value")
        shut(); waits("Nothing matches.")
        rule.onNode(hasSetTextAction()).performTextReplacement("Labor"); rule.waitForIdle(); assertFalse(there("Laborbericht"))
        assertEquals(listOf(HealthWords.EXPLAIN_PLACEHOLDER), PaletteLogic.find("", emptyList(), listOf(Conversation("e", "Explain: Laborbericht", 1, 1)), setOf("e")) { chatShownTitle(ctx, it) }.map { it.label })
    }
    @Test fun deletingFromTheSidebarDoesNotNameTheReport() {
        shut(); show { NavSidebar("chat", false, null, onGo = {}, onPalette = {}, onNewChat = {}, onOpen = {}, onTrack = null, onDelete = {}) }
        waits(HealthWords.EXPLAIN_PLACEHOLDER)
        rule.onNodeWithContentDescription("More for chat: ${HealthWords.EXPLAIN_PLACEHOLDER}").performClick(); rule.onNodeWithText("Delete chat").performClick()
        waits("Undo"); assertFalse(there("Laborbericht")); assertTrue(there(HealthWords.EXPLAIN_PLACEHOLDER))
    }

    private fun env() = ToolEnv(ctx, db, prefs, show = {}, chat = "b")
    @Test fun anotherChatDoesNotReadALockedOne(): Unit = runBlocking {
        val ask = buildJsonObject { put("words", "Ferritin") }
        assertTrue(PastChats.def.run(ask, env()).contains("Ferritin value"))
        shut(); assertFalse(PastChats.def.run(ask, env()).contains("Ferritin value"))
    }
    @Test fun aPaperOfALockedChatIsNotPutIntoAnotherFolder(): Unit = runBlocking {
        shut(); val ask = buildJsonObject { put("action", "add"); put("name", "Boiler"); put("paper", "Paper on the Ferritin") }
        assertTrue(runCatching { FolderTool.def.run(ask, env()) }.fold({ it }, { it.message.orEmpty() }).startsWith("No file or Library document named"))
        assertEquals(0, FolderDesk.dao(ctx).allMails().size)
    }

    /** Red while the first words of the answer stood on the lock screen. */
    @Test fun theControlsOfWhatIsReadDoNotNameALockedChat() {
        fun now(chat: String?) = Listen.Now("/x.wav", "It says 14", chat, true, 0, 10_000, false, 0)
        Listen.now.value = now("h"); val service = Robolectric.buildService(ListenService::class.java).create().startCommand(0, 1)
        fun title() = shadowOf(android.os.Looper.getMainLooper()).idle().let { shadowOf(service.get()).lastForegroundNotification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
        assertEquals("Caboose", title())
        Listen.now.value = now("b"); rule.waitUntil(10_000) { title() == "It says 14" }
        Listen.now.value = now("h"); rule.waitUntil(10_000) { title() == "Caboose" }
        service.destroy()
    }
}
