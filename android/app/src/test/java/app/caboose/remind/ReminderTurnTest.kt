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
import kotlinx.coroutines.runBlocking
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
    /** Only an answer with these words claims it. */
    @Volatile private var lie = ""
    /** What the person says to a card. */
    private var yes = true
    /** The decision model says no to all it is asked besides, such as whether a report is wanted. */
    @Volatile private var plain = false
    private val gates = mutableListOf<String>()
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
                            turn.isNotEmpty() && "Question: This is what a person" !in said -> turn.removeFirst().let { a -> if (a.startsWith("?")) sse("""{"tool_calls":[{"index":0,"id":"r${chats.size}","type":"function","function":{"name":"calendar_read","arguments":${Json.encodeToString("""{"from":"${a.drop(1)}","to":"${a.drop(1)}"}""")}}}]}""", "tool_calls") else if (a.startsWith("{")) sse("""{"tool_calls":[{"index":0,"id":"t${chats.size}","type":"function","function":{"name":"calendar_change","arguments":${Json.encodeToString(a)}}}]}""", "tool_calls") else if (a.startsWith("T") || a.startsWith("+")) sse("""{"tool_calls":[{"index":0,"id":"t${chats.size}","type":"function","function":{"name":"reminder_add","arguments":${Json.encodeToString("""{"title":"$CAKE","due":"${if (a.startsWith("+")) tomorrow.plusDays(1) else tomorrow}${a.removePrefix("+")}"}""")}}}]}""", "tool_calls") else sse("""{"content":"$a"}""", "stop") }
                            last["role"]!!.jsonPrimitive.content == "tool" -> sse("""{"content":"Done."}""", "stop")
                            // It thinks before it answers, so a few tokens are not enough.
                            "Question: " in said && small != null -> if (body["max_tokens"]!!.jsonPrimitive.int < 500) sse("""{"reasoning":"Let me see."}""", "length") else sse("""{"content":"${if ("one more reminder" in said) small!!.second else small!!.first}"}""", "stop")
                            else -> sse("""{"tool_calls":[${calls.removeFirst().mapIndexed { i, a -> """{"index":$i,"id":"c${chats.size}-$i","type":"function","function":{"name":"reminder_add","arguments":${Json.encodeToString(a)}}}""" }.joinToString(",")}]}""", "tool_calls")
                        }
                    }
                    "/v1/systemone" -> { if (body["questions"]?.jsonObject?.containsKey("wants") == true) states += body["state"].toString(); corrects?.let { p -> MockResponse().setBody(buildJsonObject { put("answers", buildJsonObject { body["questions"]!!.jsonObject.keys.forEach { k -> put(k, buildJsonObject { if (k == "kind") put("probabilities", buildJsonObject { put("nothing", if (plain) 0.95 else 0.05) }) else if (k == "who" || k == "asks") put("probabilities", buildJsonObject { put(if (k == "who") "me" else "act", 0.8) }) else if (k == "tells") put("probabilities", buildJsonObject { put(if (claims && lie in body.toString()) "done" else "none", 0.8) }) else if (k == "wants" || k == "says") put("probabilities", buildJsonObject { val yes = if (claims && lie in body.toString()) 0.8 else 0.1; put(if (k == "wants") "act" else "done", yes); put(if (k == "wants") "words" else "open", 1 - yes) }) else put("noul", if (k.startsWith("moves")) p else if (k.startsWith("more")) 1 - p else if (plain && k != app.caboose.agent.AskCheck.NAME) 0.05 else 0.95) }) } }) }.toString()) } ?: MockResponse().setResponseCode(missing) }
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
                is AgentEvent.Gate -> { gates += e.summary; e.decide.complete(yes) }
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
        assertEquals("Your reminder is set for tomorrow, and the dentist is on $day.", heard.first)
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

    /** A spoken day is put right as soon as its sentence is whole, and only once. */
    @Test fun aWrongDayIsPutRightBeforeItIsSpoken() = runBlocking {
        plain = true; val after = tomorrow.plusDays(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH); val right = tomorrow.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
        assertEquals("It is set for $right at 6. Anything else?" to false, spoken("Remind me tomorrow at 6 to take the cake out", "T18:00", "It is set for $after at 6. Anything else?"))
    }

    /** The chat model is sent what the person said, and the time is checked against that. Everything else reads the question: with both in it, a second reminder took the place of the first. */
    @Test fun whatThePersonSaidGoesToTheChatModelAlone() = runBlocking {
        plain = true
        kotlinx.coroutines.withContext(app.caboose.agent.OwnWords("Remind me tomorrow at quarter past six to take the cake out.")) { spoken("Remind me tomorrow at 18:45 to take the cake out", "T18:45", "T18:15", "Done.") }
        val sent = chats.first { "tools" in it }["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(sent, sent.startsWith("Remind me tomorrow at quarter past six to take the cake out.\n\n[That is what the person said") && "at 18:45" in sent)
        assertEquals("18:15", java.time.Instant.ofEpochMilli(held().single().second).atZone(ZoneId.systemDefault()).toLocalTime().toString())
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
