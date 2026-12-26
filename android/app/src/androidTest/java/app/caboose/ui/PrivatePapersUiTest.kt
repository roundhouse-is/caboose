package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.Bill
import app.caboose.bills.BillBuild
import app.caboose.bills.BillNote
import app.caboose.bills.Mark
import app.caboose.bills.Marks
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.folders.*
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import app.caboose.scan.Spot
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
 * A paper that the person made private, on every page that shows one: closed it has its name, a lock and one word, and opening asks for the
 * screen lock of the phone. The screens are the real ones, on a phone with a screen lock. Every name is invented.
 */
class PrivatePapersUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val clock = AppLock.clock
    private val chat = "private-ui"
    private val now = System.currentTimeMillis()
    private val contract = "Work contract, Nordlicht Werke"
    private val inner = "Probezeit"
    private val media get() = File(ctx.filesDir, "media").apply { mkdirs() }
    private val made = ArrayList<File>()
    private var folder = 0L
    private var undo = false
    private lateinit var chats: ChatVm
    private lateinit var vm: AppVm

    @Before fun seed(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        shell("locksettings set-pin 1379")
        if (shots) listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { shell("settings put global $it 0") }
        wipe(); FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "light", lockOn = true) }
        AppLock.forgetOpen()
        assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx))
        folder = dao.insert(Folder(name = "New job", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        paper(contract, 3) { f -> pdf(f, contract, 2) }; paper("Welcome letter, Nordlicht Werke", 6) { f -> pdf(f, "Welcome letter", 1) }
        db.dao().upsert(Conversation(chat, "New job", now, now))
        val photo = File(media, "up_private.jpg"); jpeg(photo, "Work contract")
        db.dao().insert(Message(conversationId = chat, role = "user", kind = "image", content = "", mediaPath = photo.path, createdAt = now))
        val says = DocText.ofPages(listOf("Work contract\n$inner sechs Monate")); val words = File(media, "doc-private0000.txt"); words.writeText(says.encode()); made += words
        // As it is really sent, with the words of the file in it.
        db.dao().insert(Message(conversationId = chat, role = "user", content = "What is the notice period?" + DocMessage.compose(listOf(Triple("Contract.pdf", words.name, says)), 131_072), createdAt = now + 1))
        db.dao().insert(Message(conversationId = chat, role = "assistant", content = "It is four weeks to the end of a month.", createdAt = now + 2))
    }
    /** A page is drawn again for every small change. The text of its papers is not gone through again before a paper or a word changes. */
    @Test fun aPageDrawnAgainAsksNothingAgain() {
        val mails = runBlocking { dao.mailsOnce(folder) }; val files = runBlocking { dao.allFiles() }; val p = mails.first { it.subject == contract }; val other = mails.first { it.id != p.id }
        fun say(m: FolderMail, on: Boolean) = runBlocking { PrivatePapers.say(ctx, listOf(PrivatePapers.key(ctx, m, files)!!), on) }
        say(p, true); var state by mutableStateOf(FolderState(mails, emptyList())); var draw by mutableStateOf(0); val got = ArrayList<Map<Long, Boolean>>()
        page.setContent { draw; got += said(state, files) }; page.waitForIdle()
        val first = got.last(); check(first == mapOf(p.id to true)); val drawn = got.size
        draw++; page.waitForIdle(); check(got.size > drawn && got.last() === first) { "asked again though nothing changed" }
        say(other, true); page.waitForIdle(); check(got.last() == mapOf(p.id to true, other.id to true)) { "a word" }
        state = FolderState(listOf(other), emptyList()); page.waitForIdle(); check(got.last() == mapOf(other.id to true)) { "a paper" }
    }
    @After fun clean(): Unit = runBlocking<Unit> {
        AppLock.clock = clock; refuse(); if (shots) shell("settings put system font_scale 1.0"); shell("locksettings clear --old 1379"); AppLock.forgetOpen(); wipe(); made.forEach { it.delete() }
    }
    private suspend fun wipe() { db.dao().clearMessages(); db.dao().clearConversations(); dao.clear(); PrivatePapers.replace(ctx, emptyList()) }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }
    private fun text(t: String) = page.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun says(d: String) = page.onAllNodesWithContentDescription(d, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waits(what: String, there: () -> Boolean) = page.waitUntil(what, 10_000) { there() }
    private fun prompt() = shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "BiometricPrompt" in it }
    /** Sends the prompt away as the person would. Not by Back: one that comes before the prompt takes the input closes the page under it. */
    private fun refuse() = waits("the prompt to go") {
        val there = shell("dumpsys window windows").contains("BiometricPrompt")
        if (there) shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
        !there
    }
    /** What was tapped asked for the lock, and nothing is open after the person went back. */
    private fun asksFirst(open: () -> Boolean) { waits("the lock of the phone, or the pages") { prompt() || open() }; check(!open()) { "it opened without the lock" }; refuse(); check(!open()) { "it opened though nobody unlocked" } }
    private fun does(label: String) = SemanticsMatcher("does: $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }
    private fun tap(m: SemanticsMatcher) { waits("${m.description}") { page.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }; page.onAllNodes(m).onFirst().also { runCatching { it.scrollOverTheBox(page) } }.performClick(); page.waitForIdle() }
    private fun tap(t: String) = tap(hasText(t, substring = true))
    private fun more(of: String) = tap(hasContentDescription(of, substring = true) and hasClickAction())

    private fun jpeg(f: File, title: String) {
        val b = Bitmap.createBitmap(1_000, 750, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f; color = Color.BLACK }
        c.drawColor(Color.WHITE); listOf("Nordlicht Werke", title, "Beispielstadt").forEachIndexed { i, l -> c.drawText(l, 80f, 160f + i * 80f, p) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; made += f
    }
    private fun pdf(f: File, title: String, pages: Int) {
        val d = PdfDocument(); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f }
        repeat(pages) { n -> val s = d.startPage(PdfDocument.PageInfo.Builder(595, 842, n + 1).create()); s.canvas.drawText("Nordlicht Werke", 60f, 80f, p); s.canvas.drawText(title, 60f, 120f, p); d.finishPage(s) }
        f.outputStream().use { d.writeTo(it) }; d.close(); made += f
    }
    private suspend fun paper(name: String, day: Long, make: (File) -> Unit) {
        val temp = File(ctx.cacheDir, "private-ui.pdf"); make(temp)
        val id = dao.insertMail(FolderPapers.added(folder, FolderMail.DOC, name, now - day * 86_400_000L, "$name\n$inner sechs Monate").copy(readAt = now, filesAt = now))
        val row = FolderFile(folderId = folder, mailId = id, name = "$name.pdf", mime = FolderFile.PDF, size = temp.length()); val file = dao.insertFile(row)
        FolderFiles.file(ctx, row.copy(id = file)).let { it.parentFile!!.mkdirs(); temp.copyTo(it, overwrite = true); made += it }; dao.setPaper(id, file)
        if (name == contract) dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "deadline", words = "Trial period ends", value = "2027-06-30", quote = "$inner sechs Monate", source = FolderEntry.MAIL, sourceId = id, at = now)))
    }
    private fun key(name: String) = runBlocking { val m = dao.mailsOnce(folder).first { it.subject == name }; PrivatePapers.key(ctx, m, dao.allFiles())!! }
    private fun private(vararg k: PrivatePapers.Key) { runBlocking { PrivatePapers.say(ctx, k.toList(), true) }; page.waitForIdle() }
    private val photoKey get() = PrivatePapers.key(File(media, "up_private.jpg"))
    private val fileKey get() = PrivatePapers.key(File(media, "doc-private0000.txt"))

    private var place by mutableStateOf<String?>(null)
    private var spot = ""
    private var theme by mutableStateOf("light")
    private fun show(at: String) {
        place = at; page.runOnIdle { vm = AppVm(app).withPage(); chats = ChatVm(app, SavedStateHandle()).withPage(); chats.open(chat) }
        page.setContent { CabooseTheme(theme) { key(place) { Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { Place() } } } }
    }
    @Composable private fun Place() = when (place) {
        "folder" -> FolderPage(folder) {}
        "bill" -> FolderPage(folder, spot) {}
        "chat" -> ChatScreen(chats, vm, onLibrary = {}, onTalk = {})
        "files" -> FilesPage(chats, {}, {}, {})
        "search" -> ChatsScreen(chats, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}, onOpenMemory = {}, onOpenFiles = {})
        "details" -> ThreadWithPanel(Win(400, 800, 1f), chats, remember { PanelState(sheet = true, tab = PanelLogic.FILES) }) {}
        else -> {}
    }
    private fun go(to: String) { page.runOnIdle { place = to }; page.waitForIdle() }
    private fun unlock() { page.runOnIdle { AppLock.unlock(ctx) }; page.waitForIdle() }
    private fun shut() { page.runOnIdle { AppLock.forgetOpen() }; page.waitForIdle() }
    private fun away(minutes: Int) {
        val before = AppLock.clock
        page.activityRule.scenario.moveToState(Lifecycle.State.STARTED); page.waitForIdle(); page.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        AppLock.clock = { before() + minutes * 60_000L }
        page.activityRule.scenario.moveToState(Lifecycle.State.RESUMED); page.waitForIdle()
    }
    private val lockedName get() = "$contract. Private, locked. Opens with your screen lock."

    // MARK: a folder

    @Test fun aPaperIsMadePrivateInAFolderAndAsksUntilItIsTakenBack() {
        show("folder"); waits("the paper") { text(contract) }
        more("More for the paper $contract"); tap(PrivateWords.MAKE)
        waits("the line with Undo") { text(PrivateWords.DONE) }; check(!prompt()) { "making it private asks for the lock" }
        waits("the locked row") { says(lockedName) }
        check(text("Trial period ends")) { "its date is gone" }
        // The prompt itself is black in every picture, so what it says is read from its window.
        tap(hasContentDescription(lockedName)); waits("the words of the prompt") { listOf("Unlock private papers", "Stays open for 5 minutes after you leave").all { w -> inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(w)?.isNotEmpty() == true } }
        asksFirst { says("Close") }
        more("More for the paper $contract"); tap("What it says"); asksFirst { text(inner) }
        // With the lock open it opens at once, says what it is, and closes for good after five minutes.
        unlock(); tap(does("open this paper") and hasText(contract, substring = true)); waits("the paper") { says("Close") }
        waits("its line") { text("Private, PDF, 2 pages") }
        away(4); check(says("Close")) { "it closed too early" }
        away(6); check(!says("Close")) { "it is open without the lock" }
        more("More for the paper $contract"); tap(PrivateWords.BACK); asksFirst { text(PrivateWords.UNDONE) }
        waits("still locked") { says(lockedName) }
        unlock(); more("More for the paper $contract"); tap(PrivateWords.BACK); waits("the line") { text(PrivateWords.UNDONE) }
        shut(); check(!says(lockedName)) { "it is still private" }
    }
    @Test fun undoOfMakingItPrivateAsksForNothing() {
        show("folder"); waits("the paper") { text(contract) }
        more("More for the paper $contract"); tap(PrivateWords.MAKE); tap("Undo")
        waits("the open row") { !says(lockedName) }; check(!prompt()) { "Undo asks for the lock" }
    }
    @Test fun aSwipeGoesPastAPrivatePaperAndTheFolderAsAPdfAsks() {
        show("folder"); private(key(contract))
        tap(does("open this paper") and hasText("Welcome letter", substring = true)); waits("the open paper") { says("Close") }
        check(!text("of 2") && !says("of 2")) { "a swipe goes on to the private one" }; more("Close")
        more("More for this folder"); tap("Share as PDF"); asksFirst { text("Look at it") }
    }
    @Test fun theLockIsTurnedOnFirst() {
        prefs.update { it.copy(lockOn = false) }; show("folder"); waits("the paper") { text(contract) }
        more("More for the paper $contract"); tap(PrivateWords.MAKE); waits("the sheet") { text(PrivateWords.OFF) }
        tap(PrivateWords.NOT_NOW); check(!runBlocking { PrivatePapers.all(ctx) }.any { it.word == true }) { "it is marked without a lock" }
        more("More for the paper $contract"); tap(PrivateWords.MAKE); tap(PrivateWords.TURN_ON)
        waits("the locked row") { says(lockedName) }; check(prefs.value.lockOn) { "the lock is still off" }
    }

    /** After the app was ended the files can be read before the mails that say what they belong to. Every frame is looked at. */
    @Test fun anOpenPaperIsNotDrawnBeforeItIsKnownToBePrivate() {
        var there by mutableStateOf(true)
        // The page goes and comes back with what it saved, and has to read everything again.
        page.setContent { val saved = rememberSaveableStateHolder(); CabooseTheme("light") { Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { if (there) saved.SaveableStateProvider("folder") { FolderPage(folder) {} } } } }
        waits("the paper") { text(contract) }; more("More for the paper $contract"); tap("What it says"); waits("its words") { text(inner) }
        more("Open PDF $contract"); waits("the file") { text("Larger") }
        // Many long mails, so that their reading takes longer than that of the files.
        runBlocking { val long = "x".repeat(60_000); repeat(400) { n -> dao.insertMail(FolderMail(folderId = folder, account = "", box = "", uid = 0, sender = "", subject = "Mail $n", at = 1, text = long, place = FolderMail.OUT, messageId = "<$n@x.example>")) } }
        fun leave() { page.runOnIdle { there = false }; waits("the page to go") { !text("Larger") && !text(contract) } }
        leave(); page.runOnIdle { there = true }; waits("the file again") { text("Larger") }; leave(); private(key(contract)); shut()
        page.mainClock.autoAdvance = false; var seen = false
        page.runOnUiThread { there = true }
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end && !seen && !says(lockedName)) { page.mainClock.advanceTimeByFrame(); seen = text("Larger") || text(inner) }
        page.mainClock.autoAdvance = true
        check(!seen) { "the paper is drawn before its mark is known" }; waits("the locked row") { says(lockedName) }
    }

    // MARK: Your bills

    @Test fun theCutOutsOfABillGoWithTheLock() {
        jpeg(File(media, "private_lines.jpg"), "Musterstrom")
        val bill = Bill(payee = "Musterstrom", amount = "84.30", currency = "EUR", marks = Marks(payee = Mark.compare))
        runBlocking { db.dao().insert(BillNote(bill, cuts = mapOf("payee" to Spot(0f, 0f, 1f, .5f)), strips = "private_lines.jpg").row(chat, now + 3, File(media, "up_private.jpg").path)) }
        val cut = "The same line on your bill"
        show("chat"); waits("the cut-out") { says(cut) }; private(photoKey); waits("it to go") { !says(cut) }; check(text("Musterstrom")) { "the fact is gone" }
        unlock(); waits("the cut-out") { says(cut) }; away(6); waits("it to go") { !says(cut) }
    }

    /** The card of version 0.19.0 does not say that its bill is a medical one. Your bills does, and one that it does not have shows as before. */
    @Test fun anOldCardOfAMedicalBillShowsNoPieceOfItWithoutTheLock() {
        val cut = "The same line on your bill"
        oldCard("Musterstrom"); show("chat"); waits("the cut-out") { says(cut) }; check(!text(HIDDEN)) { "it hides what is not medical" }
        runBlocking { db.dao().clearMessages() }; oldCard("Zahnarztpraxis Beispiel")
        waits("the locked pieces") { text(HIDDEN) }; check(!says(cut)) { "a piece of the bill is seen" }; check(text("Zahnarztpraxis Beispiel")) { "the fact is gone" }
        tap(hasText(HIDDEN, substring = true) and hasClickAction()); asksFirst { says(cut) }
        unlock(); waits("the cut-out") { says(cut) }; check(!text(HIDDEN)) { "the row stays" }; away(6); waits("it to go") { !says(cut) && text(HIDDEN) }
    }
    private val dentist = "Zahnarztpraxis Beispiel"
    private fun yourBills() = runBlocking { dao.allOnce().first { it.kind == Folder.BILLS }.id }
    private fun locked() { if (place == null) show("chat"); waits("the locked pieces") { text(HIDDEN) }; check(!says("The same line on your bill")) { "a piece of the bill is seen" } }
    @Test fun anOldCardAsksWhileYourBillsIsClosed() {
        BillBuild.yoursFolder(ctx, theme, medical = true); runBlocking { dao.setState(yourBills(), Folder.CLOSED) }
        oldCard(dentist, ""","way":"saved","took":false"""); locked()
        tap("Send the original bill"); asksFirst { shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "hooser" in it } }
    }
    /** Its number of the folder is that of one that was deleted, or of the phone before a restore. */
    @Test fun anOldCardAsksAfterYourBillsWasStartedAgain() { oldCard(dentist, ""","keptIn":99999,"keptPaper":7"""); locked() }
    @Test fun aCardFromThePageOfABillAsksWhenThatBillMovesToMedical() {
        val bills = BillBuild.yoursFolder(ctx, theme, medical = true); val step = runBlocking { dao.entriesOnce(bills).first { FolderBill.of(it)?.payee == dentist } }
        fun section(s: String) = runBlocking { dao.updateEntries(listOf(step.copy(plan = FolderBill.write(FolderBill.of(step)!!.copy(section = s))))) }
        section("one_off"); oldCard(dentist, ""","keptIn":$bills,"keptPaper":${step.sourceId},"keepDone":true,"medical":false"""); show("chat"); waits("the cut-out") { says("The same line on your bill") }
        section("medical"); locked()
    }
    /** The bill that a card notes holds the payment also in a closed Your bills. One that it only finds does so in an open one. The lock stays. */
    @Test fun aCardWaitsForTheQuestionAboutItsBill() {
        val bills = BillBuild.yoursFolder(ctx, theme, medical = true); val step = runBlocking { dao.entriesOnce(bills).first { FolderBill.of(it)?.payee == dentist } }
        val paper = runBlocking {
            val id = dao.insertMail(FolderPapers.added(bills, FolderMail.BILL, "Bill", now, "Bill").copy(readAt = now))
            val asked = FolderBill.of(step)!!.copy(account = "FR1420041010050500013M02606", number = "Z-1180", join = BillJoin.ASK, ask = step.id, rule = 1)
            dao.updateEntries(listOf(step.copy(plan = FolderBill.write(FolderBill.of(step)!!.copy(number = "Z-1179", reference = "Z-1179")))))
            dao.insertEntries(listOf(step.copy(id = 0, sourceId = id, plan = FolderBill.write(asked)))); id
        }
        val account = "\"FR1420041010050500013M02606\""; val holds = { text(BillsPage.WAITS) && text("Look at it") }; val pays = { !text(BillsPage.WAITS) && !text("Look at it") && text("Compare the amber lines") }
        // The first card only finds its bill, the second one notes it.
        oldCard(dentist, account = account); show("chat"); waits("the question", holds); locked()
        runBlocking { dao.setState(bills, Folder.CLOSED) }; waits("the way to pay", pays); locked()
        runBlocking { db.dao().clearMessages() }; oldCard(dentist, ""","keptIn":$bills,"keptPaper":$paper,"medical":true""", account); waits("the question of a closed one", holds); locked()
    }
    private fun oldCard(payee: String, more: String = "", account: String = "null") {
        if (runBlocking { dao.allOnce() }.none { it.kind == Folder.BILLS }) BillBuild.yoursFolder(ctx, theme, medical = true)
        jpeg(File(media, "private_lines.jpg"), payee)
        val note = """{"bill":{"payee":"$payee","amount":"64.20","currency":"EUR","reference":"Z-1180","account":$account,"marks":{"payee":"compare"}},"cuts":{"payee":{"left":0.0,"top":0.0,"right":1.0,"bottom":0.5}},"strips":"private_lines.jpg","keepAsked":true$more}"""
        runBlocking { db.dao().insert(Message(conversationId = chat, role = "system", kind = BillNote.KIND, content = note, mediaPath = File(media, "up_private.jpg").path, createdAt = now + 3)) }
    }

    /** Opens the page of the bill of [name] in the folder [bills]. */
    private fun bill(bills: Long, name: String) {
        folder = bills; spot = "bill:" + runBlocking { dao.entriesOnce(bills).first { FolderBill.of(it)?.payee == name }.id }
        if (place == null) show("bill") else { go(""); go("bill") }
    }
    private val unlockPapers = hasText("Unlock to open the papers", substring = true) and hasClickAction()
    private val isOpen = { says("Back to the folder") }

    @Test fun aMedicalPaperTakenBackOpensFreelyInYourBills() {
        bill(BillBuild.yoursFolder(ctx, "light", medical = true), "Zahnarztpraxis Beispiel")
        waits("the locked papers") { text("Unlock to open the papers") }; check(text("64.20")) { "its sum is gone" }
        tap(unlockPapers); asksFirst { !text("Unlock to open the papers") }
        more("More for this bill"); tap(PrivateWords.BACK); asksFirst { text(PrivateWords.UNDONE) }
        unlock(); more("More for this bill"); tap(PrivateWords.BACK); waits("the line") { text(PrivateWords.UNDONE) }
        shut(); tap(does("open its paper")); waits("the paper", isOpen); check(!prompt()) { "it asks still" }
    }
    /** A private paper of a bill that is not medical: its sum stays, no sentence out of it, and the paper asks. */
    @Test fun aPrivatePaperOfAnyBillAsksOnThePageOfTheBill() {
        bill(BillBuild.yoursFolder(ctx, "light", medical = true), "Stromwerk Beispiel")
        waits("the open paper") { page.onAllNodes(does("open its paper")).fetchSemanticsNodes().isNotEmpty() }
        more("More for this bill"); tap(PrivateWords.MAKE); waits("the line with Undo") { text(PrivateWords.DONE) }; check(!prompt()) { "making it private asks for the lock" }
        waits("the locked papers") { text("Unlock to open the papers") }; check(text("84.00")) { "its sum is gone" }
        tap(unlockPapers); asksFirst { !text("Unlock to open the papers") }
        unlock(); tap(does("open its paper")); waits("the paper", isOpen); away(6); waits("the paper to go") { !isOpen() }; waits("the locked papers") { text("Unlock to open the papers") }
    }
    /** The page that asks for a sum shows the paper beside the question. A private one is not seen there. */
    @Test fun aPrivatePaperIsNotSeenWhereItsSumIsAskedFor() {
        val bills = runBlocking { BillsPageSeed(ctx).folder(BillsPageSeed.Mode.PAGE) }
        bill(bills, "Fern Street Garage"); waits("the question") { text("What is the total?") }; check(!text(HIDDEN)) { "it hides what is not private" }
        hide(bills, "Fern Street Garage"); waits("the locked picture") { text(HIDDEN) }; check(text("What is the total?")) { "the question is gone" }
        tap(hasText(HIDDEN, substring = true) and hasClickAction()); asksFirst { !text(HIDDEN) }
        unlock(); waits("the picture") { !text(HIDDEN) }
    }
    private fun hide(bills: Long, name: String) = runBlocking<Unit> {
        val files = dao.allFiles(); PrivatePapers.say(ctx, dao.mailsOnce(bills).filter { it.isPaper && name in it.text }.mapNotNull { PrivatePapers.key(ctx, it, files) }, true)
    }

    // MARK: a chat

    @Test fun aPhotoAndAFileOfAChatAskAndOneUnlockOpensAll() {
        show("chat"); waits("the photo") { says("Attached photo") }
        tap(hasContentDescription("Attached photo") and hasClickAction()); more("More for this photo"); tap(PrivateWords.MAKE)
        waits("the covered photo") { says("Attached photo. Private, locked.") }; check(!says("More for this photo")) { "the photo stays open" }
        private(fileKey, key(contract)); waits("the covered file") { says("Contract.pdf. Private, locked.") }
        check(text("four weeks to the end")) { "the answer is covered" }
        tap(hasContentDescription("Attached photo. Private, locked.", substring = true)); asksFirst { text("Share") }
        tap(hasContentDescription("Contract.pdf. Private, locked.", substring = true)); asksFirst { text(inner) }
        unlock(); tap(hasText("Contract.pdf", substring = true) and hasClickAction()); waits("its words") { text(inner) }
        away(6); check(!text(inner)) { "the words are read without the lock" }; check(says("Attached photo. Private, locked.")) { "the photo is seen without the lock" }
        unlock(); go("folder"); tap(does("open this paper") and hasText(contract, substring = true)); waits("the paper of the folder") { says("Close") }; check(!prompt()) { "one unlock was not enough" }
    }
    @Test fun theLetterOfACardAsks() {
        runBlocking { db.dao().insert(letter()) }; private(photoKey); show("chat"); waits("the card") { text("It asks for the form.") }
        tap("Show the letter"); asksFirst { says("The letter") }
        unlock(); tap("Show the letter"); waits("the letter") { says("Close") }; away(6); check(!says("More for the letter")) { "the letter is open without the lock" }
    }
    private fun letter() = LetterNote(Letter("Nordlicht Werke", says = "It asks for the form.", items = listOf(LetterItem(LetterItem.DO, "Send the form back", value = "${LocalDate.now().plusDays(26)}", quote = "Bitte antworten Sie.", label = "answer"))),
        files = listOf("up_private.jpg"), kept = true).row(chat, now + 3, File(media, "up_private.jpg").path)

    // MARK: Library and search

    @Test fun libraryAndSearchShowTheNameAndNothingOfWhatIsInside() {
        private(photoKey, fileKey); show("files"); waits("the file") { says("Contract.pdf. Private, locked.") }
        check(says("Private, locked.") && !text("File you attached")) { "the row says more than its name" }
        tap(hasContentDescription("Contract.pdf. Private, locked.", substring = true)); asksFirst { text(inner) }
        more("More for Contract.pdf"); tap("Share"); asksFirst { shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "Chooser" in it } }
        go("search"); page.onNodeWithContentDescription("Search chats, folders, files and About me").performTextInput(inner)
        waits("nothing") { page.onAllNodesWithText("Nothing found", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Search chats, folders, files and About me").performTextReplacement("Contract.pdf")
        waits("the file by its name") { text("Contract.pdf") && text(PrivateWords.PRIVATE) }
        // Taken back, the chat is found by the words of its file again.
        runBlocking { PrivatePapers.say(ctx, listOf(fileKey), false) }
        page.onNodeWithContentDescription("Search chats, folders, files and About me").performTextReplacement(inner)
        waits("the chat") { text("New job") && !text("Nothing found") }
    }

    // MARK: the words read from it

    @Test fun theDetailsBesideAChatAskAndCloseWithTheLock() {
        private(fileKey); show("details"); waits("the file") { text("Contract.pdf") }
        // The newest is on top, so the file stands over the photo.
        tap(hasText("Open") and hasClickAction()); asksFirst { text(inner) }
        tap(hasText("Share") and hasClickAction()); asksFirst { shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "Chooser" in it } }
        unlock(); tap(hasText("Open") and hasClickAction()); waits("its words") { text(inner) }
        away(6); check(!text(inner)) { "the words stay without the lock" }; unlock(); check(!text(inner)) { "they come back by themselves" }
    }
    /** The facts stay, the sentence that they were read from goes with the lock, and the receipt does not go out. */
    @Test fun theSentenceOfAFactAndAClaimAsk() {
        runBlocking {
            val m = dao.mailsOnce(folder).first { it.subject == contract }
            dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "money", label = "paid", words = "Moving van", value = "80.00 EUR", quote = "$inner sechs Monate", source = FolderEntry.MAIL, sourceId = m.id, at = now)))
        }
        show("folder"); waits("the expense") { text("Moving van") }; private(key(contract))
        tap("Share for an expense claim"); asksFirst { text("Share CSV") }
        tap(does("edit expense")); waits("the sheet") { page.onAllNodesWithText("What is right?", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        check(!text(inner)) { "the sentence is read without the lock" }
        unlock(); waits("the sentence") { text("The paper says") && text(inner) }
        away(6); check(!text(inner)) { "the sentence stays" }; check(text("80.00")) { "the fact is gone" }
    }

    // MARK: pictures of every state

    private fun shot(name: String) { page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }; page.waitForIdle(); inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    private fun tour(scale: Float, size: String) {
        assumeTrue(shots)
        // The size of the phone and not of the page, so that the sheets and viewers have it too.
        shell("settings put system font_scale $scale"); waits("the text size") { ctx.resources.configuration.fontScale == scale }; show("folder")
        for (t in listOf("light", "dark")) {
            fun shot(n: String) = this.shot("$n-$t-$size")
            runBlocking { PrivatePapers.replace(ctx, emptyList()) }; prefs.update { it.copy(theme = t, lockOn = true) }; page.runOnIdle { theme = t; place = "" }; shut(); go("folder")
            waits("the paper") { text(contract) }
            more("More for the paper $contract"); waits("the menu") { text(PrivateWords.MAKE) }; shot("1-menu"); tap(PrivateWords.MAKE); waits("the row") { says(lockedName) }; shot("2-made-private")
            tap("Undo"); waits("the row") { !says(lockedName) }; private(key(contract), photoKey, fileKey)
            page.onAllNodes(hasContentDescription(lockedName)).onFirst().performScrollTo(); shot("3-row-locked")
            tap(hasContentDescription(lockedName)); waits("the prompt") { prompt() }; shot("4-prompt"); refuse()
            unlock(); page.onAllNodes(does("open this paper")).onFirst().performScrollTo(); shot("5-row-open"); tap(does("open this paper") and hasText(contract, substring = true)); waits("its line") { text("Private, PDF, 2 pages") }; shot("6-viewer")
            page.onAllNodes(hasContentDescription("More", substring = true) and hasClickAction()).onLast().performClick(); waits("its menu") { text(PrivateWords.BACK) }; shot("7-viewer-menu"); shell("input keyevent KEYCODE_BACK"); page.waitForIdle()
            if (says("Close")) more("Close")
            shut(); go("chat"); waits("the photo") { says("Attached photo. Private") }; page.onAllNodes(hasContentDescription("Attached photo. Private", substring = true)).onFirst().performScrollTo(); shot("8-chat-locked")
            unlock(); page.onAllNodes(hasContentDescription("Attached photo") and hasClickAction()).onFirst().performScrollTo().performClick(); waits("the viewer") { says("More for this photo") }; shot("9-photo-open"); more("Close"); shut()
            go("files"); waits("the file") { says("Contract.pdf. Private") }; shot("10-library-locked")
            go("search"); page.onNodeWithContentDescription("Search chats, folders, files and About me").performTextInput("Contract"); waits("the file") { text("Contract.pdf") }
            // Back puts the keyboard away, and without one it would close the page.
            if ("mInputShown=true" in shell("dumpsys input_method")) shell("input keyevent KEYCODE_BACK"); page.waitForIdle(); shot("11-search")
            runBlocking { PrivatePapers.replace(ctx, emptyList()) }; prefs.update { it.copy(lockOn = false) }; go("folder"); waits("the paper") { text(contract) }
            more("More for the paper $contract"); tap(PrivateWords.MAKE); waits("the sheet") { text(PrivateWords.OFF) }; shot("12-lock-off"); tap(PrivateWords.NOT_NOW)
            shell("locksettings clear --old 1379"); prefs.update { it.copy(lockOn = true) }
            more("More for the paper $contract"); tap(PrivateWords.MAKE); waits("the sheet") { text(HealthWords.SET_LOCK_FIRST) }; shot("13-no-lock"); tap(PrivateWords.NOT_NOW)
            shell("locksettings set-pin 1379")
        }
    }
    /** The page of a bill in Your bills with private papers, its menu, and the question for a sum beside one. */
    private fun billTour(scale: Float, size: String) {
        assumeTrue(shots)
        shell("settings put system font_scale $scale"); waits("the text size") { ctx.resources.configuration.fontScale == scale }
        for (t in listOf("light", "dark")) {
            fun shot(n: String) = this.shot("$n-$t-$size")
            val bills = BillBuild.yoursFolder(ctx, t, medical = true); page.runOnIdle { theme = t }
            bill(bills, "Zahnarztpraxis Beispiel"); waits("the locked papers") { text("Unlock to open the papers") }; shot("14-bill-top")
            page.onAllNodes(unlockPapers).onLast().performScrollTo(); shot("14-bill"); more("More for this bill"); waits("the menu") { text(PrivateWords.BACK) }; shot("16-bill-menu"); shell("input keyevent KEYCODE_BACK"); page.waitForIdle()
            val paged = runBlocking { BillsPageSeed(ctx).folder(BillsPageSeed.Mode.PAGE) }; prefs.update { it.copy(theme = t, lockOn = true) }
            hide(paged, "Fern Street Garage"); bill(paged, "Fern Street Garage"); waits("the locked picture") { text(HIDDEN) }; shot("17-sum")
            BillBuild.yoursFolder(ctx, t, medical = true); runBlocking { db.dao().clearMessages() }; oldCard("Zahnarztpraxis Beispiel"); page.runOnIdle { vm = AppVm(app).withPage(); chats = ChatVm(app, SavedStateHandle()).withPage(); chats.open(chat) }
            go("chat"); waits("the locked pieces") { text("Z-1180") && text(HIDDEN) }; shot("18-old-card")
        }
    }
    @Test fun billPicturesNormal() = billTour(1f, "normal")
    @Test fun billPicturesLargest() = billTour(2f, "largest")
    @Test fun picturesNormal() = tour(1f, "normal")
    @Test fun picturesLargest() = tour(2f, "largest")

    private companion object { const val HIDDEN = "Unlock to see the paper" }
}
