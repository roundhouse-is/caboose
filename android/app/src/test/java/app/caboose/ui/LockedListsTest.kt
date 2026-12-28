package app.caboose.ui

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import java.io.File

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
    /** An [AppVm] that nobody clears goes on following the settings in the tests after this one. */
    private val store = ViewModelStore()

    @Before fun up(): Unit = runBlocking {
        // Other tests leave chats and papers behind.
        db.dao().clearMessages(); db.dao().clearConversations(); db.documents().clear()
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
        store.clear(); Listen.now.value = null; AppLock.clock = clock; AppLock.forgetOpen()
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
    private fun files() = vm().let { v -> show { FilesPage(v, onBack = {}, onDocument = {}, onOpenChat = {}) } }
    /** A page that is empty without a word looks as if the files were lost. */
    @Test fun filesSaysThatSomeAreLocked() {
        runBlocking { db.documents().deleteOf("b") }
        files(); waits("Paper on the Ferritin"); assertFalse(there(HealthWords.LOCKED_FILES))
        shut(); waits(HealthWords.LOCKED_FILES); assertTrue(there(HealthWords.UNLOCK)); assertFalse(there("NO DOCUMENTS OR FILES YET") || there("\u00b7 "))
        rule.runOnIdle { AppLock.unlock(ctx) }; waits("Paper on the Ferritin"); assertFalse(there(HealthWords.LOCKED_FILES))
    }
    @Test fun theRowOfFilesSaysLockedWhenOnlyLockedOnesExist() {
        runBlocking { db.documents().deleteOf("b") }
        chats(); waits("1 kept"); shut(); waits("Locked"); assertFalse(there(" kept")); assertEquals("only Memory", 1, none())
        runBlocking { db.documents().deleteOf("h") }; waits("Locked", false); assertEquals(2, none())
    }
    private fun none() = rule.onAllNodesWithText("None yet", substring = true).fetchSemanticsNodes().size
    @Test fun filesWithNothingLockedStaysAsItIs() {
        runBlocking { db.documents().deleteOf("h") }
        files(); waits("Paper on the Boiler quote"); shut(); rule.waitForIdle(); assertFalse(there(HealthWords.LOCKED_FILES))
        runBlocking { db.documents().deleteOf("b") }; waits("NO DOCUMENTS OR FILES YET"); assertFalse(there(HealthWords.LOCKED_FILES))
    }
    @Test fun theMenuOfALockedFileClosesWithTheLock() {
        files(); waits("Paper on the Ferritin")
        rule.onNodeWithContentDescription("More for Paper on the Ferritin value", substring = true).performClick(); rule.onNodeWithText("Add to a folder", substring = true).performClick()
        waits("New folder"); shut(); waits("New folder", false)
        rule.runOnIdle { AppLock.unlock(ctx) }; waits("Paper on the Ferritin"); assertFalse(there("New folder"))
    }

    // What is open of a chat on a health folder when the lock shuts

    @Test fun anOpenDocumentWaitsBehindTheLockWithWhatWasTyped() {
        val long = (1..200).joinToString("\n\n") { "Line $it of the Ferritin value." }
        runBlocking { db.documents().insert(DocVersion(documentId = papers[0], number = 2, text = long, createdAt = now)) }
        val v = vm(); rule.runOnIdle { v.open("h"); v.papers.open("h", papers[0]) }
        show { v.papers.page.collectAsState().value?.let { p -> DocumentOver(v, p, canAsk = true, onChat = {}, onModels = {}) } }
        waits("Line 1 of"); rule.onNode(hasSetTextAction()).performTextInput("Say it shorter")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(4); val at = seen()
        shut(); waits("Beispiel is locked"); assertTrue(there(HealthWords.UNLOCK))
        assertFalse(there("Ferritin") || there("Say it shorter") || there("Line "))
        rule.runOnIdle { AppLock.unlock(ctx) }; waits("Say it shorter"); assertEquals(at, seen())
        shut(); waits("Beispiel is locked"); rule.onNodeWithContentDescription("Back").performClick(); waits("is locked", false)
    }
    private fun seen() = rule.onAllNodesWithText("Line ", substring = true).fetchSemanticsNodes().flatMap(::words)
    /** Red while the words that were typed into a pasted text went away with its window. */
    @Test fun aPastedTextOfALockedChatKeepsWhatWasTyped() {
        val v = vm(); lateinit var app: AppVm
        rule.runOnIdle { app = ViewModelProvider(store, viewModelFactory { initializer { AppVm(ctx) } })[AppVm::class.java]; v.open("h"); v.paste("A long letter. ".repeat(400)) }
        show { ChatScreen(v, app, onLibrary = {}) }
        waits("It says 14"); rule.onNodeWithText("Pasted", substring = true).performClick(); waits("A long letter")
        rule.onAllNodes(hasSetTextAction() and hasText("A long letter", substring = true))[0].performTextReplacement("Only this line")
        shut(); waits("Beispiel is locked"); assertFalse(there("Only this line") || there("It says 14"))
        rule.runOnIdle { AppLock.unlock(ctx) }; waits("Only this line")
        rule.onNodeWithText("Done").performClick(); waits("Only this line", false); waits("It says 14")
    }
    @Test fun anOpenDocumentOfAnyOtherChatStays() {
        val v = vm(); rule.runOnIdle { v.open("b"); v.papers.open("b", papers[1]) }
        show { v.papers.page.collectAsState().value?.let { p -> DocumentOver(v, p, canAsk = true, onChat = {}, onModels = {}) } }
        waits("All of the Boiler"); shut(); rule.waitForIdle(); assertTrue(there("All of the Boiler"))
    }
    @Test fun anOpenPictureWaitsBehindTheLock() {
        val dir = File(ctx.filesDir, "media").apply { mkdirs() }
        val all = listOf("b" to "one", "h" to "two", "b" to "three").mapIndexed { i, (chat, name) ->
            val f = File(dir, "locked_$name.png"); f.outputStream().use { android.graphics.Bitmap.createBitmap(40, 40, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            runBlocking { db.dao().insert(Message(conversationId = chat, role = "assistant", content = "Picture $name", createdAt = now - i, kind = "image", mediaPath = f.path)) }; f
        }
        try {
            files(); waits("PICTURES AND FILES")
            rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))[1].performClick(); waits("2 of 3")
            shut(); waits("Beispiel is locked"); assertFalse(there(" of 3")); assertTrue(there(HealthWords.UNLOCK))
            rule.runOnIdle { AppLock.unlock(ctx) }; waits("2 of 3")
        } finally { all.forEach { it.delete() } }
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
