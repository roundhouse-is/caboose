package app.caboose.ui

import android.Manifest
import android.app.Application
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.MockWebServer
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolStep
import app.caboose.audio.MicBuild
import app.caboose.audio.pcmToWav
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.weather.WeatherBuild
import app.caboose.weather.WeatherTool
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The room of Live: the buttons, the head and the first line of an answer stay where they are while words and cards come and go, and a card
 * that asks shows its buttons whole. The talk is put on the screen piece by piece, so each state rests for its picture. Invented data.
 */
class LiveRoomShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private lateinit var before: Settings
    private lateinit var vm: LiveVm

    @Before fun up() {
        before = Prefs.get(ctx).value
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, "android.permission.POST_NOTIFICATIONS").forEach { shell("pm grant ${ctx.packageName} $it") }
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404).setBody("{}") }
        server.start()
        Prefs.get(ctx).update { Settings(servers = listOf(ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'), "Local")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false, connectedLine = false, memOn = false, phoneHearsTold = true, phoneSpeaksTold = true) }
        // Nobody speaks.
        File(ctx.filesDir, "live-room.wav").writeBytes(pcmToWav(ByteArray(32_000 * 2), 16_000))
        MicBuild.read(ctx, Intent().putExtra("mic_wav", "live-room.wav"))
    }
    @After fun down() {
        if (::vm.isInitialized) page.runOnIdle { vm.end() }
        ctx.stopService(Intent(ctx, LiveService::class.java))
        MicBuild.read(ctx, Intent().putExtra("mic_wav", ""))
        window(1f, null, null, UiAutomation.ROTATION_UNFREEZE)
        server.shutdown(); Prefs.get(ctx).update { before }
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    private fun waitFor(what: String, check: () -> Boolean) { val end = SystemClock.uptimeMillis() + 15_000; while (!check()) { check(SystemClock.uptimeMillis() < end) { "Timed out waiting for $what" }; SystemClock.sleep(40) } }
    private fun window(font: Float, size: String?, density: Int?, turn: Int) {
        shell("wm size ${size ?: "reset"}"); shell("wm density ${density ?: "reset"}"); shell("settings put system font_scale $font"); inst.uiAutomation.setRotation(turn)
        waitFor("the window") { ctx.resources.configuration.let { c -> abs(c.fontScale - font) < 0.05f && c.densityDpi == (density ?: shell("wm density").lineSequence().first().substringAfter(": ").trim().toInt()) && (turn != UiAutomation.ROTATION_FREEZE_90 || c.screenWidthDp > c.screenHeightDp) } }
    }
    private fun shot(name: String) {
        page.waitForIdle()
        if (!shots) return
        runCatching { inst.uiAutomation.waitForIdle(300, 3_000) }; inst.uiAutomation.takeScreenshot().recycle()
        // A page that starts while the window still changes can stay black on the emulator: a picture without its ground is none.
        lateinit var b: Bitmap
        waitFor("the page in the picture $name") { b = inst.uiAutomation.takeScreenshot(); b.getPixel(8, b.height / 2).let { it and 0xFFFFFF != 0 } }
        File(ctx.getExternalFilesDir(null), "live-room-shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open() {
        page.runOnIdle { vm = LiveVm(app) }
        page.setContent { CabooseTheme("light") { LiveScreen(vm, look = true, onService = {}, onEnd = { _, _ -> }) } }
        waitFor("Live to listen") { vm.phase.value == LivePhase.Listening }
        // The app would say the question of a card itself.
        vm.cards.mouth = { true }
    }
    private fun show(block: LiveVm.() -> Unit) { page.runOnIdle { vm.block() }; page.waitForIdle() }
    private fun say(phase: LivePhase, heard: String, words: String = "") = show { this.phase.value = phase; this.heard.value = heard; said.value = words; saying.value = words }
    private fun reminder(id: String, status: String) = ToolStep(id, "reminder.add", "{}", status, risk = "phone", decision = if (status == "done") "once" else "")
    private fun asks(id: String, words: String) = CompletableDeferred<Boolean>().also { d ->
        runBlocking { vm.cards.ask(AgentEvent.Gate(reminder(id, "waiting"), words, d, tool = "reminder_add", own = "reminder_add")) }; page.waitForIdle()
    }

    private fun box(name: String): Rect = page.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot
    /** All of it is on the screen, and nothing cuts through it. */
    private fun whole(text: String) = page.onAllNodesWithText(text).fetchSemanticsNodes().last().let { n -> assertTrue("$text is cut: ${n.boundsInRoot}, ${n.size}", n.size.height > 0 && n.boundsInRoot.height >= n.size.height - 1) }
    /** What the yes is for stands over the buttons. In the largest text an arrow says that more is below, and goes there. */
    private fun toldWhole(time: String, big: Boolean) {
        if (!big) return whole(time)
        if (page.onAllNodesWithContentDescription("More below").fetchSemanticsNodes().isEmpty()) { whole(time); return whole("Always for this tool") }
        val more = page.onNodeWithContentDescription("More below").assertIsDisplayed()
        assertTrue("the arrow is over the buttons", box("More below").bottom <= page.onNodeWithText("Allow once").fetchSemanticsNode().boundsInRoot.top + 1)
        more.performClick(); page.waitForIdle(); page.onNodeWithText("Always for this tool").assertIsDisplayed(); whole("Allow once")
        page.onNodeWithText(time).performScrollTo(); whole(time)
    }
    private val controls = listOf("Mute microphone", "End live session", "Camera")
    private lateinit var rest: List<Rect>
    private var answer = 0f
    /** The buttons are where they were at the start, round, and the answer begins where the first one began.
     *  Where a small phone has no room for the turntable beside a question, the first line goes up, and the picture of the camera is higher than the turntable. */
    private fun still(state: String, words: Boolean = true) {
        assertEquals("the buttons: $state", rest, controls.map(::box)); controls.map(::box).forEach { assertEquals("round: $state", it.width, it.height, 1f) }
        if (!words) return
        // Where a card that asks needs all of the room there are no words.
        val top = page.onNodeWithTag("live-words").fetchSemanticsNode().boundsInRoot.takeIf { it.height > 0f }?.top ?: return
        if (answer == 0f) answer = top else assertEquals("the first line: $state", answer, top, 1f)
    }

    private val weather = listOf(ToolStep("w1", WeatherTool.LABEL, "{}", "done", "", 420, weather = WeatherBuild.card()))
    private val asked = "Will it stay dry in Ostrelde today?"
    private val told = "It is four degrees in Ostrelde with light rain, and it feels like one. After two it stays dry, and tomorrow is a little warmer."
    private val question = "Shall I remind you to water the plants, today at six?"
    private val long = "The first train leaves at eight and takes two hours. You change once, in Ostrelde, and have twelve minutes for it. The later one is direct but takes longer, and it costs nine euros more. If you want a seat by the window, take the first one, because the later one is nearly full. Both have a place for your bicycle, and you can still change the booking for free until Thursday evening. On the way back the last train goes at half past six, and it is the only one in the evening that does not stop everywhere. I would take the one before it, at ten to five, because the change is easier then. It is often a few minutes late, but the other one waits for it. Both are in your chat, with the times and the prices. Shall I look at the way back in detail?"

    /** The whole talk in one window. [tag] names the pictures. [fixed] is false in the largest text, where a line can go from under the head. */
    private fun talk(tag: String, big: Boolean = false, short: Boolean = false) {
        open(); shot("$tag-1-start"); rest = controls.map(::box); still("start", words = false)
        whole("Say something"); page.onNodeWithText("Goes on with the screen off.").assertExists()
        say(LivePhase.Thinking, asked); shot("$tag-2-heard"); still("heard")
        assertEquals("the line about the screen is gone", 0, page.onAllNodesWithText("Goes on with the screen off.").fetchSemanticsNodes().size)
        val dial = if (big || short) null else page.onNodeWithTag("live-dial").fetchSemanticsNode().boundsInRoot
        for (n in listOf(40, 80, told.length)) { say(LivePhase.Speaking, asked, told.take(n)); still("$n letters") }
        show { steps.value = weather }; shot("$tag-3-weather"); still("the weather")
        // A small window keeps two lines of it in sight over the card.
        if (tag == "normal") whole(told)
        if (!short && !big) { page.onNodeWithTag("weather-card").assertExists(); whole("Next hours and 6 days") }
        // In the largest text the weather is under the words, and all of it is reached by scrolling.
        if (big) {
            page.onNodeWithText("Next hours and 6 days").performScrollTo().assertIsDisplayed().performClick(); page.onNodeWithText("COMING DAYS").performScrollTo().assertIsDisplayed()
            shot("$tag-3-weather-open"); still("the weather is open", words = false)
        }
        assertEquals("no word that opens a step", 0, page.onAllNodesWithText("show").fetchSemanticsNodes().size)
        show { steps.value = emptyList() }
        // Words that come one after the other, longer than the room.
        for (n in listOf(60, 200, 420, long.length)) { say(LivePhase.Speaking, "How do I get to Ostrelde on Friday?", long.take(n)); still("a long answer, $n letters") }
        shot("$tag-4-long")
        fun at() = page.onNodeWithTag("live-answer").fetchSemanticsNode().boundsInRoot.let { page.onAllNodes(androidx.compose.ui.test.hasScrollAction()).fetchSemanticsNodes().maxOf { n -> n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f } }
        assertTrue("it follows the end: ${at()}", at() > 0f)
        page.onNodeWithTag("live-words").performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.9f, durationMillis = 300) }; page.waitForIdle()
        val up = at(); say(LivePhase.Speaking, "How do I get to Ostrelde on Friday?", "$long I can."); assertEquals("who scrolls back is left alone", up, at(), 1f); shot("$tag-5-scrolled")

        say(LivePhase.Listening, "Then remind me at six to water the plants.", question)
        val yes = asks("r1", "Remind you: Water the plants\nToday, 18:00\nCaboose shows a notice then."); shot("$tag-6-asks"); still("it asks", words = tag != "small")
        whole("Not now"); whole("Allow once"); toldWhole("Today, 18:00", big)
        yes.complete(true); show { cards.stepped(listOf(reminder("r1", "done"))) }; say(LivePhase.Speaking, "Yes, please.", "It is set."); shot("$tag-7-done"); still("it is done"); whole("It is set.")
        val two = asks("r2", "Remind you: Take out the bins\nTomorrow, 07:00\nCaboose shows a notice then."); whole("Allow once"); still("the second asks", words = tag != "small")
        two.complete(true); show { cards.stepped(listOf(reminder("r2", "done"))) }; say(LivePhase.Listening, "And the bins, tomorrow at seven.", "Done. I will remind you tomorrow at seven."); shot("$tag-8-two"); still("two cards")
        if (dial != null) assertEquals("the turntable went once", dial, page.onNodeWithTag("live-dial").fetchSemanticsNode().boundsInRoot)
        page.onNodeWithContentDescription("Camera").performClick(); waitFor("the camera") { page.onAllNodesWithContentDescription("Camera preview").fetchSemanticsNodes().isNotEmpty() || big }
        page.waitForIdle(); still("the camera is on", words = !big && tag != "small")
        asks("r3", "Remind you: Call the dentist\nTomorrow, 15:00\nCaboose shows a notice then."); say(LivePhase.Listening, "And the dentist, tomorrow at three.", "Shall I remind you to call the dentist, tomorrow at three?")
        shot("$tag-9-camera"); whole("Not now"); whole("Allow once"); toldWhole("Tomorrow, 15:00", big); still("it asks beside the camera", words = false)
    }

    @Test fun normal() { window(1f, null, null, UiAutomation.ROTATION_FREEZE_0); talk("normal") }
    @Test fun smallPhone() { window(1f, "720x1280", 320, UiAutomation.ROTATION_FREEZE_0); talk("small") }
    @Test fun landscape() { window(1f, null, null, UiAutomation.ROTATION_FREEZE_90); talk("side", short = true) }
    @Test fun landscapeLargest() { window(2f, "1080x2340", 480, UiAutomation.ROTATION_FREEZE_90); talk("sidebig", big = true, short = true) }
    @Test fun largest() { window(2f, "1080x2340", 480, UiAutomation.ROTATION_FREEZE_0); talk("largest", big = true) }
    @Test fun largestSmall() { window(2f, null, 630, UiAutomation.ROTATION_FREEZE_0); talk("largest-small", big = true) }

    /** A screen reader goes from the head over the words and the card to the buttons, and hears nothing of the turntable. */
    @Test fun readInTheOrderOfTheScreen() {
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_0); open()
        say(LivePhase.Listening, "Then remind me at six to water the plants.", question); asks("r1", "Remind you: Water the plants\nToday, 18:00")
        val dial = page.onAllNodesWithTag("live-dial").fetchSemanticsNodes().single().config
        assertTrue("$dial", dial.getOrNull(SemanticsProperties.ContentDescription) == null && dial.getOrNull(SemanticsProperties.LiveRegion) == null && dial.getOrNull(SemanticsActions.OnClick) == null)
        assertRead(listOf("New chat", "LISTENING", "“Then remind me at six to water the plants.”", question, "Not now", "Allow once", "Mute microphone", "End live session", "Camera"))
    }
    /** Also when a long answer has scrolled from under the head. */
    @Test fun aLongAnswerIsReadInItsPlace() {
        window(1f, null, null, UiAutomation.ROTATION_FREEZE_0); open()
        for (n in listOf(60, long.length)) say(LivePhase.Listening, "How do I get to Ostrelde on Friday?", long.take(n))
        assertRead(listOf("New chat", "LISTENING", "“How do I get to Ostrelde on Friday?”", long, "Mute microphone", "End live session", "Camera"))
    }
    /** The order in which Compose hands the nodes to a screen reader: each names the one that comes after it. None is on while a test runs, so it is asked to work as if. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun assertRead(want: List<String>) {
        val root = page.onRoot().fetchSemanticsNode().root as ViewRootForTest
        page.runOnUiThread { root.forceAccessibilityForTesting(true) }; page.waitForIdle()
        val names = HashMap<Int, String>()
        fun walk(n: SemanticsNode) { n.config.let { c -> c.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: c.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } }?.let { names[n.id] = it }; n.children.forEach(::walk) }
        page.onRoot().fetchSemanticsNode().let(::walk)
        val next = page.runOnUiThread { HashMap<Int, Int>().also { m ->
            fun visit(n: SemanticsNode) { root.view.accessibilityNodeProvider.createAccessibilityNodeInfo(n.id)?.extras?.getInt("android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL", -1)?.takeIf { it != -1 }?.let { m[n.id] = it }; n.children.forEach(::visit) }
            visit(root.semanticsOwner.rootSemanticsNode)
        } }
        val read = (next.keys - next.values.toSet()).flatMap { generateSequence(it) { n -> next[n] }.take(next.size + 1).toList() }.mapNotNull { names[it] }
        assertEquals("$read", want, read.filter { it in want })
    }
}
