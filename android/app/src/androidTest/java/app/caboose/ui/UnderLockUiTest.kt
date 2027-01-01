package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.BillBuild
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import java.io.File
import java.time.LocalDate
import java.util.Locale

/**
 * What is open of a health folder when the app is left, and what is seen when it comes back. The screens are the real ones, on a phone with
 * a screen lock and the lock of the app on; the minutes pass on the clock of [AppLock]. With `shots` the first view after the return is kept.
 */
class UnderLockUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val clock = AppLock.clock
    private val chat = "under-lock-ui"
    private val now = System.currentTimeMillis()
    private val words = "Praxis Beispiel, Befund vom 3. November"
    private val made = ArrayList<File>()
    private val undo = ArrayList<() -> Unit>()
    private val sockets = java.util.concurrent.CopyOnWriteArrayList<java.io.Closeable>()
    private val got = java.util.concurrent.atomic.AtomicInteger()

    @Before fun seed(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        shell("locksettings set-pin 1379")
        if (shots) listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { shell("settings put global $it 0") }
        db.dao().clearMessages(); db.dao().clearConversations(); dao.clear(); FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "light", lockOn = true) }
        AppLock.forgetOpen()
        assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx))
    }
    @After fun clean(): Unit = runBlocking<Unit> {
        AppLock.clock = clock; refuse()
        sockets.forEach { runCatching { it.close() } }; undo.forEach { it() }
        shell("locksettings clear --old 1379"); AppLock.forgetOpen()
        made.forEach { it.delete() }; FolderChats.forget(ctx, chat)
        db.dao().clearMessages(); db.dao().clearConversations(); dao.clear()
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }
    private fun text(t: String) = page.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun says(d: String) = page.onAllNodesWithContentDescription(d, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waits(what: String, there: () -> Boolean) = page.waitUntil(what, 10_000) { there() }
    private fun prompt() = shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "BiometricPrompt" in it }
    private fun asks() = shell("dumpsys window windows").contains("BiometricPrompt")
    /** Sends the prompt away when there is one. Back goes to it alone, and never to the page under it. */
    private fun refuse() = waits("the prompt to go") {
        if (prompt()) { shell("input keyevent KEYCODE_BACK"); runCatching { page.waitUntil("the focus to leave it", 3_000) { !prompt() } } }
        !asks()
    }
    private fun does(label: String) = SemanticsMatcher("does: $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }
    private fun act(label: String) { waits(label) { page.onAllNodes(does(label)).fetchSemanticsNodes().isNotEmpty() }; page.onAllNodes(does(label)).onFirst().performScrollTo().performClick(); page.waitForIdle() }
    /** The pages are read from the disk, so a letter that opens by itself needs a moment. */
    private fun opensByItself() = runCatching { page.waitUntil("a letter", 3_000) { says("The letter") } }.isSuccess
    private fun tap(t: String) { waits(t) { text(t) }; page.onAllNodesWithText(t, substring = true).onLast().performScrollTo().performClick(); page.waitForIdle() }

    private fun jpeg(f: File, title: String) {
        val b = Bitmap.createBitmap(1_000, 1_414, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 38f; color = Color.BLACK }
        c.drawColor(Color.WHITE); listOf("Praxis Beispiel", "Beispielweg 4, 12345 Beispielstadt", "", title).forEachIndexed { i, l -> c.drawText(l, 80f, 160f + i * 70f, p) }
        f.parentFile!!.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; made += f
    }
    private fun folder(kind: String = Folder.HEALTH, name: String = HealthWords.TITLE) = runBlocking { dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = kind)) }
    /** A folder with one paper that has its picture and its words. */
    private fun withPaper(kind: String = Folder.HEALTH): Long = runBlocking {
        val id = folder(kind)
        val mail = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, words).copy(readAt = now, filesAt = now))
        val row = FolderFile(folderId = id, mailId = mail, name = "Arztbrief.jpg", mime = "image/jpeg", size = 10)
        val file = dao.insertFile(row); jpeg(FolderFiles.file(ctx, row.copy(id = file)), "Befund"); dao.setPaper(mail, file)
        id
    }

    private fun show(what: @Composable () -> Unit) = page.setContent { screen(what) }
    @Composable private fun screen(what: @Composable () -> Unit) = CabooseTheme("light") { Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { what() } }
    private fun open() { page.runOnIdle { AppLock.unlock(ctx) }; page.waitForIdle() }
    /** Leaves the app and comes back [minutes] later. Nobody answers the lock of the phone, so what stays is what a stranger sees. */
    private fun away(minutes: Int, shot: String = "") {
        val before = AppLock.clock
        page.activityRule.scenario.moveToState(Lifecycle.State.STARTED); page.waitForIdle()
        page.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        AppLock.clock = { before() + minutes * 60_000L }
        page.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        page.waitForIdle()
        if (shots && shot.isNotEmpty()) inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$shot.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    // MARK: the folder page

    @Test fun aPaperOfAHealthFolderIsGoneWhenTheLockShut() {
        val id = withPaper(); show { FolderPage(id, at = "documents") {} }; open()
        tap("Arztbrief"); waits("the paper") { says("Close") }
        if (shots) inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-paper-open.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        away(6, "android-paper-back-after-six")
        check(!says("Close")) { "the paper is open without the lock" }
        check(text(HealthWords.LOCKED_TITLE)) { "the page does not ask for the lock" }
    }
    @Test fun aPaperOfAHealthFolderStaysWithinTheFiveMinutes() {
        val id = withPaper(); show { FolderPage(id, at = "documents") {} }; open()
        tap("Arztbrief"); waits("the paper") { says("Close") }
        away(4); check(says("Close")) { "the paper closed too early" }
    }
    @Test fun thePdfOfAHealthFolderIsGoneWhenTheLockShut() {
        val id = withPaper(); show { FolderPage(id) {} }; open()
        page.onNodeWithContentDescription("More for this folder", substring = true).performClick()
        tap("Share as PDF"); waits("the sheet") { text("Look at it") }
        away(6, "android-share-back-after-six"); check(!text("Look at it") && !text("Papers at the end")) { "what goes in the PDF is seen without the lock" }
    }
    @Test fun thePdfOfAHealthFolderFromLibraryIsGoneWhenTheLockShut() {
        withPaper(); show { FolderShelf() }; open()
        waits("the row") { says("More for") }
        page.onAllNodesWithContentDescription("More for", substring = true).onLast().performClick()
        tap("Share as PDF"); waits("the sheet") { text("Look at it") }
        away(6); check(!text("Look at it")) { "what goes in the PDF is seen without the lock" }
    }

    // MARK: what was typed

    @Test fun theTextInASheetIsThereAfterTheUnlock() {
        val id = folder(); show { FolderPage(id, "add-person") {} }; open()
        waits("the sheet") { says(HealthWords.PERSON_NAME) }
        page.onNodeWithContentDescription(HealthWords.PERSON_NAME).performTextReplacement("Erika Muster")
        away(6); check(!text("Erika Muster")) { "the sheet is seen without the lock" }
        open(); waits("the typed name") { text("Erika Muster") }
    }
    @Test fun theReviewOfAMedicineIsThereAfterTheUnlock() {
        val id = folder()
        val reader = FolderDesk.MedReader { _, fid, _, _, _ ->
            val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.CAMERA, "Rezept", now, "Ramipril 5 mg").copy(readAt = now, filesAt = now))
            dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg", source = FolderEntry.MAIL, sourceId = paper, at = now, doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1")))))
            paper
        }
        show {
            val mails by dao.mails(id).collectAsState(emptyList()); val entries by dao.entries(id).collectAsState(emptyList())
            AppLockUi.UnderLock(true) { MedicineAddFlow(id, FolderState(mails, entries), LocalDate.now(), {}, {}, {}, {}, picked = android.net.Uri.parse("file:///Rezept.jpg"), reader = reader) }
        }
        open(); waits("the review") { says(HealthWords.MED_NAME) && text("Ramipril") }
        page.onNodeWithContentDescription(HealthWords.MED_NAME).performTextReplacement("Bisoprolol")
        away(6); check(!text("Bisoprolol")) { "the review is seen without the lock" }
        open(); waits("the typed name") { text("Bisoprolol") }
        FolderDesk.medRead.value = emptyMap()
    }

    // MARK: the paper of a medical bill

    /** Opens the case of a medical bill in Your bills, and its paper after the lock. */
    private fun medicalCase() {
        val id = BillBuild.yoursFolder(ctx, "light", medical = true)
        show { FolderPage(id) {} }; open()
        openBill("Zahnarztpraxis Beispiel")
    }
    /** Opens the bill of [name] on Your bills. The papers of a bill stand on its own page. */
    private fun openBill(name: String) {
        val m = does("open the bill") and hasContentDescription(name, substring = true); waits(name) { page.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodes(m).onFirst().performScrollTo().performClick(); waits("the bill of $name") { says("Back to Your bills") }
    }
    private fun medicalPaper() { medicalCase(); act("open its paper"); waits("the paper") { says("Back to the folder") } }
    @Test fun thePaperOfAMedicalBillIsGoneWhenTheLockShut() {
        medicalPaper(); away(6, "android-bill-back-after-six")
        check(!says("Back to the folder")) { "the paper of the bill is open without the lock" }
        check(says("Back to Your bills")) { "the bill is not there" }
    }
    @Test fun thePaperOfAMedicalBillStaysWithinTheFiveMinutes() {
        medicalPaper(); away(4); check(says("Back to the folder")) { "the paper closed too early" }
    }
    @Test fun thePaperOfAMedicalBillAsksAgainWhenTheCaseStayedOpen() {
        medicalCase(); waits("the paper of the case") { page.onAllNodes(does("open its paper")).fetchSemanticsNodes().isNotEmpty() }
        // The case itself is not under the lock, so nothing draws it again when the time is up.
        page.runOnIdle { AppLock.background(ctx) }; page.waitForIdle()
        val c = AppLock.clock; AppLock.clock = { c() + 6 * 60_000L }
        act("open its paper")
        waits("the lock of the phone") { prompt() }
        check(!says("Back to the folder")) { "the paper opened without the lock" }
    }

    // MARK: the other ways to a paper of a medical bill

    private fun bills(): Long { val id = BillBuild.yoursFolder(ctx, "light", medical = true); show { FolderPage(id) {} }; return id }
    private fun asksFirst(open: () -> Boolean) { waits("the lock of the phone, or the pages") { prompt() || open() }; check(!open()) { "it opened without the lock" }; refuse(); check(!open()) { "it opened though nobody unlocked" } }
    /** The page of a paper or a mail is open. */
    private fun paperOpen() = says("Back to the folder")
    private fun rows(what: String) = page.onAllNodes(does(what)).fetchSemanticsNodes().isNotEmpty()

    @Test fun aMedicalPaperInTheListOfPapersAsksAndCloses() {
        bills(); openBill("Zahnarztpraxis"); check(!rows("open its paper")) { "a paper is offered without the lock" }
        act("unlock"); asksFirst { paperOpen() || rows("open its paper") }
        open(); act("open its paper"); waits("the paper") { paperOpen() }
        away(4); check(paperOpen()) { "the paper closed too early" }
        away(6); check(!paperOpen()) { "the paper is open without the lock" }
        open(); check(!paperOpen()) { "the paper opened by itself after the unlock" }
    }
    /** The page itself is not under the lock, so the five minutes run while it stays open. */
    @Test fun theLockShutsFiveMinutesAfterAMedicalPaperClosedOnTheOpenPage() {
        bills(); openBill("Zahnarztpraxis"); open()
        act("open its paper"); waits("the paper") { paperOpen() }
        check(AppLock.left() == null) { "the five minutes run while the paper is on view" }
        page.onAllNodesWithContentDescription("Back to the folder").onFirst().performClick(); waits("the paper to close") { !paperOpen() }
        check(AppLock.left() != null) { "the five minutes do not run on the open page" }
        check(rows("open its paper")) { "the paper has no row while the lock is open" }
        val before = AppLock.clock; AppLock.clock = { before() + 6 * 60_000L }
        page.runOnIdle { AppLock.look() }; page.waitForIdle()
        check(!rows("open its paper")) { "the paper is offered though the lock shut" }
        act("unlock"); asksFirst { paperOpen() || rows("open its paper") }
    }
    @Test fun anOrdinaryPaperInYourBillsStaysOpenAndASwipeMeetsNoMedicalOne() {
        bills(); openBill("Stromwerk"); act("open its paper"); waits("the paper") { paperOpen() }
        check(!prompt()) { "an ordinary bill asks for the lock" }
        page.onRoot().performTouchInput { swipeLeft() }; page.waitForIdle()
        check(!text("Zahnarztpraxis") && !says("Zahnarztpraxis")) { "a swipe goes on to a medical paper" }
        away(6); check(paperOpen()) { "the paper of an ordinary bill closed" }
    }
    @Test fun theMailOfAMedicalBillInTheListOfMailsAsksAndCloses() {
        val id = withMail()
        show { FolderPage(id) {} }
        openBill("Radiologie Beispiel"); act("unlock"); asksFirst { paperOpen() || rows("open its mail") }
        open(); act("open its mail"); waits("the mail") { paperOpen() }
        away(6); check(!paperOpen()) { "the mail is open without the lock" }
    }
    /** Your bills with a medical bill that came as a mail. */
    private fun withMail(): Long {
        val id = BillBuild.yoursFolder(ctx, "light", medical = true)
        runBlocking {
            val mail = dao.insertMail(FolderMail(folderId = id, account = "", box = "all", uid = 9, messageId = "<rechnung@praxis.example>", sender = "rechnung@praxis.example", senderName = "Radiologie Beispiel",
                subject = "Ihre Untersuchung", at = now - 86_400_000L, text = "Guten Tag, die Rechnung zur Untersuchung vom Montag.", place = FolderMail.IN, fits = "yes", readAt = now, byPerson = true, filesAt = now))
            val step = dao.entriesOnce(id).first { FolderBill.of(it)?.payee == "Zahnarztpraxis Beispiel" }
            dao.insertEntries(listOf(step.copy(id = 0, sourceId = mail, plan = FolderBill.write(FolderBill.of(step)!!.copy(payee = "Radiologie Beispiel", reference = "R-77", doctor = "", treated = "")))))
        }
        return id
    }
    /** The rows and the page of a medical bill show the name, the amount and the day to pay by. What was done shows after the unlock. */
    @Test fun whatAMedicalBillIsForShowsOnlyWhileTheLockIsOpen() {
        val id = withMail()
        // A mail that may be a bill, in the conversation of the medical one.
        runBlocking { dao.insertMail(FolderMail(folderId = id, account = "", box = "all", uid = 10, messageId = "<wieder@praxis.example>", sender = "rechnung@praxis.example", senderName = "Radiologie Beispiel",
            subject = "Re: Ihre Untersuchung", at = now - 80_000_000L, text = "Guten Tag, 58,00 EUR sind offen.", place = FolderMail.WAITS, readAt = now, filesAt = now)) }
        fun told() = listOf("Treatment on", "Untersuchung", ", treatment").any { text(it) || says(it) }
        show { FolderPage(id) {} }
        waits("the bills") { says("Zahnarztpraxis Beispiel") }; check(!told()) { "the page tells what was done" }
        tap("1 sender may have sent a bill"); waits("the question") { text("Are these bills?") && text("Radiologie Beispiel") }
        check(!told()) { "the question tells what was done" }; keep("android-bills-maybe-locked")
        page.onNodeWithContentDescription("Back to Your bills").performClick(); page.waitForIdle()
        openBill("Zahnarztpraxis"); check(!told()) { "the page of the bill tells what was done" }; keep("android-bill-about-locked")
        open(); waits("what was done") { text("Treatment on") }; keep("android-bill-about-unlocked")
        away(6); check(!told()) { "it is told after the lock shut" }
    }
    /** The page that asks for the missing sum shows the paper itself, and the page of a bill names its papers. */
    @Test fun aRowOfAMedicalBillHasNoPictureAndOnlyTheNameOfItsBillWhileTheLockIsShut() {
        val id = withMail()
        runBlocking {
            val step = dao.entriesOnce(id).first { FolderBill.of(it)?.payee == "Zahnarztpraxis Beispiel" }; val m = dao.mailsOnce(id).first { it.id == step.sourceId }
            dao.updateEntries(listOf(step.copy(plan = FolderBill.write(FolderBill.of(step)!!.copy(amount = "")))))
            val row = FolderFile(folderId = id, mailId = m.id, name = "${m.id}.jpg", mime = "image/jpeg", size = m.id); val file = dao.insertFile(row)
            jpeg(FolderFiles.file(ctx, row.copy(id = file)), "Verwendungszweck"); dao.setPaper(m.id, file)
        }
        fun secret() = text("A bill from Zahnarztpraxis") || text("Ihre Untersuchung") || says("Ihre Untersuchung") || says("A bill from Zahnarztpraxis") || says("The paper of")
        show { FolderPage(id) {} }
        waits("the bills") { check(!secret()) { "a row shows it before the lock is known" }; says("Radiologie Beispiel") }
        tap("Zahnarztpraxis"); waits("the question") { text("What is the total?") }; check(!secret()) { "the paper is seen without the lock" }
        keep("android-bills-papers-locked")
        open(); waits("the paper") { says("The paper of Zahnarztpraxis Beispiel") }
        keep("android-bills-papers-unlocked")
        away(6); check(!secret()) { "the paper is seen after the lock shut" }
        page.runOnIdle { prefs.update { it.copy(lockOn = false) } }; waits("the paper with the lock turned off") { says("The paper of Zahnarztpraxis Beispiel") }
    }
    private fun keep(shot: String) { if (shots) inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$shot.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    @Test fun thePdfOfYourBillsWithAMedicalBillAsksAndCloses() {
        bills(); waits("the bill") { says("Zahnarztpraxis Beispiel") }
        fun share() { page.onNodeWithContentDescription("More for this folder", substring = true).performClick(); tap("Share as PDF") }
        share(); asksFirst { text("Look at it") }
        open(); share(); waits("the sheet") { text("Look at it") }
        away(6); check(!text("Look at it")) { "what goes in the PDF is seen without the lock" }
    }

    // MARK: a reply that may have gone out

    /** The mail server of the test takes the mail and never says that it has it. It ends the connection when [ends]. */
    private fun mailAccount(ends: Boolean): String {
        // The factory is kept from an earlier test, until the name of its class changes.
        val was = javax.net.ssl.SSLContext.getDefault(); val key = "ssl.SocketFactory.provider"; val named = java.security.Security.getProperty(key).orEmpty(); val server = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        sockets += server; undo += { javax.net.ssl.SSLContext.setDefault(was); java.security.Security.setProperty(key, named) }
        javax.net.ssl.SSLContext.setDefault(PlainTls()); java.security.Security.setProperty(key, PlainFactory::class.java.name)
        kotlin.concurrent.thread(isDaemon = true) { while (!server.isClosed) runCatching {
            val s = server.accept(); sockets += s; val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); val w = s.getOutputStream()
            fun say(l: String) { w.write("$l\r\n".toByteArray()); w.flush() }
            say("220 mail.example"); var data = false
            while (true) {
                val l = r.readLine() ?: break
                if (data) { if (l == ".") { got.incrementAndGet(); if (ends) { s.close(); break } }; continue }
                when { l.startsWith("EHLO") -> say("250 AUTH PLAIN"); l.startsWith("AUTH") -> say("235 ok"); l == "DATA" -> { data = true; say("354 go on") }; else -> say("250 ok") }
            }
        } }
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        // This phone, written as no server at home is: those have a TLS factory of their own, see HomeMail.near, and it would not take PlainTls.
        val here = "::ffff:127.0.0.1"
        val core = MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = here, smtpHost = here, smtpPort = server.localPort, secret = "invented"), "", now)
        core.store.update { it.copy(read = true, send = true) }; undo += { MailHub.accounts(ctx).remove(core.id) }
        return core.id
    }
    private fun sendIt() { page.onNodeWithText("Send it").also { runCatching { it.performScrollTo() } }.performClick(); waits("the mail at the server") { got.get() == 1 } }
    private fun unsureReply(ends: Boolean) = runBlocking {
        val account = mailAccount(ends)
        val id = folder()
        val mail = dao.insertMail(FolderMail(folderId = id, account = account, box = "all", uid = 2, messageId = "", sender = "praxis@beispiel.example", senderName = "Praxis Beispiel", subject = "Ihr Termin", at = now - 86_400_000L,
            text = "Can you tell us whether you come on Monday?", place = FolderMail.IN, fits = "yes", readAt = now, byPerson = true))
        val option = ReplyOption("Come on Monday", "whether you come on Monday")
        val step = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = "answer", words = "Tell them about Monday", who = "person", due = LocalDate.now().plusDays(3).toString(), quote = "Can you tell us whether you come on Monday?",
            sourceId = mail, source = FolderEntry.MAIL, at = now - 86_400_000L, reply = true, options = FolderReply.encode(listOf(option))))).single()
        dao.setTold(id, FolderTold.write(FolderTold(off = true, replies = listOf(ReplyDraft(step, FolderReply.choiceKey(option, ""), mail, "praxis@beispiel.example", "Re: Ihr Termin", "Guten Tag, ich komme am Montag.")))))
        show { AppLockUi.UnderLock(true) { ReplySheet(id, step, {}) {} } }
        open(); tap("Come on Monday"); tap("Write"); waits("the draft") { text("ich komme am Montag") }
        sendIt()
    }
    private fun warned() {
        away(6); check(!text("ich komme am Montag")) { "the draft is seen without the lock" }
        open(); waits("the draft") { text("ich komme am Montag") }
        waits("the warning") { text("It may have gone out") }
        check(!text("Send it")) { "the mail is offered to be sent again" }
    }
    @Test fun aReplyThatEndedUnsureIsNotOfferedAgainAfterTheUnlock() { unsureReply(ends = true); waits("the fault") { text("It may have gone out") }; warned() }
    @Test fun aReplyThatWasOnItsWayWhenTheLockShutIsNotOfferedAgain() { unsureReply(ends = false); warned() }

    /** A health folder that waits for news, with the mail that asks for them ready. */
    private fun unsureFollowUp(ends: Boolean) = runBlocking {
        val account = mailAccount(ends); val id = folder(); val zone = java.time.ZoneId.systemDefault(); val today = LocalDate.now(zone); val at = today.minusDays(5).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val mail = dao.insertMail(FolderMail(folderId = id, account = account, box = "all", uid = 1, messageId = "", sender = "labor@beispiel.example", senderName = "Labor Beispiel", subject = "Ihre Probe", at = at,
            text = "Wir haben Ihre Probe erhalten.", place = FolderMail.IN, fits = "yes", readAt = at + 1_000, byPerson = true))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "deadline", words = "Result ready", value = today.minusDays(2).toString(), quote = "Wir haben Ihre Probe erhalten.", sourceId = mail, source = FolderEntry.MAIL, at = at)))
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone); val r = FolderRemind(state, FolderTold(), now, java.time.ZonedDateTime.now(zone)); val quiet = checkNotNull(r.open(Nudge.Kind.Silence)) { "no reminder" }
        val facts = FolderFollow.facts(state, HealthWords.TITLE, r.quiet(), r.late).hashCode()
        dao.setTold(id, FolderTold.write(FolderTold(draft = FolderDraft(quiet.about, facts, mail, "labor@beispiel.example", "Re: Ihre Probe", "Guten Tag, ich komme am Montag."))))
        // The draft is ready. With the dead server of the other tests the sheet would first wait for its list of models.
        prefs.update { it.copy(servers = emptyList()) }
        open(); show { FolderPage(id, FolderSpot.READ) {} }
        waits("the draft") { text("ich komme am Montag") }; sendIt()
    }
    @Test fun aQuestionForNewsThatEndedUnsureIsNotOfferedAgainAfterTheUnlock() { unsureFollowUp(ends = true); waits("the fault") { text("It may have gone out") }; warned() }
    @Test fun aQuestionForNewsThatWasOnItsWayWhenTheLockShutIsNotOfferedAgain() { unsureFollowUp(ends = false); warned() }
    /** The mail that cancels a subscription is outside the lock, and Android may end the app while it is open. */
    private fun unsureCancel(ends: Boolean) {
        val id = BillBuild.yoursFolder(ctx, "light", subs = true); mailAccount(ends)
        val step = runBlocking { dao.entriesOnce(id).first { FolderBill.of(it)?.payee == "Kraftraum Studio" }.id }
        val again = StateRestorationTester(page); again.setContent { screen { CancelSubSheet(id, step, {}) {} } }
        waits("the draft") { text("cancel my subscription") }; sendIt()
        if (ends) waits("the fault") { text("It may have gone out") }
        again.emulateSavedInstanceStateRestore()
        waits("the warning") { text("It may have gone out") }; check(!text("Send it")) { "the mail is offered to be sent again" }
    }
    @Test fun aCancellationThatEndedUnsureIsNotOfferedAgain() = unsureCancel(ends = true)
    @Test fun aCancellationThatWasOnItsWayIsNotOfferedAgain() = unsureCancel(ends = false)

    // MARK: a letter in a chat on the health folder

    private var gone: () -> Unit = {}
    private val restore by lazy { StateRestorationTester(page) }
    private fun letterChat(more: Int = 0, also: List<LetterItem> = emptyList()) {
        val id = folder()
        runBlocking {
            db.dao().upsert(Conversation(chat, "Letter", now, now)); FolderChats.mark(ctx, chat, FolderTool.card(dao.one(id)!!))
            val dir = ctx.filesDir; val f = File(dir, "under_lock_0.jpg"); jpeg(f, "Befund")
            val answer = LetterItem(LetterItem.DO, "Send the form back", value = "${LocalDate.now().plusDays(26)}", quote = "Bitte antworten Sie.", label = "answer")
            db.dao().insert(LetterNote(Letter("Praxis Beispiel", says = "It asks for the form.", items = listOf(answer) + also), files = listOf(f.name)).copy(folder = id, kept = true).row(chat, now, File(dir, "x").path))
            repeat(more) { i -> db.dao().insert(Message(conversationId = chat, role = if (i % 2 == 0) "user" else "assistant", content = "Line ${i + 1} of the talk.\n\nAnd a second paragraph of it.", createdAt = now + 1 + i)) }
        }
        lateinit var a: AppVm; lateinit var c: ChatVm
        page.runOnIdle { a = AppVm(app).withPage(); c = ChatVm(app, SavedStateHandle()).withPage(); c.open(chat) }
        restore.setContent { screen { ChatScreen(c, a, onLibrary = {}, onTalk = {}); DisposableEffect(Unit) { onDispose { gone() } } } }
        waits("the locked chat") { text(HealthWords.lockedChat(HealthWords.TITLE)) }
        open()
    }
    /** The app was left with the letter open, and Android makes the screen again [minutes] later, as for a turn or the dark look. */
    private fun again(minutes: Int) {
        // Android keeps the state first, and the minutes pass after it.
        gone = { AppLock.background(ctx); val c = AppLock.clock; AppLock.clock = { c() + minutes * 60_000L }; gone = {} }
        restore.emulateSavedInstanceStateRestore(); page.waitForIdle()
    }
    private val show = "Show the letter"
    @Test fun aLetterDoesNotOpenByItselfAfterTheNextUnlock() {
        letterChat(); tap(show); waits("the letter") { says("The letter") }
        again(6); waits("the locked chat") { text(HealthWords.lockedChat(HealthWords.TITLE)) }
        check(!says("The letter")) { "the letter is open without the lock" }
        open(); waits(show) { text(show) }
        check(!opensByItself()) { "the letter opened by itself after the unlock" }
    }
    @Test fun aLetterOutsideTheListDoesNotOpenByItselfAfterTheNextUnlock() {
        letterChat(more = 24); waits("the talk") { text("of the talk") }
        toCard(); tap(show); waits("the letter") { says("The letter") }
        again(6); open(); waits("the chat") { text("of the talk") }
        check(!opensByItself()) { "the letter opened by itself after the unlock" }
        toCard(); check(!opensByItself()) { "the letter opened by itself when its card came into view" }
    }
    private fun toCard() { waits(show) { if (!text(show)) page.onNode(hasScrollToNodeAction()).performTouchInput { swipeDown() }; text(show) } }
    @Test fun aLetterComesBackWithTheScreenWithinTheFiveMinutes() {
        letterChat(); tap(show); waits("the letter") { says("The letter") }
        again(4); waits("the letter again") { says("The letter") }
    }

    @Test fun theAmountTypedOnALetterInAHealthChatIsThereAfterTheUnlock() {
        val money = LetterItem(LetterItem.MONEY, "The sum", quote = "Bitte zahlen Sie.", label = "asked", doubt = LetterItem.MISSING)
        letterChat(also = listOf(money)); tap("Type the amount")
        waits("the field") { page.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("84.3")
        away(6); check(!text("84.3")) { "the amount is seen without the lock" }
        check(text(HealthWords.lockedChat(HealthWords.TITLE))) { "the chat does not ask for the lock" }
        open(); waits("the typed amount") { text("84.3") }
    }
    @Test fun theNewNameOfAHealthFolderFromLibraryIsHiddenAndKept() {
        folder(); show { FolderShelf() }; open()
        waits("the row") { says("More for") }
        page.onAllNodesWithContentDescription("More for", substring = true).onLast().performClick(); tap("Rename")
        waits("the sheet") { text("Rename folder") }
        page.onNodeWithContentDescription("Folder name").performTextReplacement("Praxis und Rezepte")
        away(6); check(!text("Rename folder") && !text("Praxis und Rezepte")) { "the sheet is seen without the lock" }
        open(); waits("the typed name") { text("Praxis und Rezepte") }
    }

    // MARK: what stays as it is

    @Test fun aPaperOfAnOrdinaryFolderStaysOpen() {
        val id = withPaper(kind = ""); show { FolderPage(id) {} }
        tap("Arztbrief"); waits("the paper") { says("Close") }
        away(6); check(says("Close")) { "the paper of an ordinary folder closed" }
        check(!prompt()) { "an ordinary folder asks for the lock" }
    }
}

/** Hands the plain connection on as if it were a secured one, for a mail server that runs in the test. */
private class PlainTls : javax.net.ssl.SSLContext(object : javax.net.ssl.SSLContextSpi() {
    override fun engineInit(k: Array<javax.net.ssl.KeyManager>?, t: Array<javax.net.ssl.TrustManager>?, r: java.security.SecureRandom?) {}
    override fun engineGetSocketFactory() = PlainFactory()
    override fun engineGetServerSocketFactory() = throw UnsupportedOperationException()
    override fun engineCreateSSLEngine() = throw UnsupportedOperationException()
    override fun engineCreateSSLEngine(h: String?, p: Int) = throw UnsupportedOperationException()
    override fun engineGetServerSessionContext() = null
    override fun engineGetClientSessionContext() = null
}, object : java.security.Provider("Test", 1.0, "") {}, "TLS")
internal class PlainFactory : javax.net.ssl.SSLSocketFactory() {
    override fun getDefaultCipherSuites() = emptyArray<String>()
    override fun getSupportedCipherSuites() = emptyArray<String>()
    override fun createSocket(s: java.net.Socket, h: String?, p: Int, close: Boolean): java.net.Socket = PlainSocket(s)
    override fun createSocket(h: String?, p: Int) = throw UnsupportedOperationException()
    override fun createSocket(h: String?, p: Int, l: java.net.InetAddress?, lp: Int) = throw UnsupportedOperationException()
    override fun createSocket(h: java.net.InetAddress?, p: Int) = throw UnsupportedOperationException()
    override fun createSocket(h: java.net.InetAddress?, p: Int, l: java.net.InetAddress?, lp: Int) = throw UnsupportedOperationException()
}
private class PlainSocket(private val s: java.net.Socket) : javax.net.ssl.SSLSocket() {
    override fun getInputStream(): java.io.InputStream = s.getInputStream()
    override fun getOutputStream(): java.io.OutputStream = s.getOutputStream()
    override fun close() = s.close()
    override fun setSoTimeout(ms: Int) { s.soTimeout = ms }
    override fun getSSLParameters() = javax.net.ssl.SSLParameters()
    override fun setSSLParameters(p: javax.net.ssl.SSLParameters?) {}
    override fun startHandshake() {}
    override fun getSupportedCipherSuites() = emptyArray<String>()
    override fun getEnabledCipherSuites() = emptyArray<String>()
    override fun setEnabledCipherSuites(l: Array<String>?) {}
    override fun getSupportedProtocols() = emptyArray<String>()
    override fun getEnabledProtocols() = emptyArray<String>()
    override fun setEnabledProtocols(l: Array<String>?) {}
    override fun getSession() = null
    override fun addHandshakeCompletedListener(l: javax.net.ssl.HandshakeCompletedListener?) {}
    override fun removeHandshakeCompletedListener(l: javax.net.ssl.HandshakeCompletedListener?) {}
    override fun setUseClientMode(m: Boolean) {}
    override fun getUseClientMode() = true
    override fun setNeedClientAuth(m: Boolean) {}
    override fun getNeedClientAuth() = false
    override fun setWantClientAuth(m: Boolean) {}
    override fun getWantClientAuth() = false
    override fun setEnableSessionCreation(m: Boolean) {}
    override fun getEnableSessionCreation() = true
}
