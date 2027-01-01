package app.caboose.calendar

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.Action
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.TempChat
import app.caboose.agent.TempChatSwitches
import app.caboose.agent.ToolEnv
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import app.caboose.net.parseModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.*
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
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LookupTurnTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val db = TempChat.memoryDb(ctx)
    private val server = MockWebServer()
    private lateinit var url: String
    private lateinit var saved: Settings
    private val savedLists = Catalog.lists.value
    private val chats: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    @Volatile private var chat: (JsonObject, Int) -> MockResponse = { _, _ -> MockResponse().setResponseCode(500).setBody("The test has no answer for this.") }
    @Volatile private var toolResult = ""

    class EmptyCalendarProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val cols = projection?.map { it }?.toTypedArray() ?: arrayOf("_id")
            val c = MatrixCursor(cols)
            if (uri.toString().contains("calendars")) {
                val row = ArrayList<Any?>()
                for (col in cols) row += when (col) {
                    CalendarContract.Calendars._ID -> 1L
                    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME -> "Invented calendar"
                    CalendarContract.Calendars.ACCOUNT_NAME -> "owner@example.test"
                    CalendarContract.Calendars.ACCOUNT_TYPE -> "LOCAL"
                    CalendarContract.Calendars.VISIBLE -> 1
                    else -> null
                }
                c.addRow(row.toTypedArray())
            }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Before fun up() {
        app.caboose.TestKeyStore.install()
        AppLock.forgetOpen()
        shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, EmptyCalendarProvider())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return when (request.path?.substringBefore('?')) {
                    "/v1/chat/completions" -> { val n = synchronized(chats) { chats += body; chats.size - 1 }; chat(body, n) }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
        saved = prefs.value
    }

    @After fun down() {
        prefs.update { saved }
        savedLists[ModelServer.FIRST]?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        server.shutdown()
        db.close()
        // One test puts a folder in the database of the app, which the next class in this process gets too.
        runBlocking { app.caboose.data.AppDb.get(ctx).folders().clear() }
    }

    private fun serve(vararg rows: String) {
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[${rows.joinToString(",")}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    private fun call(a: JsonObject, n: Int): MockResponse {
        if (n == 2) toolResult = a.messages().last().str("content")
        return when (n) {
            0, 1 -> calls(call("call_$n", CalendarRead.NAME, """{"from":"tomorrow","words":"train"}"""))
            2 -> words("Your train leaves tomorrow at 10:30. It comes from the folder Trip to Kornmark.")
            else -> none(n)
        }
    }

    private suspend fun say(chatId: String, words: String, action: Action, temporary: Boolean = false, context: Context = ctx, tempSwitches: (() -> TempChatSwitches)? = null): Pair<String, List<app.caboose.agent.ToolStep>> {
        val dao = db.dao(); val now = System.currentTimeMillis()
        if (dao.conversation(chatId) == null) dao.upsert(Conversation(chatId, "When is my train", now, now))
        dao.insert(Message(conversationId = chatId, role = "user", content = words, createdAt = now))
        val events = Collections.synchronizedList(mutableListOf<AgentEvent>())
        val text = StringBuilder()
        Agent(context, db, temporary = temporary, tempSwitches = tempSwitches).run(chatId, dao.messagesOnce(chatId), null, useTools = true, action = action) { e ->
            events += e
            when (e) {
                is AgentEvent.Text -> text.append(e.delta)
                is AgentEvent.Unsay -> e.from(text)
                is AgentEvent.Reworded -> { text.setLength(0); text.append(e.text) }
                is AgentEvent.Gate -> e.decide.complete(false)
                else -> {}
            }
        }
        val t = text.toString()
        val steps = events.filterIsInstance<AgentEvent.Steps>().lastOrNull()?.steps.orEmpty()
        dao.insert(Message(conversationId = chatId, role = "assistant", content = t, createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(steps)))
        return t to steps
    }

    private suspend fun trainFolder() {
        val now = System.currentTimeMillis()
        val day = LocalDate.now().plusDays(1)
        val id = db.folders().insert(Folder(name = "Trip to Kornmark", kind = Folder.TRIP, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = Leg.KIND, words = "Train to Kornmark", value = "${day}T10:30",
            quote = "Train R 41 Selvhaven to Kornmark on $day at 10:30.", at = now,
            plan = Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Selvhaven"), to = Spot("Kornmark"), end = "${day}T12:10").text)))
    }

    @Test fun chatAnswersFromFolderWhenCalendarIsEmpty() = runBlocking {
        trainFolder()
        serve(DEEPSEEK)
        chat = { a, n -> call(a, n) }
        val (text, steps) = say("chat-train", "when is my train tomorrow", Action.Main)
        assertTrue("calendar_read is offered by name or addable", chats[0].toolNames().contains(CalendarRead.NAME) || chats[0].toolNames().contains("more_tools"))
        assertFalse("the question did not name the folder, so no folder card rides with it", chats[0].messages().last().str("content").contains("Trip to Kornmark"))
        assertTrue("folder and time in tool result: $toolResult", toolResult.contains("Train R 41 to Kornmark") && toolResult.contains("10:30") && toolResult.contains("folder Trip to Kornmark"))
        assertTrue("result names the folder as its source", toolResult.contains("From your folders"))
        assertTrue("answered with train, time and source without a question", text.contains("10:30") && text.contains("Trip to Kornmark") && !text.contains("?"))
        assertTrue(steps.any { it.status == "done" && it.name == "calendar.read" })
    }

    @Test fun liveAnswersFromFolderWhenCalendarIsEmpty() = runBlocking {
        trainFolder()
        serve(DEEPSEEK)
        chat = { a, n -> call(a, n) }
        val (text, steps) = say("live-train", "when is my train tomorrow", Action.Live)
        assertTrue("folder and time in tool result: $toolResult", toolResult.contains("Train R 41 to Kornmark") && toolResult.contains("10:30") && toolResult.contains("folder Trip to Kornmark"))
        assertTrue(text.contains("10:30") && text.contains("Trip to Kornmark") && !text.contains("?"))
        assertTrue(steps.any { it.status == "done" })
    }

    @Test fun allEmptyIsOnePlainLine() = runBlocking {
        serve(DEEPSEEK)
        chat = { a, n -> call(a, n) }
        val day = LocalDate.now().plusDays(1).format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH))
        say("chat-empty", "when is my train tomorrow", Action.Main)
        assertTrue("no mail account is named, not nothing: $toolResult", toolResult == "Calendar and folders have nothing for $day. Mail was not searched: No mail account is connected.")
    }

    @Test fun anEntryOnAnotherDayDoesNotSkipMail() = runBlocking {
        val now = System.currentTimeMillis()
        val other = LocalDate.now().minusMonths(9)
        val id = db.folders().insert(Folder(name = "Old clinic", kind = Folder.TRIP, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = "appointment", words = "Dentist last spring", value = "${other}T09:00", quote = "Dentist", at = now)))
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("other-day", "when is my train tomorrow", Action.Main)
        assertTrue("mail was reached after the other day was filtered: $toolResult", toolResult.contains("Mail was not searched: No mail account is connected."))
        assertFalse("the old entry is not shown", toolResult.contains("Dentist last spring"))
    }

    @Test fun mailOffSaysSo() = runBlocking {
        serve(DEEPSEEK)
        prefs.update { it.copy(toolOn = mapOf("email_search" to false)) }
        chat = { a, n -> call(a, n) }
        say("mail-off", "when is my train tomorrow", Action.Main)
        assertTrue("off is named: $toolResult", toolResult.contains("Mail was not searched: email_search is off."))
    }

    @Test fun mailOnAskSaysSo() = runBlocking {
        val account = app.caboose.mail.MailHub.accounts(ctx).save(
            app.caboose.mail.MailAccount(address = "lookup.ask@example.test", imapHost = "127.0.0.1", imapPort = 1, smtpHost = "127.0.0.1", smtpPort = 1, secret = "x"), "", System.currentTimeMillis())
        try {
            serve(DEEPSEEK)
            prefs.update { it.copy(toolPerm = mapOf("email_search" to "ask"), autoMode = false, toolOn = emptyMap()) }
            chat = { a, n -> call(a, n) }
            say("mail-ask", "when is my train tomorrow", Action.Main)
            assertTrue("ask is named: $toolResult", toolResult.contains("Mail was not searched: email_search needs asking. Call email_search to ask."))
        } finally { app.caboose.mail.MailHub.accounts(ctx).remove(account.id) }
    }

    @Test fun aFailedCalendarIsNotReadAndNotNothing() = runBlocking {
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
                val cols = projection?.map { it }?.toTypedArray() ?: arrayOf("_id")
                if (uri.toString().contains("calendars")) {
                    val c = MatrixCursor(cols)
                    c.addRow(cols.map<Any?, Any?> { col ->
                        when (col) {
                            CalendarContract.Calendars._ID -> 1L
                            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME -> "Invented calendar"
                            CalendarContract.Calendars.ACCOUNT_NAME -> "owner@example.test"
                            CalendarContract.Calendars.ACCOUNT_TYPE -> "LOCAL"
                            CalendarContract.Calendars.VISIBLE -> 1
                            else -> null
                        }
                    }.toTypedArray())
                    return c
                }
                throw RuntimeException("The calendar provider failed.")
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        })
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("calendar-failed", "when is my train tomorrow", Action.Main)
        assertTrue("calendar failure and mail are both named: $toolResult", toolResult.contains("Your calendar was not read: The calendar provider failed.") && toolResult.contains("Mail was not searched:"))
    }

    @Test fun calendarReadIsOfferedWhenFoldersHoldDatedEntries() = runBlocking {
        prefs.update { it.copy(askedPerms = setOf(android.Manifest.permission.READ_CALENDAR)) }
        shadowOf(ctx).denyPermissions(android.Manifest.permission.READ_CALENDAR)
        val registry = app.caboose.agent.ToolRegistry(ctx, db)
        assertFalse("no calendar to read yet", registry.all().any { it.name == CalendarRead.NAME })
        trainFolder()
        assertTrue("offered for the folder entries", registry.all().any { it.name == CalendarRead.NAME })
    }

    @Test fun aTemporaryChatSearchesNeitherFoldersNorMail() = runBlocking {
        trainFolder()
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("temp-lookup", "when is my train tomorrow", Action.Main, temporary = true, tempSwitches = { TempChatSwitches(researchAndTools = true) })
        assertTrue("both are named not searched: $toolResult", toolResult.contains("Your folders were not searched: This chat is temporary.") && toolResult.contains("Mail was not searched: This chat is temporary."))
        assertFalse("no folder entry in a temporary chat", toolResult.contains("Train R 41"))
    }

    @Test fun aTicketFromLastWeekIsFoundByWords() = runBlocking {
        val asked = LocalDate.parse("2026-12-14")
        val now = 1_800_000_000_000L
        val ticket = app.caboose.mail.Full(app.caboose.mail.Header(7, "rail@example.test", "Rail", "Your train ticket", now - 7 * 86_400_000L),
            "me@example.test", app.caboose.mail.Parsed(emptyMap(), "Your train to Kornmark leaves tomorrow at 10:30.", emptyList(), emptyList()))
        val box = app.caboose.mail.FakeBackend(listOf(ticket), "me@example.test")
        val boxes = listOf(app.caboose.mail.linked(box))
        val ops = app.caboose.mail.MailOps({ boxes }, app.caboose.mail.MailSecrets { now }, { now })
        val got = CalendarRead.searchMail(asked, "train", boxes) { ops.searchResult(it) }
        assertTrue("found by words in the 60 days before and through the asked day", got is DayLookup.Mail.Found && (got as DayLookup.Mail.Found).text.contains("Your train ticket"))
        assertTrue("words and the 60 day window are sent: ${box.criteria}", box.criteria.contains("TEXT \"train\"") && box.criteria.contains("SINCE 16-Oct-2026") && box.criteria.contains("BEFORE 15-Dec-2026"))
    }

    private suspend fun healthFolder(): Long {
        val now = System.currentTimeMillis()
        val day = LocalDate.now().plusDays(1)
        val id = db.folders().insert(Folder(name = "Your health", kind = Folder.HEALTH, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = "appointment", words = "Dentist", value = "${day}T09:00", quote = "Dentist on $day at 09:00.", at = now)))
        return id
    }

    private fun lockPhone(open: Boolean) {
        shadowOf(ctx.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Prefs.get(ctx).update { it.copy(lockOn = true) }
        if (open) AppLock.unlock(ctx) else AppLock.forgetOpen()
    }

    @Test fun anyChatReadsAnAppointmentOfYourHealthWhileItIsLocked() = runBlocking {
        healthFolder(); lockPhone(open = false); serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("health-locked", "when is my train tomorrow", Action.Main)
        assertTrue(toolResult, toolResult.contains("Dentist") && toolResult.contains("folder Your health"))
    }

    @Test fun unlockedHealthFolderIsReadInItsOwnChat() = runBlocking {
        val id = healthFolder(); lockPhone(open = true)
        app.caboose.folders.FolderChats.mark(ctx, "health-open", "$id 0")
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("health-open", "when is my train tomorrow", Action.Main)
        assertTrue("health entry shown while unlocked in its chat: $toolResult", toolResult.contains("Dentist") && toolResult.contains("folder Your health"))
    }

    private suspend fun allowedMailEnv(tools: Boolean = true): ToolEnv {
        prefs.update { it.copy(toolPerm = mapOf("email_search" to "auto"), toolOn = emptyMap(), autoMode = false) }
        val email = app.caboose.mail.MailTools.all.first { it.name == "email_search" }
        return ToolEnv(ctx, db, prefs, show = {}, chat = "mail-chat", tools = if (tools) listOf(email) else emptyList())
    }

    private fun ticket(now: Long) = app.caboose.mail.Full(
        app.caboose.mail.Header(7, "rail@example.test", "Rail", "Your train ticket", now - 7 * 86_400_000L),
        "me@example.test", app.caboose.mail.Parsed(emptyMap(), "Your train to Kornmark leaves tomorrow at 10:30.", emptyList(), emptyList()))

    @Test fun aFarFutureDaySearchesMailOnlyUpToToday() = runBlocking {
        val today = LocalDate.now()
        val box = app.caboose.mail.FakeBackend(emptyList(), "me@example.test")
        val boxes = listOf(app.caboose.mail.linked(box))
        val ops = app.caboose.mail.MailOps({ boxes }, app.caboose.mail.MailSecrets { 1L }, { 1L })
        CalendarRead.searchMail(today.plusDays(300), "train", boxes) { ops.searchResult(it) }
        assertTrue("window ends today: ${box.criteria}", box.criteria.contains("SINCE ${app.caboose.mail.ImapSearch.date(today.minusDays(59).toString())}") &&
            box.criteria.contains("BEFORE ${app.caboose.mail.ImapSearch.date(today.plusDays(1).toString())}"))
        assertFalse("no future date in the window: ${box.criteria}", box.criteria.contains(app.caboose.mail.ImapSearch.date(today.plusDays(30).toString())))
    }

    @Test fun unrelatedFolderEntryStillReachesAllowedMailSearch() = runBlocking {
        val now = System.currentTimeMillis()
        val day = LocalDate.now().plusDays(1)
        val id = db.folders().insert(Folder(name = "Clinic", kind = Folder.TRIP, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        db.folders().insertEntries(listOf(FolderEntry(folderId = id, kind = "appointment", words = "Dentist", value = "${day}T09:00", quote = "Dentist on $day at 09:00.", at = now)))
        val box = app.caboose.mail.FakeBackend(listOf(ticket(now)), "me@example.test")
        val boxes = listOf(app.caboose.mail.linked(box))
        val ops = app.caboose.mail.MailOps({ boxes }, app.caboose.mail.MailSecrets { now }, { now })
        val env = allowedMailEnv()
        val got = CalendarRead.run(Json.parseToJsonElement("""{"from":"tomorrow","words":"train"}""").jsonObject, env, boxes) { ops.searchResult(it) }
        assertTrue("folder entry and mail ticket are both named: $got", got.contains("Dentist") && got.contains("Mail has:") && got.contains("Your train ticket"))
        assertTrue("mail was searched by words: ${box.criteria}", box.criteria.contains("TEXT \"train\""))
    }

    /** Live and a chat name the same first thing as the screens. */
    @Test fun aQuestionAboutTodayEndsWithTheOneListByDay() = runBlocking {
        // The list is read as the screens read it, from the database of the app.
        val own = app.caboose.data.AppDb.get(ctx).folders(); val now = System.currentTimeMillis()
        val id = own.insert(Folder(name = "Flat on Elm Street", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        own.insertEntries(listOf(1L to "Call about the keys", 0L to "Sign the flat contract").map { (days, words) ->
            FolderEntry(folderId = id, kind = "step", who = "person", words = words, quote = "Please sign", due = "${LocalDate.now().plusDays(days)}", at = now) })
        val env = allowedMailEnv()
        suspend fun ask(from: String) = CalendarRead.run(Json.parseToJsonElement("""{"from":"$from"}""").jsonObject, env, emptyList())
        val list = ask("today").substringAfter(app.caboose.actions.DayList.ORDER, "").trim().lines()
        assertEquals(listOf("- Today: Sign the flat contract", "- Tomorrow: Call about the keys"), list.map { it.substringBefore(",") })
        assertFalse("tomorrow is not today", ask("tomorrow").contains(app.caboose.actions.DayList.ORDER))
    }

    @Test fun switchedOffCalendarAndPastDayMailWordingArePlain() = runBlocking {
        val now = System.currentTimeMillis()
        prefs.update { it.copy(calendarsOff = setOf(1L)) }
        val box = app.caboose.mail.FakeBackend(emptyList(), "me@example.test")
        val boxes = listOf(app.caboose.mail.linked(box))
        val env = allowedMailEnv()
        val past = LocalDate.now().minusDays(8).toString()
        val got = CalendarRead.run(Json.parseToJsonElement("""{"from":"$past","words":"train"}""").jsonObject, env, boxes) {
            app.caboose.mail.MailOps.SearchResult("", 0)
        }
        assertTrue("switched off is named once: $got", got.contains("Your calendar was not read: Every calendar is switched off for Caboose.") && !got.contains("Not read. Every"))
        assertTrue("past day says the 60 days before it: $got", got.contains("in the 60 days before the day asked about.") && !got.contains("last 60 days"))
    }

    @Test fun oneFailedMailboxOfTwoSaysWhichWasSearched() = runBlocking {
        prefs.update { it.copy(calendarsOff = setOf(1L)) }
        val good = app.caboose.mail.linked(app.caboose.mail.FakeBackend(emptyList(), "me@example.test"), id = "1")
        val bad = app.caboose.mail.Linked("2", "work@example.test", app.caboose.mail.MailStore(app.caboose.mail.MapKv()), app.caboose.mail.MailRoute.NEEDS_SIGN_IN) { error("not asked") }
        val boxes = listOf(good, bad)
        val ops = app.caboose.mail.MailOps({ boxes }, app.caboose.mail.MailSecrets { 1L }, { 1L })
        val env = allowedMailEnv()
        val got = CalendarRead.run(Json.parseToJsonElement("""{"from":"tomorrow","words":"train"}""").jsonObject, env, boxes) { ops.searchResult(it) }
        assertTrue("names the mailbox that was searched and the one that was not: $got", got.contains("Searched me@example.test") && got.contains("Not searched: work@example.test") && !got.contains("Mail was not searched"))
    }

    @Test fun allCalendarsMissedIsNotReadNotEmpty() = runBlocking {
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
                MatrixCursor(projection?.map { it }?.toTypedArray() ?: arrayOf("_id"))
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        })
        val core = app.caboose.mail.MailHub.accounts(ctx).save(
            app.caboose.mail.MailAccount(address = "lookup.cal@example.test", imapHost = "127.0.0.1", imapPort = 1, smtpHost = "127.0.0.1", smtpPort = 1, secret = "x"), "", System.currentTimeMillis())
        try {
            core.store.update {
                it.copy(caldavCalendars = listOf(app.caboose.calendar.RemoteCalendar("work", "Work", "https://127.0.0.1:1/work/")), state = "NeedsSignIn")
            }
            serve(DEEPSEEK); chat = { a, n -> call(a, n) }
            say("all-missed", "when is my train tomorrow", Action.Main)
            assertTrue("all calendars missed is not read: $toolResult", toolResult.contains("Your calendar was not read: Work was not read:") && !toolResult.contains("Your calendar has nothing"))
        } finally { app.caboose.mail.MailHub.accounts(ctx).remove(core.id) }
    }

    /** The app says itself what it could not see, once in a chat, and only below a plain "free". */
    @Test fun aFreeHourNamesTheCalendarThatWaitsForAYes() = runBlocking {
        val core = app.caboose.mail.MailHub.accounts(ctx).save(
            app.caboose.mail.MailAccount(address = "lookup.waits@example.test", imapHost = "127.0.0.1", imapPort = 1, smtpHost = "127.0.0.1", smtpPort = 1, secret = "x"), "", System.currentTimeMillis())
        val day = LocalDate.now().plusDays(1)
        suspend fun asked(id: String): String {
            chats.clear(); chat = { a, n -> if (n == 0) calls(call("call_0", CalendarRead.NAME, """{"from":"${day}T15:00","to":"${day}T16:00"}""")) else { toolResult = a.messages().last().str("content"); words("Yes, you are free.") } }
            return say(id, "Am I free tomorrow from 3 to 4 pm?", Action.Main).first.also { db.dao().insert(Message(conversationId = id, role = "assistant", content = it, createdAt = System.currentTimeMillis())) }
        }
        try {
            serve(DEEPSEEK)
            assertEquals("all was read", "Yes, you are free.", asked("free-read"))
            core.store.update { it.copy(calendarAsk = "https://calendar.example.test") }
            assertEquals("Yes, you are free.\n\nCaboose cannot see the calendar of a mail account, so it left that out.", asked("free-waits"))
            assertTrue(toolResult, "is free" in toolResult && "cannot see" !in toolResult)
            assertEquals("once in a chat", "Yes, you are free.", asked("free-waits"))
        } finally { app.caboose.mail.MailHub.accounts(ctx).remove(core.id) }
    }

    /** The model ends the letter with a gap for the name, and the person reads and copies one without. */
    @Test fun aLetterHasNoLineForANameThatIsNotKnown() = runBlocking {
        serve(DEEPSEEK); chat = { _, _ -> words("Dear Ms Berg,\n\nI live alone.\n\nYours faithfully,\n\n[Your Name]") }
        assertEquals("Dear Ms Berg,\n\nI live alone.\n\nYours faithfully,", say("letter-gap", app.caboose.letters.LetterSay.answer(above = false, LocalDate.now()), Action.Main).first)
    }

    @Test fun healthFolderIsReadInAnotherChatWhenLockIsOff() = runBlocking {
        healthFolder()
        shadowOf(ctx.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = false) }
        AppLock.forgetOpen()
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        say("health-off", "when is my train tomorrow", Action.Main)
        assertTrue("health entry shown when the lock is off: $toolResult", toolResult.contains("Dentist") && toolResult.contains("folder Your health"))
    }

    @Test fun calendarReadStaysWhenItsFolderLosesTheEntry() = runBlocking {
        prefs.update { it.copy(askedPerms = setOf(android.Manifest.permission.READ_CALENDAR)) }
        shadowOf(ctx).denyPermissions(android.Manifest.permission.READ_CALENDAR)
        trainFolder()
        serve(DEEPSEEK); chat = { _, _ -> words("Noted.") }
        say("stable-keeps", "when is my train tomorrow", Action.Main)
        assertTrue("offered while the folder has a dated entry", chats[0].toolNames().contains(CalendarRead.NAME))
        db.folders().clear()
        say("stable-keeps", "and now?", Action.Main)
        assertTrue("kept after the folder is gone: ${chats[1].toolNames()}", chats[1].toolNames().contains(CalendarRead.NAME))
        assertTrue("tool block stays the same bytes", chats[0].tools() == chats[1].tools())
        assertTrue("system prompt stays the same bytes", chats[0].messages().first() == chats[1].messages().first())
    }

    @Test fun calendarReadIsNotGainedWhenAFolderGainsAnEntry() = runBlocking {
        prefs.update { it.copy(askedPerms = setOf(android.Manifest.permission.READ_CALENDAR)) }
        shadowOf(ctx).denyPermissions(android.Manifest.permission.READ_CALENDAR)
        serve(DEEPSEEK); chat = { _, _ -> words("Noted.") }
        say("stable-gains", "hello", Action.Main)
        assertFalse("not offered without a calendar or dated folder", chats[0].toolNames().contains(CalendarRead.NAME))
        trainFolder()
        say("stable-gains", "when is my train tomorrow", Action.Main)
        assertFalse("not gained mid-chat: ${chats[1].toolNames()}", chats[1].toolNames().contains(CalendarRead.NAME))
        assertTrue("tool block stays the same bytes", chats[0].tools() == chats[1].tools())
        assertTrue("system prompt stays the same bytes", chats[0].messages().first() == chats[1].messages().first())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun calendarAccessRefusedBeforeDoesNotAskAgain() = runBlocking {
        prefs.update { it.copy(askedPerms = setOf(android.Manifest.permission.READ_CALENDAR)) }
        shadowOf(ctx).denyPermissions(android.Manifest.permission.READ_CALENDAR)
        trainFolder()
        serve(DEEPSEEK); chat = { a, n -> call(a, n) }
        var asked = 0
        val phone = object : android.content.ContextWrapper(ctx) {
            override fun startActivity(intent: android.content.Intent) {
                if (intent.component?.className == CalendarAccessActivity::class.java.name) {
                    asked++
                    CalendarAccess.waiting?.complete(false)
                }
            }
        }
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        val was = process.currentState
        fun onScreen(s: Lifecycle.State) {
            ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
                override fun executeOnDiskIO(r: Runnable) = r.run()
                override fun postToMainThread(r: Runnable) = r.run()
                override fun isMainThread() = true
            })
            try { process.currentState = s } finally { ArchTaskExecutor.getInstance().setDelegate(null) }
        }
        onScreen(Lifecycle.State.STARTED)
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            say("refused-before", "when is my train tomorrow", Action.Main, context = phone)
        } finally { Dispatchers.resetMain(); onScreen(maxOf(was, Lifecycle.State.CREATED)) }
        assertTrue("folders were read straight away: $toolResult", toolResult.contains("Train R 41 to Kornmark") && toolResult.contains("folder Trip to Kornmark"))
        assertTrue("no second permission question, asked=$asked", asked == 0)
    }

    private companion object {
        const val DEEPSEEK = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
        fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun JsonObject.messages() = this["messages"]!!.jsonArray.map { it.jsonObject }
        fun JsonObject.toolNames() = this["tools"]?.jsonArray?.map { it.jsonObject["function"]!!.jsonObject.str("name") }.orEmpty()
        fun JsonObject.tools() = this["tools"]
        fun none(n: Int) = MockResponse().setResponseCode(500).setBody("The test has no answer for request $n.")
        fun delta(f: JsonObjectBuilder.() -> Unit) = buildJsonObject(f)
        fun call(id: String, name: String, args: String) = delta {
            putJsonArray("tool_calls") { addJsonObject { put("index", 0); put("id", id); put("type", "function"); putJsonObject("function") { put("name", name); put("arguments", args) } } }
        }
        fun stream(vararg deltas: JsonObject, finish: String = "stop") = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            (deltas.map { d -> chunk(d, null) } + chunk(JsonObject(emptyMap()), finish)).joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
        fun chunk(d: JsonObject, finish: String?) = buildJsonObject {
            put("model", "stand-in")
            putJsonArray("choices") { addJsonObject { put("index", 0); put("delta", d); if (finish != null) put("finish_reason", finish) } }
        }
        fun words(text: String) = stream(delta { put("content", text) })
        fun calls(vararg c: JsonObject) = stream(*c, finish = "tool_calls")
    }
}
