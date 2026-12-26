package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.docs.DocMessage
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Pictures and the way through the page to pick mails: in a folder, in a chat, and with a mailbox that is slow, away or closed. */
class MailPickShotsUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val zone = ZoneId.systemDefault()
    private var theme by mutableStateOf("light"); private var tag = ""; private var screen by mutableStateOf(""); private var open by mutableStateOf(0L)
    private var fault: Fault? = null; private var hold: CountDownLatch? = null

    private fun at(days: Long, h: Int, m: Int) = LocalDateTime.now().minusDays(days).withHour(h).withMinute(m).atZone(zone).toInstant().toEpochMilli()
    private val pdf = MailFile("2", "Ticket HF 48213.txt", "text/plain", "base64", 184_000)
    private fun mail(uid: Long, name: String, from: String, subject: String, ms: Long, text: String, files: List<MailFile> = emptyList()) =
        Full(Header(uid, from, name, subject, ms, messageId = "<$uid@${from.substringAfter('@')}>"), "mara@post.example", Parsed(emptyMap(), text, emptyList(), emptyList()), files)
    private val mails = listOf(
        mail(38, "Harbour Ferries", "tickets@harbour.example", "Your crossing on 14 January", at(1, 8, 12), "Hello Mara,\n\nyour crossing from Kornmark to Tejo leaves on Thursday 14 January at 07:40 from pier 3. Please be there 30 minutes before.\n\nYour booking number is HF 48213.\n\nHarbour Ferries", listOf(pdf, MailFile("3", "Timetable.txt", "text/plain", "base64", 4_200))),
        mail(37, "Tejo Rooms", "stay@tejo.example", "Your room is booked", at(1, 7, 50), "Room 12 with a view of the river, 14 to 17 January. Breakfast from 7."),
        mail(36, "Jonas Müller", "jonas@post.example", "Which ferry do we take?", at(2, 19, 4), "The early one or the one at noon?"),
        mail(35, "Straßenbahn Café", "info@cafe.example", "A table for two on Saturday, by the window as you asked", at(3, 11, 30), "See you on Saturday."),
        mail(34, "", "noreply@voltwerk.example", "Your order VW-418833", at(5, 9, 1), "Nimbus mini PC N5 229.00 EUR"),
    ) + (1L..33L).map { mail(34 - it, "Harbour Choir", "choir@harbour.example", "Rehearsal ${34 - it}", at(6 + it * 5, 10, 0), "At 7 in the hall.") }

    private inner class Sea : MailBackend {
        override val own = "mara@post.example"
        private fun gate() { hold?.await(30, TimeUnit.SECONDS); fault?.let { throw MailException(it, "no") } }
        override fun found(criteria: String, dates: Boolean): MailsFound { gate(); val words = Regex("(?:FROM|SUBJECT|TEXT) \"([^\"]*)\"").findAll(criteria).map { it.groupValues[1].lowercase() }.toSet()
            return MailsFound(mails.filter { m -> val all = "${m.header.fromName} ${m.header.from} ${m.header.subject}".lowercase(); words.isEmpty() || words.any { it in all } }.map { it.header.uid to it.header.dateMs }, false) }
        override fun heads(uids: List<Long>): List<Full> { gate(); return mails.filter { it.header.uid in uids } }
        override fun list(folder: String, criteria: String, limit: Int) = mails.take(limit)
        override fun get(folder: String, uid: Long): Full? { gate(); return mails.firstOrNull { it.header.uid == uid } }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) { val f = pick(mails.first { it.header.uid == uid }.files); to.writeText(Base64.encodeToString(("Boarding for ${f.name}. " + "Pier 3, seat 14. ").toByteArray(), Base64.DEFAULT)) }
        override fun mark() = ""
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = error("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    @Before fun clean(): Unit = runBlocking {
        Locale.setDefault(Locale.US); dao.clear()
        MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "invented"), "", System.currentTimeMillis())
        MailHub.linkFor = { c -> Linked(c.id, "mara@post.example", c.store, null) { Sea() } }
    }
    @After fun tidy(): Unit = runBlocking { hold?.countDown(); scale(1f); MailHub.linkFor = null; dao.clear(); MailHub.accounts(ctx).all.toList().forEach { MailHub.accounts(ctx).remove(it.id) } }

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun shot(name: String) = listOf("light", "dark").forEach { t ->
        page.runOnIdle { theme = t }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }; page.waitForIdle()
        var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
        fun looks() = b.getPixel(b.width / 90, b.height * 60 / 100).let { android.graphics.Color.luminance(it) > 0.5f } == (t == "light")
        while (!looks() && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-pick-$name-$tag-$t.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun any(text: String) = hasText(text, substring = true, ignoreCase = true) or hasContentDescription(text, substring = true, ignoreCase = true)
    private fun there(text: String) = page.onAllNodes(any(text)).fetchSemanticsNodes().isNotEmpty()
    private fun waits(text: String) = page.waitUntil("$text is there", 15_000) { there(text) }
    private fun tap(text: String) { waits(text); page.onAllNodes(hasClickAction() and (any(text) or hasAnyDescendant(any(text)))).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }; page.waitForIdle() }

    private fun row(text: String) { page.onAllNodes(hasClickAction() and (hasText(text) or hasAnyDescendant(hasText(text)))).onLast().performClick(); page.waitForIdle() }
    private fun clear() = page.onAllNodes(hasSetTextAction()).onLast().performTextClearance()
    private fun search(words: String) { page.onAllNodes(hasSetTextAction()).onLast().let { it.performTextInput(words); it.performImeAction() } }
    private fun tick(text: String) { if (!there(text)) page.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(any(text)); waits(text); page.onAllNodes(isToggleable() and (any(text) or hasAnyDescendant(any(text)))).onLast().let { runCatching { it.performScrollTo() }; it.performClick() }; page.waitForIdle() }

    private lateinit var chat: ChatVm; private lateinit var settings: AppVm
    private fun begin(size: Float, name: String) {
        tag = name; scale(size)
        page.runOnUiThread { page.activity.enableEdgeToEdge(); chat = ChatVm(page.activity.application, androidx.lifecycle.SavedStateHandle()); settings = AppVm(page.activity.application) }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { when (screen) {
            "folder" -> key(open) { FolderPage(open, onBack = {}) }
            "chats" -> ChatsScreen(chat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {})
            "chat" -> ChatScreen(chat, settings, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0))
        } } } }
    }
    private fun walk(size: Float, name: String) {
        begin(size, name)
        open = runBlocking { dao.insert(Folder(name = "Tejo in January", state = Folder.KEPT, createdAt = System.currentTimeMillis(), checkedAt = System.currentTimeMillis())) }
        page.runOnIdle { screen = "folder" }
        waits("Nothing in here yet"); shot("01-empty-folder")
        tap("Add a mail"); waits("Harbour Ferries"); shot("02-newest")
        tick("Your crossing on 14"); shot("03-one-ticked")
        page.onAllNodes(hasSetTextAction()).onLast().performTextInput("tejo"); waits("Only your mailbox"); shot("04-typing"); page.onAllNodes(hasSetTextAction()).onLast().performImeAction(); page.waitUntil("the search is shown", 15_000) { there("Tejo Rooms") && !there("Which ferry") }; shot("04-search")
        clear(); search("lighthouse"); waits("Not in the last"); shot("05-nothing")
        clear(); waits("Which ferry")
        tap("Read this mail: Your crossing"); waits("pier 3"); shot("06-read")
        tap("Add this mail"); waits("Added 1 mail"); shot("07-added"); page.waitUntil("the note went away", 20_000) { !there("Added 1 mail") }
        tap("Is a mail missing"); waits("In this folder"); shot("08-there-already"); tap("Back")
        fault = Fault.Offline; tap("Is a mail missing"); waits("Try again"); shot("09-offline"); tap("Back"); fault = null
        hold = CountDownLatch(1); tap("Is a mail missing"); waits("Getting your newest"); shot("10-asking"); hold!!.countDown(); hold = null; waits("Which ferry"); tap("Back")

        page.runOnIdle { screen = "chat"; chat.newChat(); chat.attached.value = emptyList() }
        waits("Add"); tap("Add"); waits("Camera"); shot("20-add-sheet"); row("Mail"); waits("Which ferry")
        tick("Your crossing on 14"); tick("Your room is booked"); tap("Read this mail: Your crossing"); waits("Goes along"); shot("21-read-in-chat")
        tick("Timetable.txt"); waits("Stays in your mailbox"); tap("Back"); waits("2 mails"); shot("22-ticked-in-chat")
        tap("Add 2 mails"); runCatching { page.waitUntil("both are read", 20_000) { chat.attached.value.count { it is Attachment.Doc } == 3 } }.onFailure { shot("fault"); throw AssertionError("expected 3, there are " + chat.attached.value.map { it.name }, it) }
        waits("Harbour Ferries"); shot("23-cards")
        val docs = chat.attached.value.filterIsInstance<Attachment.Doc>()
        assertEquals(listOf("mail", "with", "mail"), docs.map { it.text.mail })
        assertTrue(docs[0].text.pages[0], "File with it: Ticket HF 48213.txt" in docs[0].text.pages[0] && "Not with this message: Timetable.txt. The user left it out." in docs[0].text.pages[0])
        val sent = DocMessage.compose(docs.map { Triple(it.name, it.id, it.text) }, 131_072)
        tap("Remove the mail Your room"); assertEquals(2, chat.attached.value.size)
        tap("Mail from Harbour"); waits("From: Harbour Ferries"); shot("24-open"); tap("Close")
        // Two more make one card for all.
        tap("Add"); waits("Camera"); row("Mail"); waits("In your message"); tick("Your room is booked"); tick("Which ferry"); tick("A table for two"); tap("Add 3 mails")
        waits("4 mails, 1 file"); shot("25-one-card"); tap("4 mails"); waits("Straßenbahn"); shot("26-all"); inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); page.waitForIdle()
        val dao = AppDb.get(ctx).dao(); val now = System.currentTimeMillis()
        runBlocking {
            dao.upsert(Conversation("pick-1", "The crossing", now, now)); docs.forEach { File(ctx.filesDir, it.id).writeText(it.text.encode()) }
            dao.insert(Message(conversationId = "pick-1", role = "user", content = "When do I have to be at the pier?$sent", createdAt = now))
            dao.insert(Message(conversationId = "pick-1", role = "assistant", content = "At 07:10. The crossing leaves at 07:40 from pier 3, and they ask you to be there 30 minutes before.", createdAt = now + 1))
            dao.upsert(Conversation("pick-2", "The invoice", now, now)); dao.insert(Message(conversationId = "pick-2", role = "user", content = "Find the mail of the lighthouse tour", createdAt = now))
            dao.insert(Message(conversationId = "pick-2", role = "assistant", content = "I found no mail about a lighthouse tour.", toolJson = kotlinx.serialization.json.Json.encodeToString(listOf(app.caboose.agent.ToolStep("1", "email_search", "{\"text\":\"lighthouse\"}", "done", "No messages found."))), createdAt = now + 1))
        }
        page.runOnIdle { chat.attached.value = emptyList(); chat.open("pick-1") }; waits("At 07:10"); waits("With Ticket"); shot("27-sent")
        page.runOnIdle { chat.open("pick-2") }; waits("Look for it yourself"); shot("28-look-yourself")
        page.runOnIdle { screen = "chats" }; waits("Search chats"); page.onAllNodes(hasSetTextAction()).onFirst().performTextInput("lighthouse ferry"); waits("Look in your mailbox"); shot("29-search")
        tap("Look in your mailbox"); waits("Add mails"); shot("30-from-search")
    }
    @Test fun picturesNormal() = walk(1f, "normal")
    @Test fun picturesLargest() = walk(2f, "largest")
}
