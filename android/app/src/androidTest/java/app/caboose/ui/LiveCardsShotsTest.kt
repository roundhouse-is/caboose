package app.caboose.ui

import android.Manifest
import android.app.Application
import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.CalendarContract
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.DoorBuild
import app.caboose.LiveService
import app.caboose.MainActivity
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.asks.CardChange
import app.caboose.asks.SpokenJudge
import app.caboose.asks.SpokenUndo
import app.caboose.audio.MicBuild
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseList
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A card in Live one at a time, from the question to the undo, all by voice: what the app says, what runs, and how it looks. */
class LiveCardsShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private val said = CopyOnWriteArrayList<String>()
    @Volatile private var words = ""
    @Volatile private var auto = false
    /** The server has a model that talks in one session. */
    @Volatile private var session = false
    @Volatile private var line: WebSocket? = null
    private val sent = CopyOnWriteArrayList<String>()
    private val tomorrow = LocalDate.now().plusDays(1)
    private var savedPrefs: Settings? = null
    private var current: ActivityScenario<MainActivity>? = null
    private val models = """{"object":"list","data":[
        {"id":"auto","owned_by":"roundhouse-alias","modality":"text"},{"id":"chat-a","modality":"text"},
        {"id":"talk-2b","name":"Talk 2B","modality":"text"},
        {"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"""

    private fun tone(ms: Int) = pcmToWav(ByteArray(32 * ms) { i -> if (i % 2 == 0) 0 else if (i / 320 % 2 == 0) 0x20 else -0x20 }, 16_000)
    private fun stream(delta: String, end: String = "stop") = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"$end\"}]}\n\ndata: [DONE]\n\n")
    private fun text(s: String) = stream("{\"content\":${JsonPrimitive(s)}}")

    /** The chat model of the test: it knows each request of the app by its own words. */
    private fun chat(body: String): MockResponse {
        fun has(s: String) = body.contains(JsonPrimitive(s).toString().trim('"').take(120))
        val yes = Regex("\\\\\"said\\\\\":\\\\\"(Yes|Send)").containsMatchIn(body)
        return when {
            has(SpokenJudge.SORT) -> text(if (yes) "yes" else if (body.contains("Make it four")) "change" else "nothing")
            has(SpokenJudge.AGREES) -> text(if (yes) "yes" else "no")
            has(SpokenJudge.REST) -> text("none")
            has(CardChange.EVENT) -> text("{\"start\":\"16:00\"}")
            has(CardChange.SYSTEM) -> text("{\"due\":\"${tomorrow}T16:00\"}")
            has(SpokenUndo.QUESTION) -> text(if (body.contains("\\\"said\\\":\\\"Undo that")) "yes" else "no")
            body.contains("Make it 16:15") && body.contains("\"stream\":true") -> if (body.contains("\"id\":\"c9\"")) text("The dentist is at quarter past four now.") else {
                val id = Regex("\\{id: ([^}]+)\\}").find(body)?.groupValues?.get(1)
                stream("""{"tool_calls":[{"index":0,"id":"c9","type":"function","function":{"name":"calendar_change","arguments":${JsonPrimitive("{\"changes\":[{\"id\":\"$id\",\"start\":\"${tomorrow}T16:15\"}]}")}}}]}""", "tool_calls")
            }
            body.contains("\"role\":\"tool\"") -> text(if (body.contains("Put the dentist")) "The dentist is in your calendar." else "The reminder is set.")
            body.contains("Remind me") && body.contains("\"stream\":true") -> stream("""{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"reminder_add","arguments":${JsonPrimitive("{\"title\":\"Call the dentist\",\"due\":\"${tomorrow}T15:00\"}")}}}]}""", "tool_calls")
            body.contains("Put the dentist") && body.contains("\"stream\":true") -> stream("""{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"calendar_add","arguments":${JsonPrimitive("{\"events\":[{\"title\":\"Dentist\",\"start\":\"${tomorrow}T15:00\",\"end\":\"${tomorrow}T16:00\"}]}")}}}]}""", "tool_calls")
            else -> text("Fine.")
        }
    }

    /** A model that talks: it hears the reminder once and asks Caboose for it. */
    private val talks = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { line = webSocket; webSocket.send("""{"type":"session.created","session":{"id":"s1"}}""") }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!text.contains("input_audio_buffer.append")) sent += text
            if (!text.contains("\"session.update\"")) return
            val wish = "Remind me tomorrow at three to call the dentist."
            listOf("""{"type":"session.updated","session":{"id":"s1","type":"realtime"}}""",
                """{"type":"input_audio_buffer.speech_started","item_id":"u1"}""", """{"type":"input_audio_buffer.speech_stopped","item_id":"u1"}""",
                """{"type":"conversation.item.input_audio_transcription.completed","item_id":"u1","transcript":"$wish"}""", """{"type":"response.created","response":{"id":"r1"}}""",
                """{"type":"response.done","response":{"id":"r1","status":"completed","output":[{"type":"function_call","call_id":"c1","name":"ask","arguments":${JsonPrimitive("{\"question\":\"$wish\"}")}}]}}""").forEach { webSocket.send(it) }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    @Before fun up() {
        savedPrefs = Prefs.get(ctx).value
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR, "android.permission.POST_NOTIFICATIONS").forEach { runCatching { shell("pm grant ${ctx.packageName} $it") } }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path.orEmpty().substringBefore('?')) {
                "/v1/realtime" -> if (line != null) MockResponse().setResponseCode(503) else MockResponse().withWebSocketUpgrade(talks)
                "/v1/models" -> MockResponse().setHeader("Content-Type", "application/json").setBody(models)
                "/v1/audio/transcriptions" -> MockResponse().setHeader("Content-Type", "application/json").setBody("{\"text\":${JsonPrimitive(words)}}")
                "/v1/audio/voices" -> MockResponse().setBody("""{"data":[{"id":"alba"}]}""")
                "/v1/audio/speech" -> { said += Json.parseToJsonElement(request.body.readUtf8()).jsonObject["input"]!!.jsonPrimitive.content; MockResponse().setHeader("Content-Type", "audio/wav").setBody(okio.Buffer().write(tone(300))) }
                "/v1/chat/completions" -> chat(request.body.readUtf8())
                else -> MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        server.start()
        File(ctx.filesDir, "live-cards.wav").writeBytes(tone(900))
    }

    @After fun down() {
        ctx.stopService(Intent(ctx, LiveService::class.java))
        runCatching { current?.close() }
        MicBuild.read(ctx, Intent().putExtra("mic_wav", ""))
        runCatching { system(1f, 420) }
        server.shutdown()
        savedPrefs?.let { p -> Prefs.get(ctx).update { p } }
        Catalog.forget(ModelServer.FIRST)
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    private fun system(font: Float, density: Int) {
        shell("settings put system font_scale $font"); shell(if (density == 420) "wm density reset" else "wm density $density")
        waitFor("the text size", 10_000) { ctx.resources.configuration.let { it.densityDpi == density && abs(it.fontScale - font) < 0.05f } }
    }
    private fun waitFor(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) { if (check()) return; SystemClock.sleep(40) }
        error("Timed out waiting for $what. Said: $said. Tools: ${runBlocking { AppDb.get(app).dao().let { d -> d.allConversations().flatMap { d.messagesOnce(it.id) } } }.mapNotNull { it.toolJson }}")
    }
    private fun seen(text: String) = rule.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String) = waitFor("text $text") { seen(text) }
    private fun waitSaid(text: String) = waitFor("the app to say $text") { said.joinToString(" ").contains(text) }
    /** Somebody says it once the app listens again after its own last words: before those it still shows that it listens, and shuts the microphone. */
    private fun says(text: String) { waitFor("the app to listen") { seen("LISTENING") && (said.isEmpty() || seen(said.last())) }; words = text; MicBuild.read(ctx, Intent().putExtra("mic_wav", "live-cards.wav")) }
    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle(); runCatching { inst.waitForIdleSync() }
        // The picture can lag behind the tree on a busy emulator.
        runCatching { inst.uiAutomation.waitForIdle(300, 3_000) }; inst.uiAutomation.takeScreenshot().recycle()
        val dir = File(ctx.getExternalFilesDir(null), "live-cards-shots").apply { mkdirs() }
        dir.resolve("$name.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(theme: String, first: String = "Remind me tomorrow at three to call the dentist.") {
        val url = server.url("/").toString().trimEnd('/')
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        Prefs.get(ctx).update {
            Settings(servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false, connectedLine = false, theme = theme, autoMode = auto, memOn = false, instructions = "")
        }
        Catalog.put(ModelServer.FIRST, parseList(models)!!.copy(url = url, at = System.currentTimeMillis()).let { if (session) it.marking(setOf("talk-2b")) else it }, keep = false)
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
        words = first
        current = ActivityScenario.launch(Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("mic_wav", "live-cards.wav"))
        val live = rule.onAllNodes(SemanticsMatcher("tab Live") { n -> n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ").startsWith("Live") })
        waitFor("the tab Live") { live.fetchSemanticsNodes().isNotEmpty() }
        // A tap before the window has the focus goes nowhere.
        waitFor("the window") { var on = false; runCatching { current!!.onActivity { on = it.hasWindowFocus() } }; on }
        live.onFirst().performClick(); rule.waitForIdle(); waitText("On air")
    }

    private fun talk(theme: String, size: String, font: Float, density: Int) {
        system(font, density); open(theme)
        waitSaid("Reminder: Call the dentist, tomorrow, three o'clock. Shall I set it?")
        waitText("Allow once"); shot("asks-$theme-$size")
        says("Make it four")
        waitSaid("Four o'clock. Shall I set it?")
        shot("changed-$theme-$size")
        says("Yes, please.")
        waitSaid("The reminder is set.")
        waitText("Undo"); shot("done-$theme-$size")
        says("Undo that")
        waitSaid("It is out again.")
        waitText("Taken out again"); shot("undone-$theme-$size")
        val step = runBlocking { AppDb.get(app).dao().allConversations().single().let { AppDb.get(app).dao().messagesOnce(it.id) } }.first { it.role == "assistant" }
        assertTrue("the changed time ran: ${step.toolJson}", step.toolJson.orEmpty().contains("T16:00"))
    }

    @Test fun lightNormal() = talk("light", "normal", 1f, 420)
    @Test fun darkNormal() = talk("dark", "normal", 1f, 420)
    @Test fun lightLargest() = talk("light", "largest", 2f, 630)
    @Test fun darkLargest() = talk("dark", "largest", 2f, 630)

    /** The card of events has its own words, and the change goes to the card that is on the screen. */
    private fun event(theme: String, size: String, font: Float, density: Int) {
        phoneCalendar(ctx); system(font, density); open(theme, "Put the dentist into my calendar, tomorrow at three.")
        waitSaid("Shall I add it?"); assertTrue("$said", said.joinToString(" ").contains("three o'clock, for 1 hour")); shot("event-asks-$theme-$size")
        says("Make it four"); waitSaid("Moved to four o'clock. Shall I add it?"); shot("event-changed-$theme-$size")
        rule.onAllNodesWithText("Not now").onFirst().performClick(); waitText("Not added")
    }
    @Test fun anEventLight() = event("light", "normal", 1f, 420)
    @Test fun anEventDarkLargest() = event("dark", "largest", 2f, 630)

    /** All of it is on the screen, and nothing cuts through it. */
    private fun whole(text: String) = waitFor("all of $text on the screen") { rule.onAllNodesWithText(text, ignoreCase = true).fetchSemanticsNodes().any { it.size.height > 0 && it.boundsInRoot.height >= it.size.height - 1 } }
    /** Undo by a tap: from then on neither Live nor the chat says that the event was added. */
    private fun undo(theme: String, size: String, font: Float, density: Int, films: Boolean) {
        val name = if (films) "camera-event" else "event"; val wish = "Put the dentist into my calendar, tomorrow at three."
        phoneCalendar(ctx); system(font, density); open(theme, if (films) "Hello there." else wish)
        if (films) { waitText("LISTENING"); rule.onAllNodesWithContentDescription("Camera").onFirst().performClick(); waitFor("the picture of the camera") { rule.onAllNodesWithContentDescription("Look. Send", substring = true).fetchSemanticsNodes().isNotEmpty() }; says(wish) }
        waitSaid("Shall I add it?"); if (films && font == 1f) whole(said.last()); shot("$name-asks-by-hand-$theme-$size")
        says("Yes, please."); waitSaid("The dentist is in your calendar."); waitText("LISTENING"); if (font == 1f) whole("The dentist is in your calendar."); shot("$name-added-$theme-$size")
        rule.onAllNodesWithText("Undo").onFirst().performScrollTo().performClick(); waitText("Taken out again"); whole("It is out again.")
        assertTrue("the old words", !seen("in your calendar") && !seen("Added 1 event")); shot("$name-undone-$theme-$size")
        rule.onAllNodesWithContentDescription("End live session").onFirst().performClick()
        // At the largest text the row of the chat is further down in the list.
        val note = "The event is out of your calendar again."; val row = hasText(if (films) "Hello there" else "Put the dentist into my calend", substring = true)
        waitText("Search"); rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(row); rule.onAllNodes(row).onFirst().performClick()
        waitText(note); assertTrue("the chat", !seen("Added 1 event")); shot("$name-chat-$theme-$size")
    }
    @Test fun undoLight() = undo("light", "normal", 1f, 420, false)
    @Test fun undoDarkLargest() = undo("dark", "largest", 2f, 630, false)
    @Test fun undoBesideTheCamera() = undo("light", "normal", 1f, 420, true)
    @Test fun undoBesideTheCameraLargest() = undo("dark", "largest", 2f, 630, true)

    @After fun noDentist() { runCatching { dentistOut() } }
    private fun dentistOut() = ctx.contentResolver.delete(CalendarContract.Events.CONTENT_URI, "title LIKE 'Dentist%'", null)
    /** The event is in the calendar, and its card stands in Live. */
    private fun added(theme: String, font: Float, density: Int) {
        phoneCalendar(ctx); dentistOut(); system(font, density); open(theme, "Put the dentist into my calendar, tomorrow at three.")
        waitSaid("Shall I add it?"); says("Yes, please."); waitSaid("The dentist is in your calendar."); waitText("LISTENING"); waitText("Undo")
    }
    /** What a tap on the time opens stands under it, and both are in sight. The card may grow into the free room above it. */
    private fun timeStays(tag: String) {
        added("dark", 1f, 420); val time = rule.onAllNodesWithContentDescription("Change the time", substring = true).onFirst(); time.performScrollTo(); rule.waitForIdle(); time.performClick()
        val later = rule.onAllNodesWithContentDescription("15 minutes later").onFirst()
        waitFor("the buttons of the time") { rule.onAllNodesWithContentDescription("15 minutes later").fetchSemanticsNodes().isNotEmpty() }; rule.waitForIdle(); shot("event-time-$tag")
        for (n in listOf(time, later)) whole(n)
    }
    private fun whole(n: SemanticsNodeInteraction) { val it = n.assertIsDisplayed().fetchSemanticsNode(); assertEquals("a part of it is out of sight", it.size.height.toFloat(), it.boundsInRoot.height, 2f) }
    @Test fun aTapOnTheTimeStaysInPlace() = timeStays("normal")
    @Test fun aTapOnTheTimeStaysInPlaceLandscape() { inst.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90); try { timeStays("side") } finally { inst.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE) } }

    /** The event that stands in Live gets another title by hand and another time by voice. */
    @Test fun anEventIsChangedInLive() {
        added("dark", 1f, 420)
        fun inCalendar() = ctx.contentResolver.query(CalendarContract.Events.CONTENT_URI, arrayOf("title", "dtstart"), "title LIKE 'Dentist%' AND deleted = 0", null, null)!!.use { c -> List(c.count) { c.moveToNext(); c.getString(0) to Instant.ofEpochMilli(c.getLong(1)).atZone(ZoneId.systemDefault()).toLocalDateTime() } }
        rule.onAllNodesWithContentDescription("Title, Dentist. Change").onFirst().performScrollTo().performClick()
        val field = rule.onAllNodes(hasSetTextAction()).onFirst(); field.performClick(); field.performTextReplacement("Dentist, Dr. Weiss"); rule.waitForIdle(); shot("event-title-typed")
        whole(field); rule.onAllNodesWithText("Save").onFirst().also { whole(it) }.performClick()
        waitFor("the title in the calendar: ${inCalendar()}") { inCalendar().singleOrNull()?.first == "Dentist, Dr. Weiss" }; waitText("Dentist, Dr. Weiss"); shot("event-title-saved")
        says("Make it 16:15"); waitFor("the question or the answer") { said.last().let { it.contains("Shall I") || it.contains("quarter past four") } }; shot("event-voice-asks")
        if (said.last().contains("Shall I")) says("Yes, please.")
        waitSaid("quarter past four now"); assertEquals(listOf("Dentist, Dr. Weiss" to tomorrow.atTime(16, 15)), inCalendar()); shot("event-voice-changed")
        waitFor("the new time on the card") { rule.onAllNodesWithContentDescription("16:15 to 17:15", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** What the television says is no answer, and the buttons work beside the voice. */
    @Test fun aTapAnswersToo() {
        val before = runBlocking { AppDb.get(app).reminders().allOnce() }.size; open("dark"); waitSaid("Shall I set it?"); says("Good evening, here is the news.")
        waitFor("the card to wait") { said.count { it.contains("Shall I set it?") } == 1 && seen("Needs your OK") }
        rule.onAllNodesWithText("Not now").onFirst().performClick()
        waitText("Not done")
        assertEquals(0, runBlocking { AppDb.get(app).reminders().allOnce() }.size - before)
    }

    /** In one session the app asks too. When the session is lost the card stays, the phone asks again by itself, and only then a yes counts. */
    @Test fun aCardOutlivesItsSession() {
        session = true; open("dark"); waitSaid("Shall I set it?"); waitText("Allow once"); waitText("Shall I set it?"); waitText("LISTENING"); shot("session-asks-dark-normal")
        val asked = said.count { it.contains("Shall I set it?") }
        line!!.close(1011, null)
        waitFor("the question again") { said.count { it.contains("Shall I set it?") } > asked }
        assertTrue("the card waits", seen("Needs your OK"))
        says("Yes, please."); waitSaid("The reminder is set."); waitText("Undo"); shot("session-done-dark-normal")
        assertEquals("$said", "The reminder is set.", said.last())
        assertTrue("$sent", sent.none { it.contains("Yes, please") })
    }

    /** The yes goes through the sound of the session that runs: it is written down for the card, the reminder is set, and the model that talks gets only what came of it. */
    @Test fun aYesInARunningSession() {
        session = true; open("dark"); waitSaid("Shall I set it?"); waitText("LISTENING")
        words = "Yes, please."; MicBuild.read(ctx, Intent().putExtra("mic_wav", "live-cards.wav"))
        waitText("Undo"); waitFor("the result in the session") { sent.any { it.contains("function_call_output") } }
        assertEquals("$said", 1, said.count { it.contains("Shall I set it?") })
        assertTrue("$sent", sent.none { it.contains("Yes, please") })
        val step = runBlocking { AppDb.get(app).reminders().allOnce() }; assertTrue("$step", step.any { it.text == "Call the dentist" })
    }

    /** With the camera on, the card and its buttons are still there and the yes is heard. */
    private fun camera(theme: String, size: String, font: Float, density: Int) {
        system(font, density); open(theme, "Hello there."); waitText("LISTENING")
        rule.onAllNodesWithContentDescription("Camera").onFirst().performClick(); waitFor("the picture of the camera") { rule.onAllNodesWithContentDescription("Look. Send", substring = true).fetchSemanticsNodes().isNotEmpty() }
        says("Remind me tomorrow at three to call the dentist."); waitSaid("Shall I set it?"); waitText("Allow once"); shot("camera-asks-$theme-$size")
        rule.onAllNodesWithText("Allow once").onFirst().assertIsDisplayed()
        says("Yes, please."); waitSaid("The reminder is set."); waitText("Undo"); shot("camera-done-$theme-$size")
    }
    @Test fun besideTheCamera() = camera("light", "normal", 1f, 420)
    @Test fun besideTheCameraLargest() = camera("dark", "largest", 2f, 630)

    @Test fun autoModeAsksNothing() {
        auto = true; open("dark"); waitSaid("The reminder is set."); waitText("auto mode")
        assertTrue("$said", said.none { it.contains("Shall I") }); shot("auto-dark-normal")
    }
}

/** A calendar that is only on this emulator. */
internal fun phoneCalendar(ctx: android.content.Context) {
    val r = ctx.contentResolver; val name = "cards-test"
    val sync = { u: android.net.Uri -> u.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true").appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, name).appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build() }
    if (r.query(CalendarContract.Calendars.CONTENT_URI, arrayOf("_id"), "${CalendarContract.Calendars.ACCOUNT_NAME} = ?", arrayOf(name), null)!!.use { it.count } == 0) (r.insert(sync(CalendarContract.Calendars.CONTENT_URI), ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, name); put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL); put(CalendarContract.Calendars.NAME, name)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, name); put(CalendarContract.Calendars.OWNER_ACCOUNT, name); put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER); put(CalendarContract.Calendars.VISIBLE, 1)
        }))
}
