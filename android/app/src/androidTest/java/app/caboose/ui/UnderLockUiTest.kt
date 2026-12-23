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
        val id = withPaper(); show { FolderPage(id) {} }; open()
        tap("Arztbrief"); waits("the paper") { says("Close") }
        if (shots) inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-paper-open.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        away(6, "android-paper-back-after-six")
        check(!says("Close")) { "the paper is open without the lock" }
        check(text(HealthWords.LOCKED_TITLE)) { "the page does not ask for the lock" }
    }
    @Test fun aPaperOfAHealthFolderStaysWithinTheFiveMinutes() {
        val id = withPaper(); show { FolderPage(id) {} }; open()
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
        waits("the bill") { says("Zahnarztpraxis Beispiel") }
        page.onAllNodes(does("open the bill") and hasContentDescription("Zahnarztpraxis Beispiel", substring = true)).onFirst().performScrollTo().performClick()
        waits("the case") { says("Back to Your bills") }
    }
    private fun medicalPaper() { medicalCase(); act("open its paper"); waits("the paper") { says("Back to the folder") } }
    @Test fun thePaperOfAMedicalBillIsGoneWhenTheLockShut() {
        medicalPaper(); away(6, "android-bill-back-after-six")
        check(!says("Back to the folder")) { "the paper of the bill is open without the lock" }
        check(text("Zahnarztpraxis Beispiel")) { "Your bills is not there" }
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

    // MARK: a letter in a chat on the health folder

    private var gone: () -> Unit = {}
    private val restore by lazy { StateRestorationTester(page) }
    private fun letterChat(more: Int = 0) {
        val id = folder()
        runBlocking {
            db.dao().upsert(Conversation(chat, "Letter", now, now)); FolderChats.mark(ctx, chat, FolderTool.card(dao.one(id)!!))
            val dir = ctx.filesDir; val f = File(dir, "under_lock_0.jpg"); jpeg(f, "Befund")
            val answer = LetterItem(LetterItem.DO, "Send the form back", value = "${LocalDate.now().plusDays(26)}", quote = "Bitte antworten Sie.", label = "answer")
            db.dao().insert(LetterNote(Letter("Praxis Beispiel", says = "It asks for the form.", items = listOf(answer)), files = listOf(f.name)).copy(folder = id, kept = true).row(chat, now, File(dir, "x").path))
            repeat(more) { i -> db.dao().insert(Message(conversationId = chat, role = if (i % 2 == 0) "user" else "assistant", content = "Line ${i + 1} of the talk.\n\nAnd a second paragraph of it.", createdAt = now + 1 + i)) }
        }
        lateinit var a: AppVm; lateinit var c: ChatVm
        page.runOnIdle { a = AppVm(app); c = ChatVm(app, SavedStateHandle()); c.open(chat) }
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

    // MARK: what stays as it is

    @Test fun aPaperOfAnOrdinaryFolderStaysOpen() {
        val id = withPaper(kind = ""); show { FolderPage(id) {} }
        tap("Arztbrief"); waits("the paper") { says("Close") }
        away(6); check(says("Close")) { "the paper of an ordinary folder closed" }
        check(!prompt()) { "an ordinary folder asks for the lock" }
    }
}
