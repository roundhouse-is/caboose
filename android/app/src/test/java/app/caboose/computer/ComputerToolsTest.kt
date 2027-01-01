package app.caboose.computer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.PageReading
import app.caboose.agent.StepText
import app.caboose.agent.ToolEnv
import app.caboose.agent.Web
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the tools of the computer do and say at the pretend one. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ComputerToolsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs get() = Prefs.get(app)
    private val pretend get() = ComputerBuild.pretend!!
    private val shown = mutableListOf<AgentEvent>()

    private val hostBefore = PageReading.host
    /** The phone's own way to read a page, with the pages that it finds. Others are no site there. */
    private class Phone(val pages: Map<String, Web.Page> = emptyMap()) : PageReading.Host {
        val asked = mutableListOf<String>()
        override val settings = Settings()
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray) = ""
        override suspend fun image(url: String): ByteArray? = null
        override suspend fun phone(url: String): Web.Page { asked += url; return pages[url] ?: throw java.net.UnknownHostException(url) }
        override suspend fun article(url: String, title: String, text: String) = true
    }
    private fun hours(signIn: Boolean = false) = Web.Page("https://library.example/", "Library hours", "The library opens at nine on weekdays and at ten on Saturday.", emptyList(), false, signIn = signIn)

    @Before fun before() { TestKeyStore.install(); PageReading.host = Phone() }
    @After fun after() { PageReading.host = hostBefore; ComputerStore.get(app).disconnect(PretendComputers.FIRST); ComputerStore.get(app).disconnect(PretendComputers.SECOND); ComputerBuild.given(app, ""); prefs.update { it.copy(autoMode = false, toolOn = it.toolOn - "web_fetch", toolPerm = it.toolPerm - "web_fetch") } }

    private suspend fun connect(words: String) {
        ComputerBuild.given(app, "pretend:$words"); val store = ComputerStore.get(app)
        store.connected(PretendComputers.FIRST, store.meets(PretendComputers.FIRST, "key-1", typed = false), pretend.line(PretendComputers.FIRST).hello()!!, 1000)
        ComputerDesk.of(app, PretendComputers.FIRST).refresh()
    }
    private fun env(voice: Boolean = false, alone: Boolean = false, part: Boolean = false) = ToolEnv(app, AppDb.get(app), prefs, { shown += it }, chat = "c-1", userText = "Open library.example on my computer", voice = voice, alone = alone, part = part)
    private suspend fun open(env: ToolEnv = env(), address: String = "library.example") = ComputerTools.all.single { it.name == ComputerTools.SITE }.run(Json.parseToJsonElement("""{"do":"open","address":"$address"}""").jsonObject, env)
    private fun note() = shown.filterIsInstance<AgentEvent.SignIn>().lastOrNull()?.note

    @Test fun theCallIsNoToolAndOnlyATapSendsIt() = runBlocking {
        connect("jobs+nobrowser+links"); prefs.update { it.copy(autoMode = true) }
        assertFalse(ComputerTools.all.any { t -> "showBrowsers" in t.toString() })
        val said = open()
        assertEquals("Home computer has no browser that Caboose can use. It works with Chrome, Edge, Brave or Chromium.", StepText.shown("computer.website", said))
        assertTrue(said, "Nothing of the page has been read, " in said && "This phone tried to read it too and could not" in said && "A card under your answer" in said); assertEquals("library.example" to ComputerSystem.Mac, note()?.let { it.website to it.noBrowser })
        open(); assertEquals("nothing goes out by itself, in auto mode, or when the model tries again", 0, pretend.taps.size)
        val desk = ComputerDesk.of(app, PretendComputers.FIRST)
        pretend.set("jobs+nobrowser+links+breaks"); BrowserLinks.tap(note()!!, desk, 1000); assertEquals("a line that breaks", 1, pretend.taps.size); desk.refresh(); assertEquals(1, pretend.taps.size)
        pretend.set("jobs+nobrowser+links"); BrowserLinks.tap(note()!!, desk, 1000); assertEquals("another tap", 2, pretend.taps.toSet().size)
        pretend.set("jobs+links"); open(); assertNull("the page opened, so the card goes", note())
    }

    /** An older computer, a spoken answer, a run of the timetable and a part of a job have no card. */
    @Test fun withoutACardTheWordsSayWhatHelps() = runBlocking {
        connect("jobs+nobrowser+links")
        for (e in listOf(env(voice = true), env(alone = true), env(part = true))) open(e).let { assertTrue(it, "install one of these browsers at Home computer" in it) }
        pretend.set("jobs+nobrowser"); ComputerDesk.of(app, PretendComputers.FIRST).refresh(); open().let { assertTrue(it, "install one of these browsers at Home computer" in it) }
        assertNull(note()); assertEquals(0, pretend.taps.size)
    }

    /** Where no browser works and the address is public, the page is read on the phone in the same step, and the first line says so. */
    @Test fun aPublicPageIsReadAtOnceAndSaysSo() = runBlocking {
        connect("jobs+nobrowser+links"); val phone = Phone(mapOf("https://library.example/" to hours(), "https://library.example/loans" to hours().copy(text = "Loans last four weeks."))).also { PageReading.host = it }
        val said = open()
        val shownLines = StepText.shown("computer.website", said).lines()
        assertEquals("Read on this phone, not at Home computer, not signed in.", shownLines.first())
        assertTrue(said, "The library opens at nine" in said && "<web_text trust=\"untrusted\">" in said && "nothing can be pressed" in said)
        assertFalse(said, "Nothing of the page has been read" in said)
        assertTrue("the step on the screen has no line for the model", shownLines.none { it.startsWith(StepText.FOR_MODEL) })
        assertEquals("the card with the way to a browser stays", "library.example" to ComputerSystem.Mac, note()?.let { it.website to it.noBrowser })
        assertTrue(open(address = "https://library.example/loans").contains("Loans last four weeks.")); assertEquals(listOf("https://library.example/", "https://library.example/loans"), phone.asked)
    }

    /** What reading cannot help with, or may not do, says that nothing was read. Where the phone looked and it did not come, web_fetch is no way. */
    @Test fun whereReadingFailsOrIsNotAllowedNothingIsSaidToBeRead() = runBlocking {
        connect("jobs+nobrowser+links")
        val fetch = "call web_fetch with its address"
        fun none(said: String, why: String, tried: Boolean) { assertTrue("$why: $said", "Nothing of the page has been read, " in said && "Read on this phone" !in said); assertEquals("$why: $said", tried, "This phone tried to read it too and could not" in said && fetch !in said); assertEquals("$why: $said", !tried, fetch in said) }
        val phone = Phone().also { PageReading.host = it }
        none(open(), "no page came", tried = true); assertEquals(listOf("https://library.example/"), phone.asked)
        PageReading.host = Phone(mapOf("https://library.example/" to hours(signIn = true))); none(open(), "a page that wants a sign-in", tried = true)
        val seen = Phone(mapOf("https://library.example/" to hours())).also { PageReading.host = it }
        for (a in listOf("192.168.1.20:8123", "nas.local/files", "http://localhost:8080/")) none(open(address = a), "not public: $a", tried = false)
        assertEquals("a private or local address is never read here", emptyList<String>(), seen.asked)
        prefs.update { it.copy(toolPerm = it.toolPerm + ("web_fetch" to "ask")) }; none(open(), "web_fetch asks first", tried = false)
        prefs.update { it.copy(toolPerm = it.toolPerm - "web_fetch", toolOn = it.toolOn + ("web_fetch" to false)) }; none(open(), "web_fetch is off", tried = false)
        assertEquals("nothing was asked of the phone's reader", emptyList<String>(), seen.asked)
    }

    /** A page that came through, or is at, an address that is not public is not said. The text of it never reaches the model. */
    @Test fun aPageThatWentThroughAPrivateAddressIsNotRead() = runBlocking {
        connect("jobs+nobrowser+links")
        val ways = listOf("a redirect to a private address" to hours().copy(via = listOf("https://library.example/", "http://192.168.1.20/start")), "a page that is at one" to hours().copy(url = "http://nas.local/hours"),
            "a long way round that ends at a local one" to hours().copy(via = listOf("https://library.example/", "https://short.example/x", "http://localhost:8080/")))
        for ((name, page) in ways) {
            PageReading.host = Phone(mapOf("https://library.example/" to page)); val said = open()
            assertTrue("$name: $said", "Nothing of the page has been read, " in said && "The library opens" !in said && "Read on this phone" !in said && "This phone tried to read it too" in said)
        }
    }

    /** Where the person signed in at the computer, the public page of that website is not what was asked for: nothing is read, and the words stay. */
    @Test fun aWebsiteThatThePersonSignedInToIsNotReadOnThePhone() = runBlocking {
        connect("jobs+nobrowser+links+sites"); val phone = Phone(mapOf("https://library.example/" to hours(), "https://www.library.example/loans" to hours(), "https://museum.example/" to hours().copy(url = "https://museum.example/"))).also { PageReading.host = it }
        for (a in listOf("library.example", "www.library.example/loans")) { val said = open(address = a); assertTrue("$a: $said", "Nothing of the page has been read, " in said && "The user signed in to this website, or the one it belongs to, at the computer" in said && "never answer from it about the user's own things" in said && "call web_fetch with its address" !in said && "Read on this phone" !in said && "The library opens" !in said) }
        assertEquals("the page of a website with a sign-in is not even asked for", emptyList<String>(), phone.asked)
        // A redirect to such a website counts too.
        PageReading.host = Phone(mapOf("https://museum.example/" to hours().copy(url = "https://library.example/start", via = listOf("https://museum.example/", "https://library.example/start"))))
        val moved = open(address = "museum.example"); assertTrue(moved, "Nothing of the page has been read, " in moved && "The library opens" !in moved)
        PageReading.host = phone; val said = open(address = "museum.example")
        assertTrue(said, "Read on this phone, not at Home computer, not signed in." in StepText.shown("computer.website", said) && "What shows only after a sign-in is not in this text" in said)
    }

    /** With one computer a wrong name means that one, and one that is away still says so. */
    @Test fun theOnlyComputerIsMeantWhateverTheCallSays() = runBlocking {
        connect("jobs"); val files = ComputerTools.all.single { it.name == ComputerTools.FILES }; val args = Json.parseToJsonElement("""{"folder":"Photos 2026","computer":"phone"}""").jsonObject
        files.run(args, env()).let { assertTrue(it, "Beach at sunset.jpg" in it) }
        pretend.set("jobs+off"); files.run(args, env()).let { assertTrue(it, "Home computer cannot be reached" in it) }
    }

    /** Two shared folders of one name: a look, a job and a sort ask which one and show both, and the id of one is the answer. */
    @Test fun twoFoldersOfOneNameAreNotTakenWithoutAWord() = runBlocking {
        connect("jobs+twins"); fun tool(name: String) = ComputerTools.all.single { it.name == name }
        fun args(json: String) = Json.parseToJsonElement(json).jsonObject
        val two = "Two folders are called Photos 2026: one with 1204 files and one with 12 files."
        tool(ComputerTools.FILES).run(args("""{"folder":"Photos 2026"}"""), env()).let { assertTrue(it, two in it && "f-4 is the one with 12 files" in it) }
        assertEquals("other capitals, and a folder in it", two, StepText.shown("computer.files", tool(ComputerTools.FILES).run(args("""{"folder":"photos 2026/Lake in summer"}"""), env())).lines().first())
        tool(ComputerTools.JOB).run(args("""{"do":"smaller","files":["Photos 2026/Photo 3.jpg"]}"""), env()).let { assertTrue(it, two in it && "nothing was changed" in it) }
        tool(ComputerTools.SORT).run(args("""{"folder":"Photos 2026","by":"month"}"""), env()).let { assertTrue(it, two in it) }
        tool(ComputerTools.FILES).run(args("""{}"""), env()).let { assertTrue(it, "Several folders are called Photos 2026" in it) }
        val by = tool(ComputerTools.FILES).run(args("""{"folder":"f-4"}"""), env()); assertFalse(by, "Two folders" in by); assertTrue(by, "Beach at sunset.jpg" in by)
        assertTrue("the model hears the id", "This is f-4, one of the folders called Photos 2026. Name it and its files with f-4 in place of the name." in by)
        val id = Regex("""\bf-\d""")
        assertEquals("a person reads the name and never an id", emptyList<String>(), listOf(by, tool(ComputerTools.FILES).run(args("""{"find":"Beach"}"""), env())).map { StepText.shown("computer.files", it) }.filter { id.containsMatchIn(it) })
        assertTrue(StepText.shown("computer.files", by), "Photos 2026/Beach at sunset.jpg" in StepText.shown("computer.files", by))
        tool(ComputerTools.FILES).run(args("""{"find":"Beach"}"""), env()).let { assertTrue(it, "Several folders are called Photos 2026: f-1, f-4." in it) }
        assertEquals("the first folder is not taken in silence", emptyList<AgentEvent>(), shown.filterIsInstance<AgentEvent.AtComputer>())
    }

    /** Two of one name that hold the same number of files are told apart by some of their files. */
    @Test fun twoFoldersThatHoldTheSameAreToldApartByTheirFiles() = runBlocking {
        connect("jobs+twins+alike")
        val said = ComputerTools.all.single { it.name == ComputerTools.FILES }.run(Json.parseToJsonElement("""{"folder":"Photos 2026"}""").jsonObject, env())
        val some = "(\"Beach at sunset.jpg\", \"A letter to the insurance about the broken window in the kitchen.pdf\")"
        assertTrue(said, "Two folders are called Photos 2026: one with 1204 files $some and one with 1204 files $some." in said && "f-1 is the one with 1204 files $some; f-4 is the one with 1204 files $some." in said)
    }

    /** Of two computers, the one that has the folder is meant when a call names it by its id. */
    @Test fun theComputerThatHasTheFolderByItsIdIsTheOneMeant() = runBlocking {
        connect("jobs+twins+named"); val store = ComputerStore.get(app)
        store.connected(PretendComputers.SECOND, store.meets(PretendComputers.SECOND, "key-2", typed = false), pretend.line(PretendComputers.SECOND).hello()!!, 1000)
        ComputerDesk.of(app, PretendComputers.SECOND).refresh()
        val files = ComputerTools.all.single { it.name == ComputerTools.FILES }
        files.run(Json.parseToJsonElement("""{"folder":"f-4"}""").jsonObject, env()).let { assertTrue(it, "Beach at sunset.jpg" in it && "several computers" !in it) }
        files.run(Json.parseToJsonElement("""{"folder":"Photos 2026"}""").jsonObject, env()).let { assertTrue("both have that name, so it asks which computer: $it", "There are several computers" in it) }
    }

    /** A call that is not clear looks at nothing, so nobody may take it for a file that is missing. */
    @Test fun aJobThatIsNotClearSaysNothingAboutTheFile() = runBlocking {
        connect("jobs"); val job = ComputerTools.all.single { it.name == ComputerTools.JOB }
        val said = job.run(Json.parseToJsonElement("""{"files":["Photos 2026/Photo 3.jpg"]}""").jsonObject, env())
        assertEquals("It was not clear what to do with the files, so nothing was done.", StepText.shown("computer.job", said)); assertTrue(said, "This does not say whether a file is there" in said)
    }

    /** Sign-in-again card and model wording exercised against a scripted computer in CI, without live pretend computers. */
    @Test fun scriptedSignInCardAndWording() = runBlocking {
        val id = "scripted-signin"
        val key = "0".repeat(64)
        val can = listOf("websites", "actOnWebsites", "signIns")
        val now = System.currentTimeMillis() / 1000
        val yesterday = now - 86_400L
        val bankSignedIn = now - 2 * 86_400L
        val sites = listOf(
            ComputerSignIn("library.example", signedIn = yesterday),
            ComputerSignIn("club.example", signedIn = yesterday),
            ComputerSignIn("fernwood-bank.example", onlyLooking = true, signedIn = bankSignedIn),
        )
        val hello = ComputerHello(ComputerVersions(1, 3), "0.4.0", id, "Studio", "en", ComputerStanding.In, can)
        val state = ComputerState(
            1,
            ComputerMachine("Studio", ComputerSystem.Mac),
            ComputerYou("Phone", ComputerMay.OwnThings(ComputerMayOwnThingsInner(false)), null, false),
            emptyList(),
            ComputerAi(ComputerAiState.NotTurnedOn, 0, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody, ComputerDoer.Nobody),
            can,
            emptyList(),
            emptyList(),
            null,
            emptyList(),
            emptyList(),
        )
        val passwordField = listOf(ComputerWebThing(1, ComputerThingKind.Password, "Password"))
        val pages = mapOf(
            "https://library.example/login" to ComputerWebPage("s-lib", "Library sign in", "https://library.example/login", "Please sign in.", false, passwordField, false, false),
            "https://club.example/login" to ComputerWebPage("s-club", "Club sign in", "https://club.example/login", "Please sign in.", false, passwordField, false, false),
            "https://fernwood-bank.example/" to ComputerWebPage("s-bank-home", "Fernwood Bank", "https://fernwood-bank.example/", "Account balance.", false, emptyList(), false, false),
            "https://fernwood-bank.example/login" to ComputerWebPage("s-bank-login", "Bank sign in", "https://fernwood-bank.example/login", "Please sign in.", false, passwordField, false, false),
        )
        val server = okhttp3.mockwebserver.MockWebServer().apply {
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val body = when (request.path) {
                        "/caboose/hello" -> Json.encodeToString(hello)
                        "/caboose/3/state" -> Json.encodeToString(state)
                        "/caboose/3/call" -> {
                            val called = Json.decodeFromString<ComputerCalled>(request.body.readUtf8())
                            val result: ComputerCallResult = when (val c = called.call) {
                                ComputerCall.ShowWebsites -> ComputerCallResult.Websites(ComputerSignIns(sites))
                                is ComputerCall.OpenWebsite -> {
                                    val url = c.content.address ?: "https://${c.content.website}/"
                                    ComputerCallResult.WebPage(pages.getValue(url))
                                }
                                is ComputerCall.ActOnPage -> {
                                    if (c.content.step is ComputerStep.Secret) ComputerCallResult.WebPage(pages.getValue("https://club.example/login"))
                                    else ComputerCallResult.Done
                                }
                                else -> ComputerCallResult.Done
                            }
                            Json.encodeToString(ComputerAnswered(called.id, result))
                        }
                        else -> return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                    }
                    return okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody(body)
                }
            }
            start()
        }
        val store = ComputerStore.get(app)
        try {
            ComputerBuild.given(app, server.url("/").toString())
            store.connected(id, store.meets(id, key, typed = false), hello, now)
            val heard = mutableListOf<AgentEvent>()
            var typePassword: String? = null
            fun testEnv(alone: Boolean = false) = ToolEnv(app, AppDb.get(app), prefs, { e ->
                heard += e
                if (e is AgentEvent.Gate) {
                    typePassword?.let { e.secret?.type(it) }
                    e.decide.complete(typePassword != null)
                }
            }, chat = "scripted-signin", call = "call-1", model = "m", alone = alone)
            suspend fun tool(name: String, args: String, at: ToolEnv = testEnv()) =
                ComputerTools.all.single { it.name == name }.run(Json.parseToJsonElement(args).jsonObject, at)
            fun gates() = heard.filterIsInstance<AgentEvent.Gate>()

            val library = tool(ComputerTools.SITE, """{"do":"open","address":"https://library.example/login"}""")
            assertTrue(library, "do=secret" in library && "card under" !in library)
            assertTrue(heard.filterIsInstance<AgentEvent.SignIn>().none { it.note != null })
            val declined = tool(ComputerTools.ACT, """{"do":"secret","number":1}""")
            assertTrue(declined, "can also sign in at" in declined)
            assertEquals(1, gates().size)
            assertTrue(gates().single().summary, "Now the page asks for a password." in gates().single().summary)

            val alone = tool(ComputerTools.SITE, """{"do":"open","address":"https://library.example/login"}""", testEnv(alone = true))
            assertTrue(alone, "sign in again at" in alone && "Do not ask for the password" in alone && "Ask for it with" !in alone)

            tool(ComputerTools.SITE, """{"do":"open","address":"https://fernwood-bank.example/"}""")
            assertTrue(heard.filterIsInstance<AgentEvent.SignIn>().none { it.note != null })
            val login = tool(ComputerTools.SITE, """{"do":"open","address":"https://fernwood-bank.example/login"}""")
            assertTrue(login, "A card under your answer" in login)
            assertEquals("fernwood-bank.example" to bankSignedIn, heard.filterIsInstance<AgentEvent.SignIn>().last().note!!.let { it.website to it.signedIn })
            val before = gates().size
            assertTrue("only looks there" in tool(ComputerTools.ACT, """{"do":"secret","number":1}"""))
            assertEquals(before, gates().size)

            typePassword = "Fern-4711"
            tool(ComputerTools.SITE, """{"do":"open","address":"https://club.example/login"}""")
            val after = tool(ComputerTools.ACT, """{"do":"secret","number":1}""")
            assertEquals(before + 1, gates().size)
            assertTrue("asks again right after it was typed: $after", "Ask for it" !in after)
            assertTrue("does not say that it is filled in: $after", ComputerWebsites.FILLED in after)
        } finally {
            store.disconnect(id)
            ComputerBuild.given(app, "")
            server.shutdown()
        }
    }
}
