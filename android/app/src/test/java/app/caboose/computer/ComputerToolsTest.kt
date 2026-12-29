package app.caboose.computer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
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

    @Before fun before() { TestKeyStore.install() }
    @After fun after() { ComputerStore.get(app).disconnect(PretendComputers.FIRST); ComputerBuild.given(app, ""); prefs.update { it.copy(autoMode = false) } }

    private suspend fun connect(words: String) {
        ComputerBuild.given(app, "pretend:$words"); val store = ComputerStore.get(app)
        store.connected(PretendComputers.FIRST, store.meets(PretendComputers.FIRST, "key-1", typed = false), pretend.line(PretendComputers.FIRST).hello()!!, 1000)
        ComputerDesk.of(app, PretendComputers.FIRST).refresh()
    }
    private fun env() = ToolEnv(app, AppDb.get(app), prefs, {}, chat = "c-1", userText = "Open library.example on my computer")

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
