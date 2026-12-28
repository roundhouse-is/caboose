package app.caboose.ui

import android.Manifest
import android.content.res.Configuration
import android.graphics.Bitmap
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.actions.ActionBoard
import app.caboose.agent.Catalog
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An event that a turn writes, in the chat: its card while the turn runs and after it, and the list that was looked up for it behind its step. */
class EventTurnUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val server = MockWebServer(); private lateinit var saved: Settings
    private val day = LocalDate.now().plusDays(40); private val goOn = CountDownLatch(1)
    private val models = """{"object":"list","data":[{"id":"chat-a","modality":"text"}]}"""

    private fun stream(delta: String, end: String = "stop") = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":$delta}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"$end\"}]}\n\ndata: [DONE]\n\n")
    private fun call(n: Int, name: String, args: String) = stream("""{"tool_calls":[{"index":0,"id":"c$n","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}""", "tool_calls")
    private fun chat(body: String): MockResponse = when {
        !body.contains("\"stream\":true") || !body.contains("extra lesson") -> stream("""{"content":"no"}""")
        !body.contains("\"role\":\"tool\"") -> call(1, "calendar_read", """{"from":"${day.minusDays(3)}","to":"${day.plusDays(3)}"}""")
        !body.contains("Added 1 event") -> call(2, "calendar_add", """{"events":[{"title":"Extra lesson","start":"${day}T16:15","end":"${day}T17:00","location":"Room 2, Elm School"}]}""")
        // The turn runs until the test has seen the card.
        else -> { goOn.await(60, TimeUnit.SECONDS); stream("""{"content":"The extra lesson is in your calendar."}""") }
    }

    @Before fun up() {
        listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR).forEach { inst.uiAutomation.grantRuntimePermission(ctx.packageName, it) }
        phoneCalendar(ctx); clear(); saved = Prefs.get(ctx).value
        val at = day.minusDays(1).atTime(15, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val home = ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf("_id"), null, null, null)!!.use { it.moveToFirst(); it.getLong(0) }
        // A new calendar store never puts an event into its days that came before the days were first asked for, so they are asked for here.
        val listed = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath("${at - 1}").appendPath("${at + 1}").build(); val end = System.currentTimeMillis() + 10_000
        ctx.contentResolver.query(listed, arrayOf("title"), null, null, null)!!.close()
        ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, android.content.ContentValues().apply {
            put("calendar_id", home); put("title", "Cello lesson"); put("dtstart", at); put("dtend", at + 2_700_000); put("eventTimezone", java.time.ZoneId.systemDefault().id); put("eventLocation", "Room 2, Elm School") })
        // It puts the event into its day a moment later.
        while (ctx.contentResolver.query(listed, arrayOf("title"), null, null, null)!!.use { it.count } == 0) { check(System.currentTimeMillis() < end) { "the lesson is not in its day" }; Thread.sleep(50) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path.orEmpty().substringBefore('?')) {
                "/v1/models" -> MockResponse().setHeader("Content-Type", "application/json").setBody(models)
                "/v1/chat/completions" -> chat(request.body.readUtf8())
                else -> MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        server.start(); val url = server.url("/").toString().trimEnd('/')
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        Prefs.get(ctx).update { Settings(servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false, connectedLine = false, autoMode = true, memOn = false, instructions = "") }
        Catalog.put(ModelServer.FIRST, parseList(models)!!.copy(url = url, at = System.currentTimeMillis()), keep = false)
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
    }
    private fun clear() { ctx.contentResolver.delete(CalendarContract.Events.CONTENT_URI, "title IN ('Extra lesson', 'Cello lesson')", null) }
    @After fun down() {
        goOn.countDown(); server.shutdown(); clear(); Prefs.get(ctx).update { saved }; Catalog.forget(ModelServer.FIRST)
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
    }

    private fun wait(what: String) = page.waitUntil("sees $what", 20_000) { page.onAllNodesWithText(what, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun shot(name: String, tag: String) { page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(300, 3_000) }; inst.uiAutomation.takeScreenshot().recycle() // The picture can lag behind the tree.
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-event-turn-$name-$tag.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** The card stands under the steps, while the turn runs and after it. */
    private fun under() = assertTrue(page.onNodeWithText(" steps", substring = true).fetchSemanticsNode().positionInRoot.y < page.onNodeWithText("Extra lesson").fetchSemanticsNode().positionInRoot.y)
    private fun turn(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm; lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent {
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        }
        page.runOnIdle { vmChat.send("Add an extra lesson on ${day.dayOfMonth}/${day.monthValue}, 16:15 to 17:00", emptyList(), "Text") }
        wait("In your calendar"); wait("Thinking"); under(); page.onNodeWithText("Extra lesson").assertExists(); page.onAllNodesWithText("Cello lesson").assertCountEquals(0)
        shot("runs", tag); goOn.countDown()
        wait("The extra lesson is in your calendar."); wait("Undo"); under(); page.onNodeWithText("Extra lesson").assertExists(); page.onAllNodesWithText("Cello lesson").assertCountEquals(0)
        shot("done", tag)
        page.onNodeWithText(" steps", substring = true).performScrollTo().performClick(); page.onNodeWithText("Show them").performScrollTo(); shot("steps", tag)
        page.onNodeWithText("Show them").performClick(); wait("Cello lesson"); page.onNodeWithText("Hide them").performScrollTo(); shot("list", tag)
        page.onNodeWithText("Get more tools").performScrollTo().assertIsDisplayed(); shot("list-2", tag)
    }
    @Test fun normal() = turn("light", 1f, "light-normal")
    @Test fun largest() = turn("dark", 2f, "dark-largest")
}
