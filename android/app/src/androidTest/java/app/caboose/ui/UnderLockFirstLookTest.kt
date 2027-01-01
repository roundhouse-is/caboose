package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The first picture that the phone draws of the app after six minutes away, with a paper of a health folder open. The page runs on the
 * frames of the phone and not on the clock of a Compose test, which would draw late.
 */
class UnderLockFirstLookTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val clock = AppLock.clock
    private val now = System.currentTimeMillis()
    private var picture: File? = null

    @Before fun seed(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US); shell("locksettings set-pin 1379"); dao.clear(); FolderDesk.start.value = null
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "light", lockOn = true) }
        AppLock.forgetOpen(); assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx))
    }
    @After fun clean(): Unit = runBlocking<Unit> {
        AppLock.clock = clock; shell("locksettings clear --old 1379"); AppLock.forgetOpen(); picture?.delete(); dao.clear()
    }
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    private fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } }.orEmpty()
    private fun nodes(): List<SemanticsNode> = WindowInspector.getGlobalWindowViews().flatMap(::roots).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    private fun words(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun seen() = nodes().flatMap(::words)
    private fun <T> main(f: () -> T): T { var r: T? = null; inst.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun waits(what: String, there: () -> Boolean) { val end = System.currentTimeMillis() + 15_000; while (!main(there)) { check(System.currentTimeMillis() < end) { "$what did not come: ${main(::seen)}" }; inst.waitForIdleSync() } }
    private fun tap(text: String) { fun node() = WindowInspector.getGlobalWindowViews().flatMap(::roots).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.lastOrNull { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } && n.config.getOrNull(SemanticsActions.OnClick) != null }
        waits(text) { node() != null }; main { node()!!.config[SemanticsActions.OnClick].action!!() } }
    /** Waits until the top window has drawn what it has now. */
    private fun onScreen() { val l = CountDownLatch(1); main { WindowInspector.getGlobalWindowViews().last().let { v -> v.viewTreeObserver.registerFrameCommitCallback { l.countDown() }; v.invalidate() } }; l.await(5, TimeUnit.SECONDS) }
    private fun shot(name: String) { if (shots) inst.uiAutomation.takeScreenshot().let { b -> File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }

    @Test fun nothingOfTheFolderIsInTheFirstPictureAfterTheReturn() {
        val id = runBlocking {
            val id = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            val mail = dao.insertMail(FolderPapers.added(id, FolderMail.DOC, "Arztbrief", now, "Praxis Beispiel, Befund vom 3. November").copy(readAt = now, filesAt = now))
            val row = FolderFile(folderId = id, mailId = mail, name = "Arztbrief.jpg", mime = "image/jpeg", size = 10); val file = dao.insertFile(row)
            val b = Bitmap.createBitmap(1_000, 1_414, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(Color.WHITE); drawText("Praxis Beispiel, Befund", 80f, 200f, Paint().apply { textSize = 48f }) }
            picture = FolderFiles.file(ctx, row.copy(id = file)).also { f -> f.parentFile!!.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            dao.setPaper(mail, file); id
        }
        main { AppLock.unlock(ctx) }
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            s.onActivity { a -> a.setContent { CabooseTheme("light") { Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) { FolderPage(id, at = "documents") {} } } } }
            tap("Arztbrief"); waits("the paper in front") { "Close" in seen() && WindowInspector.getGlobalWindowViews().let { it.size > 1 && it.last().hasWindowFocus() } }; onScreen(); shot("android-first-1-paper-open")
            s.moveToState(Lifecycle.State.CREATED)
            val before = AppLock.clock; AppLock.clock = { before() + 6 * 60_000L }
            // The words of every window at the first drawing after the return, and the picture once it is on the screen.
            val drawn = CountDownLatch(1); val first = ArrayList<String>()
            s.onActivity { a ->
                val t = a.window.decorView.viewTreeObserver
                t.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        a.window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                        first += seen(); a.window.decorView.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
                        return true
                    }
                })
            }
            s.moveToState(Lifecycle.State.RESUMED)
            check(drawn.await(10, TimeUnit.SECONDS)) { "nothing was drawn" }; shot("android-first-2-back-after-six")
            assertEquals("seen without the lock", emptyList<String>(), first.filter { it == "Close" || "Arztbrief" in it || it == HealthWords.MEDICINES })
            check(first.any { HealthWords.LOCKED_TITLE in it }) { "the first picture does not ask for the lock: $first" }
            waits("the locked page") { seen().any { HealthWords.LOCKED_TITLE in it } }; shot("android-first-3-locked")
        }
        if (shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && "BiometricPrompt" in it }) shell("input keyevent KEYCODE_BACK")
    }
}
