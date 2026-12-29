package app.caboose.computer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.StepText
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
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

    @Before fun before() { TestKeyStore.install() }
    @After fun after() { ComputerStore.get(app).disconnect(PretendComputers.FIRST); ComputerBuild.given(app, ""); prefs.update { it.copy(autoMode = false) } }

    private suspend fun connect(words: String) {
        ComputerBuild.given(app, "pretend:$words"); val store = ComputerStore.get(app)
        store.connected(PretendComputers.FIRST, store.meets(PretendComputers.FIRST, "key-1", typed = false), pretend.line(PretendComputers.FIRST).hello()!!, 1000)
        ComputerDesk.of(app, PretendComputers.FIRST).refresh()
    }
    private fun env(voice: Boolean = false, alone: Boolean = false, part: Boolean = false) = ToolEnv(app, AppDb.get(app), prefs, { shown += it }, chat = "c-1", userText = "Open library.example on my computer", voice = voice, alone = alone, part = part)
    private suspend fun open(env: ToolEnv = env()) = ComputerTools.all.single { it.name == ComputerTools.SITE }.run(Json.parseToJsonElement("""{"do":"open","address":"library.example"}""").jsonObject, env)
    private fun note() = shown.filterIsInstance<AgentEvent.SignIn>().lastOrNull()?.note

    @Test fun theCallIsNoToolAndOnlyATapSendsIt() = runBlocking {
        connect("jobs+nobrowser+links"); prefs.update { it.copy(autoMode = true) }
        assertFalse(ComputerTools.all.any { t -> "showBrowsers" in t.toString() })
        val said = open()
        assertEquals("Home computer has no browser that Caboose can use. It works with Chrome, Edge, Brave or Chromium.", StepText.shown("computer.website", said))
        assertTrue(said, "Nothing of the page has been read, " in said && "your next step is to call web_fetch" in said && "A card under your answer" in said); assertEquals("library.example" to ComputerSystem.Mac, note()?.let { it.website to it.noBrowser })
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

    /** With one computer a wrong name means that one, and one that is away still says so. */
    @Test fun theOnlyComputerIsMeantWhateverTheCallSays() = runBlocking {
        connect("jobs"); val files = ComputerTools.all.single { it.name == ComputerTools.FILES }; val args = Json.parseToJsonElement("""{"folder":"Photos 2026","computer":"phone"}""").jsonObject
        files.run(args, env()).let { assertTrue(it, "Beach at sunset.jpg" in it) }
        pretend.set("jobs+off"); files.run(args, env()).let { assertTrue(it, "Home computer cannot be reached" in it) }
    }

    /** A call that is not clear looks at nothing, so nobody may take it for a file that is missing. */
    @Test fun aJobThatIsNotClearSaysNothingAboutTheFile() = runBlocking {
        connect("jobs"); val job = ComputerTools.all.single { it.name == ComputerTools.JOB }
        val said = job.run(Json.parseToJsonElement("""{"files":["Photos 2026/Photo 3.jpg"]}""").jsonObject, env())
        assertEquals("It was not clear what to do with the files, so nothing was done.", StepText.shown("computer.job", said)); assertTrue(said, "This does not say whether a file is there" in said)
    }
}
