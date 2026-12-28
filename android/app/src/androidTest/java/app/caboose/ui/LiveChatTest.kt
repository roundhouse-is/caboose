package app.caboose.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.LiveService
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.agent.Catalog
import app.caboose.audio.REC_RATE
import app.caboose.net.parseList
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import java.io.File
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Live on a server that lists only chat models: one on chat completions, one only on Responses. The phone hears a recorded 16 kHz clip
 * with the stand-in ear, the chat model answers in a stream, the phone's own voice speaks, and the turn is in the chat.
 */
class LiveChatTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val prefs get() = Prefs.get(ctx)
    private val server = MockWebServer()
    private val paths: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var current: ActivityScenario<MainActivity>? = null

    private val earWords = "How long is the platform?"
    private val answer = "The platform is long and it has a roof over the middle."
    private val models = """{"object":"list","data":[
        {"id":"chat-a","type":"chat","supported_parameters":["tools"],"modalities":{"input":["text"],"output":["text"]}},
        {"id":"codex-r","type":"chat","supported_parameters":["tools"],"modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}
    ]}"""

    @Before fun up() {
        shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}")
        shell("pm grant ${ctx.packageName} android.permission.POST_NOTIFICATIONS")
        PhoneEar.dir(ctx).deleteRecursively()
        ctx.getSharedPreferences("phone_ear", Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                val body = runCatching { request.body.readUtf8() }.getOrDefault("")
                paths += path
                if (path == "/v1/responses" || path == "/v1/chat/completions") bodies += body
                return when (path) {
                    "/v1/models" -> MockResponse().setResponseCode(200).setBody(models)
                    "/m/words.txt" -> MockResponse().setResponseCode(200).setBody(earWords)
                    "/v1/chat/completions" -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody(chatStream())
                    "/v1/responses" -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody(responsesStream())
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }
        server.start()
    }

    @After fun down() {
        current?.close(); current = null
        ctx.stopService(Intent(ctx, LiveService::class.java))
        server.close()
        PhoneEar.hold(false)
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
    }

    private fun chatStream(): String {
        val first = "The platform is long "
        val last = "and it has a roof over the middle."
        return listOf(
            """data: {"choices":[{"delta":{"content":"$first"}}]}""",
            """data: {"choices":[{"delta":{"content":"$last"}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            "data: [DONE]",
        ).joinToString("\n\n", postfix = "\n\n")
    }

    private fun responsesStream(): String {
        val first = "The platform is long "
        val last = "and it has a roof over the middle."
        return listOf(
            """data: {"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"$first"}""",
            """data: {"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"$last"}""",
            """data: {"type":"response.completed","response":{"model":"codex-r","usage":{"input_tokens":12,"output_tokens":9}}}""",
        ).joinToString("\n\n", postfix = "\n\n")
    }

    private fun shell(cmd: String) {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes() }
    }

    private fun wav(): File {
        PhoneVoice.attach(ctx)
        runBlocking { PhoneVoice.look().join() }
        val voice = PhoneVoice.voices.value.firstOrNull { it.language == "en" } ?: PhoneVoice.voices.value.firstOrNull()
        val pcm16k = if (voice != null) {
            val (pcm, rate) = runBlocking { PhoneVoice.speech("How long is the platform?", voice.locale, emptyMap()) }
            fun at(i: Int) = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
            val n = (pcm.size / 2L * REC_RATE / rate).toInt()
            ByteArray(2 * n).also { out -> for (i in 0 until n) at((i.toLong() * rate / REC_RATE).toInt()).toInt().let { v -> out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte() } }
        } else {
            // A tone at the pace of speech, for a phone that has no voice to make the clip.
            val n = REC_RATE * 2
            ByteArray(2 * n).also { out ->
                for (i in 0 until n) {
                    val burst = (i / (REC_RATE / 8)) % 2 == 0
                    val v = if (burst) (12000 * kotlin.math.sin(2 * Math.PI * 180 * i / REC_RATE)).toInt() else 0
                    out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte()
                }
            }
        }
        return File(ctx.filesDir, "live-chat-test.wav").apply { writeBytes(pcmToWav(pcm16k, REC_RATE)) }
    }

    private fun seed(url: String, model: String) {
        val list = parseList(models)!!.copy(url = url, at = System.currentTimeMillis())
        Catalog.put(ModelServer.FIRST, list, keep = false)
        prefs.update {
            Settings(
                servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")),
                jobs = mapOf(ModelJob.Chat to JobPick("", model)),
                onboarded = true, restored = false, connectedLine = false, theme = "light",
                autoMode = false, memOn = false, instructions = "",
            )
        }
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
    }

    private fun waitFor(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(50)
        }
        error("Timed out waiting for $what")
    }

    /** The app opens on the chat list; a new chat is one tap away, and Live and Settings are on the list. */
    private fun newChatButton() = rule.onAllNodes(hasText("New chat", ignoreCase = true) or hasContentDescription("New chat"))
    private fun openNewChat() {
        // At large text the list keeps New chat in its menu.
        val menu = rule.onAllNodesWithContentDescription("More for Chats")
        rule.waitUntil(30_000) { newChatButton().fetchSemanticsNodes().isNotEmpty() || menu.fetchSemanticsNodes().isNotEmpty() }
        if (newChatButton().fetchSemanticsNodes().isEmpty()) {
            menu.onFirst().performClick()
            rule.waitUntil(30_000) { newChatButton().fetchSemanticsNodes().isNotEmpty() }
        }
        newChatButton().onFirst().performClick()
    }
    private fun backToChats() {
        val back = rule.onAllNodesWithContentDescription("Back to chats")
        rule.waitUntil(30_000) { back.fetchSemanticsNodes().isNotEmpty() }
        back.onFirst().performClick()
        rule.waitUntil(30_000) { back.fetchSemanticsNodes().isEmpty() && (newChatButton().fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithContentDescription("More for Chats").fetchSemanticsNodes().isNotEmpty()) }
    }
    private fun waitText(text: String, substring: Boolean = false, ignoreCase: Boolean = true, timeout: Long = 30_000) =
        waitFor("text $text", timeout) { rule.onAllNodesWithText(text, substring = substring, ignoreCase = ignoreCase).fetchSemanticsNodes().isNotEmpty() }
    private fun waitDesc(desc: String, timeout: Long = 30_000) =
        waitFor("description $desc", timeout) { rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty() }
    private fun waitPath(path: String, timeout: Long = 30_000) = waitFor("request $path", timeout) { paths.contains(path) }
    private fun tab(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label }
    })

    private fun runLive(model: String, route: String) {
        val wav = wav()
        val url = server.url("/").toString().trimEnd('/')
        seed(url, model)
        val intent = Intent().setClassName(ctx, DoorBuild.DOOR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("ear_fit", "ok")
            .putExtra("ear_url", "$url/m/")
            .putExtra("mic_wav", wav.absolutePath)
        current = ActivityScenario.launch(intent)
        waitFor("window") {
            var on = false
            runCatching { current?.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            on
        }
        openNewChat()
        waitDesc("Dictate")
        backToChats()
        waitFor("Live tab") { tab("Live").fetchSemanticsNodes().isNotEmpty() }
        tab("Live").onFirst().performClick()
        // The ear is not downloaded yet, so its download is offered, with the other way beside it.
        waitText("How should Caboose listen?")
        // A phone on mobile data is asked about that first. Which network an emulator has can change while tests run.
        val load = rule.onAllNodes(hasText("Download 672 MB") or hasText("Use mobile data"))
        waitFor("the download") { load.fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithText("Add a voice service").fetchSemanticsNodes().isNotEmpty())
        assertFalse("nothing is fetched before the tap", paths.contains("/m/words.txt"))
        load.onFirst().performClick()
        waitPath("/m/words.txt")
        waitText("Start talking", timeout = 30_000)
        rule.onAllNodesWithText("Start talking").onFirst().performClick()
        waitText("SPEAKING", timeout = 30_000)
        waitText(answer, substring = true, ignoreCase = true, timeout = 30_000)
        waitPath(route)
        assertFalse("the phone's voice speaks, not the server", paths.contains("/v1/audio/speech"))
        assertFalse("the phone hears, not the server", paths.contains("/v1/audio/transcriptions"))
        assertFalse("the model that was not chosen is not asked", paths.contains(if (route == "/v1/responses") "/v1/chat/completions" else "/v1/responses"))
        assertTrue("the chat model got the words heard: $bodies", bodies.any { it.contains("How long is the platform?") })
        waitDesc("End live session")
        rule.onAllNodesWithContentDescription("End live session").onFirst().performClick()
        // A talk from the tab lands on Chats, its saved row marked. Opening it shows both sides of the turn.
        waitText("CHATS")
        waitText("How long is the platform?")
        rule.onAllNodesWithText("How long is the platform?").onFirst().performClick()
        waitText(answer, substring = true, timeout = 30_000)
        waitText("How long is the platform?")
        val messages = runBlocking { AppDb.get(app).dao().allConversations().single().let { AppDb.get(app).dao().messagesOnce(it.id) } }
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals("How long is the platform?", messages.first().content)
        assertEquals(answer, messages.last().content)
    }

    @Test fun aChatCompletionsModelAnswersLiveAndThePhoneSpeaks() = runLive("chat-a", "/v1/chat/completions")

}
