package app.caboose.calendar

import android.app.Application
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import app.caboose.net.Json
import app.caboose.ui.undoEvents
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Several cards of one chat about the same events: whatever the order of their Undos, the calendar ends as it was before the first. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UndoOrdersTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Europe/Berlin"); private val usual = TimeZone.getDefault()
    private lateinit var phone: PhoneCalendars
    private var dav: DavServer? = null
    private val dao get() = AppDb.get(app).dao()
    private var shown: AgentEvent.Events? = null; private var calls = 0

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone)); TestKeyStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
    }
    @After fun down() { TimeZone.setDefault(usual); clear() }
    private fun clear() = runBlocking { dao.clearMessages(); dao.clearConversations(); MailHub.accounts(app).let { a -> a.all.forEach { a.remove(it.id) } }; dav?.web?.shutdown(); dav = null }

    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject

    /** Where the events are: on the phone, or in an account whose server says the ETag of a write or does not. */
    private enum class Where { Phone, Account, Quiet }

    private fun start(where: Where) = runBlocking {
        clear(); shown = null; calls = 0; phone = PhoneCalendars().also { it.onCreate() }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        if (where == Where.Phone) { phone.calendar(1, "Family"); phone.event(1, "Choir", ms("2027-01-08T19:00"), ms("2027-01-08T20:00"), "eventLocation" to "Old hall") }
        else {
            val d = DavServer(where == Where.Account); dav = d
            d.set("/cal/choir.ics", IcalWrite.event("choir", "Choir", ms("2027-01-08T19:00"), ms("2027-01-08T20:00"), false, "Old hall", "", zone, null))
            val core = MailHub.accounts(app).save(MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "x"), "", 1)
            core.store.update { MailPrefs(state = MailState.write(MailState.Connected), caldavCalendars = listOf(d.calendar)) }
        }
        Prefs.get(app).update { it.copy(calendarTo = 0, remoteCalendarTo = "") }
        dao.upsert(Conversation("c", "Music lessons", 1, 1))
    }

    private suspend fun events() = CalendarRead.occurrences(app, TimeWindow(LocalDate.parse("2027-01-01").atStartOfDay(zone), LocalDate.parse("2027-02-01").atStartOfDay(zone)), CalendarRead.calendars(app)) +
        CalendarHub.occurrences(app, java.time.Instant.ofEpochMilli(ms("2027-01-01T00:00")), java.time.Instant.ofEpochMilli(ms("2027-02-01T00:00")), emptySet(), zone).first
    private suspend fun calendar() = events().sortedBy { it.begin }.map { "${it.title} ${java.time.Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDateTime()} ${it.place}".trim() }
    private suspend fun id(title: String) = EventId.of(events().single { it.title == title })

    /** One call of the turn, with its card and its step in the chat. */
    private suspend fun act(name: String, a: String) {
        val call = "call-${++calls}"; val env = ToolEnv(app, AppDb.get(app), Prefs.get(app), { if (it is AgentEvent.Events) shown = it }, call = call)
        val adds = name == CalendarAdd.NAME; val said = if (adds) CalendarAdd.run(CalendarAdd.pin(app, name, args(a), true), env) else CalendarChange.run(CalendarChange.pin(app, name, args(a), true), env)
        dao.insert(Message(conversationId = "c", role = "system", content = shown!!.text, createdAt = calls.toLong(), kind = CalendarAdd.KIND, made = shown!!.made))
        dao.insert(Message(conversationId = "c", role = "assistant", content = "Done.", createdAt = calls.toLong(), toolJson = SavedSteps.encode(listOf(ToolStep(call, if (adds) CalendarAdd.LABEL else CalendarChange.LABEL, args = a, status = "done", result = said)))))
    }
    private suspend fun add(n: Int) = act(CalendarAdd.NAME, """{"events":[${(1..n).joinToString(",") { """{"title":"Lesson $it","start":"2027-01-0${it + 3}T15:00","location":"Room $it"}""" }}]}""")
    private suspend fun change(vararg c: String) = act(CalendarChange.NAME, """{"changes":[${c.joinToString(",")}]}""")
    private suspend fun move(t: String, to: String) = change("""{"id":"${id(t)}","start":"$to"}""")
    private suspend fun place(t: String, to: String) = change("""{"id":"${id(t)}","location":"$to"}""")
    private suspend fun out(vararg t: String) = change(*t.map { """{"id":"${id(it)}","remove":true}""" }.toTypedArray())

    private suspend fun cards() = dao.messagesOnce("c").filter { it.kind == CalendarAdd.KIND }
    private fun orders(n: Int): List<List<Int>> = if (n == 0) listOf(emptyList()) else orders(n - 1).flatMap { o -> (0..o.size).map { i -> o.take(i) + (n - 1) + o.drop(i) } }

    /** What a turn can do with the events, by a name that a failure shows. */
    private val turns: Map<String, suspend () -> Unit> = buildMap {
        for (n in 1..3) for (k in 1..n) put("add $n, take $k out") { add(n); out(*(n - k + 1..n).map { "Lesson $it" }.toTypedArray()) }
        for (n in 1..3) put("add $n, move one, take one out") { add(n); move("Lesson $n", "16:30"); out("Lesson $n") }
        for (n in 1..3) put("add $n, move one, another place") { add(n); move("Lesson 1", "16:30"); place("Lesson 1", "Studio") }
        put("add 3, take 2 out one by one") { add(3); out("Lesson 1"); out("Lesson 3") }
        put("move, another place, take out one that was there") { move("Choir", "18:00"); place("Choir", "New hall"); out("Choir") }
        put("add 2, one card for one of them and one that was there") { add(2); change("""{"id":"${id("Lesson 1")}","start":"17:00"}""", """{"id":"${id("Choir")}","location":"New hall"}"""); out("Lesson 1", "Lesson 2") }
    }

    @Test fun anyOrderEndsWithTheCalendarAsItWas() = runBlocking {
        val wrong = ArrayList<String>()
        // A server that never says a tag is asked for it, so it holds there too.
        for (where in Where.entries) for ((name, turn) in turns) {
            start(where); turn(); val n = cards().size
            for (order in orders(n)) {
                start(where); val was = calendar(); turn(); val all = cards(); val said = ArrayList<String>()
                for (i in order) {
                    // A card that went with another has no Undo any more.
                    if (cards().none { it.id == all[i].id }) continue
                    val u = undoEvents(app, dao, all[i]); said += u?.said ?: "nothing"
                    val now = calendar()
                    if (u != null && (u.said == "Your calendar is as it was before.") && now != was && cards().isEmpty()) wrong += "$where, $name, $order: says so, but $now"
                }
                if (calendar() != was) wrong += "$where, $name, $order: ${calendar()}, said $said"
                if (cards().isNotEmpty()) wrong += "$where, $name, $order: ${cards().size} cards still offer Undo"
            }
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The person writes another place or time into an event by hand. */
    private fun byHand(title: String, place: String? = null, hour: Int? = null) {
        val d = dav
        if (d == null) { place?.let { phone.db.execSQL("UPDATE events SET eventLocation = '$it' WHERE title = '$title'") }; hour?.let { phone.db.execSQL("UPDATE events SET dtstart = dtstart + ${it * 3_600_000L}, dtend = dtend + ${it * 3_600_000L} WHERE title = '$title'") }; return }
        val (path, ics) = d.events.entries.single { "SUMMARY:$title" in it.value }.toPair()
        d.set(path, ics.let { i -> place?.let { i.replace(Regex("LOCATION:[^\r\n]*"), "LOCATION:$it") } ?: i }.let { i -> hour?.let { h -> i.replace(Regex("(DT(?:START|END)[^\r\n]*T)(\\d\\d)")) { m -> m.groupValues[1] + "%02d".format(m.groupValues[2].toInt() + h) } } ?: i })
    }

    @Test fun whatThePersonChangedByHandStaysInAnyOrder() = runBlocking {
        val wrong = ArrayList<String>()
        val turns = mapOf<String, suspend () -> Unit>(
            "a place at the end" to { add(2); move("Lesson 1", "16:30"); byHand("Lesson 1", place = "Garden") },
            "a time at the end" to { add(2); place("Lesson 1", "Studio"); byHand("Lesson 1", hour = 2) },
            "a time in between" to { add(2); byHand("Lesson 1", hour = 2); place("Lesson 1", "Studio") },
            "a place in between" to { add(2); byHand("Lesson 1", place = "Garden"); move("Lesson 1", "18:00") },
            "a place, then out" to { add(2); byHand("Lesson 1", place = "Garden"); out("Lesson 1") },
        )
        for (where in listOf(Where.Phone, Where.Account)) for ((name, turn) in turns) for (order in orders(2)) {
            start(where); turn(); val all = cards(); val said = order.mapNotNull { i -> undoEvents(app, dao, all[i])?.said }
            val now = calendar(); val lesson = now.singleOrNull { it.startsWith("Lesson 1") }.orEmpty()
            if (!(if ("place" in name) "Garden" in lesson else "T17:00" in lesson)) wrong += "$where, $name, $order: $now, said $said"
            if (now.any { it.startsWith("Lesson 2") }) wrong += "$where, $name, $order: the other one is still there: $now"
            if (said.none { "left alone: Lesson 1" in it }) wrong += "$where, $name, $order: nothing says that it stays: $said"
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** `undo-halves.json`: the second half of an order changes the event that the first one added. The iPhone app runs the same. */
    @Test fun twoHalvesOfOneOrderAreTakenBackInAnyOrder() = runBlocking {
        val wrong = ArrayList<String>(); val cases = Json.parseToJsonElement(javaClass.getResource("/undo-halves.json")!!.readText()).jsonObject["events"]!!.jsonArray.map { it.jsonObject }
        suspend fun now() = events().filter { it.title != "Choir" }.map { val at = java.time.Instant.ofEpochMilli(it.begin); "${it.title} ${if (it.allDay) at.atZone(java.time.ZoneOffset.UTC).toLocalDate() else at.atZone(zone).toLocalDateTime()} ${it.place}" }
        for (where in Where.entries) for (c in cases) for (order in orders(2)) {
            fun s(k: String) = c[k]?.jsonPrimitive?.content.orEmpty()
            fun l(k: String) = c[k]!!.jsonArray.map { it.jsonPrimitive.content }
            val name = "$where, ${s("name")}, $order"; start(where)
            fun same(what: String, want: List<String>, got: List<String>) { if (want != got) wrong += "$name, $what: $got" }
            suspend fun say(words: String) = dao.insert(Message(conversationId = "c", role = "user", content = words, createdAt = calls.toLong()))
            say("Put a haircut in my calendar"); act(CalendarAdd.NAME, """{"events":[{"title":"${s("title")}","start":"${s("first")}","location":"Room 1"}]}""")
            if (s("when") == "between") byHand(s("title"), place = s("hand"))
            say("At three"); val said = args("""{"events":[{"title":"${s("title").lowercase()}","start":"${s("then")}"}]}""")
            val change = CalendarAdd.corrects(app, CalendarAdd.NAME, said, CalendarAdd.made(emptyList(), dao.messagesOnce("c")))
            if (change == null) { wrong += "$name: a second event"; continue }
            act(CalendarChange.NAME, change.toString()); if (s("when") == "after") byHand(s("title"), place = s("hand"))
            same("both halves", l("whole"), now()); val all = cards(); val told = ArrayList<String>()
            for (i in order) {
                if (cards().none { it.id == all[i].id }) continue
                told += undoEvents(app, dao, all[i])!!.said
                // Red while the event had only its name since the change, so the half said again put a second one beside it.
                if (order[0] == 1 && told.size == 1 && s("when") != "after" && CalendarAdd.corrects(app, CalendarAdd.NAME, said, CalendarAdd.made(emptyList(), dao.messagesOnce("c"))) == null) wrong += "$name: said again, a second event"
                if (order[0] == 1 && told.size == 1 && s("when") != "after") same("the second is back", l("half"), now())
            }
            same("both back", if (where == Where.Phone && "or" in c) l("or") else l("end"), now())
            // With nothing changed by hand every word is known. Else the first half names what it leaves alone.
            if (s("hand").isEmpty()) same("words", if (order[0] == 1) listOf("This change is taken back.", "The event is out of your calendar again.") else listOf("The event is out of your calendar again."), told)
            else if (told.none { "left alone: ${s("title")}" in it }) wrong += "$name, words: $told"
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun theWordsAreTrueAfterEachOne() = runBlocking {
        // The wrong ones come back first, and then all go.
        start(Where.Phone); add(3); out("Lesson 2", "Lesson 3"); var c = cards()
        assertEquals("2 events are back in your calendar.", undoEvents(app, dao, c[1])!!.said); assertEquals("3 events are out of your calendar again.", undoEvents(app, dao, c[0])!!.said)
        // The addition takes the other card along, and its step says so.
        start(Where.Phone); add(3); out("Lesson 2", "Lesson 3"); c = cards(); val u = undoEvents(app, dao, c[0])!!
        assertEquals("3 events are out of your calendar again.", u.said); assertEquals(listOf("call-2" to "Your calendar is as it was before."), u.others.map { it.call to it.step }); assertNull(undoEvents(app, dao, c[1]))
        // A card that also has an event of its own keeps that one, and names only it.
        start(Where.Phone); add(1); change("""{"id":"${id("Lesson 1")}","start":"17:00"}""", """{"id":"${id("Choir")}","remove":true}"""); undoEvents(app, dao, cards()[0])
        assertEquals("Took 1 event out of the calendar\nChoir, Fri 8 Jan 2027, 19:00 to 20:00", cards().single().content)
        assertEquals("Your calendar is as it was before.", undoEvents(app, dao, cards().single())!!.said); assertEquals(listOf("Choir 2027-01-08T19:00 Old hall"), calendar())
        // One change after another: the second goes alone, and the first takes both.
        start(Where.Phone); move("Choir", "18:00"); place("Choir", "New hall"); c = cards()
        assertEquals("This change is taken back.", undoEvents(app, dao, c[1])!!.said); assertEquals("Your calendar is as it was before.", undoEvents(app, dao, c[0])!!.said)
    }

    /** What the steps of the answers say now, by call. */
    private suspend fun stepsNow() = dao.messagesOnce("c").mapNotNull { it.toolJson }.flatMap { Json.decodeFromString<List<ToolStep>>(it) }.associate { it.id to it.result }

    /** Red while only the note was written, and the step of the answer said "Added" until the screen found the time to change it: a restart between left both. */
    @Test fun theStepsSaySoWhenTheNoteIsWritten() = runBlocking {
        start(Where.Phone); add(1)
        undoEvents(app, dao, cards()[0])
        assertEquals(mapOf("call-1" to "Taken out of your calendar again."), stepsNow())
        // The addition takes the other card along, and the step of that one says so too.
        start(Where.Phone); add(3); out("Lesson 2", "Lesson 3")
        undoEvents(app, dao, cards()[0])
        assertEquals(mapOf("call-1" to "Taken out of your calendar again.", "call-2" to "Your calendar is as it was before."), stepsNow())
    }

    /**
     * Red while an Undo that could not reach the account said only how many were out, or that the calendar cannot be reached with none out,
     * and the step and the kept turn went on saying "Added" for events of which one was out.
     */
    @Test fun anUndoOfAnAccountThatWentAwayNamesWhatIsOutAndWhatStands() = runBlocking {
        val away = "The calendar of your mail account cannot be reached. Try Undo again when you are online."
        start(Where.Account); add(3); val d = dav!!; d.away = true
        d.good = d.writes.size
        val none = undoEvents(app, dao, cards()[0])!!
        assertEquals("Nothing was taken back. $away", none.said); assertNull("nothing is out, so nothing is told", none.call)
        assertTrue(stepsNow().getValue("call-1").startsWith("Added 3 events"))
        d.good = d.writes.size + 1
        val part = undoEvents(app, dao, cards()[0])!!
        val said = "Taken back: Lesson 1. Not taken back: Lesson 2 and Lesson 3. $away"
        assertEquals(said, part.said); assertFalse(part.out)
        assertEquals("call-1", part.call); assertEquals("The user took it back, but only in part. $said", part.told); assertEquals("Not all taken back.", part.step)
        assertEquals(mapOf("call-1" to "Not all taken back."), stepsNow())
        // The card keeps the two that stand, and the next try says the same of them.
        d.good = d.writes.size
        assertEquals("Nothing was taken back. $away", undoEvents(app, dao, cards()[0])!!.said)
        d.good = Int.MAX_VALUE
        assertTrue(undoEvents(app, dao, cards()[0])!!.out)
        assertEquals(mapOf("call-1" to "Taken out of your calendar again."), stepsNow())
    }

    /** For the lists that were read before: what is out now, and nothing of what came back. */
    @Test fun aListKnowsWhatIsOutNow() = runBlocking {
        suspend fun gone() = UndoChain.gone(dao.messagesOnce("c")).map { it.title }.distinct().sorted()
        for (w in listOf(Where.Phone, Where.Account)) {
            start(w); add(3); assertEquals("$w", emptyList<String>(), gone())
            out("Lesson 2", "Lesson 3"); assertEquals("$w", listOf("Lesson 2", "Lesson 3"), gone())
            undoEvents(app, dao, cards()[1]); assertEquals("$w", emptyList<String>(), gone())
            undoEvents(app, dao, cards()[0]); assertEquals("$w", listOf("Lesson 1", "Lesson 2", "Lesson 3"), gone())
            // Added again since. On the phone it has another number, so the row of the first one is still of an event that is out.
            add(1); assertEquals("$w", listOf("Lesson 2", "Lesson 3"), gone() - if (w == Where.Phone) setOf("Lesson 1") else emptySet())
        }
    }

    /** The card of an account that cannot be reached keeps its Undo, and the next try ends what is left. */
    @Test fun aServerThatIsAwayForAMomentLosesNothing() = runBlocking {
        for (order in orders(3)) for (good in 0..2) {
            start(Where.Account); val was = calendar(); move("Choir", "18:00"); place("Choir", "New hall"); out("Choir"); val all = cards(); val d = dav!!; d.away = true; d.good = d.writes.size + good
            for (i in order) undoEvents(app, dao, all[i])
            d.good = Int.MAX_VALUE
            for (i in order) undoEvents(app, dao, all[i])
            assertEquals("$order, $good: ${dao.messagesOnce("c").map { it.content }}", was, calendar())
        }
    }

    /** Two cards about one series: what cannot be put back whole stays, and no Undo leaves a day twice or says more than it did. */
    @Test fun aSeriesIsNeverPutBackBesideItsOwnDays() = runBlocking {
        fun at(d: String, h: Int, place: String = "Old hall") = "Band 2027-01-${d}T$h:00 $place"
        suspend fun day(d: String) = EventId.of(events().single { it.title == "Band" && java.time.Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate().toString() == "2027-01-$d" })
        suspend fun one(d: String, x: String) = change("""{"id":"${day(d)}",$x}""")
        suspend fun all(x: String) = one("12", """$x,"series":"all"""")
        val moveAll = """"start":"18:00""""; val placeAll = """"location":"New hall""""; val move = """"start":"20:00""""; val out = """"remove":true"""
        val before = "Your calendar is as it was before."; val step = "This change is taken back."; val bare = "The series is back, without the days that were changed alone."; val left = "0 of 1 are as before. Changed or deleted since, so left alone: Band."
        val days = listOf("05", "12", "19", "26"); val was = days.map { at(it, 19) }; val moved = days.map { at(it, 18) }; val placed = days.map { at(it, 19, "New hall") }
        class Turn(val name: String, val act: suspend () -> Unit, val order: List<Int>, val said: List<String>, val end: List<String>)
        for (t in listOf(
            Turn("all move, one out", { all(moveAll); one("19", out) }, listOf(1, 0), listOf("The event is back in your calendar.", left), moved),
            Turn("all move, one out", { all(moveAll); one("19", out) }, listOf(0, 1), listOf(left, "The event is back in your calendar."), moved),
            Turn("all move, one moves", { all(moveAll); one("19", move) }, listOf(1, 0), listOf(step, left), moved),
            Turn("all move, one moves", { all(moveAll); one("19", move) }, listOf(0, 1), listOf(left, step), moved),
            Turn("another place for all, one moves", { all(placeAll); one("19", move) }, listOf(0, 1), listOf(left, step), placed),
            Turn("one moves, another place for all", { one("19", move); all(placeAll) }, listOf(0, 1), listOf(before, before), was),
            Turn("one moves, another place for all", { one("19", move); all(placeAll) }, listOf(1, 0), listOf(before, before), was),
            Turn("one moves, all out", { one("19", move); all(out) }, listOf(1, 0), listOf(bare, left), was),
            Turn("one moves, all out", { one("19", move); all(out) }, listOf(0, 1), listOf(left, bare), was),
            Turn("one out, all out", { one("19", out); all(out) }, listOf(0, 1), listOf(left, bare), was),
            Turn("all move, all out", { all(moveAll); all(out) }, listOf(1, 0), listOf("The event is back in your calendar.", before), was),
        )) {
            start(Where.Phone); phone.event(1, "Band", ms("2027-01-05T19:00"), 0, "dtend" to null, "duration" to "P3600S", "rrule" to "FREQ=WEEKLY;COUNT=4", "eventLocation" to "Old hall", "_sync_id" to "s1")
            t.act(); val c = cards()
            assertEquals("${t.name} ${t.order}", t.said, t.order.map { undoEvents(app, dao, c[it])!!.said })
            assertEquals("${t.name} ${t.order}", t.end, calendar().filter { "Band" in it })
        }
    }

    /** Orders beside those of one turn: another chat, a card of 0.22.0, and the person between two Undos. */
    @Test fun otherChatsOldCardsAndThePersonInBetween() = runBlocking {
        // Two chats: what the other one did is a change since. The event is never lost, and never comes back for good unseen.
        for (w in listOf(Where.Phone, Where.Account)) {
            start(w); add(1); dao.upsert(Conversation("d", "Another chat", 1, 1)); place("Lesson 1", "Studio"); val c = cards()
            dao.update(c[1].copy(conversationId = "d"))
            assertTrue("$w", "left alone: Lesson 1" in undoEvents(app, dao, c[0])!!.said); assertTrue("Lesson 1 2027-01-04T15:00 Studio" in calendar())
            assertEquals("Your calendar is as it was before.", undoEvents(app, dao, c[1].copy(conversationId = "d"))!!.said); assertTrue("Lesson 1 2027-01-04T15:00 Room 1" in calendar())
        }
        // A card of 0.22.0 says nothing of the place it wrote or of the tag before it.
        for (w in listOf(Where.Phone, Where.Account)) {
            start(w); val was = calendar(); add(2); move("Lesson 1", "16:30")
            cards().forEach { m -> dao.update(m.copy(made = UndoChain.encode(CalendarAdd.written(m.made).map { it.copy(wrote = if (it.how.isEmpty()) emptyMap() else it.wrote, before = "") }))) }
            undoEvents(app, dao, cards()[0]); assertEquals("$w", was, calendar()); assertTrue(cards().isEmpty())
        }
        // The person writes a place between the two Undos.
        for (w in listOf(Where.Phone, Where.Account)) {
            start(w); add(3); move("Lesson 1", "16:30"); val c = cards(); undoEvents(app, dao, c[1]); byHand("Lesson 1", place = "Garden")
            assertEquals("2 of 3 are out again. Changed or deleted since, so left alone: Lesson 1. Ask here to take out what is left.", undoEvents(app, dao, c[0])!!.said)
            assertEquals("$w", listOf("Lesson 1 2027-01-04T15:00 Garden", "Choir 2027-01-08T19:00 Old hall"), calendar())
        }
        // The first card left the event alone, so the second does not say that all is as before.
        start(Where.Phone); add(1); byHand("Lesson 1", place = "Garden"); move("Lesson 1", "18:00"); val c = cards()
        undoEvents(app, dao, c[0]); assertEquals("This change is taken back.", undoEvents(app, dao, c[1])!!.said); assertTrue("Lesson 1 2027-01-04T15:00 Garden" in calendar())
    }

    /** Red while the process-wide Undo lock kept a phone calendar Undo waiting behind a hung remote account Undo. */
    @Test fun anUndoOnThePhoneDoesNotWaitForAHungAccount() = runBlocking {
        start(Where.Account)
        val phoneAt = ms("2027-01-09T10:00")
        add(1)
        phone.calendar(1, "Family")
        val firstAnswer = dao.messagesOnce("c").first { it.role == "assistant" }
        val phoneId = phone.event(1, "Tea", phoneAt, phoneAt + 3_600_000)
        val phoneMsgId = dao.insert(Message(conversationId = "c", role = "system", content = "Added 1 event to Family\nTea", createdAt = 2, kind = CalendarAdd.KIND, made = UndoChain.encode(listOf(Written(phoneId, "Tea", phoneAt, "call-phone")))))
        // Both steps live in one assistant message placed after both cards, so settling must preserve both updates.
        val bothSteps = Json.decodeFromString<List<ToolStep>>(firstAnswer.toolJson!!) + ToolStep("call-phone", CalendarAdd.LABEL, args = "{}", status = "done", result = "Added 1 event to Family.")
        dao.deleteMessage(firstAnswer.id)
        dao.insert(firstAnswer.copy(id = 0, toolJson = SavedSteps.encode(bothSteps)))
        val remoteCard = cards().first { it.id != phoneMsgId }
        val phoneCard = cards().first { it.id == phoneMsgId }
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        dav!!.before = { started.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        val remoteJob = async(kotlinx.coroutines.Dispatchers.IO) { undoEvents(app, dao, remoteCard) }
        try {
            assertTrue("remote undo did not reach server", started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val phoneOut = kotlinx.coroutines.withTimeout(3_000) { undoEvents(app, dao, phoneCard) }
            assertNotNull(phoneOut)
            assertTrue(phoneOut!!.out)
            assertTrue("phone event should be gone before remote finishes", phone.rows("title").isEmpty())
        } finally {
            release.countDown()
        }
        assertTrue(remoteJob.await()!!.out)
        assertEquals(mapOf("call-1" to "Taken out of your calendar again.", "call-phone" to "Taken out of your calendar again."), stepsNow())
    }

    /** Red while retrying Undo after a crash between write-back and DB save inserted a second identical event. */
    @Test fun anUndoCutOffAfterWriteBackDoesNotDuplicateTheEvent() = runBlocking {
        start(Where.Phone)
        val choirId = phone.rows("_id").single().first()!!.toLong()
        phone.db.execSQL("INSERT INTO reminders (event_id, minutes, method) VALUES ($choirId, 15, ${android.provider.CalendarContract.Reminders.METHOD_ALERT})")
        out("Choir")
        val card = cards().single()
        val removed = CalendarAdd.written(card.made).single()
        // Simulate the first Undo writing the event back right before the app ends, leaving the card unsaved.
        assertEquals(1, CalendarChange.undo(app, listOf(removed)).size)
        assertEquals(listOf("Choir 2027-01-08T19:00 Old hall"), calendar())
        val retry = undoEvents(app, dao, card)
        assertNotNull(retry)
        assertTrue(retry!!.out)
        assertEquals(listOf("Choir 2027-01-08T19:00 Old hall"), calendar())
        val restoredId = phone.rows("_id").single().first()!!
        val alerts = app.contentResolver.query(android.provider.CalendarContract.Reminders.CONTENT_URI, arrayOf(android.provider.CalendarContract.Reminders.MINUTES), "${android.provider.CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(restoredId), null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getInt(0)) }
        }
        assertEquals(listOf(15), alerts)
        assertTrue(cards().isEmpty())
    }

    /** Red while an offline partial Undo dropped already-removed events before writing the final note. */
    @Test fun aPartialOfflineUndoKeepsTheFirstEventInGone() = runBlocking {
        start(Where.Account); add(3); val d = dav!!; d.away = true
        d.good = d.writes.size + 1
        val part = undoEvents(app, dao, cards()[0])!!
        assertFalse(part.out)
        assertEquals(listOf("Lesson 1"), UndoChain.gone(dao.messagesOnce("c")).map { it.title }.distinct().sorted())
        d.good = Int.MAX_VALUE
        assertTrue(undoEvents(app, dao, cards()[0])!!.out)
        assertEquals(listOf("Lesson 1", "Lesson 2", "Lesson 3"), UndoChain.gone(dao.messagesOnce("c")).map { it.title }.distinct().sorted())
    }
}
