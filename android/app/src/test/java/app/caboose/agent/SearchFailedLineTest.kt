package app.caboose.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** `web-search-failed.json`: the line under an answer when a search did not work. The iPhone runs the same case. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SearchFailedLineTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    @Before fun up() { app.caboose.TestKeyStore.install() }
    private val vector = Json.parseToJsonElement(javaClass.getResource("/web-search-failed.json")!!.readText()).jsonObject
    private fun said(k: String) = vector.getValue(k).jsonPrimitive.content
    private val line = said("line")

    private suspend fun noteOf(by: Searching): ToolStep {
        var step = ToolStep(id = "1", name = "web_search")
        val env = ToolEnv(ctx, AppDb.get(ctx), Prefs.get(ctx), show = {}, step = { f -> step = f(step) })
        Builtins.search("q", by, env)
        return step
    }
    private val raw = "it did not accept the key. It said: the key sk-live-123 is wrong for https://api.search.example/v1"
    private fun refused(kind: SearchFaultKind) = Searching(Settings(searchBy = "brave", searchLogins = mapOf("brave" to SearchLogin(key = "secret")), searchFreeFallback = false),
        call = { _, _, _, _ -> throw SearchFault(raw, refused = kind == SearchFaultKind.KeyRefused, kind = kind) })
    private fun seen(vararg texts: String) = texts.forEach { t -> assertFalse(t, t.contains("sk-live") || t.contains("https://") || t.contains("It said") || t.contains("secret")) }

    /** Red while the line held the whole text of the fault, which names what the service said. What the person sees: the line of the step and the card. */
    @Test fun aSearchThatFailedIsOneSentenceWithNothingOfTheFault() = runBlocking {
        val step = noteOf(refused(SearchFaultKind.Fault))
        assertEquals(line, step.searchNote)
        val card = step.searchProblem!!
        assertEquals("Brave could not be used: it did not accept the key. Nothing else was asked, as you set.", card.words); assertEquals("Try again", card.action)
        seen(step.searchNote, card.words, card.title, card.why)
    }

    /** Red while a refused key or a used-up allowance said "Ask again", which cannot help, and the card had Try again. */
    @Test fun aKeyThatWasRefusedOrAnAllowanceThatIsUsedUpSendsToSettings() = runBlocking {
        for (kind in listOf(SearchFaultKind.KeyRefused, SearchFaultKind.Quota)) {
            val step = noteOf(refused(kind))
            assertEquals(said("settings"), step.searchNote); assertFalse(step.searchNote.contains("Ask again"))
            val card = step.searchProblem!!
            assertTrue(card.words, card.words.endsWith(WebSearch.IN_SETTINGS)); assertEquals(if (kind == SearchFaultKind.KeyRefused) "Paste key" else "", card.action)
            seen(step.searchNote, card.words, card.title, card.why)
        }
    }

    @Test fun aSearchThatNoFreeServiceAnswersIsTheSameSentence() = runBlocking {
        val step = noteOf(Searching(Settings(), call = { _, _, _, _ -> throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault) }))
        assertEquals(line, step.searchNote)
    }

    /** A good search beside a failed one keeps its line, and the failure is said at the end. Red while the note of the failed one stood in place of the line. */
    @Test fun aGoodSearchBesideAFailedOneKeepsItsLine() = runBlocking {
        val good = noteOf(Searching(Settings(searchBy = "brave", searchLogins = mapOf("brave" to SearchLogin(key = "secret"))), call = { _, _, _, _ -> List(5) { Builtins.Hit("T$it", "https://a.example/$it", "", service = "Brave") } }))
        val bad = noteOf(refused(SearchFaultKind.KeyRefused))
        val steps = listOf(good, bad)
        val found = steps.flatMap { it.sources }
        assertEquals(5, found.size); assertEquals(1, SearchLine.failed(steps))
        assertEquals("Searched with Brave · 5 results · ${said("one")}", SearchLine.text(found, SearchLine.noteOf(steps), failed = SearchLine.failed(steps)))
        assertEquals("Searched with Brave · 5 results · ${said("one")} Read 1 page.", SearchLine.text(found, SearchLine.noteOf(steps), listOf("a.example"), failed = 1))
        assertEquals("Searched with Brave, 5 results, ${said("one").removeSuffix(".")}, opens the sources", SearchLine.spoken(found, SearchLine.noteOf(steps), failed = 1))
        assertEquals("Some of the web searches did not work.", said("some"))
        assertTrue(SearchLine.text(found, "", failed = 2).endsWith(said("some")))
        // Nothing found at all: no line of its own beside the card, and a search that found something alone has none of it.
        assertEquals(1, SearchLine.failed(listOf(bad)))
        assertEquals(0, SearchLine.failed(listOf(good))); assertEquals("Searched with Brave · 5 results", SearchLine.text(found, SearchLine.noteOf(listOf(good))))
    }
}
