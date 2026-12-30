package app.caboose.ui

import android.Manifest
import android.app.Application
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.MockWebServer
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import app.caboose.agent.UiShow
import app.caboose.audio.MicBuild
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.folders.PrivatePapers
import app.caboose.turns.Turn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Shots and UI checks for Live picture cards, compact result rows, and the working row (#459, #460).
 * Invented data only; dark ground (Live is dark in both app themes).
 */
class LiveRichShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private lateinit var before: Settings
    private lateinit var vm: LiveVm
    private lateinit var view: View
    private val media = mutableListOf<File>()

    @Before fun up() {
        before = Prefs.get(ctx).value
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, "android.permission.POST_NOTIFICATIONS")
            .forEach { shell("pm grant ${ctx.packageName} $it") }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404).setBody("{}")
        }
        server.start()
        Prefs.get(ctx).update {
            Settings(
                servers = listOf(ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'), "Local")),
                jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")),
                onboarded = true,
                restored = false,
                connectedLine = false,
                memOn = false,
                phoneHearsTold = true,
                phoneSpeaksTold = true,
            )
        }
        File(ctx.filesDir, "live-rich.wav").writeBytes(pcmToWav(ByteArray(32_000 * 2), 16_000))
        MicBuild.read(ctx, Intent().putExtra("mic_wav", "live-rich.wav"))
    }

    @After fun down() {
        if (::vm.isInitialized) page.runOnIdle { vm.end() }
        ctx.stopService(Intent(ctx, LiveService::class.java))
        MicBuild.read(ctx, Intent().putExtra("mic_wav", ""))
        window(1f, null, null, UiAutomation.ROTATION_UNFREEZE)
        media.forEach { runCatching { it.delete() } }
        media.clear()
        server.shutdown()
        Prefs.get(ctx).update { before }
    }

    private fun shell(cmd: String) =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }

    private fun waitFor(what: String, timeoutMs: Long = 15_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!check()) {
            check(SystemClock.uptimeMillis() < end) { "Timed out waiting for $what" }
            SystemClock.sleep(40)
        }
    }

    private fun window(font: Float, size: String?, density: Int?, turn: Int) {
        shell("wm size ${size ?: "reset"}")
        shell("wm density ${density ?: "reset"}")
        shell("settings put system font_scale $font")
        inst.uiAutomation.setRotation(turn)
        waitFor("the window") {
            ctx.resources.configuration.let { c ->
                abs(c.fontScale - font) < 0.05f &&
                    c.densityDpi == (density ?: shell("wm density").lineSequence().first().substringAfter(": ").trim().toInt()) &&
                    (turn != UiAutomation.ROTATION_FREEZE_90 || c.screenWidthDp > c.screenHeightDp)
            }
        }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        if (!shots) return
        runCatching { inst.uiAutomation.waitForIdle(300, 3_000) }
        inst.uiAutomation.takeScreenshot().recycle()
        lateinit var b: Bitmap
        waitFor("the page in $name") {
            b = inst.uiAutomation.takeScreenshot()
            b.getPixel(8, b.height / 2).let { it and 0xFFFFFF != 0 }
        }
        File(ctx.getExternalFilesDir(null), "live-rich-shots").apply { mkdirs() }
            .resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun samplePng(name: String, w: Int, h: Int, color: Int): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(color)
        val p = Paint().apply { this.color = Color.WHITE; strokeWidth = 10f }
        c.drawRect(24f, 24f, (w - 24).toFloat(), (h - 24).toFloat(), p.apply { style = Paint.Style.STROKE })
        c.drawCircle(w / 2f, h / 2f, minOf(w, h) / 4f, Paint().apply { this.color = Color.argb(220, 245, 178, 27) })
        val f = File(ctx.filesDir, "rich-shot-$name.png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        media += f
        return f
    }

    private fun open(look: Boolean = true, setup: (LiveVm) -> Unit = {}) {
        page.runOnIdle { vm = LiveVm(app).also(setup) }
        page.setContent { view = LocalView.current; CabooseTheme("dark") { LiveScreen(vm, look = look, onService = {}, onEnd = { _, _ -> }) } }
        waitFor("Live to listen") { vm.phase.value == LivePhase.Listening }
        vm.cards.mouth = { true }
    }

    private fun show(block: LiveVm.() -> Unit) {
        page.runOnIdle { vm.block() }
        page.waitForIdle()
    }

    private fun box(desc: String): Rect = page.onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
    private val controls = listOf("Mute microphone", "End live session", "Camera")

    private fun asks(id: String, words: String) = CompletableDeferred<Boolean>().also { d ->
        runBlocking { vm.cards.ask(AgentEvent.Gate(ToolStep(id, "reminder.add", "{}", "waiting", risk = "phone"), words, d, tool = "reminder_add", own = "reminder_add")) }
        page.waitForIdle()
    }

    @Test fun normalStatesAndViewerAndStop() {
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_0)
        open()
        val sq = samplePng("square", 512, 512, Color.rgb(42, 86, 128))
        val p1 = samplePng("take1", 640, 480, Color.rgb(66, 98, 72))
        val p2 = samplePng("take2", 640, 360, Color.rgb(122, 68, 52))
        val p3 = samplePng("take3", 360, 640, Color.rgb(92, 64, 120))
        val p4 = samplePng("take4", 512, 512, Color.rgb(70, 70, 110))

        // (a) No words yet + working row.
        val t1 = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Thinking
            heard.value = "Show me an image of a puppy."
            said.value = ""
            saying.value = ""
            val step = ToolStep("i1", "image.generate", "{}", "running", risk = "remote")
            steps.value = listOf(step)
            rich.onSteps(t1, listOf(step))
        }
        waitFor("working row") { page.onAllNodesWithTag("live-working-row").fetchSemanticsNodes().isNotEmpty() }
        shot("normal-a-working-no-words")
        assertEquals("running step line hidden", 0, page.onAllNodesWithText("Draw an image", substring = true).fetchSemanticsNodes().size)
        val buttonsAtStart = controls.map(::box)
        val wordsTopAtWork = page.onNodeWithTag("live-words").fetchSemanticsNode().boundsInRoot.top

        // (b) Answer words + working row.
        show {
            phase.value = LivePhase.Speaking
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
        }
        shot("normal-b-working-with-words")
        assertEquals(buttonsAtStart, controls.map(::box))
        assertEquals(wordsTopAtWork, page.onNodeWithTag("live-words").fetchSemanticsNode().boundsInRoot.top, 1f)

        // (c) Picture card replaces working row in place, no technical model label.
        show {
            rich.onImage(t1, AgentEvent.Image(sq.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 1L)
            steps.value = listOf(ToolStep("i1", "image.generate", "{}", "done", risk = "remote"))
        }
        page.onNodeWithTag("live-picture-card").assertIsDisplayed()
        assertEquals(0, page.onAllNodesWithText("image-nsfw").fetchSemanticsNodes().size)
        assertEquals(0, page.onAllNodesWithText("Draw an image", substring = true).fetchSemanticsNodes().size)
        assertEquals(buttonsAtStart, controls.map(::box))
        assertEquals(wordsTopAtWork, page.onNodeWithTag("live-words").fetchSemanticsNode().boundsInRoot.top, 1f)
        page.onNodeWithContentDescription("Generated image. A cute puppy.").assertIsDisplayed()
        shot("normal-c-picture-card")

        // Open viewer from Live, close returns to Live unchanged.
        page.onNodeWithTag("live-picture-card").performClick()
        page.onNodeWithContentDescription("Close").assertIsDisplayed()
        shot("viewer-open-single")
        page.onNodeWithContentDescription("Close").performClick()
        page.onNodeWithTag("live-picture-card").assertIsDisplayed()

        // (d) Multi-image badge "1 of 4" and paging through all 4 takes.
        val t2 = vm.rich.beginTurn()
        val tiles = Tiles.encode(listOf(p1, p2, p3, p4).map { Tile(Tile.READY, it.absolutePath) })
        show {
            rich.onImage(t2, AgentEvent.Image("", "A cute puppy", "image-nsfw", "", tiles = tiles), messageId = 2L)
        }
        page.onNodeWithTag("live-picture-badge", useUnmergedTree = true).assertIsDisplayed()
        page.onNodeWithContentDescription("Generated images, 1 of 4. A cute puppy.").assertIsDisplayed()
        // (g) Older picture folded to compact row above newer picture card.
        page.onNodeWithTag("live-picture-compact").assertIsDisplayed()
        shot("normal-d-multi-and-g-older-compact")

        page.onNodeWithTag("live-picture-card").performClick()
        page.onNodeWithText("1 of 4").assertIsDisplayed()
        repeat(3) {
            page.onNodeWithContentDescription("Close").assertIsDisplayed()
            page.onRootNodeSwipeLeft()
        }
        page.onNodeWithText("4 of 4").assertIsDisplayed()
        shot("viewer-page-4-of-4")
        page.onNodeWithContentDescription("Close").performClick()

        // (f) Failed row.
        val t3 = vm.rich.beginTurn()
        show {
            rich.onSteps(t3, listOf(ToolStep("i3", "image.generate", "{}", "failed", result = "Server error")))
        }
        page.onNodeWithTag("live-picture-failed").assertIsDisplayed()
        page.onNodeWithContentDescription("No image was made. Ask again to try.").assertIsDisplayed()
        shot("normal-f-failed")

        // (h) Chart result row opens ChartLarge and closes back to Live.
        val chartJson = UiShow.Turn().handle(
            """{"type":"chart","title":"Electricity","alt":"Highest Mar, 340 kWh","x":["Jan","Feb","Mar"],"y":[120,210,340]}""",
            emptyList(),
        ).stored
        val t4 = vm.rich.beginTurn()
        show { rich.onCard(t4, AgentEvent.Card(chartJson, null), explicitStepId = "c1") }
        page.onNodeWithContentDescription("Chart \u00b7 Electricity. Highest Mar, 340 kWh.").assertIsDisplayed()
        shot("normal-h-chart-result-row")
        page.onNodeWithTag("live-result-row").performClick()
        page.onNodeWithContentDescription("Close").assertIsDisplayed()
        page.onNodeWithContentDescription("Close").performClick()
        page.onNodeWithContentDescription("Chart \u00b7 Electricity. Highest Mar, 340 kWh.").assertIsDisplayed()

        // (i) Ask card pinned on buttons closes viewer and leaves compact picture row above it.
        val t5 = vm.rich.beginTurn()
        show { rich.onImage(t5, AgentEvent.Image(sq.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 5L) }
        page.onNodeWithTag("live-picture-card").performClick()
        page.onNodeWithContentDescription("Close").assertIsDisplayed()
        val yes = asks("a1", "Remind you: Water the plants\nToday, 18:00\nCaboose shows a notice then.")
        waitFor("viewer closed by ask") { page.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isEmpty() }
        shot("normal-i-ask-over-compact")
        yes.complete(false)

        // Stop cancels turn work without ending Live, then late image is discarded.
        val t6 = vm.rich.beginTurn()
        var cancelled = false
        vm.registerTurnCancel(t6) { cancelled = true }
        show {
            val step = ToolStep("i6", "image.generate", "{}", "running", risk = "remote")
            steps.value = listOf(step)
            rich.onSteps(t6, listOf(step))
        }
        waitFor("stop button") { page.onAllNodesWithTag("live-working-stop").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Stop drawing").performClick()
        assertTrue(cancelled)
        page.onNodeWithText(LiveRich.STOPPING).assertIsDisplayed()
        show { rich.onImage(t6, AgentEvent.Image(sq.absolutePath, "Late puppy", "image-nsfw", ""), messageId = 6L) }
        show { rich.finishStop(t6) }
        page.onNodeWithText(LiveRich.STOPPED).assertIsDisplayed()
        assertEquals(0, page.onAllNodesWithText("Draw an image", substring = true).fetchSemanticsNodes().size)
        shot("normal-stop-stopped")
        waitFor("stopped row cleared", timeoutMs = 5_000) {
            page.onAllNodesWithTag("live-working-row").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, page.onAllNodesWithText("Draw an image", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, page.onAllNodesWithContentDescription("Late puppy", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun compactFallback() {
        val wide = samplePng("compact-only", 800, 450, Color.rgb(48, 92, 64))
        window(1f, "720x980", 320, UiAutomation.ROTATION_FREEZE_0)
        open(look = false)
        val t = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Speaking
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
            rich.onImage(t, AgentEvent.Image(wide.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 30L)
        }
        page.onNodeWithTag("live-picture-compact").assertIsDisplayed()
        assertEquals(0, page.onAllNodesWithTag("live-picture-card").fetchSemanticsNodes().size)
        shot("normal-e-compact-fallback")
    }

    @Test fun reducedMotionStates() {
        val sq = samplePng("reduced-sq", 512, 512, Color.rgb(42, 86, 128))
        val prev = shell("settings get global animator_duration_scale").trim().takeIf { it.isNotEmpty() && it != "null" } ?: "1"
        try {
            shell("settings put global animator_duration_scale 0")
            window(1f, null, null, UiAutomation.ROTATION_FREEZE_0)
            open()
            val t = vm.rich.beginTurn()
            show {
                phase.value = LivePhase.Thinking
                heard.value = "Show me an image of a puppy."
                val step = ToolStep("r1", "image.generate", "{}", "running", risk = "remote")
                steps.value = listOf(step)
                rich.onSteps(t, listOf(step))
            }
            waitFor("working row reduced motion") { page.onAllNodesWithTag("live-working-row").fetchSemanticsNodes().isNotEmpty() }
            shot("reduced-motion-working")
            show {
                phase.value = LivePhase.Speaking
                said.value = "Here is the image of a puppy."
                saying.value = "Here is the image of a puppy."
                rich.onImage(t, AgentEvent.Image(sq.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 31L)
                steps.value = listOf(ToolStep("r1", "image.generate", "{}", "done", risk = "remote"))
            }
            page.onNodeWithTag("live-picture-card").assertIsDisplayed()
            shot("reduced-motion-picture")
        } finally {
            shell("settings put global animator_duration_scale $prev")
        }
    }

    @Test fun fitAspectShapes() {
        val shapes = listOf(
            "1x1" to samplePng("fit-1x1", 512, 512, Color.rgb(42, 86, 128)),
            "4x3" to samplePng("fit-4x3", 640, 480, Color.rgb(66, 98, 72)),
            "16x9" to samplePng("fit-16x9", 800, 450, Color.rgb(122, 68, 52)),
            "portrait" to samplePng("fit-portrait", 360, 640, Color.rgb(92, 64, 120)),
        )
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_0)
        open()
        var cardHeight = -1f
        shapes.forEachIndexed { idx, (label, file) ->
            val t = vm.rich.beginTurn()
            show {
                phase.value = LivePhase.Speaking
                said.value = "Here is the image of a puppy."
                saying.value = "Here is the image of a puppy."
                rich.onImage(t, AgentEvent.Image(file.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 40L + idx)
            }
            page.onNodeWithTag("live-picture-card").assertIsDisplayed()
            val h = page.onNodeWithTag("live-picture-card").fetchSemanticsNode().boundsInRoot.height
            if (cardHeight < 0f) cardHeight = h else assertEquals("fixed frame height for $label", cardHeight, h, 1f)
            shot("fit-$label")
        }
    }

    @Test fun temporaryChat() {
        val sq = samplePng("temp-sq", 512, 512, Color.rgb(42, 86, 128))
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_0)
        open { it.about(TalkIn(AppDb.get(ctx), Agent(app), Turn(temporary = true), title = "", began = {})) }
        page.onNodeWithText("In your temporary chat").assertIsDisplayed()
        val t = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Speaking
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
            rich.onImage(t, AgentEvent.Image(sq.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 50L)
        }
        page.onNodeWithTag("live-picture-card").performClick()
        page.onNodeWithContentDescription("Close").assertIsDisplayed()
        assertEquals(0, page.onAllNodesWithText("Save").fetchSemanticsNodes().size)
        shot("temporary-viewer-no-save")
        page.onNodeWithContentDescription("Close").performClick()
    }

    @Test fun lockedPicture() {
        val lockedFile = samplePng("locked-sq", 512, 512, Color.rgb(120, 48, 48))
        val prevLock = Prefs.get(ctx).value.lockOn
        var setPin = false
        try {
            if (!AppLock.hasScreenLock(ctx)) {
                shell("locksettings set-pin 1379")
                setPin = true
            }
            assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx))
            Prefs.get(ctx).update { it.copy(lockOn = true) }
            AppLock.forgetOpen()
            runBlocking { PrivatePapers.say(ctx, listOf(PrivatePapers.key(lockedFile)), true) }
            window(1f, null, null, UiAutomation.ROTATION_FREEZE_0)
            open()
            val tl = vm.rich.beginTurn()
            show {
                phase.value = LivePhase.Speaking
                said.value = "Here is the image of a puppy."
                saying.value = "Here is the image of a puppy."
                rich.onImage(tl, AgentEvent.Image(lockedFile.absolutePath, "Hidden caption", "image-nsfw", ""), messageId = 51L)
            }
            page.onNodeWithContentDescription(PrivateWords.PHOTO).assertIsDisplayed()
            assertEquals(0, page.onAllNodesWithText("Hidden caption").fetchSemanticsNodes().size)
            shot("normal-locked-picture")
        } finally {
            runBlocking { PrivatePapers.say(ctx, listOf(PrivatePapers.key(lockedFile)), false) }
            Prefs.get(ctx).update { it.copy(lockOn = prevLock) }
            AppLock.forgetOpen()
            if (setPin) shell("locksettings clear --old 1379")
        }
    }

    @Test fun largest() {
        val wide = samplePng("wide-large", 800, 450, Color.rgb(48, 92, 64))
        window(2f, "1080x2340", 480, UiAutomation.ROTATION_FREEZE_0)
        open()
        val t1 = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Speaking
            heard.value = "Show me an image of a puppy."
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
            rich.onSteps(t1, listOf(ToolStep("l1", "image.generate", "{}", "running", risk = "remote")))
        }
        waitFor("working row large") { page.onAllNodesWithTag("live-working-row").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithTag("live-working-row").performScrollTo().assertIsDisplayed()
        shot("largest-working")
        show { rich.onImage(t1, AgentEvent.Image(wide.absolutePath, "A cute puppy sitting by the window", "image-nsfw", ""), messageId = 20L) }
        page.onNodeWithTag("live-picture-card").performScrollTo().assertIsDisplayed()
        shot("largest-picture")
    }

    @Test fun smallWindow() {
        val wide = samplePng("wide-small", 800, 450, Color.rgb(48, 92, 64))
        window(1f, "720x1280", 320, UiAutomation.ROTATION_FREEZE_0)
        open()
        val t2 = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Speaking
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
            rich.onImage(t2, AgentEvent.Image(wide.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 21L)
        }
        shot("small-picture")
    }

    @Test fun landscape() {
        val wide = samplePng("wide-side", 800, 450, Color.rgb(48, 92, 64))
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_90)
        open()
        val t3 = vm.rich.beginTurn()
        show {
            phase.value = LivePhase.Speaking
            said.value = "Here is the image of a puppy."
            saying.value = "Here is the image of a puppy."
            rich.onImage(t3, AgentEvent.Image(wide.absolutePath, "A cute puppy", "image-nsfw", ""), messageId = 22L)
        }
        shot("landscape-picture")
        page.onNodeWithContentDescription("Camera").performClick()
        waitFor("camera preview") { page.onAllNodesWithContentDescription("Camera preview").fetchSemanticsNodes().isNotEmpty() }
        shot("landscape-camera-picture")
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootNodeSwipeLeft() {
        val node = onAllNodesWithContentDescription("Close").fetchSemanticsNodes().first()
        val y = (node.boundsInRoot.bottom + ctx.resources.displayMetrics.heightPixels / 2f)
        inst.uiAutomation.executeShellCommand(
            "input swipe ${(ctx.resources.displayMetrics.widthPixels * 0.85f).toInt()} ${y.toInt()} ${(ctx.resources.displayMetrics.widthPixels * 0.15f).toInt()} ${y.toInt()} 200",
        ).close()
        waitForIdle()
    }
}
