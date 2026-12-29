package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * An invented new job folder with two open steps: e-sign the contract, and answer whether to join onboarding in Hamburg or send the hardware
 * to Munich. One test shows both cards and both Timetable rows, then replies from the folder: choose an option, read the draft, see the send
 * gate, and the no-send fallback when the mailbox may not send. With `shots` the screens are kept in light and dark, normal and largest text.
 */
class FolderReplyUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = ctx.applicationContext as Application
    private var vmStore: ViewModelStore? = null
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.systemDefault()
    private val theme = mutableStateOf("light")
    private val scale = mutableStateOf(1f)
    private val screen = mutableStateOf("folder")
    private var id = 0L
    private var account = ""
    private var questionId = 0L

    private fun ms(s: String) = Instant.parse(s).toEpochMilli()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.busy.value = emptyMap(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        Prefs.get(ctx).update { it.copy(toolPerm = emptyMap(), autoMode = false) }
        val now = System.currentTimeMillis()
        val open = java.net.ServerSocket(0).use { it.localPort }
        val core = MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "127.0.0.1", smtpPort = open, secret = "invented"), "", now)
        account = core.id
        core.store.update { it.copy(read = true, send = true) }
        val today = LocalDate.now(zone)
        val contractDay = today.plusDays(12).toString(); val questionDay = today.plusDays(1).toString()
        id = dao.insert(Folder(name = "New job", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, told = FolderTold.write(FolderTold(off = true))))
        val contractText = "Please e-sign the employment contract by ${FolderState.on(LocalDate.parse(contractDay))}."
        val questionText = "Can you let us know by ${FolderState.on(LocalDate.parse(questionDay))} whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time."
        val contract = FolderMail(folderId = id, account = account, box = "all", uid = 1, messageId = "<contract@mail.example>", sender = "hr@northwind-jobs.example", senderName = "Northwind",
            subject = "Your employment contract", at = now - 172_800_000L, text = contractText, place = FolderMail.IN, fits = "yes", readAt = now - 1000, byPerson = true)
        val asking = FolderMail(folderId = id, account = account, box = "all", uid = 2, messageId = "<onboarding@mail.example>", sender = "hr@northwind-jobs.example", senderName = "Northwind",
            subject = "Onboarding in Hamburg or hardware in Munich", at = now - 86_400_000L, text = questionText, place = FolderMail.IN, fits = "yes", readAt = now - 1000, byPerson = true)
        val cid = dao.insertMail(contract); questionId = dao.insertMail(asking)
        val opts = listOf(ReplyOption("Join in Hamburg", "joining us in Hamburg for the onboarding session"), ReplyOption("Send the hardware to Munich", "send your hardware package to your address in Munich"))
        val contractEntry = FolderEntry(folderId = id, kind = "step", words = "E-sign the employment contract", who = "person", due = contractDay,
            quote = contractText, sourceId = cid, source = FolderEntry.MAIL, at = contract.at)
        val questionEntry = FolderEntry(folderId = id, kind = "step", label = "answer", words = "Let them know about onboarding or hardware", who = "person", due = questionDay,
            quote = "Can you let us know by ${FolderState.on(LocalDate.parse(questionDay))} whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?",
            sourceId = questionId, source = FolderEntry.MAIL, at = asking.at, reply = true, options = FolderReply.encode(opts))
        val ids = dao.insertEntries(listOf(contractEntry, questionEntry))
        val qid = ids.last()
        val option = opts.first()
        val draft = ReplyDraft(qid, FolderReply.choiceKey(option, ""), questionId, "hr@northwind-jobs.example", "Re: Onboarding in Hamburg or hardware in Munich",
            "Dear Northwind team,\n\nThank you for your message. I will join the onboarding in Hamburg on ${FolderState.on(LocalDate.parse(questionDay))}.\n\nKind regards")
        dao.setTold(id, FolderTold.write(FolderTold(off = true, replies = listOf(draft))))
    }

    @After fun clean() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { vmStore?.clear(); vmStore = null }
        runBlocking {
            dao.clear(); FolderDesk.busy.value = emptyMap(); FolderDesk.start.value = null
            MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
            Prefs.get(ctx).update { it.copy(toolPerm = emptyMap(), autoMode = false) }
        }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.filesDir, "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun look(tag: String) {
        page.waitForIdle()
        for ((name, t, s) in listOf(Triple("light-normal", "light", 1f), Triple("dark-normal", "dark", 1f), Triple("light-largest", "light", 2f), Triple("dark-largest", "dark", 2f))) {
            page.runOnUiThread { theme.value = t; scale.value = s }
            page.waitForIdle()
            shot("reply-$tag-$name")
        }
        page.runOnUiThread { theme.value = "light"; scale.value = 1f }
        page.waitForIdle()
    }

    private fun waitText(text: String, substring: Boolean = false) =
        page.waitUntil(10_000) { page.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }


    private fun layoutOf(node: SemanticsNode, text: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        val ok = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out) == true
        assertTrue("no text layout for $text", ok && out.isNotEmpty())
        return out.first { it.layoutInput.text.text == text }
    }

    /** Steps without a day are under Later, which opens with a tap. */
    private fun later() {
        waitText("Show all")
        page.onNodeWithText("Show all").performScrollTo().performClick()
    }

    @Test fun timetableRowsShowFullTitlesAndStackAtLargestText() {
        lateinit var vmApp: AppVm
        page.runOnIdle {
            val store = ViewModelStore().also { vmStore = it }
            vmApp = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
        }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 2f)) {
                CabooseTheme("light") {
                    TimetableScreen(vmApp, Win(411, 900, 2f), onSettings = {}, onOpenChat = {})
                }
            }
        }
        later()
        waitText("Let them know about onboarding or hardware")
        waitText("E-sign the employment contract")
        val root = page.onRoot().fetchSemanticsNode().boundsInRoot
        val density = ctx.resources.displayMetrics.density
        for (title in listOf("Let them know about onboarding or hardware", "E-sign the employment contract")) {
            val node = page.onAllNodesWithText(title).onFirst().fetchSemanticsNode()
            val layout = layoutOf(node, title)
            assertFalse("$title is not cut", layout.hasVisualOverflow)
            assertTrue("$title is all in the layout", layout.lineCount > 0 && layout.getLineEnd(layout.lineCount - 1) >= title.length)
        }
        // The row can sit below the fold at the largest text, where clipped bounds lose its width.
        page.onNodeWithContentDescription("Reply: Let them know about onboarding or hardware").performScrollTo()
        page.waitForIdle()
        val title = page.onAllNodesWithText("Let them know about onboarding or hardware", useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val meta = page.onAllNodesWithText("New job", substring = true, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val button = page.onNodeWithContentDescription("Reply: Let them know about onboarding or hardware").fetchSemanticsNode().boundsInRoot
        val menu = page.onNodeWithContentDescription("More for Let them know about onboarding or hardware").fetchSemanticsNode().boundsInRoot
        assertTrue("the button stands under the from-line", button.top >= meta.bottom - 1f)
        assertTrue("the button is full width: ${button.width} of ${root.width}", button.width >= root.width - 36f * density)
        assertTrue("the menu stands at the title's end", menu.left >= title.right - 1f && menu.right <= root.right - 12f * density)
    }

    @Test fun replyFromTimetableWithTwoOpenSteps() {
        lateinit var vmApp: AppVm
        page.runOnIdle {
            val store = ViewModelStore().also { vmStore = it }
            vmApp = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
        }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale.value)) {
                CabooseTheme(theme.value) {
                    when (screen.value) {
                        "timetable" -> TimetableScreen(vmApp, Win(411, 900, scale.value), onSettings = {}, onOpenChat = {})
                        else -> FolderPage(id) {}
                    }
                }
            }
        }
        // Two cards at the top: the newer question and the older contract, each with its own Done.
        waitText("Let them know about onboarding or hardware")
        page.onAllNodesWithText("E-sign the employment contract").onFirst().assertExists()
        page.onAllNodesWithText("2 open steps", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("Done").assertCountEquals(2)
        page.onAllNodesWithContentDescription("Reply: Let them know about onboarding or hardware").assertCountEquals(1)
        look("folder")

        // Both open steps are rows on the Timetable.
        page.runOnUiThread { screen.value = "timetable" }
        later()
        waitText("Let them know about onboarding or hardware")
        page.onAllNodesWithText("E-sign the employment contract").onFirst().assertExists()
        page.onAllNodesWithContentDescription("Reply: Let them know about onboarding or hardware").assertCountEquals(1)
        look("timetable")

        page.runOnUiThread { screen.value = "folder" }
        waitText("Let them know about onboarding or hardware")
        page.onNodeWithContentDescription("Reply: Let them know about onboarding or hardware").performScrollTo().performClick()
        // Choose, with the choices of the mail and Something else.
        waitText("Join in Hamburg")
        page.onNodeWithText("Send the hardware to Munich").assertExists()
        page.onNodeWithText("Something else").assertExists()
        look("options")
        page.onNodeWithText("Join in Hamburg").performScrollTo().performClick()
        page.onNodeWithText("Write").performScrollTo().performClick()
        // The draft wrote from the thread and the choice; From and To are on the sheet, and its button is the one ask.
        waitText("Dear Northwind team,", substring = true)
        page.onNodeWithText("Re: Onboarding in Hamburg or hardware in Munich").assertExists()
        page.onAllNodesWithText("FROM", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("mara@post.example", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("TO", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("hr@northwind-jobs.example", substring = true).onFirst().assertExists()
        page.onAllNodesWithText("Always for this tool").onFirst().assertExists()
        look("draft")
        page.onNodeWithText("Send it").performScrollTo().performClick()
        // The sheet itself asked. There is no second Send this email? card.
        waitText("The mail server of this account did not answer.", substring = true)
        page.onAllNodesWithText("Send this email?", substring = true).assertCountEquals(0)
        // With Send off for the mailbox the sheet offers a draft or a copy, and says why.
        val core = MailHub.accounts(ctx).get(account)!!
        runBlocking { core.store.update { it.copy(send = false) } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Sending is off for this mailbox. Turn it on in Connections.").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("Save as draft").onFirst().assertExists()
        page.onAllNodesWithText("Copy").onFirst().assertExists()
        look("nosend")
        assertTrue("the reply draft never sent", runBlocking { FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).openSteps.size == 2 })
    }
}
