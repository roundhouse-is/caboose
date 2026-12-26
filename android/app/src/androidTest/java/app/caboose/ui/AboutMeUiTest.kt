package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.AboutMe
import app.caboose.agent.InsightDesk
import app.caboose.agent.Insights
import app.caboose.agent.buildTail
import app.caboose.bills.BillRow
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.TurnLog
import app.caboose.folders.*
import app.caboose.notforme.NotForMe
import app.caboose.notforme.NotSuggestedStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** What a person sees and does on About me. With `shots` as an instrumentation argument, each state is kept as a picture at the text size of the phone. */
class AboutMeUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val db get() = AppDb.get(app)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis(); private val day = 86_400_000L
    private var opened = ""

    @Before fun seed() = runBlocking {
        clear()
        db.dao().upsert(Conversation("about-1", "Night trains to Vienna", now, now))
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), instructions = "", aboutOff = false, memUrl = "", memOn = false, lastBackup = 0, aboutCount = true, aboutGone = emptyMap()) }
    }
    @After fun tidy() = runBlocking { if (InstrumentationRegistry.getArguments().getString("seed") != null) return@runBlocking; clear(); Prefs.get(app).update { it.copy(aboutOff = false) } }
    private suspend fun clear() { db.dao().let { it.clearMessages(); it.clearConversations(); it.clearMemories() }; db.bills().clear(); db.folders().clear(); NotSuggestedStore.list(ctx).forEach { NotSuggestedStore.remove(ctx, it) } }

    private fun keep(text: String, topic: String = "", days: Int = 1, always: Boolean = false, never: Boolean = false, chat: String = "", said: Boolean = false) = runBlocking {
        db.dao().insert(Memory(text = text, source = if (chat.isEmpty()) "you" else "learned", pinned = always, createdAt = now - days * day, never = never, neverAt = if (never) now else 0, topic = topic, chat = chat, said = said))
    }
    /** Seven trips to one place, one to another, and the bills of a subscription, as the phone has them after a year. */
    private fun shelves() = runBlocking {
        val f = db.folders(); val today = LocalDate.now(); fun ms(d: LocalDate) = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        suspend fun mail(id: Long, d: LocalDate) = f.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = ms(d), messageId = "<$id-$d@rail.example>", sender = "tickets@rail.example", senderName = "Nordbahn", subject = "Your booking", at = ms(d), text = "Your booking", place = FolderMail.IN, readAt = now))
        val b = f.insert(Folder(name = "Your bills", state = Folder.KEPT, createdAt = now, kind = Folder.BILLS))
        // First and at once: the app counts when folders change, and it shows one thing at a time.
        f.insertEntries((7 downTo 0).map { n -> val d = today.minusDays(5).minusMonths(n.toLong()); val i = FolderBill.Info("Tonwelle", if (n > 3) "9.99" else "12.99", "EUR", section = BillSections.SUBSCRIPTIONS, how = "model", paper = BillPaper.DEBIT, paid = "$d", sub = BillSubs.Data("Tonwelle", "music", "month", kind = "music"))
            FolderEntry(folderId = b, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), quote = "Your booking", source = FolderEntry.MAIL, sourceId = mail(b, d), at = ms(d), plan = FolderBill.write(i)) })
        for ((ago, ahead, paid, time, to) in listOf(listOf("20", "1", "69.00", "09:12", "Kornmark"), listOf("41", "16", "29.00", "09:12", "Kornmark"), listOf("68", "2", "64.00", "09:42", "Kornmark"), listOf("83", "20", "31.00", "10:12", "Kornmark"), listOf("125", "1", "59.00", "09:12", "Kornmark"), listOf("167", "21", "33.00", "10:02", "Kornmark"), listOf("202", "16", "31.00", "11:02", "Kornmark"), listOf("230", "8", "40.00", "10:12", "Lindau"))) {
            val d = today.minusDays(ago.toLong()); val at = d.minusDays(ahead.toLong()); val id = f.insert(Folder(name = "$to in ${d.month.name.lowercase().replaceFirstChar(Char::uppercase)}", state = Folder.CLOSED, createdAt = ms(at), kind = Folder.TRIP)); val m = mail(id, at)
            f.insertEntries(listOf(FolderEntry(folderId = id, kind = Leg.KIND, words = "Train to $to", value = "${d}T$time", quote = "Your booking", source = FolderEntry.MAIL, sourceId = m, at = ms(at), plan = Leg(Leg.TRAIN, "ICE 71", from = Spot("Nordheim Süd"), to = Spot(to), end = "${d}T13:40").text),
                FolderEntry(folderId = id, kind = "money", label = "paid", words = "Paid", value = "$paid EUR", quote = "Your booking", source = FolderEntry.MAIL, sourceId = m, at = ms(at))))
        }
    }
    /** All of it counts, as after a few weeks, and went along with a question. */
    private fun asked(): Message = runBlocking {
        repeat(4) { InsightDesk(ctx).look(); kept().forEach { db.dao().update(it.copy(fresh = false, createdAt = it.createdAt - 8 * day)) } }
        val q = db.dao().insert(Message(conversationId = "about-1", role = "user", content = "Which train to Kornmark on Friday 15 January?", createdAt = now))
        val a = Message(conversationId = "about-1", role = "assistant", content = "The **09:12** from Nordheim Süd, there at 11:40 with one change. Book it soon: two weeks ahead you paid 31.00 EUR on average, in the last three days 64.00 EUR.", createdAt = now + 1)
        db.turns().put(TurnLog(q, "about-1", buildTail("Which train to Kornmark?", "", kept().filter { it.topic == "travel" }.map { AboutMe.atEnd(AboutMe.words(it)) }, java.time.ZonedDateTime.now(), ranked = true, most = 9)))
        a.copy(id = db.dao().insert(a))
    }
    private fun kept() = runBlocking { db.dao().memoriesOnce() }
    private fun show(theme: String = "light") = page.setContent { CabooseTheme(theme) { AboutMePage(onBack = {}, onBackup = {}, onChat = { opened = it }) } }
    private fun waits(text: String, part: Boolean = false, ignoreCase: Boolean = false) = page.waitUntil(8_000) { page.onAllNodesWithText(text, part, ignoreCase).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = page.waitUntil(8_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithText(text: String, part: Boolean, first: Boolean = false) = onAllNodesWithText(text, part).let { if (first) it.onFirst() else it[0] }
    private fun tap(text: String) = page.onNode(hasText(text) and hasClickAction()).performClick()
    private fun until(what: () -> Boolean) = page.waitUntil(8_000) { what() }

    @Test fun oneTapOpensAThingAndNeverHoldsUntilUseAgain() {
        keep("Likes loud hostels", "travel", chat = "about-1", said = true)
        show(); waits("Likes loud hostels"); page.onNodeWithText("You said this on", substring = true).assertExists()
        tap("Likes loud hostels"); waits("How much does it count?")
        page.onNodeWithText(AboutMe.FITS).assertIsSelected(); page.onNodeWithText(AboutMe.NEVER).performClick()
        until { kept().single().never }; gone("Likes loud hostels")
        page.onNodeWithText(NotForMe.NOT_FOR_ME).performScrollTo().performClick(); waits("Use again")
        page.onNodeWithContentDescription("Use again: Likes loud hostels").performClick()
        until { !kept().single().never }
    }
    @Test fun deleteIsTakenBackByUndo() {
        keep("Eats no meat", "food", always = true); val was = kept()
        show(); waits("Eats no meat"); tap("Eats no meat"); waits("Take it out"); tap("Take it out")
        until { kept().isEmpty() }; waits("Undo"); tap("Undo")
        until { kept() == was }
    }
    @Test fun theChatThatSaidItOpens() {
        keep("Likes night trains", "travel", chat = "about-1", said = true)
        show(); waits("Likes night trains"); tap("Likes night trains"); waits("Night trains to Vienna")
        page.onNodeWithText("Night trains to Vienna").performClick(); until { opened == "about-1" }
    }
    @Test fun theFirstVisitLeadsToTheFirstThing() {
        show(); waits("Nothing here yet"); tap("Tell Caboose something"); waits("What should Caboose know?")
        page.onNode(hasSetTextAction()).performTextInput("I live near the Lange Straße, 東京 is far 🚉"); tap("Save")
        until { kept().singleOrNull()?.text == "I live near the Lange Straße, 東京 is far 🚉" }; waits("You added this on", part = true)
    }
    /** The dearer subscription. The app counts again on its own when folders change, so the next thing can stand beside it at any time. */
    private fun price() = kept().first { it.text.startsWith("You pay Tonwelle") }
    @Test fun whatWasCountedStandsOnTopUntilItIsAnswered() {
        shelves(); show(); waits("New for you", ignoreCase = true); waits("You pay Tonwelle", part = true); page.onNodeWithText("8 bills in Your bills").assertExists()
        page.onNodeWithText(NotForMe.NOT_FOR_ME).performClick(); until { price().never }; waits("Undo"); tap("Undo"); until { !price().never }
        waits("Keep"); tap("Keep"); until { !price().fresh }
        runBlocking { InsightDesk(ctx).look() }; waits("New for you", ignoreCase = true); waits("Trains to Kornmark cost less", part = true)
        page.onNodeWithText("Trains to Kornmark cost less", part = true).performClick(); waits("How much does it count?"); page.onNodeWithText("Show 4 more").performScrollTo().performClick()
        page.onNodeWithText("Booked 1 day ahead", part = true, first = true).performScrollTo().performClick(); until { Links.wanted.value is Place.Folder }; Links.wanted.value = null
    }
    @Test fun whatIsCountedWhileThePageIsOpenIsSeen() {
        many(25); show(); waits("Show all", part = true); shelves(); runBlocking { InsightDesk(ctx).look() }
        until { kept().any { it.fresh } }; page.waitForIdle(); page.onNodeWithText("You pay Tonwelle", substring = true).assertIsDisplayed()
    }
    @Test fun theCountingCanBeStopped() {
        shelves(); show(); waits("New for you", ignoreCase = true); page.onNodeWithContentDescription("More for About me").performClick(); waits("What Caboose may keep")
        page.onNodeWithText("Only what comes up in chats").performScrollTo().performClick(); until { kept().isEmpty() && !Prefs.get(app).value.aboutCount }
        page.onNodeWithText("Chats, trips and bills").performClick(); until { kept().size == 1 }
    }
    @Test fun theAnswerSaysWhatWentAlong() {
        shelves(); val a = asked(); page.setContent { CabooseTheme("light") { FromAboutMe(a, androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }) {} } }
        waits("From About me: 3 things"); tap("From About me: 3 things"); waits("These went to your server", part = true); tap("Trains after 9:00"); waits("How much does it count?")
        page.onNodeWithText(AboutMe.ALWAYS).performClick(); until { kept().first { it.key == Insights.TIME }.pinned }
    }
    /** For a look by hand: leaves the folders, the things and the chat in the app. */
    @Test fun seedByHand() { if (InstrumentationRegistry.getArguments().getString("seed") == null) return; Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true) }; shelves(); if (InstrumentationRegistry.getArguments().getString("seed") == "chat") asked() }
    @Test fun nothingIsKeptWhenThePersonSaysSo() {
        keep("Eats no meat", "food")
        show(); waits("Eats no meat"); page.onNodeWithContentDescription("More for About me").performClick(); waits("What Caboose may keep")
        page.onNodeWithText("Nothing").performClick(); until { Prefs.get(app).value.aboutOff }
        assertEquals("what is there stays", 1, kept().size)
    }

    private fun shot(name: String) {
        page.waitForIdle(); inst.uiAutomation.waitForIdle(400, 8_000)
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun many(n: Int) = repeat(n) { i -> keep(listOf("Takes the train to Müller's Café, number", "Eats no", "Wears size", "Has a shelf for")[i % 4] + " ${i + 1}", listOf("travel", "food", "shopping", "home", "other", "")[i % 6], days = i % 400, always = i % 9 == 0) }
    private fun counted(theme: String) {
        if (!shots) return
        val tag = "$theme-" + if (ctx.resources.configuration.fontScale > 1.3f) "largest" else "normal"
        val round = mutableStateOf(0); keep("Window seat", "travel", 30); shelves()
        page.setContent { CabooseTheme(theme) { key(round.value) { AboutMePage(onBack = {}, onBackup = {}, onChat = {}) } } }
        waits("You pay Tonwelle", part = true); shot("new-bill-$tag"); page.onNodeWithText("You pay Tonwelle", part = true).performClick(); waits("How much does it count?"); shot("found-bill-$tag")
        page.onNodeWithText("Take it out").performScrollTo(); shot("found-bill-end-$tag")
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); gone("How much does it count?")
        page.onNodeWithText("Keep").performScrollTo().performClick(); until { !price().fresh }; page.onNode(hasScrollToIndexAction()).performScrollToIndex(0); runBlocking { InsightDesk(ctx).look() }
        waits("Trains to Kornmark cost less", part = true); shot("new-ticket-$tag"); page.onNodeWithText("Trains to Kornmark cost less", part = true).performClick(); waits("How much does it count?"); shot("found-ticket-$tag")
        page.onNodeWithText("Show 4 more").performScrollTo().performClick(); page.onNodeWithText("How much does it count?").performScrollTo(); shot("found-ticket-end-$tag"); inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); gone("How much does it count?")
        asked(); page.runOnIdle { round.value++ }; waits("Trains after 9:00"); shot("found-all-$tag")
        page.onNodeWithContentDescription("More for About me").performClick(); waits("What Caboose may keep"); shot("menu-counts-$tag")
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); gone("What Caboose may keep")
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("You pay Tonwelle", substring = true)); page.onNodeWithText("You pay Tonwelle", substring = true).performClick(); waits("How much does it count?")
        page.onNodeWithText(AboutMe.ALWAYS).performScrollTo().performClick(); until { runBlocking { db.dao().memoriesOnce() }.any { it.pinned && it.text.startsWith("You pay") } }; if (page.onAllNodesWithText("How much does it count?").fetchSemanticsNodes().isNotEmpty()) inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); gone("How much does it count?")
        page.onNodeWithContentDescription("More for About me").performClick(); waits("What Caboose may keep"); page.onNodeWithText("Only what comes up in chats").performScrollTo().performClick()
        waits("Counted until", part = true); if (page.onAllNodesWithText("What Caboose may keep").fetchSemanticsNodes().isNotEmpty()) inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); gone("What Caboose may keep")
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Counted until", substring = true)); shot("stopped-$tag"); page.onNodeWithText("Counted until", substring = true).performClick(); waits("How much does it count?"); shot("stopped-bill-$tag")
    }
    @Test fun countedInLight() = counted("light")
    @Test fun countedInDark() = counted("dark")
    private fun tour(theme: String) {
        if (!shots) return
        val tag = "$theme-" + if (ctx.resources.configuration.fontScale > 1.3f) "largest" else "normal"
        val round = mutableStateOf(0)
        page.setContent { CabooseTheme(theme) { key(round.value) { AboutMePage(onBack = {}, onBackup = {}, onChat = {}) } } }
        fun again() { page.runOnIdle { round.value++ }; page.waitForIdle() }
        waits("Nothing here yet"); shot("0-empty-$tag")
        tap("Tell Caboose something"); waits("Save"); shot("0-write-$tag"); tap("Cancel"); gone("Cancel")
        keep("Eats no meat", "food", always = true, chat = "about-1", said = true); waits("Eats no meat"); shot("1-main-$tag")
        keep("Likes night trains with a bed, and hates to change in the middle of the night because the children wake up and nobody sleeps again before Donaudampfschifffahrtsgesellschaftskapitän", "travel", 3, chat = "about-1", said = true)
        keep("Lives near the Lange Straße", "home", 40); keep("Meets Mr Müller on Mondays", "", 5, chat = "gone")
        keep("Likes loud hostels", "travel", never = true, chat = "about-1"); runBlocking { NotSuggestedStore.add(ctx, NotForMe.Place(name = "Café Brenner", address = "Lange Straße 7", reason = "too far")) }
        runBlocking { db.bills().insert(BillRow(payee = "Musterstrom", account = "DE71110220330123456789", amount = "84.30", currency = "EUR", reference = "", due = "2026-12-28", at = now, chat = "about-1")) }
        again(); waits("Likes night trains", part = true); shot("5-main-$tag")
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Stored on this", substring = true)); shot("5-end-$tag")
        tap("Not for me"); waits("Use again"); shot("not-for-me-$tag"); page.onNodeWithContentDescription("Back").performClick(); waits("Eats no meat")
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Eats no meat")); tap("Eats no meat"); waits("How much does it count?"); shot("thing-$tag")
        if (tag.endsWith("largest")) { page.onNodeWithText("Take it out").performScrollTo(); shot("thing-end-$tag") }
        page.onNodeWithText("Change").performScrollTo().performClick(); waits("What is right?"); shot("change-$tag")
        page.onNodeWithText("Cancel").performScrollTo().performClick(); waits("Take it out")
        page.onNodeWithText("Take it out").performScrollTo().performClick(); waits("Undo"); shot("undo-$tag"); tap("Undo")
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Likes night trains", substring = true)); page.onNodeWithText("Likes night trains", substring = true).performClick(); waits("How much does it count?"); shot("thing-long-$tag")
        page.onNodeWithText(AboutMe.NEVER).performScrollTo().performClick(); waits("Undo"); shot("undo-never-$tag")
        page.onNodeWithContentDescription("More for About me").performClick(); waits("What Caboose may keep"); shot("menu-$tag")
        page.onNodeWithText("Delete everything").performScrollTo().performClick(); waits("Cancel"); shot("delete-all-$tag"); tap("Cancel")
        page.onNodeWithText("Nothing").performScrollTo().performClick(); until { Prefs.get(app).value.aboutOff }
        again(); gone("What Caboose may keep"); waits("About me is off"); shot("off-$tag")
        Prefs.get(app).update { it.copy(aboutOff = false, memOn = true, memUrl = "http://mem.example") }; again(); waits("Nowledge Mem", part = true); shot("mem-$tag")
        Prefs.get(app).update { it.copy(memOn = false, memUrl = "") }
        runBlocking { db.dao().clearMemories() }; many(25); again(); waits("Show all", part = true); shot("25-main-$tag")
        runBlocking { db.dao().clearMemories() }; many(300); again(); waits("Show all", part = true); shot("300-main-$tag")
        page.onAllNodesWithContentDescription("Show all", substring = true)[0].performClick(); page.waitForIdle(); shot("300-topic-$tag")
    }
    @Test fun picturesInLight() = tour("light")
    @Test fun picturesInDark() = tour("dark")
}
