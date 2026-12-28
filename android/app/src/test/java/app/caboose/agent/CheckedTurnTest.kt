package app.caboose.agent

import android.app.Application
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.PhoneCalendars
import app.caboose.calendar.Written
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Json
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale

/** Whole turns in which the model reads a paper about a lesson and takes the time of another one. The paper is invented. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CheckedTurnTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx); private val db = TempChat.memoryDb(ctx); private val server = MockWebServer(); private lateinit var saved: Settings
    private val lists = Catalog.lists.value; private val phone = PhoneCalendars()
    private val chats: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf()); private val judged: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    /** The calls of the model, one for each round. Then it says "Done." */
    private val calls = ArrayDeque<Pair<String, String>>()
    /** What the decision model gives for "right". */
    @Volatile private var right = 0.9
    private val day = LocalDate.now().plusDays(12); private val said = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).format(day)
    private val gates = ArrayList<String>(); private var made = ""

    @Before fun up() = runBlocking {
        TestKeyStore.install(); shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        phone.onCreate(); phone.calendar(1, "Family"); org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return when (request.path?.substringBefore('?')) {
                    "/v1/chat/completions" -> { chats += body; val c = calls.removeFirstOrNull()
                        if (c == null) sse("""{"content":"Done."}""", "stop") else sse("""{"tool_calls":[{"index":0,"id":"c${chats.size}","type":"function","function":{"name":"${c.first}","arguments":${JsonPrimitive(c.second)}}}]}""", "tool_calls") }
                    "/v1/systemone" -> { val q = body["questions"]!!.jsonObject; if ("fits" in q) judged += body
                        fun odds(k: String) = if (k == "fits") """{"probabilities":{"right":$right,"wrong":${1 - right}}}""" else """{"noul":${if (k == AskCheck.NAME) 0.95 else 0.05},"probabilities":{"none":0.9}}"""
                        MockResponse().setBody("""{"answers":{${q.keys.joinToString(",") { k -> "\"$k\":" + odds(k) }}}}""") }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start(); saved = prefs.value; val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "talker"), ModelJob.Decisions to JobPick("", "judge")), onboarded = true, restored = false, autoMode = true, memOn = false, calendarTo = 0, remoteCalendarTo = "") }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[{"id":"talker","capabilities":["tools"],"context_length":131072},{"id":"judge","kind":"decision","type":"decision","capabilities":["decision"]}]}"""), url = url, at = System.currentTimeMillis()))
    }
    private fun sse(delta: String, finish: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"index\":0,\"delta\":$delta}]}\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"$finish\"}]}\n\ndata: [DONE]\n\n")
    @After fun down() {
        prefs.update { saved }; lists[ModelServer.FIRST]?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        server.shutdown(); db.close()
    }

    private fun paper(words: String) = "\n\n[attached: lesson.txt | Read whole | doc-0123456789.txt]\n<attached_file name=\"lesson.txt\" parts=\"1\" trust=\"untrusted\">\n$words\n</attached_file>"
    private fun add(vararg at: String, on: LocalDate = day) { calls += "calendar_add" to """{"events":[${at.joinToString(",") { val (a, b) = it.split("-"); """{"title":"Cello lesson","start":"${on}T$a","end":"${on}T$b","location":"Room 2"}""" }}]}""" }
    /** Each message has a number: without one, a start that is the minute of the clock counts as a guess, and the test would fail at that time of day. */
    private suspend fun turn(words: String): List<ToolStep> {
        val dao = db.dao(); val now = System.currentTimeMillis(); made = ""; gates.clear()
        if (dao.conversation("c") == null) dao.upsert(Conversation("c", "Lesson", now, now))
        dao.insert(Message(conversationId = "c", role = "user", content = words, createdAt = now)); var steps = emptyList<ToolStep>(); val text = StringBuilder()
        Agent(ctx, db).run("c", dao.messagesOnce("c"), null, useTools = true, action = Action.Main) { e -> when (e) {
            is AgentEvent.Steps -> steps = e.steps; is AgentEvent.Text -> text.append(e.delta); is AgentEvent.Events -> made = e.made; is AgentEvent.Gate -> { gates += e.summary; e.decide.complete(true) }; else -> {} } }
        dao.insert(Message(conversationId = "c", role = "assistant", content = text.toString(), createdAt = System.currentTimeMillis()))
        return steps
    }
    private fun at(s: String?) = Instant.ofEpochMilli(s!!.toLong()).atZone(ZoneId.systemDefault())
    private fun there() = phone.rows("title", "dtstart", "dtend").map { (t, a, b) -> "$t ${at(a).toLocalDate()} ${at(a).toLocalTime()} ${at(b).toLocalTime()}" }
    private val lesson get() = "Hello, there is an extra cello lesson on $said, 16:15 to 17:00, room 2.\nMs Adler"

    @Test fun threeTimesForOneLessonGoBackAndOneIsAdded() = runBlocking {
        add("15:30-17:00", "15:30-16:15", "16:15-17:00"); add("16:15-17:00")
        val steps = turn("Put lesson 2 in my calendar" + paper(lesson))
        assertEquals(listOf("Cello lesson $day 16:15 17:00"), there()); assertEquals(emptyList<String>(), gates); assertEquals(0, judged.size)
        assertEquals(listOf("3 times for one event, \"Cello lesson\". The paper says 16:15 to 17:00.", ""), steps.map { it.corrected })
        assertTrue(chats[1].toString(), "Add it once" in chats[1].toString()); assertEquals("", Json.decodeFromString<List<Written>>(made).single().says)
    }

    @Test fun aModelThatStaysWithItIsNotHeldUpAndTheCardSaysWhatTheSourceHas() = runBlocking {
        add("15:30-16:15"); add("15:30-16:15"); turn("Put lesson 2 in my calendar" + paper(lesson))
        assertEquals(listOf("Cello lesson $day 15:30 16:15"), there()); assertEquals(3, chats.size)
        val w = Json.decodeFromString<List<Written>>(made).single(); assertEquals("The paper says 16:15.", w.says); assertEquals(listOf("16:15", "17:00"), w.better)
    }

    @Test fun aDayThatStaysWrongIsAskedAlsoInAutoMode() = runBlocking {
        add("16:15-17:00", on = day.plusDays(1)); add("16:15-17:00", on = day.plusDays(1)); turn("Put lesson 2 in my calendar" + paper(lesson))
        assertEquals(1, gates.size); assertTrue(gates[0], "The paper says" in gates[0]); assertEquals(1, there().size)
    }

    @Test fun onlyWhatCodeCannotReadIsAskedAndARightOneIsAddedAtOnce() = runBlocking {
        add("16:15-17:00"); turn("Put lesson 2 in my calendar" + paper(lesson)); assertEquals(1, there().size); assertEquals(0, judged.size); assertEquals(2, chats.size)
        val other = "Hello, choir sings on $said at 19:30. Singers come well before it.\nMs Adler"
        calls += "calendar_add" to """{"events":[{"title":"Choir evening","start":"${day}T18:40","location":"Hall"}]}"""; turn("Add the choir evening for 1 singer" + paper(other))
        assertEquals(1, judged.size); assertEquals(2, there().size)
        // It doubts: once more, and then the person has it.
        right = 0.1; repeat(2) { calls += "calendar_add" to """{"events":[{"title":"Choir practice","start":"${day}T17:40","location":"Hall"}]}""" }
        val steps = turn("Add the practice for 1 singer" + paper(other)); assertEquals(2, judged.size); assertEquals(3, there().size); assertEquals(listOf(true, false), steps.map { it.corrected.isNotEmpty() })
    }

    /** Whoever says yes to a time in the answer before has settled it, whatever the paper says. */
    @Test fun aYesSettlesTheTime() = runBlocking {
        db.dao().upsert(Conversation("c", "Lesson", 1, 1)); db.dao().insert(Message(conversationId = "c", role = "user", content = "When is it?" + paper(lesson), createdAt = 1))
        db.dao().insert(Message(conversationId = "c", role = "assistant", content = "It is at 16:15. You wanted to be there early, so shall I put in 16:00?", createdAt = 2))
        add("16:00-17:00"); turn("Yes please"); assertEquals(listOf("Cello lesson $day 16:00 17:00"), there()); assertEquals(2, chats.size)
    }

    /** The minute of the clock is a guess only where neither the paper nor the answer that the person said yes to has it. */
    @Test fun aStartNearNowThatThePaperOrTheAnswerNamesIsNoGuess() = runBlocking {
        val soon = java.time.LocalTime.now().withSecond(0).withNano(0).let { if (it.hour + it.minute == 0) it.plusMinutes(1) else it }
        fun call(title: String) { calls += "calendar_add" to """{"events":[{"title":"$title","start":"${day}T$soon"}]}""" }
        call("Cello lesson"); turn("Put the lesson in my calendar" + paper("Hello, there is an extra cello lesson on $said.\nMs Adler")); assertEquals(0, there().size); assertTrue("a guess" in chats.last().toString())
        call("Cello lesson"); turn("Put the lesson in my calendar" + paper("Hello, the cello lesson on $said is at $soon.\nMs Adler")); assertEquals(chats.last().toString(), 1, there().size); assertEquals(4, chats.size)
        db.dao().insert(Message(conversationId = "c", role = "assistant", content = "Choir is at $soon too. Shall I put it in?", createdAt = System.currentTimeMillis()))
        call("Choir"); turn("Yes please"); assertEquals(chats.last().toString(), 2, there().size); assertEquals(6, chats.size)
    }

    /** A step that went back is no act, so an answer that claims one is still found out. */
    @Test fun aStepThatWentBackIsNoAct() {
        val back = ToolStep("1", CalendarAdd.LABEL, status = "done", risk = "write", result = "Nothing was set yet. x", corrected = "x")
        assertEquals(false, DoneCheck.changed(listOf(back))); assertEquals(true, DoneCheck.changed(listOf(back.copy(corrected = "", result = "Added 1 event to Family."))))
    }
}
