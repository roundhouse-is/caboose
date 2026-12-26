package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.lifecycle.SavedStateHandle
import androidx.compose.ui.graphics.asAndroidBitmap
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.BuildConfig
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * A folder of 31 invented mails: twelve replies of one repair, an automatic reply, the same picture in six of them and a quote of its own,
 * at the largest text size, light and dark. With `shots` as an instrumentation argument, each screen is also kept as a picture.
 */
class FolderManyUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var id = 0L

    private fun day(d: Int, h: Int = 10) = LocalDate.of(2026, if (d > 30) 11 else 12, if (d > 30) d - 30 else d).atTime(h, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2,
            said = "The workshop has your laptop and waits for a new screen. It should be back on Monday 21 December."))
        val k = "support@kestrel-laptops.example"; val subject = "Repair KL-4471902 - screen flickers again, ticket 88213"
        val mails = ArrayList<FolderMail>(); var refs = ""
        fun add(m: FolderMail) { mails += m.copy(folderId = id, account = "1", box = "INBOX", place = FolderMail.IN, readAt = now, filesAt = now) }
        add(FolderMail(account = "", box = "", uid = 1, messageId = "<r1@k.example>", sender = k, senderName = "Kestrel Laptops", subject = subject, at = day(31 + 25), text = "Hello Mara,\n\nWe opened repair case KL-4471902 for your laptop, serial number 8HX20417.\nThe screen flickers and will be replaced.\n\nKestrel Laptops"))
        refs = "<r1@k.example>"
        for (i in 2..12) {
            val mine = i % 2 == 0; val mid = "<r$i@x.example>"
            val own = if (mine) "Thank you. Please go ahead with organising a collection. If the\nreplacement and the repair of the hinge happen as planned, will the new\nfault with the screen also be looked at? I would like to know before the\nlaptop is collected so that I can plan the week.\n\n- Mara" else "Dear Mara,\n\nwe can collect the laptop on Thursday between 8 and 12. Step $i of the repair is done.\n\nKind regards\nSam Ortiz, Kestrel Laptops"
            val quote = mails.last().let { "\n\nOn ${it.at.let { t -> java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate() }}, ${FolderWords.from(it)} <${it.sender}> wrote:\n\n" + it.text.lines().joinToString("\n") { l -> "> $l" } }
            add(FolderMail(account = "", box = "", uid = i.toLong(), messageId = mid, refs = refs, sender = if (mine) "mara@post.example" else k, senderName = if (mine) "" else "Sam Ortiz",
                subject = "Re: ".repeat(minOf(i - 1, 2)) + subject, at = day(i), text = own + quote, own = mine))
            refs += " $mid"
        }
        add(FolderMail(account = "", box = "", uid = 13, messageId = "<auto@k.example>", refs = "<r12@x.example>", sender = k, senderName = "Sam Ortiz", subject = "Automatic reply: $subject", at = day(12, 11), text = "I am out of the office until Monday 21 December.", auto = true))
        for (i in 0 until 18) add(FolderMail(account = "", box = "", uid = 20L + i, messageId = "<p$i@parcel.example>", sender = "track@parcel.example", senderName = "Parcel Post",
            subject = "Your parcel ${7731 + i % 3} is on its way", at = day(31 + 1 + i % 20), text = "Your parcel ${7731 + i % 3} is on its way.\nIt comes on ${3 + i % 20} December."))
        dao.insertMails(mails)
        val inside = dao.mailsOnce(id)
        val dir = FolderFiles.dir(ctx).apply { mkdirs() }
        // The same picture with six of the replies.
        val pic = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.rgb(70, 90, 120)); drawCircle(320f, 240f, 150f, android.graphics.Paint().apply { color = Color.rgb(230, 200, 120) }) } }
        val bytes = java.io.ByteArrayOutputStream().also { pic.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val f = dao.insertFile(FolderFile(folderId = id, mailId = inside.first { it.uid == 2L }.id, name = "40417.jpg", mime = "image/jpeg", size = bytes.size.toLong()))
        File(dir, "$f.jpg").writeBytes(bytes)
        listOf(2L, 4L, 6L, 8L, 10L, 12L).forEach { u -> val m = inside.first { it.uid == u }; dao.insertMail(FolderPapers.twin(m, "40417.jpg", f, now)) }
        val quote = letter(1, "KESTREL LAPTOPS", "Repair quote KL-4471902")
        val pdf = dao.insertFile(FolderFile(folderId = id, mailId = inside.first { it.uid == 3L }.id, name = "Repair quote KL-4471902.pdf", mime = FolderFile.PDF, size = quote.size.toLong()))
        File(dir, "$pdf.pdf").writeBytes(quote)
        dao.insertMail(FolderPapers.twin(inside.first { it.uid == 3L }, "Repair quote KL-4471902.pdf", pdf, now))
        // Two pages from the camera.
        val pages = letter(2, "HARBOUR INSURANCE", "Claim HX-20417")
        val scan = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan of 14 Dec 2026", now))
        val sf = dao.insertFile(FolderFile(folderId = id, mailId = scan, name = "Scan of 14 Dec 2026", mime = FolderFile.PDF, size = pages.size.toLong()))
        File(dir, "$sf.pdf").writeBytes(pages); dao.setPaper(scan, sf)
        val first = inside.first { it.uid == 1L }
        dao.insertEntries(listOf(
            FolderEntry(folderId = id, kind = "number", label = "case", value = "KL-4471902", quote = "We opened repair case KL-4471902 for your laptop, serial number 8HX20417.", sourceId = first.id, at = first.at),
            FolderEntry(folderId = id, kind = "number", label = "serial", value = "8HX20417", quote = "We opened repair case KL-4471902 for your laptop, serial number 8HX20417.", sourceId = first.id, at = first.at),
            FolderEntry(folderId = id, kind = "step", who = "them", words = "Kestrel Laptops collects the laptop", quote = "we can collect the laptop on Thursday between 8 and 12.", sourceId = inside.first { it.uid == 11L }.id, at = day(11)),
            FolderEntry(folderId = id, kind = "event", words = "The repair case was opened", quote = "We opened repair case KL-4471902 for your laptop, serial number 8HX20417.", sourceId = first.id, at = first.at)))
    }

    /** An invented letter of [n] pages with its letterhead on top. */
    private fun letter(n: Int, from: String, about: String): ByteArray {
        val d = android.graphics.pdf.PdfDocument()
        try {
            for (i in 1..n) {
                val p = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, i).create())
                val ink = android.graphics.Paint().apply { color = Color.rgb(40, 60, 100); textSize = 22f; isFakeBoldText = true }
                p.canvas.drawRect(40f, 40f, 90f, 90f, ink); p.canvas.drawText(from, 110f, 74f, ink)
                ink.apply { color = Color.BLACK; textSize = 14f; isFakeBoldText = false }
                listOf(about, "Mara Example", "3 Quay Lane", "", "Page $i of $n").forEachIndexed { k, l -> p.canvas.drawText(l, 40f, 140f + k * 22, ink) }
                d.finishPage(p)
            }
            return java.io.ByteArrayOutputStream().also { d.writeTo(it) }.toByteArray()
        } finally { d.close() }
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null; MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) } }

    private fun show(theme: String, scale: Float, what: @androidx.compose.runtime.Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { what() } }
    }

    /** Keeps what is on the screen as [name].png in the app's files, for `adb pull`. */
    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        show(theme, scale) { FolderPage(id) {} }
        page.onNodeWithText("WHERE IT STANDS").assertExists()
        page.onNodeWithText("Case number KL-4471902", substring = true).assertExists()
        shot("after-$tag-1-top")
        page.onNodeWithText("Picture you sent").performScrollTo()
        // The pages are known once the first page is drawn, away from the main thread.
        page.waitUntil(5_000) {
            page.onAllNodesWithText("Scan, 2 pages").fetchSemanticsNodes().isNotEmpty() &&
                page.onAllNodesWithText(", 1 page, ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        page.onNodeWithText(", 1 page, ", substring = true).assertExists()
        shot("after-$tag-2-papers")
        page.onNodeWithText("Picture you sent").assertExists()
        page.onNodeWithText("In 6 mails", substring = true).assertExists()
        page.onNodeWithText("Show all 19").performScrollTo(); shot("after-$tag-3-mails")
        page.onNodeWithText("Repair KL-4471902 - screen flickers again, ticket 88213").assertExists()
        page.onNodeWithText("You, Kestrel Laptops and 1 more", substring = true).assertExists()
        page.onNodeWithText("Repair KL-4471902 - screen flickers again, ticket 88213").performClick()
        // Twelve mails and the automatic reply: only the newest is open.
        page.onAllNodesWithText("Show quoted text").assertCountEquals(1)
        page.onNodeWithText("You, Kestrel Laptops and 1 more, 12 mails, 1 automatic reply").assertExists()
        shot("after-$tag-5-conversation")
        page.onAllNodesWithText("Show quoted text")[0].performScrollTo().performClick(); shot("after-$tag-6-quoted")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")

    private fun steps(theme: String, scale: Float, tag: String, mailbox: Boolean) {
        if (mailbox) MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "invented"), "", System.currentTimeMillis())
        show(theme, scale) { FolderShelf(); NewFolderHost() }
        page.onNodeWithText("New folder").performClick()
        page.onNodeWithText("STEP 1 OF 3").assertExists(); page.onNodeWithText("Lisbon trip in May").performClick(); shot("new-$tag-1-about")
        page.onNodeWithText("Next").performClick(); page.onNodeWithText("STEP 2 OF 3").assertExists()
        if (!mailbox) { page.onNodeWithText("Connect mail").assertExists(); page.onNodeWithText("Start").assertExists(); shot("new-$tag-2-connect-mail"); return }
        page.onNodeWithText("mara@post.example").assertExists(); shot("new-$tag-2-where")
        // One mailbox starts off; its button names it (mail-reading.md, "A source is off until turned on").
        page.onNodeWithText("Look in post.example").performClick(); page.onNodeWithText("STEP 3 OF 3").assertExists()
        page.onNodeWithText("Last year").assertIsSelected(); shot("new-$tag-3-how-far")
        page.onNodeWithText("Back").performClick(); page.onNodeWithText("STEP 2 OF 3").assertExists()
    }

    @Test fun startingWithoutMailOffersToConnectIt() { runBlocking { dao.clear() }; steps("light", 1f, "light", mailbox = false) }
    @Test fun atTheLargestTextTheStepOneFooterScrollsWithThePage() {
        runBlocking { dao.clear() }
        val inst = InstrumentationRegistry.getInstrumentation()
        fun shell(cmd: String) {
            val p = inst.uiAutomation.executeShellCommand(cmd)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes() }
        }
        fun waitScale(scale: Float) {
            val end = System.currentTimeMillis() + 10_000
            while (kotlin.math.abs(ctx.resources.configuration.fontScale - scale) > 0.05f && System.currentTimeMillis() < end) Thread.sleep(40)
        }
        shell("settings put system font_scale 2.0")
        waitScale(2f)
        try {
            show("light", 1f) { NewFolderHost() }
            page.runOnIdle { FolderDesk.start.value = FolderStart() }
            page.waitUntil(5_000) { page.onAllNodesWithText("STEP 1 OF 3").fetchSemanticsNodes().isNotEmpty() }
            val footer = page.onNodeWithText("Start empty").fetchSemanticsNode()
            var p = footer.parent
            var scrolls = false
            while (p != null) {
                if (p.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) != null) { scrolls = true; break }
                p = p.parent
            }
            assertTrue("the footer stands in the scrolling page", scrolls)
            page.onNodeWithText("Start empty").performScrollTo().assertIsDisplayed()
        } finally {
            shell("settings put system font_scale 1.0")
            waitScale(1f)
        }
    }
    @Test fun stepOneShowsYourShoppingAsARowNotAChip() {
        runBlocking { dao.clear() }
        show("light", 2f) { NewFolderHost() }
        page.runOnIdle { FolderDesk.start.value = FolderStart() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Your shopping").fetchSemanticsNodes().isNotEmpty() }
        val root = page.onAllNodes(isRoot()).onLast().fetchSemanticsNode().boundsInRoot
        val shopping = page.onNodeWithText("Your shopping").performScrollTo().fetchSemanticsNode().boundsInRoot
        assertTrue("the shopping row spans the page: ${shopping.width} of ${root.width}", shopping.width >= root.width * 0.8f)
        page.onNodeWithText("Your health").assertExists()
        page.onNodeWithText("OR KEEP TRACK OF").assertExists()
        page.onNodeWithText("Prescriptions, results and appointments").assertExists()
        page.onNodeWithText("Orders, deliveries and prices you watch").assertExists()
    }
    private fun stepOneShot(theme: String, scale: Float, tag: String) {
        runBlocking { dao.clear() }
        show(theme, scale) { NewFolderHost() }
        page.runOnIdle { FolderDesk.start.value = FolderStart() }
        page.waitUntil(30_000) { page.onAllNodesWithText("Your shopping").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(30_000) { page.onAllNodesWithText("OR KEEP TRACK OF").fetchSemanticsNodes().isNotEmpty() }
        if (!shots) return
        // The dialog holds a caret that blinks for ever, so the page is never idle: read the screen, which has the dialog on it.
        val auto = InstrumentationRegistry.getInstrumentation().uiAutomation
        var b = auto.takeScreenshot(); var stable = 0
        val end = android.os.SystemClock.uptimeMillis() + 10_000
        while (stable < 3 && android.os.SystemClock.uptimeMillis() < end) {
            val next = auto.takeScreenshot()
            if (next.sameAs(b)) stable++ else stable = 0
            b = next
        }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("newfolder-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun stepOneLightNormal() = stepOneShot("light", 1f, "light-normal")
    @Test fun stepOneLightLargest() = stepOneShot("light", 2f, "light-largest")
    @Test fun stepOneDarkNormal() = stepOneShot("dark", 1f, "dark-normal")
    @Test fun stepOneDarkLargest() = stepOneShot("dark", 2f, "dark-largest")
    @Test fun aFolderWithoutMailOffersConnectInsteadOfLookNow() {
        runBlocking {
            dao.clear()
            val now = System.currentTimeMillis()
            id = dao.insert(Folder(name = "My laptop repair", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        }
        show("light", 1f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("Connect mail").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Connect mail").assertExists()
        page.onAllNodesWithText("Look now").assertCountEquals(0)
        page.onAllNodesWithText("0 mails.", substring = true).assertCountEquals(0)
    }
    @Test fun subjectWrapsAtTheLargestText() {
        show("light", 2f) { FolderPage(id) {} }
        val node = page.onAllNodesWithText("Repair KL-4471902", substring = true).onFirst()
        node.performScrollTo()
        val got = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(got)
        assertTrue("the subject is shown whole, on as many lines as it takes", got.isNotEmpty() && !got.first().hasVisualOverflow)
    }
    @Test fun startingWithMailHasThreeSteps() { runBlocking { dao.clear() }; steps("light", 1f, "light", mailbox = true) }
    @Test fun theStepsAtTheLargestTextInDark() { runBlocking { dao.clear() }; steps("dark", 2f, "dark-large", mailbox = true) }
    @Test fun noFolderYetSaysWhatOneIs() {
        runBlocking { dao.clear() }
        show("light", 1f) { FolderShelf() }
        page.onNodeWithText("A folder keeps one matter", substring = true).assertExists(); shot("library-empty")
        assertEquals(null, FolderDesk.start.value)
    }
    @Test fun thirtyFoldersLeaveTheChatsOnTheFirstScreen() = runBlocking {
        dao.clear()
        val db = AppDb.get(ctx)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations() }
        // What another test left under Today would stand above the folders.
        db.queue().allOnce().forEach { db.queue().delete(it.id) }; db.reminders().clear()
        // The line about an update stands above the chats until it is closed.
        Prefs.get(ctx).update { it.copy(newsSeen = BuildConfig.VERSION_NAME) }
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        val ids = (1..30).map { i ->
            val id = dao.insert(Folder(name = "Folder %02d".format(i), state = Folder.KEPT, createdAt = now - i * 60_000L, checkedAt = now, seenAt = now))
            if (i <= 5) dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "person", words = "Do $i", due = today.plusDays((12 - i).toLong()).toString(), quote = "Do it", source = FolderEntry.ADDED, sourceId = 0, at = now - i * 60_000L)))
            id
        }
        db.dao().upsert(Conversation("c1", "Boiler service quote", now, now))
        var chatVm: app.caboose.ui.ChatVm? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { chatVm = app.caboose.ui.ChatVm(ctx.applicationContext as android.app.Application, SavedStateHandle()).withPage() }
        val scaleState = androidx.compose.runtime.mutableFloatStateOf(1f)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scaleState.floatValue }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scaleState.floatValue)) { CabooseTheme("light") { ChatsScreen(chatVm!!, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) } }
        }
        for (scale in listOf(1f, 2f)) {
            page.runOnIdle { scaleState.floatValue = scale }
            page.waitUntil(5_000) { page.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
            page.waitUntil(5_000) { page.onAllNodesWithText("All folders").fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithText(if (scale > 1.3f) "30, 3 need you" else "30, 2 need you").assertExists()
            val row = page.onNodeWithText("Boiler service quote").fetchSemanticsNode().boundsInRoot
            val root = page.onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue("the first chat is in the window at scale $scale", row.top < root.bottom && row.bottom > root.top)
            shot("thirty-folders-${scale.toInt()}x")
        }
    }

    @Test fun allFoldersOpensThePageInItsOrder() = runBlocking {
        dao.clear()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        (1..30).forEach { i ->
            val id = dao.insert(Folder(name = "Folder %02d".format(i), state = Folder.KEPT, createdAt = now - i * 60_000L, checkedAt = now, seenAt = now))
            if (i <= 5) dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "person", words = "Do $i", due = today.plusDays((12 - i).toLong()).toString(), quote = "Do it", source = FolderEntry.ADDED, sourceId = 0, at = now - i * 60_000L)))
        }
        show("light", 1f) { FoldersPage {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("NEEDS YOU · 5", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("OPEN · 25", ignoreCase = true).assertCountEquals(1)
        val y = { t: String -> page.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("needs you comes first", y("NEEDS YOU · 5") < y("OPEN · 25"))
    }

}
