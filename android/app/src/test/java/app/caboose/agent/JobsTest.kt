package app.caboose.agent

import app.caboose.data.*
import app.caboose.net.RhModel
import app.caboose.ui.LampTone
import app.caboose.ui.Link
import app.caboose.ui.LinkNote
import app.caboose.ui.ServerLogic
import app.caboose.ui.pickGroups
import org.junit.Assert.*
import org.junit.Test

class JobsTest {
    private fun m(id: String, kind: String = "text", decision: Boolean = false) = RhModel(id, kind, id, false, decision = decision)
    private fun full(vararg l: RhModel) = SavedList(l.toList())
    private val s = one("http://home", "k").put(ModelServer("b", "http://studio", "Studio")).let { it.put(it.server("first")!!.copy(name = "Home")) }
    private val home = full(m("auto"), m("image", "image_generation"), m("transcribe", "audio"), m("tts", "speech"))

    @Test fun aListThatHasNotLoadedHidesNothing() = ModelJob.entries.forEach { assertNotNull(it.key, Jobs.use(s, it, emptyMap())) }
    @Test fun theUsualModelIsTakenWhenNothingWasChosen() {
        assertEquals("image", Jobs.use(s, ModelJob.Images, mapOf("first" to home))!!.model)
        assertEquals("a", Jobs.use(s, ModelJob.Images, mapOf("first" to full(m("b", "image_generation"), m("a", "image_generation"))))!!.model)
    }
    @Test fun aMissingModelIsStoodInForOnTheSameServerAndSaysSo() {
        val st = s.choose(ModelJob.Images, "local-draw", "b"); val u = Jobs.use(st, ModelJob.Images, mapOf("first" to home, "b" to full(m("other", "image_generation"))))!!
        assertEquals(listOf("b", "other", "local-draw"), listOf(u.server.id, u.model, u.gone))
        assertEquals("local-draw is not listed. Using other for now.", ServerLogic.gone(st, ModelJob.Images, u)); assertEquals("local-draw", st.pick(ModelJob.Images).model)
    }
    @Test fun noRequestMovesToAnotherServer() = assertNull(Jobs.use(s.choose(ModelJob.Images, "draw", "b"), ModelJob.Images, mapOf("first" to home, "b" to full(m("x")))))
    @Test fun aMissingChatModelIsNotReplaced() {
        val u = Jobs.use(s.choose(ModelJob.Chat, "gone"), ModelJob.Chat, mapOf("first" to home))!!
        assertEquals("gone", u.model); assertEquals("Home does not list gone.", ServerLogic.chatGone(s.choose(ModelJob.Chat, "gone"), mapOf("first" to home))); assertNull(ServerLogic.chatGone(s, mapOf("first" to home)))
    }
    @Test fun namesAloneAreNotGuessedFrom() {
        val l = mapOf("first" to home, "b" to SavedList(listOf(m("flux-image"), m("whisper")), ListState.Names))
        assertNull(Jobs.use(s.choose(ModelJob.Images, "", "b"), ModelJob.Images, l)); assertEquals("flux-image", Jobs.use(s.choose(ModelJob.Images, "flux-image", "b"), ModelJob.Images, l)!!.model)
    }
    @Test fun aTypedNameIsUsedWithNoList() {
        val l = mapOf("b" to SavedList(state = ListState.None)); val st = s.choose(ModelJob.Tts, "say", "b")
        assertNull(Jobs.use(st, ModelJob.Tts, l)); assertEquals("say", Jobs.use(st.put(st.server("b")!!.type("say", ModelJob.Tts)), ModelJob.Tts, l)!!.model)
    }
    @Test fun theSameNameOnTwoServersIsTwoChoices() {
        val l = mapOf("first" to home, "b" to full(m("image", "image_generation")))
        assertEquals("b", Jobs.use(s.choose(ModelJob.Images, "image", "b"), ModelJob.Images, l)!!.server.id)
        assertEquals(listOf("first" to listOf("image"), "b" to listOf("image")), pickGroups(s, l, ModelJob.Images).map { it.server to it.models })
    }

    @Test fun featuresFollowTheServerOfTheirJob() {
        val l = mapOf("first" to full(m("auto")), "b" to full(m("draw", "image_generation"), m("hear", "audio"), m("d", "decision", true)))
        Caps.of(s, l).let { assertFalse(it.image); assertFalse(it.stt); assertFalse(it.decision) }
        Caps.of(s.choose(ModelJob.Images, "", "b").choose(ModelJob.Stt, "", "b").choose(ModelJob.Decisions, "", "b"), l).let { assertTrue(it.image); assertTrue(it.stt); assertFalse(it.tts); assertFalse(it.live); assertTrue(it.decision) }
    }
    @Test fun withOneServerTheFeaturesAreWhatTheyWere() = listOf(Fixtures.models(), home.models, listOf(m("auto"))).forEach { ms ->
        val c = Caps.of(one("http://home"), mapOf("first" to SavedList(ms)))
        assertEquals(listOf(ms.any { it.modality == "image_generation" }, ms.any { it.modality == "audio" }, ms.any { it.modality == "speech" }, ms.any { it.decision }), listOf(c.image, c.stt, c.tts, c.decision))
    }

    // ---- giving a job to a server ----
    @Test fun aMoveKeepsTheModelWhereItCan() {
        val studio = s.server("b")!!; fun on(st: Settings, l: SavedList?, job: ModelJob) = ServerLogic.modelOn(st, studio, l, job)
        assertEquals("sonnet", on(s.choose(ModelJob.Chat, "sonnet"), full(m("auto"), m("sonnet")), ModelJob.Chat)); assertEquals("the usual one", "", on(s.choose(ModelJob.Chat, "sonnet"), full(m("auto"), m("x")), ModelJob.Chat))
        assertNull("chats never get a model nobody picked", on(s, full(m("x"), m("y")), ModelJob.Chat)); assertEquals("there is only one", "x", on(s, full(m("x")), ModelJob.Chat))
        assertEquals("", on(s, full(m("draw", "image_generation"), m("paint", "image_generation")), ModelJob.Images)); assertNull(on(s, SavedList(listOf(m("a"), m("b")), ListState.Names), ModelJob.Images))
        assertNull(on(s, SavedList(state = ListState.None), ModelJob.Tts)); assertEquals("not asked yet", "sonnet", on(s.choose(ModelJob.Chat, "sonnet"), null, ModelJob.Chat))
    }
    @Test fun onlyUnknownNamesAreTriedFirst() {
        val sv = ModelServer("b", "http://b").type("mine", ModelJob.Chat); val none = SavedList(state = ListState.None)
        assertTrue(ServerLogic.tryFirst(sv, none, ModelJob.Chat, "x")); assertFalse(ServerLogic.tryFirst(sv, none, ModelJob.Chat, "mine")); assertFalse(ServerLogic.tryFirst(sv, home, ModelJob.Chat, "auto")); assertFalse(ServerLogic.tryFirst(sv, none, ModelJob.Images, "x"))
    }
    @Test fun aJobRowNamesItsServerOnlyWhenChatsRunOnAnother() {
        assertEquals("", ServerLogic.where(one("http://h"), ModelJob.Images)); assertEquals("", ServerLogic.where(s, ModelJob.Images)); assertEquals("Studio", ServerLogic.where(s.choose(ModelJob.Images, "", "b"), ModelJob.Images))
        val moved = s.choose(ModelJob.Chat, "auto", "b"); assertEquals("", ServerLogic.where(moved, ModelJob.Chat)); assertEquals("Home", ServerLogic.where(moved, ModelJob.Images))
    }
    @Test fun chatsMoveWithTheServerThatGoes() {
        val l = mapOf("first" to home, "b" to full(m("auto"), m("x"))); val moves = ServerLogic.moves(s, "first", l)
        assertEquals(JobPick("b", "auto"), moves.first { it.job == ModelJob.Chat }.to); assertNull(moves.first { it.job == ModelJob.Tts }.to)
        assertNull(ServerLogic.moves(s, "first", mapOf("first" to home, "b" to full(m("draw", "image_generation")))).first { it.job == ModelJob.Chat }.to)
    }
    @Test fun featuresOfAChatFollowItsServer() {
        val l = mapOf("first" to full(m("plain")), "b" to SavedList(Fixtures.models()))
        assertEquals(Caps.of(one("http://h"), mapOf("first" to l.getValue("b"))).ladder, Caps.of(s.choose(ModelJob.Chat, "auto", "b"), l).ladder)
        assertFalse(Caps.of(s.choose(ModelJob.Chat, "auto", "b"), l).image)
    }

    // ---- words ----
    private fun status(st: Settings, id: String, link: Link?, net: Boolean = true, l: Map<String, SavedList> = mapOf("first" to home, "b" to full(m("draw", "image_generation")))) = ServerLogic.status(st, st.server(id)!!, link?.let { LinkNote(it) }, net, l)
    @Test fun aServerRowSaysWhatWaitsForIt() {
        val st = s.choose(ModelJob.Images, "draw", "b")
        assertEquals(LampTone.Green to "Connected, 4 models", status(st, "first", Link.Ok)); assertEquals(LampTone.Red to "Not answering. Images need it.", status(st, "b", Link.Down))
        assertEquals("No network. Images need it.", status(st, "b", Link.Down, net = false).second); assertEquals("Not used", status(s, "b", null).second)
        assertEquals("Needs its key. Images need it.", status(st.put(st.server("b")!!.copy(needsKey = true)), "b", Link.Refused).second)
        assertEquals("with one server nobody needs to be told", "Not answering.", ServerLogic.status(one("http://h"), one("http://h").servers[0], LinkNote(Link.Down), true, mapOf("first" to home)).second)
        assertEquals("Chats, images and text to speech need it.", ServerLogic.needs(listOf(ModelJob.Chat, ModelJob.Images, ModelJob.Tts))); assertEquals("Text to speech needs it.", ServerLogic.needs(listOf(ModelJob.Tts)))
    }
    @Test fun theOfferListsBothSides() = assertEquals("Lists: chat, images.\nDoes not list: speech to text, text to speech, decisions.", ServerLogic.offers(full(m("a"), m("i", "image_generation"))))
    @Test fun liveNeedsAllThreeServers() {
        val st = s.choose(ModelJob.Stt, "hear", "b")
        assertEquals("", ServerLogic.liveNeeds(st, mapOf("b" to LinkNote(Link.Ok)))); assertEquals("Live needs Studio. It is not answering.", ServerLogic.liveNeeds(st, mapOf("b" to LinkNote(Link.Down))))
        assertEquals("", ServerLogic.liveNeeds(s, mapOf("b" to LinkNote(Link.Down)))); assertEquals(SendQueue.NEEDS, ServerLogic.liveNeeds(one("http://h"), mapOf("first" to LinkNote(Link.Down))))
    }
    @Test fun removingNamesTheNewPlaceOfEachJob() {
        val st = s.choose(ModelJob.Images, "draw", "b").choose(ModelJob.Decisions, "d", "b")
        val moves = ServerLogic.moves(st, "b", mapOf("first" to home, "b" to full(m("draw", "image_generation"), m("d", "decision", true))))
        assertEquals(listOf(ServerLogic.Move(ModelJob.Images, JobPick("first", "image")), ServerLogic.Move(ModelJob.Decisions, null)), moves)
    }
    /** A server without `auto` must not fail the first chat. */
    @Test fun aServerWithoutTheChatModelAsksForOne() {
        assertTrue(ServerLogic.asksChat("auto", null, full(m("local-large")))); assertFalse(ServerLogic.asksChat("auto", null, home)); assertTrue(ServerLogic.asksChat("auto", null, SavedList(state = ListState.None)))
        assertTrue("a model of another kind is no chat model", ServerLogic.asksChat("image", null, home))
        assertFalse(ServerLogic.asksChat("mine", ModelServer("first", "http://h").type("mine", ModelJob.Chat), SavedList(state = ListState.None)))
    }
    @Test fun theDecisionsRowAppearsWithAModelOrASecondServer() {
        val one = one("http://h"); assertFalse(ServerLogic.shown(one, ModelJob.Decisions, mapOf("first" to home))); assertTrue(ServerLogic.shown(s, ModelJob.Decisions, mapOf("first" to home)))
        assertTrue(ServerLogic.shown(one, ModelJob.Decisions, mapOf("first" to full(m("d", "decision", true)))))
    }
    @Test fun namesAreUniqueAndFilledFromTheHost() {
        assertEquals("home.example", ServerLogic.nameFor("http://home.example:8080", s)); assertEquals("studio:8080", ServerLogic.nameFor("http://studio:8080", s))
        assertNotNull(ServerLogic.nameProblem("home", s, null)); assertNull(ServerLogic.nameProblem("home", s, "first")); assertNotNull(ServerLogic.nameProblem(" ", s, null))
    }
    @Test fun theQueueLineNamesTheServerThatIsAway() {
        assertEquals("OFFLINE", SendQueue.banner(true, emptyList(), null)!!.text); assertEquals("Studio is not answering.", SendQueue.banner(true, emptyList(), null, "Studio")!!.text)
        val q = listOf(QueuedMessage(1, "c", "x", typedAt = 1)); assertEquals("OFFLINE. 1 queued.", SendQueue.banner(true, q, "c")!!.text); assertEquals("Studio is not answering. 1 queued.", SendQueue.banner(true, q, "c", "Studio")!!.text)
    }
}
