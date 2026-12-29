package app.caboose.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.AgentEvent
import app.caboose.agent.Answer
import app.caboose.agent.Gates
import app.caboose.agent.OpenGate
import app.caboose.agent.ToolStep
import app.caboose.computer.ComputerBuild
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerRuns
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.ComputerService
import app.caboose.computer.ComputerStore
import app.caboose.computer.ComputerWhose
import app.caboose.computer.ComputerWebsites
import app.caboose.computer.ComputerWords
import app.caboose.computer.JobNote
import app.caboose.computer.JobWords
import app.caboose.computer.OtherFolder
import app.caboose.computer.PretendComputers
import app.caboose.computer.PretendJobs
import app.caboose.computer.ComputerSystem
import app.caboose.computer.SignInNote
import app.caboose.computer.TypedSecret
import app.caboose.computer.WhoAnswers
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.mediaItems
import app.caboose.surfaces.Handoff
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The pages of a computer from the row in Settings on, over the real store and its sealed keys, with the pretend computers of a debug build.
 * Each state is walked to as a person gets there, and has its picture. The look comes from the argument `look`, the size of the text from the phone.
 */
class ComputerShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val look = InstrumentationRegistry.getArguments().getString("look") ?: "light"
    private val store get() = ComputerStore.get(ctx)
    private val round = mutableStateOf(0)
    private val settings = mutableStateOf(false)
    private lateinit var vmApp: AppVm
    private val left = mutableStateOf(0)
    /** In the place of the pages. */
    private val only = mutableStateOf<(@Composable () -> Unit)?>(null)
    private val full = mutableStateOf(false)
    private val noCameraYet = mutableStateOf(false)
    /** The phone before the camera is allowed. A phone set up for tests has allowed everything, and taking it back stops the app. */
    private class NoCameraYet(real: Context) : ContextWrapper(real) {
        override fun checkPermission(permission: String, pid: Int, uid: Int) = if (permission == Manifest.permission.CAMERA) PackageManager.PERMISSION_DENIED else super.checkPermission(permission, pid, uid)
    }

    private fun door(words: String) = ComputerBuild.given(ctx, if (words == "off") "" else "pretend:$words")
    /** The desks live as long as the app, so they have to forget it too. */
    private fun forget() = store.book.computers.map { it.id }.forEach { id -> store.disconnect(id); runBlocking { ComputerDesk.of(ctx, id).disconnect() } }
    @Before fun setUp() { runBlocking { Prefs.get(ctx).update { Settings(theme = look, onboarded = true) } }; GatewayLink.network.value = true; forget() }
    /** The page goes first: nothing may draw what is taken away under it while its activity ends. */
    @After fun tidy() { page.runOnIdle { full.value = true; only.value = {} }; page.waitForIdle(); forget(); door("off") }

    private fun has(text: String) = page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String, most: Long = 10_000) = page.waitUntil("$text did not come", most) { has(text) }
    private fun tap(text: String) { val n = page.onAllNodesWithText(text).onFirst(); runCatching { n.performScrollTo() }; n.performClick() }
    private fun save(name: String, b: Bitmap) = File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** One picture, and one for each further screen of it. */
    private fun shot(name: String) {
        page.waitForIdle()
        val size = if (ctx.resources.configuration.fontScale > 1.5f) "largest" else "normal"
        fun take(n: Int) = save("android-$name-$look-$size" + if (n > 1) "-$n" else "", page.onRoot().captureToImage().asAndroidBitmap())
        take(1)
        val list = page.onAllNodes(hasScrollAction()).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return
        for (n in 2..6) {
            if (list.value() >= list.maxValue() - 1) return
            page.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }; page.waitForIdle(); take(n)
        }
    }

    private fun start() {
        page.runOnIdle { vmApp = AppVm(app).withPage() }
        page.setContent {
            val real = LocalContext.current; val phone = if (noCameraYet.value) remember(real) { NoCameraYet(real) } else real
            CompositionLocalProvider(LocalContext provides phone) { CabooseTheme(look) { Box(Modifier.fillMaxSize()) { key(round.value) { val alone = only.value; if (alone != null && full.value) alone() else if (alone != null) Box(Modifier.fillMaxSize().background(C.bg)) { Box(Modifier.align(Alignment.BottomCenter).padding(12.dp)) { alone() } } else if (settings.value) SettingsHomePanes(rememberWin(), vmApp, "", {}, {}, {}) else ComputerPages(onBack = { left.value++ }) } } } }
        }
    }
    private fun open(words: String) { page.runOnIdle { door(words); round.value++ } }
    private fun scan() { page.waitUntil("no square", 10_000) { page.onAllNodesWithContentDescription("The square on the computer").fetchSemanticsNodes().isNotEmpty() }; page.onNodeWithContentDescription("The square on the computer").apply { runCatching { performScrollTo() } }.performClick() }
    private fun yes() { wait("maple"); tap("maple") }
    private fun connect(words: String, then: String = words) { open(words); if (store.book.computers.isNotEmpty()) tap(ComputerPageWords.ADD_COMPUTER); scan(); yes(); wait(ComputerPageWords.DONE); page.runOnIdle { ComputerBuild.pretend!!.set(then) }; tap(ComputerPageWords.DONE) }

    @Test fun a1_connecting() {
        door(""); settings.value = true; start()
        wait(ComputerPageWords.TITLE); wait(ComputerPageWords.NEEDS); shot("01-settings")
        tap(ComputerPageWords.TITLE); wait(ComputerPageWords.NEEDS_HOW); wait(ComputerPageWords.HOLD_HOW); shot("02-hold")
        settings.value = false
        noCameraYet.value = true; open("camera"); wait(ComputerPageWords.CAMERA_ASK); shot("03-camera-ask"); noCameraYet.value = false
        open("nocamera"); wait(ComputerPageWords.CAMERA_OFF); shot("04-camera-off")
        open("othercode"); scan(); wait(ComputerPageWords.OTHER_CODE); shot("05-other-code")
        open("asking"); scan(); wait(ComputerPageWords.ASKING); shot("06-asking")
        open(""); scan(); wait("maple"); shot("07-words")
        tap("maple"); wait(ComputerPageWords.DONE); shot("08-connected")
        assertEquals(1, store.book.computers.size)
        page.runOnIdle { forget() }
        for ((i, word) in listOf("used" to "This code no longer works.", "over" to "This code no longer works.", "nobody" to "The computer cannot be reached.", "clock" to "The computer could not be checked.", "no" to "Somebody at the computer said no.",
            "lost" to "The connection broke off.", "tries" to "Too many tries.", "new" to "Update Caboose on this phone first.", "old" to "Update Caboose on the computer first.", "failed" to "Something went wrong.", "notin" to "The computer did not let this phone in.", "early" to "The computer stopped answering.").withIndex()) {
            open(word.first); scan()
            if (word.first in setOf("no", "notin", "lost", "new", "old")) yes()
            wait(word.second); shot("%02d-not-%s".format(10 + i, word.first)); assertTrue(store.book.computers.isEmpty())
            assertEquals(word.first !in setOf("new", "old"), has(ComputerPageWords.SCAN_NEW)); assertEquals(word.first in setOf("new", "old"), has(ComputerPageWords.FINISHED))
        }
        tap(ComputerPageWords.SCAN_NEW); wait(ComputerPageWords.HOLD_HOW)
        tap(ComputerPageWords.LATER); page.waitForIdle(); assertEquals(1, left.value)
    }

    @Test fun a2_theComputer() {
        door(""); start()
        connect("", "quiet"); wait("Asking Home computer"); shot("32-computer-asking")
        open("others"); wait(ComputerPageWords.READY); wait("Anna and Ben"); shot("30-computer")
        tap(ComputerPageWords.ADD_COMPUTER); scan(); wait("It stays one computer"); shot("31-replaces")
        tap(ComputerPageWords.STOP); wait(ComputerPageWords.READY); assertEquals(1, store.book.computers.size)
        open("off+x"); wait("cannot be reached"); shot("34-computer-away")
        tap(ComputerPageWords.DISCONNECT); wait("It cannot be reached right now"); shot("35-disconnect-away")
        tap(ComputerPageWords.STAY)
        open("paused"); wait("is paused until"); shot("33-computer-paused")
        open("asks"); wait("Home computer asks something"); wait(ComputerPageWords.READY); shot("49-computer-asks")
        open("old"); wait("Update Caboose on the computer first."); shot("36-computer-update")
        page.runOnIdle { settings.value = true }; wait(ComputerPageWords.NEEDS_UPDATE); shot("09-settings-update"); page.runOnIdle { settings.value = false }
        open("clock"); wait("could not be checked."); shot("41-computer-not-checked")
        // Taps while a try is under way are the same try.
        repeat(3) { page.waitUntil(5_000) { has(ComputerPageWords.TRY_AGAIN) }; tap(ComputerPageWords.TRY_AGAIN); page.waitForIdle() }; wait(ComputerPageWords.CONNECT_AGAIN); shot("44-computer-new-code")
        tap(ComputerPageWords.CONNECT_AGAIN); wait(ComputerPageWords.HOLD_HOW); assertEquals(1, store.book.computers.size)
        open("full"); wait("answers later."); shot("42-computer-later")
        open("removed"); wait(ComputerPageWords.DELETE_NOW); shot("37-removed")
        open("second"); wait(ComputerPageWords.ADD_COMPUTER); tap(ComputerPageWords.ADD_COMPUTER); scan(); yes(); wait(ComputerPageWords.DONE); tap(ComputerPageWords.DONE)
        wait(ComputerPageWords.ALL); wait("Home computer, Linux"); wait(ComputerPageWords.READY); shot("38-two-computers")
        tap("Home computer, Linux"); wait(ComputerPageWords.DISCONNECT); tap(ComputerPageWords.DISCONNECT); wait(ComputerPageWords.STAY); shot("39-disconnect")
        page.runOnIdle { ComputerBuild.pretend!!.set("off") }
        page.onAllNodesWithText(ComputerPageWords.DISCONNECT).let { all -> all[all.fetchSemanticsNodes().lastIndex].performClick() }
        wait("could not be told"); assertEquals(1, store.book.computers.size); shot("40-not-told")
        open("revoked"); wait("Connect it again."); shot("43-connect-again")
    }

    @Test fun a5_whatGoesWrongThere() {
        door(""); start(); connect("")
        open("garbled"); wait("That did not work."); shot("46-computer-failed")
        // A folder in the place of the new file is a disk that takes nothing.
        val full = File(ctx.noBackupFilesDir, "computer/known.json.new")
        open(""); wait(ComputerPageWords.READY); tap(ComputerPageWords.DISCONNECT); wait(ComputerPageWords.STAY)
        fun leave() = page.onAllNodesWithText(ComputerPageWords.DISCONNECT).let { all -> all[all.fetchSemanticsNodes().lastIndex].performClick() }
        try { full.mkdirs(); leave(); wait("That did not work."); shot("47-disconnect-failed") } finally { full.delete() }
        assertEquals(1, store.book.computers.size); tap(ComputerPageWords.STAY)
        open("removed+second"); wait(ComputerPageWords.CONNECT_AGAIN); tap(ComputerPageWords.CONNECT_AGAIN); scan(); yes(); wait(ComputerPageWords.REMOVE_OLD); shot("45-remove-old")
        assertEquals(2, store.book.computers.size); tap(ComputerPageWords.REMOVE_OLD); wait(ComputerPageWords.DELETE_NOW); assertEquals(listOf("pretend-2"), store.book.computers.map { it.id })
        open(""); wait(ComputerPageWords.READY); tap(ComputerPageWords.DISCONNECT); wait(ComputerPageWords.STAY); page.runOnIdle { ComputerBuild.pretend!!.set("quiet") }
        leave(); wait(ComputerPageWords.DISCONNECTING); shot("48-disconnecting"); wait("could not be told", 20_000); assertTrue(store.book.computers.isEmpty())
    }

    @Test fun a3_itsFolders() {
        door(""); start(); connect("")
        fun folders(words: String) { open(words); wait(ComputerPageWords.FOLDERS); tap(ComputerPageWords.FOLDERS); wait(ComputerPageWords.ADD_THERE) }
        folders(""); wait("Photos 2026"); shot("50-folders"); assertTrue(!has("Choose"))
        folders("asksfolder"); wait("Home computer waits for a yes to a new folder."); shot("51-folders-asks-folder")
        folders("asks"); wait("Home computer asks something"); shot("55-folders-asks")
        folders("empty"); wait(ComputerPageWords.NO_FOLDERS); shot("52-folders-empty")
        folders("folderaway"); wait("Not there since"); shot("53-folders-one-away")
        tap("Holiday slides"); wait("This folder is not there now."); shot("60-folder-away")
        folders("paused"); wait("is paused until"); shot("54-folders-paused")
        folders("away"); page.runOnIdle { ComputerBuild.pretend!!.set("off") }; wait("cannot be reached"); shot("56-folders-away")
        folders(""); tap("Photos 2026"); wait("Lake in summer"); shot("61-folder")
        tap("Lake in summer"); wait("Picture 1.jpg"); wait(ComputerPageWords.MORE); page.onNodeWithText(ComputerPageWords.MORE).performScrollTo(); shot("62-folder-more")
        tap(ComputerPageWords.MORE); wait("Picture 60.jpg")
        page.onNodeWithContentDescription("Back").performClick(); wait("Old scans"); tap("Old scans"); wait(ComputerPageWords.EMPTY); shot("63-folder-empty")
        folders(""); tap("Photos 2026"); wait("Lake in summer"); page.runOnIdle { ComputerBuild.pretend!!.set("notallowed") }; tap("Lake in summer"); wait("This is gone or was moved."); shot("64-folder-gone")
        page.onNodeWithContentDescription("Back").performClick(); wait("This phone may not see this folder any more."); shot("65-folder-not-allowed")
        folders(""); tap("Photos 2026"); wait("Lake in summer"); tap(ComputerPageWords.STOP_SHOWING); wait(ComputerPageWords.STOP_IT)
        page.waitForIdle(); inst.uiAutomation.waitForIdle(300, 5_000)
        save("android-66-folder-stop-$look-" + if (ctx.resources.configuration.fontScale > 1.5f) "largest" else "normal", inst.uiAutomation.takeScreenshot())
        tap(ComputerPageWords.STOP_IT); wait(ComputerPageWords.ADD_THERE); page.waitUntil(5_000) { !has("Photos 2026") }
    }

    /** A tap on a file, each way that it can go, and what the person can do with it. */
    @Test fun a6_aFile() {
        val db = AppDb.get(ctx); fun kept() = runBlocking { db.dao().filesOnce() }.filter { it.source == "From Home computer" }
        fun back() = page.onNodeWithContentDescription("Back").performClick()
        fun set(words: String) = page.runOnIdle { ComputerBuild.pretend!!.set(words) }
        val before = kept().size
        door(""); start(); connect("")
        open(""); wait(ComputerPageWords.FOLDERS); tap(ComputerPageWords.FOLDERS); wait("Photos 2026"); tap("Photos 2026"); wait("Notes.txt")
        tap("Notes.txt"); wait("Water the plants."); shot("70-file-text")
        tap(ComputerPageWords.KEEP); wait(ComputerPageWords.KEPT); shot("71-file-kept"); assertEquals(before + 1, kept().size)
        tap(ComputerPageWords.ASK_ABOUT); page.waitUntil("nothing was handed on", 10_000) { Handoff.pending.value != null }
        Handoff.pending.value!!.let { assertEquals(listOf("Notes.txt"), it.files.map { f -> f.name }); assertEquals("", it.text); Handoff.consume(it) }
        back(); wait(".env"); tap(".env"); wait("Water the plants."); shot("70-file-dot"); tap(ComputerPageWords.KEEP); wait(ComputerPageWords.KEPT)
        assertTrue(kept().map { it.name }.toString(), kept().any { it.name.startsWith(".env") })
        back(); wait("Beach at sunset.jpg"); page.waitUntil("the copy stays", 10_000) { File(ctx.cacheDir, "computer").listFiles().orEmpty().isEmpty() }
        tap("Beach at sunset.jpg"); page.waitUntil("no picture", 10_000) { has(ComputerPageWords.SHARE) }; inst.uiAutomation.waitForIdle(300, 5_000); shot("72-file-picture"); back()
        val letter = "A letter to the insurance about the broken window in the kitchen.pdf"
        wait(letter); tap(letter); page.waitUntil("no page", 10_000) { page.onAllNodesWithContentDescription("Page 1 of 1").fetchSemanticsNodes().isNotEmpty() }; shot("73-file-pdf"); back()
        val film = "Film of the wedding.mov"
        wait("Empty list.txt"); tap("Empty list.txt"); wait(ComputerPageWords.EMPTY_FILE); shot("74-file-empty"); assertTrue(!has(ComputerPageWords.SHARE)); back()
        set("mobile"); wait(film); tap(film); wait("You are on mobile data."); shot("75-file-mobile")
        set("mobile+slow"); tap(ComputerPageWords.MOBILE_YES); wait("24.0 MB of 48.0 MB"); wait(ComputerPageWords.KEEP_OPEN); shot("76-file-fetching")
        set(""); wait("The connection broke off."); shot("77-file-broke-off")
        tap(ComputerPageWords.TRY_AGAIN); wait(ComputerPageWords.NO_VIEW, 30_000); shot("78-file-no-view"); assertTrue(!has(ComputerPageWords.ASK_ABOUT)); back()
        for ((i, c) in listOf("gone" to "This is gone or was moved.", "nospace" to "has no space for this.", "phonefull" to "This phone has no space for this.", "damaged" to "The file arrived damaged.", "paused" to "is paused until", "later" to "answers later.", "off" to "cannot be reached.").withIndex()) {
            wait("Notes.txt"); set(c.first); tap("Notes.txt"); wait(c.second); shot("%02d-file-%s".format(80 + i, c.first)); back(); set("")
        }
        // Leaving while it comes is the way to stop it.
        wait(film); set("slow"); tap(film); wait("24.0 MB of 48.0 MB"); tap(ComputerPageWords.STOP); wait("Notes.txt"); page.waitUntil("the part stays", 10_000) { File(ctx.cacheDir, "computer").listFiles().orEmpty().isEmpty() }
        runBlocking { ChatFiles.delete(ctx, db, mediaItems(emptyList(), kept())) }; assertEquals(0, kept().size)
    }

    /** Any file of the computer, once somebody there switched it on. */
    @Test fun a7_allMyFiles() {
        fun set(words: String) = page.runOnIdle { ComputerBuild.pretend!!.set(words) }
        fun back() = page.onNodeWithContentDescription("Back").performClick()
        fun folders(words: String) { open(words); wait(ComputerPageWords.FOLDERS); tap(ComputerPageWords.FOLDERS); wait(ComputerPageWords.ADD_THERE) }
        fun search(words: String) { page.onNodeWithContentDescription(ComputerPageWords.FIND).performTextReplacement(words); tap(ComputerPageWords.SEARCH) }
        door(""); start(); connect("")
        folders("fetch"); wait(ComputerPageWords.ALL_FILES_THERE); assertTrue(!has(ComputerPageWords.ALL_FILES_HOW)); shot("90-all-files-off")
        // Switched on there, and the page shows it at once.
        set("anyfile"); wait(ComputerPageWords.ALL_FILES_HOW); assertTrue(!has(ComputerPageWords.ALL_FILES_THERE)); shot("91-all-files-on")
        tap(ComputerPageWords.ALL_FILES); wait(ComputerPageWords.SEARCH); shot("92-search")
        set("anyfile+toomany"); search("e"); wait("Home / Downloads"); wait("These are the newest."); shot("93-found")
        set("anyfile"); search("nothing"); wait(ComputerPageWords.NOTHING_FOUND); shot("94-nothing-found")
        search("notes"); wait("Notes.txt"); set("anyfile+nohand"); tap("Notes.txt"); wait("You did not confirm it."); shot("95-not-confirmed")
        set("anyfile"); tap(ComputerPageWords.TRY_AGAIN); wait("Water the plants."); back(); wait("Home / Documents / House")
        set("anyfile+tooold"); tap("Notes.txt"); wait("What was found is too old by now."); shot("96-too-old"); assertTrue(!has(ComputerPageWords.TRY_AGAIN)); back()
        set("fetch"); wait("All my files is not switched on for this phone."); shot("97-switched-off-again"); assertTrue(!has(ComputerPageWords.SEARCH))
        set("anyfile"); wait(ComputerPageWords.SEARCH)
        folders("anyfile+nolock"); tap(ComputerPageWords.ALL_FILES); wait("This phone needs a screen lock for this."); shot("98-no-screen-lock")
        // The person sets one in the settings of the phone and comes back.
        fun shell(command: String) = inst.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).readBytes() }
        fun inFront() = page.runOnIdle { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).isNotEmpty() }
        shell("am start -W -a android.settings.SETTINGS"); page.waitUntil("the settings did not come", 10_000) { !inFront() }
        set("anyfile"); shell("input keyevent BACK"); page.waitUntil("the app did not come back", 10_000) { inFront() }; wait(ComputerPageWords.SEARCH)
    }

    /** The line above the message field, and the way back from "Not this one". */
    @Test fun a8_whoAnswers() {
        door(""); start(); connect("")
        open("refused"); wait("This phone does not use Fernwood AI."); shot("99-refused"); tap(ComputerWords.USE_AGAIN); page.waitUntil("it stays refused", 10_000) { !has("does not use") }
        var went = 0; var refused = 0
        fun service(name: String, runs: ComputerRuns?) = WhoAnswers.NotSeen(ComputerService("4", name, ComputerWhose.Yours, signedIn = true, used = true, runs = runs, addedAtComputer = true), mayRefuse = true)
        for ((name, by) in listOf("100-who-answers" to service("Fernwood AI", ComputerRuns.Outside), "101-who-answers-long" to service("The assistant of the housing cooperative", ComputerRuns.HomeNetwork), "102-who-answers-name-alone" to service("Birch AI", null), "103-who-answers-no-choice" to service("Fernwood AI", ComputerRuns.ThisComputer).copy(mayRefuse = false))) {
            only.value = { ComputerAnswers(by, "Home computer", onNotThis = { refused++ }, onGoOn = { went++ }) }
            wait("${by.service.name} answers your questions."); shot(name); tap(ComputerWords.GO_ON); if (by.mayRefuse) tap(ComputerWords.NOT_THIS) else assertTrue(!has(ComputerWords.NOT_THIS))
        }
        page.waitForIdle(); assertEquals(4 to 3, went to refused)
    }

    /** A computer for the chats, from its page to the answer, and what the chat says when it cannot answer now. */
    @Test fun a9_chats() {
        door(""); start(); connect("", "ai"); wait(ComputerPageWords.USE_CHATS); shot("110-use-it")
        ComputerAsServer.desk = { ComputerDesk.of(ctx, it) }
        val gateway = ModelServer("first", "http://127.0.0.1:9", "Gateway"); runBlocking { Prefs.get(ctx).update { it.copy(servers = listOf(gateway)) } }
        tap(ComputerPageWords.USE_CHATS); wait(ComputerPageWords.STOP_CHATS); shot("111-in-use")
        tap(ComputerPageWords.DISCONNECT); wait(ComputerPageWords.chatsGo("Gateway")); shot("111-disconnect-in-use"); tap(ComputerPageWords.STAY); wait(ComputerPageWords.STOP_CHATS)
        val sv = Prefs.get(ctx).value.of(ModelJob.Chat); assertEquals(PretendComputers.FIRST, sv.computer)
        lateinit var chats: ChatVm; page.runOnIdle { chats = ChatVm(app, SavedStateHandle()) }
        fun set(words: String) = page.runOnIdle { ComputerBuild.pretend!!.set(words) }
        fun chat(name: String, words: String, ask: String?, says: String) {
            page.runOnIdle { only.value = null }; set(words); page.runOnIdle { chats.newChat(); only.value = { ChatScreen(chats, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
            page.waitForIdle(); if (ask != null) page.runOnIdle { chats.send(ask, emptyList(), "Text") }
            wait(says, 20_000); shot(name)
        }
        full.value = true
        val question = "What do I pack for three rainy days?"
        chat("112-answer", "ai", question, "boots and a warm layer")
        chat("113-quiet", "home", question, "boots and a warm layer"); assertTrue(has(ComputerWords.NOT_THIS))
        chat("114-waits", "ai+waits", question, "getting ready"); set("ai"); wait("boots and a warm layer")
        chat("115-paused", "ai+paused", question, "paused until"); set("ai"); wait("boots and a warm layer")
        chat("116-away", "ai+off", question, "cannot be reached"); set("ai"); wait("boots and a warm layer")
        // With the keyboard there has to be room to write, and in large text the card waits for the question.
        var keys by mutableStateOf(false)
        page.runOnIdle { only.value = null }; set("internet"); page.runOnIdle { chats.newChat(); only.value = { keys = WindowInsets.isImeVisible; ChatScreen(chats, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
        page.waitForIdle(); page.onNode(hasSetTextAction()).performClick(); page.waitUntil(20_000) { keys }; page.waitForIdle(); shot("119-asks-typing")
        page.onNode(hasSetTextAction()).performTextInput(question); page.onNodeWithContentDescription("Send").performClick(); wait(ComputerWords.GO_ON); shot("120-asks-sent")
        chat("117-asks", "internet", question, ComputerWords.GO_ON); tap(ComputerWords.GO_ON); wait("boots and a warm layer")
        page.runOnIdle { only.value = { ComputerServerPage(vmApp, sv, null) {} } }; wait(ComputerPageWords.STOP_CHATS); shot("118-server")
        page.runOnIdle { only.value = { ServerPage("Models", {}) { ModelsSettings(vmApp) {} } } }; page.waitForIdle(); shot("121-models")
        page.runOnIdle { only.value = { ComputerServerPage(vmApp, sv, null) {} } }; wait(ComputerPageWords.STOP_CHATS)
        tap(ComputerPageWords.STOP_CHATS); page.waitForIdle(); assertEquals(gateway, Prefs.get(ctx).value.of(ModelJob.Chat)); ComputerAsServer.desk = { null }
    }

    /** Without the switch there is no row, and the pages draw nothing. That is all a release has. */
    /** Each card of a job by itself in a chat, see [PretendJobs]. */
    @Test fun a10_jobs() {
        door("jobs"); start(); connect("", "jobs"); wait(ComputerPageWords.FOLDERS)
        runBlocking { ComputerDesk.of(ctx, PretendComputers.FIRST).refresh() }
        lateinit var chats: ChatVm; page.runOnIdle { chats = ChatVm(app, SavedStateHandle()) }
        full.value = true
        val dao = AppDb.get(ctx).dao()
        for ((n, c) in listOf("w-asks" to "Move 48 files into 5 folders in Best, inside Photos 2026?", "w-press" to "Caboose never buys or pays.", "w-going" to "works on it.", "w-done" to "3 new files at", "w-put" to "Undo", "w-stopped" to "Somebody stopped it", "w-failed" to "did not work").withIndex()) {
            val id = "shots-${c.first}-$look-${ctx.resources.configuration.fontScale}"; val at = System.currentTimeMillis()
            runBlocking {
                dao.upsert(Conversation(id, "Photos and papers", at, at)); dao.insert(Message(conversationId = id, role = "user", content = "Make my holiday photos smaller and sort them.", createdAt = at))
                dao.insert(Message(conversationId = id, role = "system", content = PretendJobs().notes.first { it.work == c.first }.encode(), createdAt = at + 1, kind = JobNote.KIND))
            }
            page.runOnIdle { only.value = null; chats.open(id); only.value = { ChatScreen(chats, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
            wait(c.second); shot("${130 + n}-${c.first}")
            if (c.first == "w-asks") {
                val gate = AgentEvent.Gate(ToolStep("s-0", "computer.sort", "", "waiting", risk = "remote"), "", kotlinx.coroutines.CompletableDeferred(), tool = "computer.sort", work = c.first, other = OtherFolder("Sort Smaller photos instead"))
                Gates.put(OpenGate("g-other", id, "", false, false, at, gate)); wait("Sort Smaller photos instead"); shot("141-other")
                tap("Sort Smaller photos instead"); page.waitUntil(5_000) { gate.decide.isCompleted }; assertTrue(gate.other!!.taken && gate.answer == Answer.No)
                page.waitUntil(5_000) { !has("Sort Smaller photos instead") }
                tap("Show the whole list"); wait("Picture 8.jpg to June/Picture 8.jpg"); shot("137-list"); tap("Move them"); wait("48 files went into 5 folders."); shot("138-moved"); tap("Undo"); wait("Everything is back.")
            }
        }
        val asks = GateReq(ToolStep("s-1", "computer.act", "", "waiting", risk = "remote"), JobWords.secret(false, "library.example", "Password", "Home computer"), kotlinx.coroutines.CompletableDeferred(), yes = JobWords.FILL, secret = TypedSecret(false))
        page.runOnIdle { only.value = { Column(Modifier.fillMaxSize().background(C.bg).padding(horizontal = 16.dp, vertical = 60.dp).verticalScroll(rememberScrollState())) { GateCard(asks, {}, {}, stealFocus = false) } } }
        wait("Type the password for library.example"); shot("139-password-empty"); page.runOnIdle { asks.secret!!.type("Fern-4711") }; page.waitForIdle(); shot("140-password")
    }
    /** Where somebody signed in there, and what the chat shows when a page asks for a password. */
    @Test fun a11_websites() {
        door("sites"); start(); connect("", "sites"); wait("4, one asked for a password"); page.onNodeWithText(ComputerWebsites.TITLE).performScrollTo(); shot("150-row")
        fun set(words: String) = page.runOnIdle { ComputerBuild.pretend!!.set(words) }
        fun row() = page.onAllNodesWithContentDescription("trains.example").fetchSemanticsNodes().isNotEmpty()
        tap(ComputerWebsites.TITLE); page.waitUntil(10_000) { row() }; shot("151-list"); set("sites+off"); wait("cannot be reached"); assertTrue(row()); shot("152-off")
        set("nosites"); wait(ComputerWebsites.NONE); shot("153-none"); page.onNodeWithContentDescription("Back").performClick(); wait("None yet"); shot("154-row-none"); set("ai"); page.waitUntil(10_000) { !has(ComputerWebsites.TITLE) }
        set("sites")
        lateinit var chats: ChatVm; page.runOnIdle { chats = ChatVm(app, SavedStateHandle()) }
        full.value = true
        val dao = AppDb.get(ctx).dao(); val at = System.currentTimeMillis(); val id = "shots-sites-$at"
        val note = SignInNote(PretendComputers.FIRST, "", "bank.example", at / 1000 - 24 * 3600)
        runBlocking {
            dao.upsert(Conversation(id, "Rent of January", at, at)); dao.insert(Message(conversationId = id, role = "user", content = "Did the rent go out?", createdAt = at))
            dao.insert(Message(conversationId = id, role = "assistant", content = "I could not see it. Your bank asks for a password again.", createdAt = at + 1)); dao.insert(Message(conversationId = id, role = "system", content = note.encode(), createdAt = at + 2, kind = SignInNote.KIND))
        }
        page.runOnIdle { chats.open(id); only.value = { ChatScreen(chats, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
        wait("You signed in there yesterday. Sign in again at Home computer"); shot("155-bank"); set("sites+signedagain"); wait("Caboose has not looked again yet."); shot("156-again")
        val asks = GateReq(ToolStep("s-1", "computer.act", "", "waiting", risk = "remote"), JobWords.secret(false, "library.example", "Password", "Home computer", "on Monday"), kotlinx.coroutines.CompletableDeferred(), yes = JobWords.FILL, secret = TypedSecret(false))
        page.runOnIdle { only.value = { Column(Modifier.fillMaxSize().background(C.bg).padding(horizontal = 16.dp, vertical = 60.dp).verticalScroll(rememberScrollState())) { GateCard(asks, {}, {}, stealFocus = false) } } }
        wait("You signed in there on Monday."); shot("157-password")
    }
    /** What the chat shows when no browser there works, before and after the tap that shows where to get one. */
    @Test fun a12_noBrowserThere() {
        door("links"); start(); connect("", "links")
        lateinit var chats: ChatVm; page.runOnIdle { chats = ChatVm(app, SavedStateHandle()) }
        full.value = true
        val dao = AppDb.get(ctx).dao(); val at = System.currentTimeMillis(); val id = "shots-browser-$at"
        val note = SignInNote(PretendComputers.FIRST, "", "library.example", at / 1000, ComputerSystem.Mac)
        runBlocking {
            dao.upsert(Conversation(id, "My loans", at, at)); dao.insert(Message(conversationId = id, role = "user", content = "Which books do I have from the library?", createdAt = at))
            dao.insert(Message(conversationId = id, role = "assistant", content = "I cannot look at your loans yet. Your computer needs another browser first.", createdAt = at + 1)); dao.insert(Message(conversationId = id, role = "system", content = note.encode(), createdAt = at + 2, kind = SignInNote.KIND))
        }
        page.runOnIdle { chats.open(id); only.value = { ChatScreen(chats, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
        wait("Show it on Home computer"); shot("158-no-browser"); assertEquals(0, ComputerBuild.pretend!!.taps.size)
        tap("Show it on Home computer"); wait("Home computer shows the links now."); shot("159-links"); assertEquals(1, ComputerBuild.pretend!!.taps.size)
    }
    @Test fun a4_withoutTheSwitchThereIsNoWayIn() {
        door("off"); settings.value = true; start()
        wait("Connections"); page.waitForIdle(); assertTrue(!has(ComputerPageWords.TITLE))
        page.runOnIdle { settings.value = false }; page.waitForIdle()
        assertEquals(0, page.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().size)
    }
}
