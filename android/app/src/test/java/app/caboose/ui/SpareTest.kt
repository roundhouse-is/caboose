package app.caboose.ui

import app.caboose.agent.*
import app.caboose.data.*
import app.caboose.mail.PlainBox
import app.caboose.net.*
import org.junit.Assert.*
import org.junit.Test

class SpareTest {
    private fun m(id: String, vision: Boolean? = null, local: Boolean? = null) = RhModel(id, "text", id, false, vision = vision, local = local)
    private val pc = ModelServer("pc", "http://192.168.1.20:13305", "PC"); private val studio = ModelServer("studio", "https://studio.example", "Studio")
    private val s = Settings(servers = listOf(pc, studio), jobs = mapOf(ModelJob.Chat to JobPick("pc", "qwen")))
    private fun list(sv: ModelServer, p: HomeProgram?, vararg l: RhModel) = sv.id to SavedList(l.toList(), url = sv.url, program = p)
    private val lists = mapOf(list(pc, HomeProgram.Lemonade, m("qwen")), list(studio, null, m("large"), m("small")))
    private fun links(pc: Link, studio: Link? = Link.Ok) = listOfNotNull("pc" to LinkNote(pc), studio?.let { "studio" to LinkNote(it) }).toMap()
    private fun now(s: Settings = this.s, pc: Link = Link.Down, studio: Link? = Link.Ok, network: Boolean = true, l: Map<String, SavedList> = lists) = Spare.now(s, l, links(pc, studio), network)
    private fun Settings.said(yes: Boolean) = copy(spares = mapOf(studio.url to if (yes) "large" else ""))

    @Test fun itAsksWhenTheComputerIsAway() { val a = now() as Spare.Ask; assertEquals(JobPick("studio", "large"), a.pick); assertTrue(a.pays); assertTrue("Studio" in Spare.title(a) && "large" in Spare.body(a) && "money" in Spare.body(a)) }
    @Test fun nobodyIsAskedWithoutAReason() { listOf(Link.Ok, Link.Unknown, Link.Checking, Link.Refused).forEach { assertNull(now(pc = it)) }; assertNull("the phone has no network", now(network = false)) }
    @Test fun onlyAServerThatAnswersIsOffered() { listOf(null, Link.Down, Link.Refused, Link.Checking).forEach { assertNull(now(studio = it)); assertNull(now(s.said(true), studio = it)) } }
    @Test fun aYesIsRemembered() = assertEquals(Spare.Use(JobPick("studio", "large"), "Studio"), now(s.said(true)))
    @Test fun aNoIsToo() = assertNull(now(s.said(false)))
    @Test fun itIsOnlyForAComputerAtHome() {
        assertNull(now(l = lists + list(pc, null, m("qwen")))); assertNull("the program only passes it on", now(l = lists + list(pc, HomeProgram.Ollama, m("qwen", local = false))))
        assertNull(now(s.copy(jobs = mapOf(ModelJob.Chat to JobPick("studio", "large"))), pc = Link.Ok, studio = Link.Down))
    }
    @Test fun anotherProgramOnTheSameComputerIsNoHelp() { val o = ModelServer("studio", "http://192.168.1.20:11434", "Ollama"); assertNull(now(s.copy(servers = listOf(pc, o)), l = lists + list(o, HomeProgram.Ollama, m("large")))) }
    @Test fun anotherComputerAtHomeCostsNothing() { val a = now(l = lists + list(studio, HomeProgram.Ollama, m("large"))) as Spare.Ask; assertFalse(a.pays); assertFalse("money" in Spare.body(a)) }
    /** A yes was for one server. It never counts for the next one. */
    @Test fun aYesDoesNotMoveToAnotherServer() { val o = ModelServer("other", "https://other.example", "Other"); val n = s.said(true).copy(servers = listOf(pc, o)); assertTrue(Spare.now(n, lists + list(o, null, m("x")), links(Link.Down) + ("other" to LinkNote(Link.Ok)), true) is Spare.Ask) }
    private val other = ModelServer("other", "https://other.example", "Other")
    private fun three(s: Settings) = Spare.now(s.copy(servers = listOf(pc, studio, other)), lists + list(other, null, m("x")), links(Link.Down) + ("other" to LinkNote(Link.Ok)), true)
    @Test fun aServerThatIsAddedLaterIsANewQuestion() { assertEquals("Other", (three(s.said(false)) as Spare.Ask).name); assertTrue("somebody may answer already", three(s.said(true)) is Spare.Use) }
    @Test fun whoWaitsIsNotAskedAboutOneAfterTheOther() { val all = s.copy(servers = listOf(pc, studio, other)); val l = lists + list(other, null, m("x")); assertNull(three(Spare.answer(all, three(all) as Spare.Ask, false, l))) }
    @Test fun aYesIsForTheOneThatWasNamed() { val all = s.copy(servers = listOf(pc, studio, other)); assertEquals(mapOf(studio.url to "large"), Spare.answer(all, three(all) as Spare.Ask, true, lists).spares) }
    /** The id stays when somebody types another address for it. */
    @Test fun aYesDoesNotFollowAnAddress() = assertTrue(now(s.said(true).copy(servers = listOf(pc, studio.copy(url = "https://new.example"))), l = lists + list(studio.copy(url = "https://new.example"), null, m("large"))) is Spare.Ask)
    @Test fun theModelIsTheOneAskedLastElseTheUsualOne() {
        assertEquals("small", now(s.copy(lastAsked = JobPick("studio", "small")))!!.pick.model); assertEquals("auto", now(l = lists + list(studio, null, m("large"), m("auto")))!!.pick.model)
        assertEquals("a model that is gone is replaced on the same server", "small", now(s.said(true), l = lists + list(studio, null, m("small")))!!.pick.model)
    }
    @Test fun othersAreLookedAtOnlyWhenNeeded() {
        fun due(s: Settings, pc: Link, studio: Link?) = Spare.due(s, lists, links(pc, studio))
        assertEquals(emptyList<String>(), due(s, Link.Ok, null)); assertEquals(listOf("studio"), due(s, Link.Down, null)); assertEquals("one look is enough for a question", emptyList<String>(), due(s, Link.Down, Link.Down))
        assertEquals(listOf("studio"), due(s.said(true), Link.Down, Link.Down)); assertEquals(emptyList<String>(), due(s.said(false), Link.Down, null))
    }
    @Test fun aPhotoWaitsForSomebodyWhoSees() {
        fun reads(v: Boolean?, photo: Boolean = true) = Spare.reads(JobPick("studio", "large"), photo, mapOf(list(studio, null, m("large", vision = v))))
        assertFalse(reads(false)); assertTrue(reads(true)); assertTrue(reads(null)); assertTrue(reads(false, photo = false))
    }
    @Test fun theAnswerIsKept() { val disk = FakePrefs(); Prefs(disk, PlainBox()).update { it.said(true) }; assertEquals(mapOf(studio.url to "large"), Prefs(disk, PlainBox()).value.spares) }
    @Test fun settingsCanChangeTheAnswer() {
        assertTrue(Spare.asked(s, lists).isEmpty()); val no = s.said(false); assertEquals(listOf(studio to false), Spare.asked(no, lists))
        val yes = Spare.set(no, studio, true, lists); assertEquals(listOf(studio to true), Spare.asked(yes, lists)); assertTrue(now(yes) is Spare.Use); assertNull(now(Spare.set(yes, studio, false, lists)))
        assertTrue(Spare.asked(yes.copy(servers = listOf(pc)), lists).isEmpty())
    }
}
