package app.caboose.ui

import app.caboose.data.*
import app.caboose.mail.PlainBox
import app.caboose.net.Service
import org.junit.Assert.*
import org.junit.Test

/** Where the app starts when it was closed during setup, above all on "Welcome back" after a restore. */
class SetupStepsTest {
    private val home = ModelServer("first", "http://home.example", "Home", "k1")
    private fun with(vararg s: ModelServer) = Settings(servers = s.toList())
    private val locked = home.copy(key = "", needsKey = true)

    @Test fun withoutARestoreSetupGoesOnWhereItWas() {
        assertEquals("welcome", firstStep(Settings())); assertEquals("ready", firstStep(with(home)))
        assertEquals("after a sign-out", "welcome", firstStep(with(home).signedOut()))
        assertFalse("connected, but nobody has said to go on", with(home).goOn().onboarded)
    }
    @Test fun aRestoreWithAServerThatAnswersEndsSetup() {
        val s = with(home).copy(restored = true).goOn()
        assertTrue(s.onboarded); assertFalse(s.restored)
    }
    @Test fun welcomeOffersTheRestoreBeforeAnyServerQuestion() {
        // The welcome page goes to restore first; from there the backup asks for a server only when it has none.
        val s = Settings(restored = true).goOn()
        assertFalse(s.onboarded); assertEquals("choose", firstStep(s))
    }
    @Test fun aRestoreWithoutAServerAsksForOne() {
        val s = Settings(restored = true).goOn()
        assertFalse(s.onboarded); assertEquals("choose", firstStep(s))
    }
    @Test fun aRestoreWithAServerWithoutItsKeyAsksForTheKey() {
        val s = with(locked).copy(restored = true).goOn()
        assertFalse(s.onboarded); assertEquals("key", firstStep(s))
        assertTrue("and then it is over", s.at(home.url, "k1").goOn().onboarded)
    }
    @Test fun aServiceGetsItsKeyOnItsOwnPage() {
        val s = (Service.plans + Service.OpenRouter).map { keyStep(ModelServer("a", it.api, needsKey = true)) to it }
        s.forEach { (step, sv) -> assertEquals(if (sv.plan == null) sv.id else "plan-" + sv.id, step) }
    }
    @Test fun theServerTheChatsRunOnCounts() {
        val two = with(home, ModelServer("b", "http://b.example", "B", needsKey = true)).choose(ModelJob.Chat, "big", "b").copy(restored = true)
        assertEquals("key", firstStep(two)); assertFalse(two.goOn().onboarded)
        assertTrue("another server that lacks its key waits in Settings", two.choose(ModelJob.Chat, "m", "first").goOn().onboarded)
    }
    @Test fun whenAnotherServerWasConnectedTheChatsRunThere() {
        val s = with(home, ModelServer("b", "http://b.example", "B", needsKey = true)).choose(ModelJob.Chat, "big", "b").choose(ModelJob.Images, "draw", "b").copy(restored = true).setUp()
        assertEquals("first", s.of(ModelJob.Chat).id); assertEquals("big", s.chatModel); assertEquals(JobPick("b", "draw"), s.pick(ModelJob.Images)); assertTrue(s.onboarded)
    }
    @Test fun aServerThatIsKnownKeepsItsPlace() {
        val s = with(locked, ModelServer("b", "http://b.example", "B")).copy(restored = true)
        assertEquals("b", s.placeFor("http://b.example/")); assertEquals("a new address takes the place of the one that lacks its key", "first", s.placeFor("http://c.example")); assertEquals("first", Settings().placeFor("http://c.example"))
        assertEquals("b", s.setUp("b").of(ModelJob.Chat).id); assertEquals("a working server is better than none", "b", s.setUp().of(ModelJob.Chat).id)
    }
    @Test fun aServiceThatTakesOverBringsItsOwnModel() {
        val s = with(locked, ModelServer("o", Service.OpenRouter.api, "OpenRouter", "k")).choose(ModelJob.Chat, "big").copy(restored = true).setUp("o")
        assertEquals(JobPick("o", Service.OpenRouter.auto), s.pick(ModelJob.Chat))
    }
    @Test fun theModelsOfTheBackupStayWhenAServiceGetsItsKey() {
        val sv = Service.OpenRouter
        val s = with(home, ModelServer("o", sv.api, "OpenRouter", needsKey = true)).choose(ModelJob.Chat, "big", "o").choose(ModelJob.Images, "draw").copy(restored = true).signedIn(sv.api, "k", "OpenRouter", "new")
        assertEquals(JobPick("o", "big"), s.pick(ModelJob.Chat)); assertEquals(JobPick("first", "draw"), s.pick(ModelJob.Images)); assertTrue(s.goOn().onboarded)
    }
    @Test fun connectedGoesToTheChatWithTheGreenLine() {
        val fresh = with(home).setUp()
        assertTrue(fresh.onboarded); assertTrue(fresh.connectedLine)
        assertFalse("a restored backup goes straight to its chats", with(home).copy(restored = true).goOn().connectedLine)
    }
    @Test fun connectedNameSaysWhoTheServerIs() {
        val names = mapOf("first" to app.caboose.agent.SavedList(program = app.caboose.net.HomeProgram.Lemonade))
        assertEquals("Lemonade on home.example", ServerLogic.connectedName(with(home), names))
        assertEquals("OpenRouter", ServerLogic.connectedName(with(ModelServer("o", Service.OpenRouter.api, "OpenRouter", "k")), emptyMap()))
        assertEquals("your server at bare.example", ServerLogic.connectedName(with(ModelServer("b", "https://bare.example", key = "k")), emptyMap()))
        assertEquals("bare.example", ServerLogic.connectedLineName(with(ModelServer("b", "https://bare.example", key = "k")), emptyMap()))
        assertEquals("Lemonade on home.example", ServerLogic.connectedLineName(with(home), names))
        assertEquals("OpenRouter", ServerLogic.connectedLineName(with(ModelServer("o", Service.OpenRouter.api, "OpenRouter", "k")), emptyMap()))
    }
    @Test fun itIsStillKnownAfterTheAppWasClosed() {
        val box = PlainBox(); val disk = FakePrefs(); Prefs(disk, box).update { with(locked).copy(restored = true) }
        assertTrue(Prefs(disk, box).value.restored); assertEquals("key", firstStep(Prefs(disk, box).value))
    }
}
