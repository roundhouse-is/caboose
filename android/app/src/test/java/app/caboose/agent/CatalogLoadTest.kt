package app.caboose.agent

import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.mail.MailWatch
import app.caboose.mail.RuleOutcome
import app.caboose.net.Checked
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Background work runs in a process no screen has opened, so it has to bring the model list itself. */
class CatalogLoadTest {
    private val s = one(url = "http://gateway.invalid", key = "k")
    private val found = Checked.Listed(SavedList(Fixtures.models()))
    @Before fun empty() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    @After fun reset() = empty()

    @Test fun aFreshProcessFetchesTheListOnce() = runTest {
        var calls = 0
        val all = List(4) { async { Catalog.load(s) { calls++; delay(20); found } } }.awaitAll()
        assertTrue(all.all { it }); assertEquals(1, calls); assertEquals(Fixtures.models(), Catalog.models)
        assertTrue(Catalog.load(s) { fail("already loaded"); found })
    }

    @Test fun anUnreachableGatewayLeavesTheListUnknown() = runBlocking {
        assertFalse(Catalog.load(s) { Checked.NoAnswer }); assertTrue(Catalog.models.isEmpty())
        assertTrue("the next job tries again", Catalog.load(s) { found })
    }

    @Test fun nothingIsAskedBeforeSetup() = runBlocking {
        assertFalse(Catalog.load(Settings()) { fail("no gateway"); found })
    }

    @Test fun everyServerWithAJobIsAskedAndOneWithoutAListIsKnown() = runBlocking {
        val two = s.put(ModelServer("studio", "http://studio.invalid", "Studio")).copy(jobs = s.jobs + (ModelJob.Decisions to JobPick("studio", "judge")))
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        assertTrue(Catalog.load(two) { asked += it.id; if (it.id == "studio") found else Checked.NoList })
        assertEquals(setOf(ModelServer.FIRST, "studio"), asked.toSet()); assertTrue(Catalog.models.isEmpty())
    }

    @Test fun aStoppedJobStaysStopped() = runBlocking {
        assertTrue(runCatching { Catalog.load(s) { throw CancellationException("stop") } }.exceptionOrNull() is CancellationException)
        assertTrue("and leaves the way free", Catalog.load(s) { found })
    }

    @Test fun mailThatNoModelCouldJudgeYetIsKeptForTheNextJob() {
        assertEquals(RuleOutcome.Late, MailWatch.settled(RuleOutcome.NeedsModel, modelsKnown = false))
        assertEquals(RuleOutcome.NeedsModel, MailWatch.settled(RuleOutcome.NeedsModel, modelsKnown = true))
        assertEquals(RuleOutcome.Match, MailWatch.settled(RuleOutcome.Match, modelsKnown = false))
    }
}
