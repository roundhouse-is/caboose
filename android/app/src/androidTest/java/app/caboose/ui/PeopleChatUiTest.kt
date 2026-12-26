package app.caboose.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MainActivity
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.data.*
import app.caboose.folders.*
import app.caboose.net.parseList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.Locale
import kotlin.math.abs

/** What a chat tells about somebody goes to their page: the card with Undo and Open, and each question it asks first. The server is a stand-in, and all people are invented. */
class PeopleChatUiTest {
    @get:Rule val page = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val chats get() = AppDb.get(ctx.applicationContext as Application).dao()
    private val answered = CountDownLatch(1); private val server = MockWebServer(); private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var app: ActivityScenario<MainActivity>? = null; private var folder = 0L; private var tag = ""
    private val models = """{"object":"list","data":[
        {"id":"chat-a","type":"chat","supported_parameters":["tools"],"modalities":{"input":["text"],"output":["text"]}},
        {"id":"judge-a","type":"decision","modalities":{"input":["text"],"output":["decision"]}}]}"""

    private fun note(person: String, kind: String, words: String, name: String = "", day: String = "", private: Boolean = false, asked: Boolean = false) =
        """{"notes":[{"person":"$person","whose":"","who":"known","kind":"$kind","words":"$words","name":"$name","day":"$day"}],"private":$private,"joke":false,"asked":$asked}"""
    private val read = mapOf(
        "Ada likes tulips" to note("Ada", "like", "Tulips"), "Sam's son is called Tobi" to note("Sam", "close", "son", "Tobi"),
        "Remind me to ask Lea about the interview" to note("Lea", "next", "Ask about the interview", asked = true),
        "Anna likes liquorice" to note("Anna", "like", "Liquorice"), "My friend Nora likes black tea" to note("Nora", "like", "Black tea"),
        "Lea has a chemo in January" to note("Lea", "next", "Has a chemo in January", private = true),
    )

    @Before fun up(): Unit = runBlocking {
        Locale.setDefault(Locale.US); shell("pm grant ${ctx.packageName} android.permission.POST_NOTIFICATIONS")
        dao.clear(); chats.clearMessages(); chats.clearConversations()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?'); val body = runCatching { request.body.readUtf8() }.getOrDefault("")
                return when (path) {
                    "/v1/models" -> MockResponse().setBody(models)
                    "/v1/systemone" -> MockResponse().setBody("""{"answers":{"other":{"noul":0.1},"worth":{"noul":0.9},"private":{"noul":0.1},"doubt":{"noul":0.1},"plain":{"noul":0.1}}}""")
                    "/v1/chat/completions" -> {
                        val reads = PeopleNote.SYSTEM.take(40) in body; if (!reads) asked += body
                        // The first message is read only when its answer is on the screen.
                        if (reads && "Ada likes tulips" in body) answered.await(30, TimeUnit.SECONDS)
                        if (reads) { readings += body.takeLast(200); if (fails) return MockResponse().setResponseCode(400).setBody("{}") }
                        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(said(if (reads) read.entries.firstOrNull { it.key in body }?.value ?: """{"notes":[]}""" else "All right."))
                    }
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }
        server.start()
        val w = PeopleWork(FolderDesk.work(ctx)); folder = w.folder()
        for ((n, r) in listOf("Ada Berg" to "my sister", "Anna Keller" to "a colleague", "Anna Vogt" to "our neighbour", "Lea Brandt" to "", "Sam Okafor" to "a friend from school")) w.save(folder, add = listOf(FolderEntry(kind = People.PERSON, value = n, words = r, quote = "")))
    }
    @After fun down(): Unit = runBlocking { app?.close(); server.close(); shell("settings put system font_scale 1.0"); shell("cmd uimode night no"); dao.clear(); chats.clearMessages(); chats.clearConversations() }

    private fun said(text: String) = """data: {"choices":[{"delta":{"content":${JsonPrimitive(text)}}}]}""" + "\n\n" + """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    private fun open(size: Float, theme: String, chat: Boolean = true) {
        shell("settings put system font_scale $size"); val end = SystemClock.uptimeMillis() + 10_000
        while (abs(ctx.resources.configuration.fontScale - size) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "no text size $size" }; SystemClock.sleep(40) }
        val url = server.url("/").toString().trimEnd('/')
        Catalog.put(ModelServer.FIRST, parseList(models)!!.copy(url = url, at = System.currentTimeMillis()), keep = false)
        Prefs.get(ctx).update { Settings(servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false, connectedLine = false, theme = theme, memOn = false, instructions = "") }
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
        app = ActivityScenario.launch(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        if (chat) new()
    }
    private fun named(text: String) = hasText(text, substring = true, ignoreCase = true) or hasContentDescription(text, substring = true, ignoreCase = true)
    private fun there(m: SemanticsMatcher) = page.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun waits(text: String, ms: Long = 60_000) = page.waitUntil("$text is there", ms) { there(named(text)) }
    private fun new() { val b = hasClickAction() and (hasText("New chat", ignoreCase = true) or hasContentDescription("New chat")); page.waitUntil("New chat is there", 30_000) { there(b) || there(hasContentDescription("More for Chats")) }
        if (!there(b)) { page.onAllNodesWithContentDescription("More for Chats").onFirst().performClick(); page.waitUntil("New chat is in the menu", 10_000) { there(b) } }
        page.onAllNodes(b).onFirst().performClick(); page.waitUntil("the field is there", 20_000) { there(hasSetTextAction()) } }
    private fun tell(text: String) { val n = asked.size; page.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(text); page.waitUntil("Send is there", 10_000) { there(hasContentDescription("Send")) }
        page.onAllNodes(hasContentDescription("Send") and hasClickAction()).onLast().performClick(); page.waitUntil("the chat model was asked", 30_000) { asked.size > n } }
    private fun tap(text: String) { waits(text); page.onAllNodes(hasClickAction() and named(text)).onLast().let { runCatching { it.scrollOverTheBox(page) }; it.performClick() }; page.waitForIdle() }
    private fun shot(name: String) { if (tag.isEmpty()) return; page.waitUntil("the answer is whole", 20_000) { !there(hasContentDescription("Stop")) }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(700, 5_000) }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-people-chat-$name-$tag.png").outputStream().use { still().compress(Bitmap.CompressFormat.PNG, 100, it) } }
    /** The screen once two pictures in a row are the same: a card that comes in is there for the test before it is drawn. */
    private fun still(): Bitmap { var last = inst.uiAutomation.takeScreenshot(); page.waitUntil("the screen stands still", 15_000) { SystemClock.sleep(400); val now = inst.uiAutomation.takeScreenshot(); chat(now).sameAs(chat(last)).also { last = now } }; return last }
    /** Without the clock above it and the blinking cursor below it. */
    private fun chat(b: Bitmap) = b.copy(Bitmap.Config.ARGB_8888, false).let { Bitmap.createBitmap(it, 0, it.height / 10, it.width, it.height * 6 / 10) }
    private fun of(id: String) = runBlocking { dao.entriesOnce(folder) }.filter { it.kind == id }.sortedBy { it.id }

    @Volatile private var fails = false; private val readings: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @Test fun byHand() = way(1f, "light")
    @Test fun picturesLight() { tag = "normal-light"; way(1f, "light") }
    @Test fun picturesDark() { tag = "normal-dark"; way(1f, "dark") }
    @Test fun picturesLargest() { tag = "largest-light"; way(2f, "light") }
    @Test fun picturesLargestDark() { tag = "largest-dark"; way(2f, "dark") }

    private fun way(size: Float, theme: String) {
        open(size, theme)
        tell("Ada likes tulips"); waits("All right."); assertTrue(of(People.LIKE).isEmpty()); answered.countDown(); waits("Noted about Ada Berg"); shot("1-noted")
        assertEquals(listOf("Tulips"), of(People.LIKE).map { it.words })
        assertTrue(asked.last(), "Ada Berg: in the user's folder" in asked.last())
        tap("Undo, take this back"); waits("Taken out again"); assertTrue(of(People.LIKE).isEmpty()); shot("2-undone")
        // The next message is about somebody else, and the model reads that the note is out again.
        tell("Sam's son is called Tobi"); waits("Noted about Sam Okafor"); assertTrue("The user has taken back what was noted about Ada Berg" in asked.last()); assertEquals("Tobi", of(People.PERSON).last().value)
        tell("Remind me to ask Lea about the interview"); assertTrue("The app has noted about Sam Okafor" in asked.last()); waits("Noted about Lea Brandt"); waits("For next time"); shot("3-next")
        tell("Anna likes liquorice"); waits("Which Anna?"); assertTrue(of(People.LIKE).isEmpty()); shot("4-which"); tap("Note it for Anna Vogt"); waits("Noted about Anna Vogt")
        assertEquals("Anna Vogt", of(People.PERSON).single { it.id == of(People.LIKE).single().about }.value)
        tell("My friend Nora likes black tea"); waits("Nora is not in Your people"); shot("5-new"); tap("Add Nora"); waits("Noted about Nora"); assertEquals(2, of(People.LIKE).size)
        // Undo leaves what came to the page since.
        val nora = of(People.PERSON).single { it.value == "Nora" }.id
        runBlocking { PeopleWork(FolderDesk.work(ctx)).save(folder, add = listOf(FolderEntry(kind = People.LIKE, words = "Old maps", about = nora, quote = ""))) }
        tap("Undo, take this back from Nora"); waits("Nora stays in Your people"); shot("8-stays"); assertEquals(listOf("Old maps"), of(People.LIKE).filter { it.about == nora }.map { it.words })
        // What is private is offered as a private note. On a phone without a screen lock its page says that it is open.
        tell(PRIVATE); waits("Keep this as a private note about Lea Brandt?"); assertTrue(there(named("anyone who opens Caboose here can read it"))); shot("6-private")
        tap("Keep as a private note"); waits("Kept as a private note about Lea Brandt"); assertEquals(2, of(People.LIKE).size); assertEquals(listOf(PRIVATE), notes())
        tap("Open the page of Lea Brandt"); waits("You wrote this today"); waits("This phone has no screen lock"); shot("7-page")
    }

    private fun notes() = runBlocking { dao.allPrivate() }.sortedBy { it.id }.map { it.words }
    private fun prompt() = String(shell("dumpsys window displays")).lineSequence().any { "mCurrentFocus" in it && "BiometricPrompt" in it }
    /** Sends the prompt of the phone away. Back goes to it alone, and never to the page under it. */
    private fun refuse() { runCatching { page.waitUntil("the prompt", 5_000) { prompt() } }; page.waitUntil("the prompt to go", 10_000) { if (prompt()) { shell("input keyevent KEYCODE_BACK"); runCatching { page.waitUntil("the focus to leave it", 3_000) { !prompt() } } }; !prompt() } }
    private fun main(act: () -> Unit) { inst.runOnMainSync(act); page.waitForIdle() }
    /** Nothing of them is in what a screen reader reads, a word of the page or of a sheet under it. */
    private fun hidden(title: String) { waits(title); page.waitUntil("the words are gone", 10_000) { !there(named("chemo")) && !there(named("You wrote this")) } }

    @Test fun privateNotes() = private(1f, "light")
    @Test fun privatePicturesLight() { tag = "normal-light"; private(1f, "light") }
    @Test fun privatePicturesDark() { tag = "normal-dark"; private(1f, "dark") }
    @Test fun privatePicturesLargest() { tag = "largest-light"; private(2f, "light") }
    @Test fun privatePicturesLargestDark() { tag = "largest-dark"; private(2f, "dark") }

    /** From a chat behind the lock, by hand, and into a chat of their own. */
    private fun private(size: Float, theme: String) { answered.countDown(); shell("locksettings set-pin 1379")
        try {
            check(AppLock.hasScreenLock(ctx)) { "this phone took no screen lock" }; AppLock.forgetOpen()
            open(size, theme); tell(PRIVATE); waits("Keep this as a private note about Lea Brandt?"); waits("It is kept behind your screen lock."); assertTrue(notes().isEmpty()); shot("p1-ask")
            tap("Keep as a private note"); waits("Kept as a private note about Lea Brandt"); assertEquals(listOf(PRIVATE), notes()); shot("p2-kept")
            // The way there asks for the lock at once, and without it nothing shows.
            tap("Open the page of Lea Brandt"); refuse(); hidden("Private notes are locked"); shot("p3-locked")
            main { AppLock.unlock(ctx) }; waits("You wrote this today"); waits("Locks again when you have been away"); shot("p4-open")
            tap(PRIVATE); waits("Take it out"); shot("p5-line"); tap("Change it"); waits("Note"); page.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("Has a chemo in January. Do not ask in front of the children."); shot("p6-form")
            tap("Keep"); waits("Do not ask in front of the children"); tap("Take it out".let { tap("Do not ask in front of the children"); it }); waits("Taken out"); assertTrue(notes().isEmpty()); shot("p7-empty"); tap("Undo"); waits("Do not ask in front of the children")
            // A chat begun here reads them, and stands under the lock too.
            tap("Message"); page.waitUntil("the sheet is there", 10_000) { there(hasSetTextAction()) }; tell("What could I cook for her?"); waits("All right.")
            assertTrue(asked.last(), "Private notes of the user about Lea Brandt" in asked.last() && "Do not ask in front of the children" in asked.last()); shot("p8-chat")
            main { AppLock.install(ctx) }; refuse(); hidden("Unlock"); assertFalse(there(named("cook for her"))); shot("p9-chat-locked")
            assertEquals("the chat is in no list", 1, runBlocking { chats.conversations().first() }.size)
        } catch (e: Throwable) { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, File(ctx.getExternalFilesDir(null), "fail${System.nanoTime()}.png").outputStream()); throw e } finally { shell("locksettings clear --old 1379"); AppLock.forgetOpen() }
    }
    /** With a lock, the page of a person has the way to them, whether there are any or not, and none for somebody who is put away. */
    @Test fun thePageOfAPerson() = person(1f, "light")
    @Test fun thePageLargestDark() { tag = "largest-dark"; person(2f, "dark") }
    @Test fun thePageNormal() { tag = "normal-light"; person(1f, "light") }
    private fun person(size: Float, theme: String) { shell("locksettings set-pin 1379")
        try {
            runBlocking { val w = PeopleWork(FolderDesk.work(ctx)); w.keepPrivate(folder, of(People.PERSON).single { it.value == "Sam Okafor" }.id, PRIVATE) }; AppLock.forgetOpen()
            open(size, theme, chat = false); page.waitUntil("the search is there", 30_000) { there(hasSetTextAction()) }
            page.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("chemo"); page.waitUntil("the search has looked", 10_000) { there(named("chemo")) }; assertFalse(there(named("Sam Okafor")))
            for (who in listOf("Sam Okafor", "Ada Berg")) { page.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(who); page.waitUntil("$who is found", 10_000) { there(hasClickAction() and named(who) and !hasSetTextAction()) }; page.onAllNodes(hasClickAction() and named(who) and !hasSetTextAction()).onFirst().performClick(); waits("Private notes"); waits("Behind your screen lock"); assertFalse(there(named("chemo")))
                page.onAllNodes(named("Private notes")).onLast().performScrollTo(); shot("p10-page-" + who.take(3).lowercase())
                if (who == "Sam Okafor") { tap("Back"); waits("A to Z"); tap("Back"); page.waitUntil("the search is there", 30_000) { there(hasText("Sam Okafor") and hasSetTextAction()) } } }
            tap("More for Ada Berg"); tap("Off the list and out of your chats"); waits("Private notes are hidden while Ada Berg is put away"); page.onAllNodes(named("Private notes")).onLast().performScrollTo(); shot("p11-away")
        } catch (e: Throwable) { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, File(ctx.getExternalFilesDir(null), "fail${System.nanoTime()}.png").outputStream()); throw e } finally { shell("locksettings clear --old 1379"); AppLock.forgetOpen() }
    }

    /** An undone note stays undone when the message is asked again, and what nobody read is read at the next opening, in the chat it is from. */
    @Test fun askedAgainAndOpenedAgain() {
        answered.countDown(); open(1f, "light"); tell("Ada likes tulips"); waits("Noted about Ada Berg"); tap("Undo, take this back"); waits("Taken out again")
        val n = asked.size; page.onAllNodes(hasClickAction() and named("Regenerate")).onLast().performClick(); page.waitUntil("asked again", 30_000) { asked.size > n }; waits("Taken out again")
        assertEquals("the message is not read again", 1, readings.size); assertTrue("The user took back what was noted about Ada Berg" in asked.last()); assertTrue(of(People.LIKE).isEmpty())
        fails = true; tell("Remind me to ask Lea about the interview"); page.waitUntil("the reading has failed", 30_000) { readings.size == 2 && PeopleWaits.all(ctx).size == 1 && !PeopleWaits.all(ctx).single().again }
        page.waitUntil("the answer is whole", 20_000) { !there(hasContentDescription("Stop")) }; fails = false; new(); tell("Good morning"); page.waitUntil("only the new one is read", 30_000) { readings.size == 3 && PeopleWaits.all(ctx).size == 1 }
        app!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); app!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        page.waitUntil("it is noted", 30_000) { of(People.NEXT).size == 1 }; page.waitUntil("nothing waits", 10_000) { PeopleWaits.all(ctx).isEmpty() }; assertEquals(4, readings.size)
        val card = runBlocking { chats.conversations().first().flatMap { chats.messagesOnce(it.id) }.single { PeopleCard.of(it.content)?.name == "Lea Brandt" } }
        assertTrue("the card is in its own chat", runBlocking { chats.messagesOnce(card.conversationId) }.any { it.content == "Ada likes tulips" })
    }

    @Test fun searchFindsAPerson() = search(1f, "light")
    @Test fun searchPicturesDark() { tag = "normal-dark"; search(1f, "dark") }
    @Test fun searchPicturesLargest() { tag = "largest-light"; search(2f, "light") }
    private fun search(size: Float, theme: String) {
        runBlocking { val w = PeopleWork(FolderDesk.work(ctx)); val sam = of(People.PERSON).single { it.value == "Sam Okafor" }.id
            w.save(folder, add = listOf(FolderEntry(kind = People.PERSON, value = "Tobi", words = "son", about = sam, quote = "")))
            w.save(folder, add = listOf(FolderEntry(kind = People.PERSON, value = "Samira Haddad", label = People.AWAY, quote = ""))) }
        open(size, theme, chat = false)
        val field = hasSetTextAction(); page.waitUntil("the search is there", 30_000) { there(field) }
        page.onAllNodes(field).onFirst().performTextReplacement("Sam"); waits("Your people \u00b7 1"); assertFalse(there(named("Samira"))); shot("9-search")
        page.onAllNodes(field).onFirst().performTextReplacement("Tobi"); waits("Sam Okafor"); page.onAllNodes(hasClickAction() and named("Sam Okafor")).onFirst().performClick(); waits("Close to Sam"); waits("A friend from school")
    }
    private companion object { const val PRIVATE = "Lea has a chemo in January" }
}
