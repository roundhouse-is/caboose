package app.caboose.remind

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.Action
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.TempChat
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.Settings
import app.caboose.net.parseModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Collections

/** A reminder, then a message about it: whole turns against a stand-in server. The words are invented. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ReminderTurnTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val db = TempChat.memoryDb(ctx)
    private val server = MockWebServer()
    private lateinit var saved: Settings
    private val savedLists = Catalog.lists.value
    private val chats: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    /** The calls of the model, one list for each turn. */
    private val calls = ArrayDeque<List<String>>()
    /** What the small chat model says about a correction and about one more. Null: nothing that can be read. */
    @Volatile private var small: Pair<String, String>? = null
    /** What the decision model says, null for a server without one. */
    @Volatile private var corrects: Double? = 0.95
    /** What it answers when there is no [corrects]: 404 for a server without decisions, 503 for a busy one. */
    @Volatile private var missing = 404
    /** Raw answers of the model that come before all else: a due time, with a plus on the day after tomorrow, or words. */
    private val turn = ArrayDeque<String>()
    /** The decision model says that an answer claims something was done. */
    @Volatile private var claims = false
    /** It says of a claim that this speaks of what was done before. */
    @Volatile private var old = false
    /** Only an answer with these words claims it. */
    @Volatile private var lie = ""
    /** How sure the decision model is that the person asked for the call. */
    @Volatile private var wanted = 0.95
    /** What the person says to a card. */
    private var yes = true
    /** The last receipt of the calendar. */
    private var made: AgentEvent.Events? = null
    /** The hour that the person changes the card to before the yes. */
    private var onCard: String? = null
    /** The decision model says no to all it is asked besides, such as whether a report is wanted. */
    @Volatile private var plain = false
    private val gates = mutableListOf<String>()
    /** Of each card, whether it can be answered with yes at once. */
    private val ready = mutableListOf<Boolean>()
    private val tomorrow = LocalDate.now().plusDays(1)
    private val states = java.util.concurrent.CopyOnWriteArrayList<String>()
    private fun at(h: Int) = tomorrow.atTime(LocalTime.of(h, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun up() = runBlocking {
        app.caboose.TestKeyStore.install()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return when (request.path?.substringBefore('?')) {
                    "/v1/chat/completions" -> { chats += body; val last = body["messages"]!!.jsonArray.last().jsonObject; val said = last["content"].toString()

                        when {
                            turn.isNotEmpty() && "Question: This is what a person" !in said -> turn.removeFirst().let { a -> if (a.startsWith("timer:")) sse("""{"tool_calls":[{"index":0,"id":"t${chats.size}","type":"function","function":{"name":"timer_set","arguments":${Json.encodeToString("""{"seconds_n":${a.removePrefix("timer:")}}""")}}}]}""", "tool_calls") else if (a.startsWith("?")) sse("""{"tool_calls":[{"index":0,"id":"r${chats.size}","type":"function","function":{"name":"calendar_read","arguments":${Json.encodeToString("""{"from":"${a.drop(1)}","to":"${a.drop(1)}"}""")}}}]}""", "tool_calls") else if (a.startsWith("add{")) sse("""{"tool_calls":[{"index":0,"id":"a${chats.size}","type":"function","function":{"name":"calendar_add","arguments":${Json.encodeToString(a.drop(3))}}}]}""", "tool_calls") else if (a.startsWith("{")) sse("""{"tool_calls":[{"index":0,"id":"t${chats.size}","type":"function","function":{"name":"calendar_change","arguments":${Json.encodeToString(a)}}}]}""", "tool_calls") else if (Regex("""^\+?T\d{2}:\d{2}$""").matches(a)) sse("""{"tool_calls":[{"index":0,"id":"t${chats.size}","type":"function","function":{"name":"reminder_add","arguments":${Json.encodeToString("""{"title":"$CAKE","due":"${if (a.startsWith("+")) tomorrow.plusDays(1) else tomorrow}${a.removePrefix("+")}"}""")}}}]}""", "tool_calls") else if (a.startsWith("chunks:")) sseChunks(a.removePrefix("chunks:").split("|"), "stop") else sse("""{"content":"$a"}""", "stop") }
                            last["role"]!!.jsonPrimitive.content == "tool" -> sse("""{"content":"Done."}""", "stop")
                            // It thinks before it answers, so a few tokens are not enough.
                            "Question: " in said && small != null -> if (body["max_tokens"]!!.jsonPrimitive.int < 500) sse("""{"reasoning":"Let me see."}""", "length") else sse("""{"content":"${if ("one more reminder" in said) small!!.second else small!!.first}"}""", "stop")
                            else -> sse("""{"tool_calls":[${calls.removeFirst().mapIndexed { i, a -> """{"index":$i,"id":"c${chats.size}-$i","type":"function","function":{"name":"reminder_add","arguments":${Json.encodeToString(a)}}}""" }.joinToString(",")}]}""", "tool_calls")
                        }
                    }
                    "/v1/systemone" -> { if (body["questions"]?.jsonObject?.containsKey("wants") == true) states += body["state"].toString(); corrects?.let { p -> MockResponse().setBody(buildJsonObject { put("answers", buildJsonObject { body["questions"]!!.jsonObject.keys.forEach { k -> put(k, buildJsonObject { if (k == "kind") put("probabilities", buildJsonObject { put("nothing", if (plain) 0.95 else 0.05) }) else if (k == "who" || k == "asks") put("probabilities", buildJsonObject { put(if (k == "who") "me" else "act", 0.8) }) else if (k == "tells") put("probabilities", buildJsonObject { put(if (claims && lie in body.toString()) "done" else "none", 0.8) }) else if (k == "says" && old) put("probabilities", buildJsonObject { put("done", 0.3); put("earlier", 0.6); put("open", 0.1) }) else if (k == "wants" || k == "says") put("probabilities", buildJsonObject { val yes = if (claims && lie in body.toString()) 0.8 else 0.1; put(if (k == "wants") "act" else "done", yes); put(if (k == "wants") "words" else "open", 1 - yes) }) else put("noul", if (k == app.caboose.agent.AskCheck.NAME) wanted else if (k.startsWith("moves")) p else if (k.startsWith("more")) 1 - p else if (plain) 0.05 else 0.95) }) } }) }.toString()) } ?: MockResponse().setResponseCode(missing) }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start(); saved = prefs.value
        val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "talker"), ModelJob.Decisions to JobPick("", "judge")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[{"id":"talker","capabilities":["tools"],"context_length":131072},{"id":"judge","kind":"decision","type":"decision","capabilities":["decision"]}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
        // A folder that another class left brings a tool of its own, and the one for reminders then gives way to it.
        AppDb.get(ctx).reminders().clear(); AppDb.get(ctx).folders().clear()
    }

    private fun sse(delta: String, finish: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"index\":0,\"delta\":$delta}]}\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"$finish\"}]}\n\ndata: [DONE]\n\n")

    private fun sseChunks(parts: List<String>, finish: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(parts.joinToString("") { "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":${Json.encodeToString(it)}}}]}\n\n" } +
            "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"$finish\"}]}\n\ndata: [DONE]\n\n")

    @After fun down() {
        prefs.update { saved }
        savedLists[ModelServer.FIRST]?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        server.shutdown(); db.close()
        runBlocking { AppDb.get(ctx).reminders().clear() }
    }

    private suspend fun say(words: String, title: String, hour: Int) = say(words, title to hour)
    private suspend fun say(words: String, vararg new: Pair<String, Int>): List<ToolStep> {
        val dao = db.dao(); val now = System.currentTimeMillis()
        if (dao.conversation(CHAT) == null) dao.upsert(Conversation(CHAT, "Cake", now, now))
        calls += new.map { (title, hour) -> """{"title":"$title","due":"${tomorrow}T%02d:00"}""".format(hour) }
        dao.insert(Message(conversationId = CHAT, role = "user", content = words, createdAt = now))
        var steps = emptyList<ToolStep>(); val text = StringBuilder()
        Agent(ctx, db).run(CHAT, dao.messagesOnce(CHAT), null, useTools = true, action = Action.Main) { e ->
            when (e) {
                is AgentEvent.Steps -> steps = e.steps
                is AgentEvent.Text -> text.append(e.delta)
                is AgentEvent.Gate -> { gates += e.summary; e.decide.complete(yes) }
                else -> {}
            }
        }
        dao.insert(Message(conversationId = CHAT, role = "assistant", content = text.toString(), createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(steps)))
        return steps
    }

    private suspend fun held() = AppDb.get(ctx).reminders().allOnce().map { it.text to it.at }

    @Test fun aCorrectionMovesTheReminderAndMakesNoSecondOne() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18)
        assertEquals(listOf(CAKE to at(18)), held())
        say("No, at 5", CAKE, 17)
        assertEquals(listOf(CAKE to at(17)), held())
    }

    @Test fun askingWhetherTheFernReminderIsSetAddsNoSecondReminder() = runBlocking {
        say("Remind me tomorrow at 9 AM to water the fern", "Water the fern", 9)
        assertEquals(listOf("Water the fern" to at(9)), held())
        assertEquals(1, gates.size)
        val steps = say("Is the reminder really set?", "Water the fern", 9)
        assertEquals(listOf("Water the fern" to at(9)), held())
        assertEquals("no second gate for an identical reminder", 1, gates.size)
        assertEquals("done", steps.single().status)
        assertTrue(steps.single().result, steps.single().result.startsWith("Already set"))
    }

    /** "Remind me at six" was set as "Reminder", and "to pack the train tickets", a pause later, was a second one. */
    @Test fun aReminderWithoutANameGetsTheOneSaidAfterIt() = runBlocking {
        corrects = 0.05
        val first = say("Remind me tomorrow at 6 in the evening.", "Reminder", 18)
        assertTrue(app.caboose.calendar.CalendarAdd.did(first).startsWith("- Reminder set for "))
        say("To pack the train tickets.", "Pack the train tickets", 18)
        assertEquals(listOf("Pack the train tickets" to at(18)), held())
        say("And at 7 to call Nadia", "Call Nadia", 19)
        assertEquals(2, held().size)
    }

    /** `undo-halves.json`: the second half gives the reminder of the first its name, and each card has its Undo. The iPhone app runs the same. */
    @Test fun twoHalvesOfOneReminderAreTakenBack() = runBlocking {
        corrects = 0.05; val store = AppDb.get(ctx).reminders()
        for (c in Json.parseToJsonElement(javaClass.getResource("/undo-halves.json")!!.readText()).jsonObject["reminders"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content; val hand = c["hand"]?.jsonPrimitive?.int; val at = c["when"]?.jsonPrimitive?.content
            store.clear(); db.dao().clearMessages()
            suspend fun byHand(now: String) { if (at == now) store.move(store.allOnce().single().id, at(hand!!)) }
            val cards = ArrayList<app.caboose.cards.FactCard>()
            cards += say("Remind me tomorrow at 6 in the evening.", "Reminder", 18).single().card!!; byHand("between")
            cards += say("To pack the train tickets.", "Pack the train tickets", 18).single().card!!; byHand("after")
            val took = c["undo"]!!.jsonArray.map { i -> val n = i.jsonPrimitive.int; app.caboose.ui.ReminderTaps.undo(ctx, cards[n], System.currentTimeMillis())?.also { cards[n] = it } != null }
            assertEquals(name, c["took"]!!.jsonArray.map { it.jsonPrimitive.content.toBoolean() }, took)
            assertEquals(name, c["end"]!!.jsonArray.map { it.jsonPrimitive.content }, held().map { (t, ms) -> "$t ${java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).hour}" })
        }
    }

    /** Both calls could be taken for the correction of the one that is set. It is moved once, and the other one is new. */
    @Test fun twoRemindersOfOneTurnNeverTakeTheSamePlace() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18)
        say("No, cake at 5 and bread at 7", CAKE to 17, "Take the bread out" to 19)
        assertEquals(listOf(CAKE to at(17), "Take the bread out" to at(19)), held().sortedBy { it.second })
    }

    /** With two that are set, each call can still move its own. */
    @Test fun twoCorrectionsMoveTwoReminders() = runBlocking {
        say("Remind me tomorrow at 6 of the cake and the bread", CAKE to 18, "Take the bread out" to 18)
        say("No, both an hour earlier", CAKE to 17, "Take the bread out" to 17)
        assertEquals(setOf(CAKE to at(17), "Take the bread out" to at(17)), held().toSet()); assertEquals(2, held().size)
    }

    /** A whole turn about [words] whose answers of the model are [answers], with what the person reads in the end. */
    private suspend fun turn(words: String, vararg answers: String): String {
        turn += answers.toList(); val dao = db.dao(); val now = System.currentTimeMillis(); val text = StringBuilder()
        if (dao.conversation(CHAT) == null) dao.upsert(Conversation(CHAT, "Cake", now, now))
        dao.insert(Message(conversationId = CHAT, role = "user", content = words, createdAt = now))
        Agent(ctx, db).run(CHAT, dao.messagesOnce(CHAT), null, useTools = true, action = Action.Main) { e ->
            when (e) {
                is AgentEvent.Text -> text.append(e.delta)
                is AgentEvent.Unsay -> e.from(text)
                is AgentEvent.Events -> made = e
                is AgentEvent.Gate -> { gates += e.summary; ready += !e.open; onCard?.let { h -> assertEquals(null, e.call!!.change(JsonObject(e.call!!.state.value.given + ("due" to kotlinx.serialization.json.JsonPrimitive("${tomorrow}T$h"))))) }; e.decide.complete(yes) }
                else -> {}
            }
        }
        return text.toString()
    }

    @Test fun aHalfHourReadWrongGoesBackBeforeThePersonIsAsked() = runBlocking {
        turn("Erinnere mich morgen um halb acht abends an den Kuchen", "T20:30", "T19:30", "Ist gestellt.")
        assertEquals(1, gates.size); assertTrue(gates[0], "19:30" in gates[0])
        assertEquals(1, held().size)
        assertTrue(chats[1]["messages"]!!.jsonArray.last().toString(), "Not set yet: the user wrote" in chats[1]["messages"]!!.jsonArray.last().toString())
    }

    /** Red while the answer kept the hour of the model's own call, which the person had changed on the card. */
    @Test fun anAnswerSaysTheTimeThatTheCardWasChangedTo() = runBlocking {
        onCard = "19:30"
        assertEquals("I will remind you at 7:30 PM.", turn("Remind me tomorrow at 6 to take the cake out", "T18:00", "I will remind you at 6 PM."))
        assertEquals(listOf(at(19) + 1_800_000), held().map { it.second })
    }

    /** A model gives midnight, or the minute of the clock, when nobody said a time. */
    @Test fun anEventWithoutATimeIsAskedForIt() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        assertEquals("At what time?", turn("Put lunch with Mara in my calendar tomorrow", """add{"events":[{"title":"Lunch with Mara","start":"${tomorrow}T00:00"}]}""", "At what time?"))
        assertEquals(emptyList<String>(), gates)
        assertTrue(chats[1]["messages"]!!.jsonArray.last().toString(), "the user named no time" in chats[1]["messages"]!!.jsonArray.last().toString())
    }

    /** Red while a call on a mere "Hi" was sent back for its time, so a greeting was answered with "At what time?". */
    @Test fun aGreetingIsNotAskedForATime() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        for (c in Json.parseToJsonElement(javaClass.getResource("/ask-check.json")!!.readText()).jsonObject["untimed"]!!.jsonArray.map { it.jsonObject }) {
            fun of(k: String) = c[k]!!.jsonPrimitive.content
            chats.clear(); wanted = of("asked").toDouble()
            turn(of("message"), """add{"events":[{"title":"${of("title")}","start":"${tomorrow}T00:00"}]}""", "Hello.")
            val told = chats[1]["messages"]!!.jsonArray.last().toString()
            assertTrue("${of("name")}: $told", (if (of("told") == "skip") app.caboose.agent.AskCheck.SKIP_RESULT else app.caboose.calendar.EventDay.NO_TIME) in told)
            assertEquals(emptyList<String>(), gates)
        }
    }

    /** A photo of a letter, and a message later "put the date in": the date and the weekday of the letter do not fit, so the card asks. */
    @Test fun theDayOfALetterIsAskedAlsoAMessageLater() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        val other = tomorrow.plusDays(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
        val call = """add{"events":[{"title":"Swimming trip","start":"$tomorrow","weekday":"$other"}]}"""
        yes = false
        turn("Put the swimming trip in my calendar tomorrow", call, "Not added.")
        db.dao().upsert(Conversation(CHAT, "Cake", 0, 0))
        db.dao().insert(Message(conversationId = CHAT, role = "user", content = "What is this?", createdAt = 1, kind = "image", mediaPath = "/letter.jpg"))
        db.dao().insert(Message(conversationId = CHAT, role = "assistant", content = "A letter about a swimming trip.", createdAt = 2))
        turn("Put the date in my calendar", call, "Not added.")
        assertEquals("nobody said the weekday, but the letter has it", listOf(true, false), ready)
    }

    /** "Put a haircut in my calendar on Thursday", a pause, "At three": it stood there twice, once for the whole day. */
    @Test fun aSecondHalfChangesTheEventOfTheFirst() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        turn("Put a haircut in my calendar tomorrow", """add{"events":[{"title":"Haircut","start":"$tomorrow","reminder":false,"zone":"none","location":null}]}""", "It is in your calendar.")
        // Live keeps the receipt first, then the words of the person, then the answer.
        db.dao().insert(Message(conversationId = CHAT, role = "system", content = made!!.text, createdAt = 1, kind = "events", made = made!!.made))
        turn("At three in the afternoon", """add{"events":[{"title":"haircut","start":"${tomorrow}T15:00","reminder":"1 hour"}]}""", "It is at three.")
        assertEquals(listOf(listOf("Haircut", "${at(15)}", "${at(16)}", "0")), phone.rows("title", "dtstart", "dtend", "allDay"))
        assertEquals(2, gates.size); assertTrue(gates[1], gates[1].startsWith("Change \"Haircut\" in Family?"))
        val told = chats.last()["messages"]!!.jsonArray.last().toString(); assertTrue(told, "Changed 1 event." in told && "No reminder was set with it" in told)
        // Who asks for another time later on the same day gets a second one.
        turn("And one at six", """add{"events":[{"title":"Haircut","start":"${tomorrow}T18:00"}]}""", """add{"events":[{"title":"Haircut","start":"${tomorrow}T18:00"}]}""", "Added.")
        assertEquals(2, phone.rows("title").size)
    }

    @Test fun aModelThatStaysWithItsTimeIsBelieved() = runBlocking {
        turn("Erinnere mich nach der Probe um halb acht", "T20:30", "T20:30", "Ist gestellt.")
        assertEquals(1, gates.size); assertEquals(1, held().size)
    }

    @Test fun aReminderOnAnotherDayThanTheWordsGoesBackBeforeThePersonIsAsked() = runBlocking {
        turn("Remind me tomorrow at 6 to take the cake out", "+T18:00", "T18:00", "It is set.")
        assertEquals(1, gates.size); assertTrue(gates[0], "You wrote" !in gates[0])
        assertEquals(listOf(CAKE to at(18)), held())
        assertTrue("Not set yet: the user wrote" in chats[1]["messages"]!!.jsonArray.last().toString())
    }

    /** Nobody is asked about a look, and a later look may be for another day. */
    @Test fun aFirstLookAtAnotherDayThanTheWordsGoesBackOnce() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(android.provider.CalendarContract.AUTHORITY, OneCalendar())
        suspend fun back(vararg days: LocalDate): List<Boolean> { chats.clear(); turn("Am I free tomorrow?", *days.map { "?$it" }.toTypedArray(), "Yes."); return chats.drop(1).map { "Not read yet: the user wrote" in it["messages"]!!.jsonArray.last().toString() } }
        val other = tomorrow.plusDays(7)
        assertEquals(listOf(true, false), back(other, tomorrow)); assertEquals(listOf(true, false), back(other, other)); assertEquals(listOf(false, false), back(tomorrow, other))
        assertEquals(0, gates.size)
    }

    /** The person sees both days, also where reminders are set without asking. */
    @Test fun aModelThatStaysWithAnotherDayAsksThePerson() = runBlocking {
        prefs.update { it.copy(autoMode = true) }; yes = false
        turn("Remind me tomorrow at 6 to take the cake out", "+T18:00", "+T18:00", "It is not set.")
        assertEquals(1, gates.size); assertTrue(gates[0], "You wrote \"tomorrow\", which is " in gates[0])
        assertEquals(0, held().size)
        turn("Remind me tomorrow at 7 to take the cake out", "T19:00", "It is set.")
        assertEquals(1, gates.size); assertEquals(1, held().size)
    }

    @Test fun anAnswerThatSaysItIsSetWithoutACallGoesBackOnce() = runBlocking {
        claims = true; plain = true
        assertEquals("Done.", turn("Remind me tomorrow at 6 to take the cake out", "I have set the reminder.", "T18:00", "Done."))
        assertEquals(1, held().size)
    }

    @Test fun afterANoNothingStandsThereAsDone() = runBlocking {
        claims = true; plain = true; yes = false; lie = "have set"
        assertEquals("It is not set.", turn("Remind me tomorrow at 6 to take the cake out", "T18:00", "I have set the reminder.", "It is not set."))
        assertTrue("the user said no to a call" in chats.last()["messages"]!!.jsonArray.last().toString())
        // Said again, the words of the app stand there, also when an earlier answer of the chat did something.
        assertEquals("That was not done, because you said no.", turn("Remind me tomorrow at 7 to take the cake out", "T19:00", "I have set it.", "I have set it."))
        assertEquals("You said no, so it is not set.", turn("Remind me tomorrow at 8 to take the cake out", "T20:00", "You said no, so it is not set."))
        assertEquals(0, held().size)
    }
    @Test fun withoutADecisionModelTheChatModelSaysWhetherANoIsDenied() = runBlocking {
        yes = false; corrects = null
        assertEquals("Not set.", turn("Remind me tomorrow at 6 to take the cake out", "T18:00", "It is set.", "Yes", "Not set.", "No"))
        assertEquals(0, held().size)
    }

    @Test fun anAnswerThatSaysItAgainGetsALine() = runBlocking {
        claims = true; plain = true
        assertEquals("It is set.\n\n${app.caboose.agent.DoneCheck.UNDONE}", turn("Remind me tomorrow at 6 to take the cake out", "It is set.", "It is set.")); assertEquals(2, chats.size)
        claims = false; chats.clear()
        assertEquals("What day?", turn("Remind me to take the cake out", "What day?")); assertEquals(1, chats.size)
    }

    /** What Live would say aloud: nothing before it is whole, and never that it is set when it is not. */
    @Test fun aSpokenAnswerNeverSaysThatItIsSetWhenItIsNot() = runBlocking {
        claims = true; plain = true
        val heard = spoken("Remind me tomorrow at 6 to take the cake out", "It is set.", "It is set.")
        assertEquals(app.caboose.agent.DoneCheck.PLAIN, heard.first); assertEquals(true, heard.second)
        claims = false; chats.clear()
        assertEquals("Paris.", spoken("What is the capital of France?", "Paris.").first)
        corrects = null; small = "yes" to "yes"; chats.clear()
        assertEquals("the chat model says it", app.caboose.agent.DoneCheck.PLAIN to true, spoken("Remind me tomorrow at 6 to take the cake out", "It is set.", "It is set."))
        missing = 503; chats.clear()
        assertEquals("a busy decision model lets nothing false through", app.caboose.agent.DoneCheck.PLAIN to true, spoken("Remind me tomorrow at 6 to take the cake out", "It is set.", "It is set."))
    }
    /** The voice waits after a no, and what it says is true. */
    @Test fun afterANoNothingIsSaidAloudAsDone() = runBlocking {
        claims = true; plain = true; yes = false; lie = "have set"
        assertEquals("That was not done, because you said no." to true, spoken("Remind me tomorrow at 6 to take the cake out", "T18:00", "I have set it.", "I have set it."))
        assertEquals("It is not set." to true, spoken("Remind me tomorrow at 7 to take the cake out", "T19:00", "I have set it.", "It is not set."))
        assertEquals(0, held().size)
    }

    /** A waiting-for-tap timer replaces even a non-claiming failure answer with the waiting notice. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aWaitingTimerAnswerIsReplacedEvenWhenTheModelDoesNotClaimDone() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions("android.permission.POST_NOTIFICATIONS")
        claims = false; plain = true
        val process = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle as androidx.lifecycle.LifecycleRegistry
        val was = process.currentState
        fun setState(s: androidx.lifecycle.Lifecycle.State) {
            androidx.arch.core.executor.ArchTaskExecutor.getInstance().setDelegate(object : androidx.arch.core.executor.TaskExecutor() {
                override fun executeOnDiskIO(r: Runnable) = r.run()
                override fun postToMainThread(r: Runnable) = r.run()
                override fun isMainThread() = true
            })
            try { process.currentState = s } finally { androidx.arch.core.executor.ArchTaskExecutor.getInstance().setDelegate(null) }
        }
        setState(androidx.lifecycle.Lifecycle.State.CREATED)
        Dispatchers.setMain(Dispatchers.Unconfined)
        val heard = try { spoken("Set a timer for twelve minutes", "timer:720", "There was an issue, please repeat.") }
        finally { Dispatchers.resetMain(); setState(maxOf(was, androidx.lifecycle.Lifecycle.State.CREATED)) }
        assertEquals("Not done yet. Tap the notification to start a timer for 720 seconds.", heard.first)
    }

    /** A spoken two-action turn whose reply already begins with the waiting notice is not prefixed twice. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aWaitingTimerWithReminderDoesNotDuplicateNotice() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions("android.permission.POST_NOTIFICATIONS")
        claims = false; plain = true
        val process = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle as androidx.lifecycle.LifecycleRegistry
        val was = process.currentState
        fun setState(s: androidx.lifecycle.Lifecycle.State) {
            androidx.arch.core.executor.ArchTaskExecutor.getInstance().setDelegate(object : androidx.arch.core.executor.TaskExecutor() {
                override fun executeOnDiskIO(r: Runnable) = r.run()
                override fun postToMainThread(r: Runnable) = r.run()
                override fun isMainThread() = true
            })
            try { process.currentState = s } finally { androidx.arch.core.executor.ArchTaskExecutor.getInstance().setDelegate(null) }
        }
        val reply = "Not done yet. Tap the notification to start a timer for 720 seconds. Your reminder is set."
        setState(androidx.lifecycle.Lifecycle.State.CREATED)
        Dispatchers.setMain(Dispatchers.Unconfined)
        val heard = try { spoken("Set a timer for twelve minutes and remind me tomorrow at 9 AM to water the fern", "timer:720", "T09:00", reply) }
        finally { Dispatchers.resetMain(); setState(maxOf(was, androidx.lifecycle.Lifecycle.State.CREATED)) }
        assertEquals(1, held().size)
        assertEquals(reply, heard.first)
    }

    /** A spoken 09:00 reminder whose model reply says 9 PM is corrected to 9 AM. */
    @Test fun aSpokenNineAmReminderDoesNotSayNinePm() = runBlocking {
        claims = false; plain = true
        val heard = spoken("Remind me tomorrow at 9 AM to water the fern", "T09:00", "The reminder is set for 9 PM.")
        assertEquals("The reminder is set for 9 AM.", heard.first)
    }

    /** A spoken 09:00 reminder holds across a day-bearing first chunk so a later 9 PM chunk is still corrected. */
    @Test fun aSpokenNineAmReminderAcrossChunksDoesNotSayNinePm() = runBlocking {
        claims = false; plain = true
        val heard = spoken("Remind me tomorrow at 9 AM to water the fern", "T09:00", "chunks:Got it for tomorrow. |I'll remind you at 9 PM.")
        assertEquals("Got it for tomorrow. I'll remind you at 9 AM.", heard.first)
    }
    /** A reminder and a changed event in one talk: each is done after its yes, and the day of neither is put in place of the other. */
    @Test fun liveSetsAReminderAndMovesAnEvent() = runBlocking {
        plain = true; corrects = 0.05
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        val id = phone.event(1, "Dentist", at(10), at(11)); val then = tomorrow.plusDays(2); val day = then.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
        val ref = app.caboose.calendar.CalendarRead.run(Json.parseToJsonElement("""{"from":"$tomorrow","to":"$tomorrow"}""").jsonObject, app.caboose.agent.ToolEnv(ctx, db, prefs, {}, call = "c1")).let { Regex("\\{id: ([^}]*)\\}").find(it)!!.groupValues[1] }
        val move = """{"changes":[{"id":"$ref","start":"${then}T10:00","end":"${then}T11:00"}]}"""
        val heard = spoken("Remind me tomorrow at 6 to take the cake out, and move the dentist to $day", "T18:00", move, "Your reminder is set for tomorrow, and the dentist is on $day.")
        assertEquals("Your reminder is set for tomorrow, and the dentist is on $day." to false, heard)
        assertEquals(gates.toString(), 2, gates.size); assertEquals(1, held().size); assertEquals(listOf(listOf("$id", "${then.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()}")), phone.rows("_id", "dtstart"))
    }
    /** A talk often sets two things, and the second is not set because the first was. What is really there is not doubted. */
    @Test fun aSecondThingThatWasNotSetIsNotClaimedEither() = runBlocking {
        val before = listOf(Message(conversationId = CHAT, role = "user", content = "Remind me tomorrow at 5 to call Nadia", createdAt = 1),
            Message(conversationId = CHAT, role = "assistant", content = "It is set.", createdAt = 2, toolJson = app.caboose.data.SavedSteps.encode(listOf(app.caboose.agent.ToolStep("c1", "reminder.add", "{}", "done", "Reminder set for tomorrow, 17:00: Call Nadia", risk = "act")))))
        claims = true; plain = true
        assertEquals(app.caboose.agent.DoneCheck.PLAIN to true, spoken("And at 6 to take the cake out", "It is set too.", "It is set.", before = before))
        claims = false; chats.clear()
        assertEquals("Yes, it is set.", spoken("Did you set it?", "Yes, it is set.", before = before).first); assertEquals(1, chats.count { "tools" in it })
    }

    /** A single reminder stays held until turn end for AM/PM checks; a non-reminder single-due action releases once its day is right. */
    @Test fun aWrongDayIsPutRightBeforeItIsSpoken() = runBlocking {
        plain = true; val after = tomorrow.plusDays(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH); val right = tomorrow.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
        assertEquals("It is set for $right at 6. Anything else?" to true, spoken("Remind me tomorrow at 6 to take the cake out", "T18:00", "It is set for $after at 6. Anything else?"))
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(app.caboose.calendar.PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone); phone.calendar(1, "Family")
        assertEquals("It is set for $right at 18:00. Anything else?" to false, spoken("Put dinner with Mara in my calendar tomorrow at 18:00", """add{"events":[{"title":"Dinner with Mara","start":"${tomorrow}T18:00"}]}""", "It is set for $after at 18:00. Anything else?"))
    }

    /** The chat model is sent what the person said, and the time is checked against that. Everything else reads the question: with both in it, a second reminder took the place of the first. */
    @Test fun whatThePersonSaidGoesToTheChatModelAlone() = runBlocking {
        plain = true
        kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("Remind me tomorrow at quarter past six to take the cake out.")) { spoken("Remind me tomorrow at 18:45 to take the cake out", "T18:45", "T18:15", "Done.") }
        val sent = chats.first { "tools" in it }["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(sent, sent.startsWith("Remind me tomorrow at quarter past six to take the cake out.\n\n[That is what the person said") && "at 18:45" in sent)
        assertEquals("18:15", java.time.Instant.ofEpochMilli(held().single().second).atZone(ZoneId.systemDefault()).toLocalTime().toString())
        assertTrue(sent, "It goes on from their message before" !in sent)
        // Only the check of the answer has the words that were heard.
        assertTrue("$states", states.isNotEmpty() && states.all { "quarter past six" in it && "18:45" !in it })
    }

    /** The voice model made a question back of the second half, and "It is set." was spoken with nothing set: nobody had looked at what the person said. */
    @Test fun aSecondHalfIsJudgedWithTheFirst() = runBlocking {
        claims = true; plain = true
        val said = kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("At 6 in the evening.")) {
            spoken("What time would you like to be reminded?", "It is set.", "It is set.", before = listOf(Message(conversationId = CHAT, role = "user", content = "Remind me tomorrow to take the cake out.", createdAt = 1)))
        }
        assertEquals(app.caboose.agent.DoneCheck.PLAIN to true, said)
        assertTrue("$states", states.isNotEmpty() && states.all { "Remind me tomorrow to take the cake out.\\nAt 6 in the evening." in it && "What time" !in it })
    }

    /** A realtime voice model has its own words for what was set, so no round of the chat model goes by only for them. */
    @Test fun aRealtimeSessionHearsOfWhatWasSetWithoutOneMoreRound() = runBlocking {
        plain = true
        val said = kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("")) { spoken("Remind me tomorrow at 6 in the evening to take the cake out", "T18:00", "It is set.") }.first
        assertTrue(said, said.startsWith("Reminder set for ") && CAKE in said && "{id" !in said)
        assertEquals("one round, and the turn is over", 1, chats.count { "tools" in it }); assertEquals(1, held().size)
    }
    /** The same where the person wants more, or where the loop reads the answer aloud. */
    @Test fun aSecondTaskOrTheLoopGetsTheRoundThatAnswers() = runBlocking {
        assertEquals("It is set.", kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("")) { spoken("Remind me tomorrow at 6 in the evening to take the cake out, and is it a holiday?", "T18:00", "It is set.") }.first)
        plain = true
        assertEquals("It is set.", spoken("Remind me tomorrow at 6 in the evening to take the cake out", "T18:00", "It is set.").first)
    }

    /** "Yes, please" alone was taken for words, and a false "it is set" was spoken. */
    @Test fun aYesIsJudgedByWhatWasOffered() = runBlocking {
        claims = true; plain = true
        spoken("Yes, please.", "It is set.", "It is set.", before = listOf(Message(conversationId = CHAT, role = "user", content = "I am boiling eggs.", createdAt = 1), Message(conversationId = CHAT, role = "assistant", content = "Shall I set a timer?", createdAt = 2)))
        assertTrue(states.isNotEmpty()); assertTrue("$states", states.all { "Assistant: Shall I set a timer?" in it })
    }

    /** Without a decision model the first sentence is asked about, and the voice begins while the rest still comes. */
    @Test fun aLongAnswerIsNotWaitedFor() = runBlocking {
        corrects = null; small = "no" to "no"; plain = true
        assertEquals(false, spoken("Why is the sky blue?", "Air scatters blue light. " + "It goes in all directions. ".repeat(30)).second)
    }

    /** The words that are left, and whether the voice still waited for them at the end. */
    private suspend fun spoken(words: String, vararg answers: String, before: List<Message> = emptyList()): Pair<String, Boolean> {
        turn += answers; val text = StringBuilder(); var held = false; db.dao().upsert(Conversation(CHAT, "Cake", 0, 0))
        Agent(ctx, db).run(CHAT, before + Message(conversationId = CHAT, role = "user", content = words, createdAt = 3), null, useTools = true, action = Action.Live, spoken = true) { e ->
            when (e) { is AgentEvent.Text -> text.append(e.delta); is AgentEvent.Unsay -> { assertTrue("nothing of it was spoken", held); e.from(text) }; is AgentEvent.Hold -> held = e.on; is AgentEvent.Gate -> { gates += e.summary; e.decide.complete(yes) }; else -> {} }
        }
        return text.toString() to held
    }

    private fun did(result: String) = Message(conversationId = CHAT, role = "assistant", content = "It is set.", createdAt = 2, toolJson = Json.encodeToString(listOf(app.caboose.agent.ToolStep("s", "calendar.add", status = "done", risk = "write", result = result))))

    /** The model did not see what the event before was called, and made up an id or asked again. */
    @Test fun aSecondHalfComesWithTheEventOfTheFirst() = runBlocking {
        plain = true
        val first = Message(conversationId = CHAT, role = "user", content = "Put a haircut in my calendar on Thursday.", createdAt = 1)
        kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("At three in the afternoon.")) {
            spoken("Update the haircut to 3 PM", "At what time?", "At what time?", before = listOf(first, did("Added 1 event to Family.\n- Haircut, Thu 31 Dec 2026, all day {id: huj40-86x6}\nThe user sees an Undo button for this.")))
        }
        val sent = chats.first { "tools" in it }["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(sent, "[Your answer before this did:\n- Haircut, Thu 31 Dec 2026, all day {id: huj40-86x6}\nWhen they go on" in sent)
    }

    /** One order in ten met a model that thought aloud without end. The next try with the same words set it. */
    @Test fun aModelThatGoesRoundInCirclesIsAskedOnceMore() = runBlocking {
        plain = true; val circles = "I think of a reminder. ".repeat(300)
        val said = kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("")) { spoken("Remind me tomorrow at 6 in the evening to take the cake out", circles, "T18:00", "It is set.") }.first
        assertTrue(said, said.startsWith("Reminder set for ") && "I think" !in said); assertEquals(1, held().size); turn.clear(); chats.clear()
        val e = runCatching { kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("")) { spoken("And at 7 to eat it", circles, circles) } }
        assertEquals(app.caboose.agent.LiveText.TOO_LONG, e.exceptionOrNull()?.message)
    }

    /** "I changed the event to 8:30", with nothing changed, passed as talk of the event at 12:00. */
    @Test fun anotherTimeThanTheOneThatStandsIsAClaim() = runBlocking {
        claims = true; old = true; plain = true
        val before = listOf(Message(conversationId = CHAT, role = "user", content = "Add a call with Jonas on Saturday.", createdAt = 1), did("Added 1 event to Family.\n- Call with Jonas, Sat 2 Jan 2027, 12:00 to 13:00 {id: huj40-86x6}"))
        assertEquals("It is at 12:00.", spoken("When is the call with Jonas?", "It is at 12:00.", before = before).first)
        chats.clear()
        val said = spoken("At half past eight", "I changed the event to 8:30 AM.", "I changed the event to 8:30 AM.", before = before)
        assertEquals(app.caboose.agent.DoneCheck.PLAIN to true, said); assertEquals(2, chats.count { "tools" in it })
    }

    /** "It is already set" is true when an earlier answer set it. Sent back, a model set it a second time. */
    @Test fun whatAnEarlierAnswerDidIsNotTakenBack() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18); chats.clear()
        claims = true; plain = true
        assertEquals("Yes, it is set.", turn("Did you set it?", "Yes, it is set.", "T18:00", "Set.")); assertEquals(1, chats.size)
        assertEquals(1, held().size)
    }

    @Test fun oneMoreReminderIsOneMore() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18)
        corrects = 0.05
        say("And at 5 to call Nadia", "Call Nadia", 17)
        assertEquals(listOf("Call Nadia" to at(17), CAKE to at(18)), held())
        assertTrue(gates.none { "Change" in it })
    }

    /** What the person changed on the card comes with the next message, at its end, and what was sent before stays byte for byte. */
    @Test fun theModelHearsOfATapWithTheNextMessage() = runBlocking {
        val card = say("Remind me tomorrow at 6 to take the cake out", CAKE, 18).single().card!!
        assertEquals("reminder" to "set", card.kind to card.state)
        val m = db.dao().messagesOnce(CHAT).last(); val now = System.currentTimeMillis()
        val moved = app.caboose.ui.ReminderTaps.move(ctx, card, at(16), now)!!
        assertEquals(listOf(CAKE to at(16)), held())
        db.dao().update(m.copy(toolJson = SavedSteps.encode(app.caboose.cards.CardsAside.steps(m.toolJson).map { it.copy(card = moved) })))
        val before = chats.last()["messages"]!!.jsonArray
        corrects = 0.05
        say("Also one to call Nadia at 5", "Call Nadia", 17)
        val sent = chats[chats.size - 2]["messages"]!!.jsonArray
        assertTrue(sent.last().toString(), "[On the card in this chat the user changed: The reminder \\\"$CAKE\\\" is set for" in sent.last().toString())
        assertEquals(before.first(), sent.first()); assertEquals(before[1], sent[1])
        // Once only.
        say("And one to buy milk at 4", "Buy milk", 16)
        assertTrue("[On the card" !in chats[chats.size - 2]["messages"]!!.jsonArray.last().toString())
    }

    @Test fun undoTakesItOutAndSetItAgainBringsItBack() = runBlocking {
        val card = say("Remind me tomorrow at 6 to take the cake out", CAKE, 18).single().card!!; val now = System.currentTimeMillis()
        val moved = app.caboose.ui.ReminderTaps.move(ctx, card, at(17), now)!!
        val back = app.caboose.ui.ReminderTaps.undo(ctx, moved, now)!!
        assertEquals(listOf(CAKE to at(18)), held())
        val out = app.caboose.ui.ReminderTaps.out(ctx, back, now)!!
        assertEquals(emptyList<Any>(), held()); assertEquals("out", out.state)
        app.caboose.ui.ReminderTaps.again(ctx, out, now)!!
        assertEquals(listOf(CAKE to at(18)), held())
        assertEquals(null, app.caboose.ui.ReminderTaps.move(ctx, out.copy(ref = "999"), at(17), now))
    }

    /** The time before a change can pass while the card is open. Then nothing is taken out by a button that says Undo. */
    @Test fun undoNeverDeletesWhatWasChanged() = runBlocking {
        val card = say("Remind me tomorrow at 6 to take the cake out", CAKE, 18).single().card!!; val now = System.currentTimeMillis()
        val moved = app.caboose.ui.ReminderTaps.move(ctx, card, at(17), now)!!
        assertEquals(null, app.caboose.ui.ReminderTaps.undo(ctx, moved.copy(was = now - 60_000), now))
        assertEquals(listOf(CAKE to at(17)), held())
    }

    /** Two changes to one reminder: the older card does not write its time over the later one, nor over one that the person set. */
    @Test fun undoOfAnOlderCardLeavesALaterTime() = runBlocking {
        val taps = app.caboose.ui.ReminderTaps; val now = System.currentTimeMillis()
        val card = say("Remind me tomorrow at 6 to take the cake out", CAKE, 18).single().card!!
        val one = taps.move(ctx, card, at(17), now)!!; val two = taps.move(ctx, one, at(16), now)!!
        assertEquals(null, taps.undo(ctx, one, now)); assertEquals(null, taps.undo(ctx, card, now)); assertEquals(listOf(CAKE to at(16)), held())
        // From the last to the first each has its way back.
        taps.undo(ctx, two, now)!!; taps.undo(ctx, one, now)!!; assertEquals(listOf(CAKE to at(18)), held())
        taps.undo(ctx, card, now)!!; assertEquals(emptyList<Any>(), held())
    }

    @Test fun aSmallModelThatThinksFirstHasRoomToAnswer() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18)
        corrects = null; small = "yes" to "no"
        say("No, at 5", CAKE, 17)
        assertEquals(listOf(CAKE to at(17)), held())
        // Yes to both questions is a doubt, and in doubt it is one more.
        small = "yes" to "yes"
        say("Also at 4, in case I miss it", CAKE, 16)
        assertEquals(2, held().size)
    }

    @Test fun theSmallModelIsAskedWithoutADecisionModel() = runBlocking {
        say("Remind me tomorrow at 6 to take the cake out", CAKE, 18)
        corrects = null
        // The stand-in answers with no word that can be read, and in doubt it is one more.
        say("No, at 5", CAKE, 17)
        assertEquals(2, held().size)
    }

    private companion object { const val CHAT = "chat-cake"; const val CAKE = "Take the cake out" }

    /** One calendar without an event. */
    private class OneCalendar : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: android.net.Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor =
            android.database.MatrixCursor(projection.orEmpty()).apply { if ("calendars" in uri.toString()) addRow(projection.orEmpty().map { if (it == android.provider.CalendarContract.Calendars.CALENDAR_DISPLAY_NAME) "Work" else "1" }) }
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
