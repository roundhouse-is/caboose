package app.caboose.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** **Show the letter** on the card of a letter opens the pages that the card was made from. With `shots` as an instrumentation argument, the card and the pages are kept as pictures. */
class LetterPagesUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val db get() = AppDb.get(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val chat = "letter-pages-ui"
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = 1_769_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dir = File(ctx.cacheDir, chat)
    private val show = "Show the letter"
    private var place: (@Composable () -> Unit) -> Unit = { page.setContent(it) }

    @Before fun seed(): Unit = runBlocking {
        dir.deleteRecursively(); dir.mkdirs()
        db.dao().clearMessages(); db.dao().clearConversations(); db.dao().upsert(Conversation(chat, "Letter", now, now))
    }
    @After fun clean() {
        scope.cancel(); dir.deleteRecursively()
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations() }
    }

    private fun lines(c: Canvas, w: Int, title: String) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = w / 26f; color = Color.BLACK }
        c.drawColor(Color.WHITE)
        listOf("Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "", title, "Bitte antworten Sie bis zum genannten Tag.").forEachIndexed { i, l -> c.drawText(l, w / 12f, w / 6f + i * w / 14f, p) }
    }
    private fun photo(name: String, title: String): String {
        val b = Bitmap.createBitmap(1_000, 1_414, Bitmap.Config.ARGB_8888); lines(Canvas(b), 1_000, title)
        dir.resolve(name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; return name
    }
    private fun pdf(name: String, pages: Int): String {
        val d = PdfDocument()
        for (i in 1..pages) d.startPage(PdfDocument.PageInfo.Builder(595, 842, i).create()).let { lines(it.canvas, 595, "Seite $i"); d.finishPage(it) }
        dir.resolve(name).outputStream().use(d::writeTo); d.close(); return name
    }
    private fun note(files: List<String>): LetterNote {
        val day = LocalDate.now().plusDays(26)
        val answer = LetterItem(LetterItem.DO, "Send the form back", value = "$day", quote = "Bitte antworten Sie bis zum genannten Tag.", label = "answer")
        return LetterNote(Letter("Amt Beispielstadt", says = "It asks for the signed form.", items = listOf(answer)), files = files)
    }
    private fun put(n: LetterNote): Message = runBlocking { db.dao().message(db.dao().insert(n.row(chat, now, dir.resolve("x").path)))!! }
    private fun card(m: Message, temporary: Boolean = false, theme: () -> String = { "light" }, scale: Float = 1f, around: @Composable (@Composable () -> Unit) -> Unit = { it() }) {
        val place = BillDesk.Place(db, dir, temporary, null, { null }) { it }
        val bills = BillDesk(ctx, scope, prefs, {}, { _, _ -> }) { place }
        val letters = LetterDesk(ctx, scope, prefs, {}, { place }, { _, _, _ -> false }, { _, _ -> false })
        place {
            val den = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(den.density, scale)) {
                CabooseTheme(theme()) {
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) { around { LetterCardRow(m, letters, bills, temporary) } }
                }
            }
        }
    }
    private fun waits(what: String, there: () -> Boolean) = page.waitUntil("$what", 10_000) { there() }
    private fun text(t: String) = page.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun picture(d: String) = page.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isNotEmpty()

    @Test fun theLetterOpensWithAllItsPages() {
        card(put(note(listOf(photo("letter_1_0.jpg", "Erste Seite"), pdf("letter_1_1.pdf", 2)))))
        waits(show) { text(show) }
        page.onNodeWithText(show).performScrollTo().performClick()
        waits("the photo") { text("1 of 2") && picture("Photo 1 of 2") }
        page.onNodeWithContentDescription("Photo 1 of 2").performTouchInput { swipeLeft() }
        waits("the PDF") { text("2 of 2") && picture("Page 1 of 2") }
        page.onNodeWithContentDescription("Close").performClick()
        waits("the card again") { !text("2 of 2") && text(show) }
    }

    @Test fun aTemporaryChatShowsItToo() {
        card(put(note(listOf(photo("letter_2_0.jpg", "Eine Seite")))), temporary = true)
        waits(show) { text(show) }
        page.onNodeWithText(show).performScrollTo().performClick()
        waits("the page") { picture("The letter") }
    }

    @Test fun withoutItsFilesThereIsNothingToShow() {
        card(put(note(listOf("letter_gone_0.jpg"))))
        waits("the card") { text("How this was read") }
        page.onNodeWithText(show).assertDoesNotExist()
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    /** The card of a letter that is kept in a health folder, on a phone with a screen lock and the lock of the app shut. */
    private fun kept(around: @Composable (@Composable () -> Unit) -> Unit = { it() }, test: () -> Unit) {
        shell("locksettings set-pin 1379")
        val on = prefs.value.lockOn; val clock = AppLock.clock; val folders = db.folders()
        val id = runBlocking { folders.insert(Folder(name = "Your health", kind = Folder.HEALTH, state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE)) }
        try {
            prefs.update { it.copy(lockOn = true) }; AppLock.forgetOpen()
            assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx))
            card(put(note(listOf(photo("letter_3_0.jpg", "Befund"))).copy(folder = id, kept = true)), around = around)
            waits(show) { text(show) }
            test()
        } finally {
            AppLock.clock = clock
            shell("locksettings clear --old 1379"); AppLock.forgetOpen(); prefs.update { it.copy(lockOn = on) }
            runBlocking { folders.drop(id) }
        }
    }

    @Test fun aLetterInALockedHealthFolderAsksForTheLockFirst() = kept {
        page.onNodeWithText(show).performScrollTo().performClick()
        // The phone's own lock is a window of the system, so what can be seen from here is that nothing opened.
        page.waitForIdle()
        waits("the lock of the phone") { shell("dumpsys window windows").contains("BiometricPrompt") }
        check(!picture("The letter")) { "the letter opened before the lock" }
        page.runOnIdle { AppLock.unlock(ctx) }
        shell("input keyevent KEYCODE_BACK")
        waits("the prompt to go") { !shell("dumpsys window windows").contains("BiometricPrompt") }
        page.onNodeWithText(show).performClick()
        waits("the page after the lock") { picture("The letter") }
    }

    /** Leaves the app with the pages open and comes back [minutes] later. */
    private fun away(minutes: Int) {
        page.runOnIdle { AppLock.unlock(ctx) }
        page.onNodeWithText(show).performScrollTo().performClick()
        waits("the page") { picture("The letter") }
        val clock = AppLock.clock
        // The screen draws once more after the pause, as on a phone, so it knows of the leave before the time is up.
        page.activityRule.scenario.moveToState(Lifecycle.State.STARTED); page.waitForIdle()
        page.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        AppLock.clock = { clock() + minutes * 60_000L }
        page.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        page.waitForIdle()
    }
    @Test fun openPagesCloseWhenTheLockShutsWhileAway() = kept {
        away(6)
        page.onNodeWithContentDescription("The letter").assertDoesNotExist()
        page.onNodeWithText(show).assertExists()
        page.runOnIdle { check(AppLock.shut(ctx)) { "the lock is open" } }
    }
    @Test fun openPagesStayWithinTheFiveMinutes() = kept {
        away(4)
        page.onNodeWithContentDescription("The letter").assertExists()
        // The time away starts again from here.
        page.runOnIdle { val clock = AppLock.clock; AppLock.clock = { clock() + 4 * 60_000L }; check(!AppLock.shut(ctx)) { "the lock is shut" } }
    }

    /** An activity that notes what the app switcher may show of it. */
    private class Switcher(base: Context) : Activity() {
        var shown = true
        init { attachBaseContext(base) }
        override fun setRecentsScreenshotEnabled(enabled: Boolean) { shown = enabled }
    }
    @Test fun theAppSwitcherStaysHiddenInAHealthChatAfterThePagesClose() {
        assumeTrue("the switch is there since Android 13", Build.VERSION.SDK_INT >= 33)
        lateinit var act: Switcher
        page.runOnUiThread { act = Switcher(page.activity) }
        val chat = mutableStateOf(true)
        kept(around = { row -> CompositionLocalProvider(LocalContext provides act, LocalActivityResultRegistryOwner provides page.activity) { AppLockUi.ProtectRecents(chat.value); row() } }) {
            page.runOnIdle { check(!act.shown) { "the chat is not hidden" }; AppLock.unlock(ctx) }
            page.onNodeWithText(show).performScrollTo().performClick()
            waits("the page") { picture("The letter") }
            page.runOnIdle { check(!act.shown) { "the pages are not hidden" } }
            page.onNodeWithContentDescription("Close").performClick()
            waits("the card") { !picture("The letter") }
            page.runOnIdle { check(!act.shown) { "the chat shows again in the app switcher" }; chat.value = false }
            page.runOnIdle { check(act.shown) { "the app switcher stays empty after the chat" } }
        }
    }

    /** Opens the pages, and [minutes] later Android makes the screen again, as it does when it took the app from memory. */
    private fun again(minutes: Int) {
        page.runOnIdle { AppLock.unlock(ctx) }
        page.onNodeWithText(show).performScrollTo().performClick()
        waits("the page") { picture("The letter") }
        val clock = AppLock.clock
        AppLock.background(ctx); AppLock.clock = { clock() + minutes * 60_000L }
        restore.emulateSavedInstanceStateRestore()
        page.waitForIdle()
    }
    private val restore by lazy { StateRestorationTester(page) }
    @Test fun openPagesComeBackWithTheScreenWithinTheFiveMinutes() {
        place = { restore.setContent(it) }
        kept { again(4); waits("the page again") { picture("The letter") } }
    }
    @Test fun openPagesDoNotComeBackWhenTheLockHasShut() {
        place = { restore.setContent(it) }
        kept {
            again(6); waits(show) { text(show) }
            check(!picture("The letter")) { "the pages came back without the lock" }
            // The person opens it again after the lock: nothing old is left to open by itself.
            page.runOnIdle { AppLock.unlock(ctx) }; page.waitForIdle()
            check(!picture("The letter")) { "the pages opened by themselves" }
        }
    }

    private fun save(b: Bitmap, name: String) = File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun tour(scale: Float, size: String) {
        val theme = mutableStateOf("light")
        card(put(note(listOf(photo("letter_4_0.jpg", "Erste Seite"), pdf("letter_4_1.pdf", 2)))), theme = { theme.value }, scale = scale)
        waits(show) { text(show) }
        for (look in listOf("light", "dark")) {
            page.runOnIdle { theme.value = look }; page.waitForIdle(); page.onNodeWithText(show).performScrollTo(); page.waitForIdle()
            if (shots) save(page.onRoot().captureToImage().asAndroidBitmap(), "android-letter-card-$look-$size")
            page.onNodeWithText(show).performClick()
            waits("the photo") { picture("Photo 1 of 2") }; page.waitForIdle()
            if (shots) save(page.onNode(isDialog()).captureToImage().asAndroidBitmap(), "android-letter-photo-$look-$size")
            page.onNodeWithContentDescription("Photo 1 of 2").performTouchInput { swipeLeft() }
            waits("the PDF at rest") { picture("Page 1 of 2") && page.onNodeWithContentDescription("Page 1 of 2").getUnclippedBoundsInRoot().left <= 8.5.dp }; page.waitForIdle()
            if (shots) save(page.onNode(isDialog()).captureToImage().asAndroidBitmap(), "android-letter-pdf-$look-$size")
            page.onNodeWithContentDescription("Close").performClick()
            waits("the card again") { !picture("Page 1 of 2") }
        }
    }
    @Test fun shotsNormal() = tour(1f, "normal")
    @Test fun shotsLargest() = tour(2f, "largest")
}
