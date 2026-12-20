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

    @Test fun aListThatHasNotLoadedHidesNothing() = (ModelJob.entries - ModelJob.Second - ModelJob.Research - ModelJob.Live).forEach { assertNotNull(it.key, Jobs.use(s, it, emptyMap())) }
    @Test fun nobodyGivesSecondOpinionsUntilChosenAndThenNobodyElse() {
        assertNull(Jobs.use(s, ModelJob.Second, mapOf("first" to home))); assertNull(Jobs.use(s, ModelJob.Second, emptyMap()))
        val st = s.choose(ModelJob.Second, "phi", "b")
        assertEquals("Studio", Jobs.use(st, ModelJob.Second, emptyMap())!!.server.name); assertEquals("", Jobs.use(st, ModelJob.Second, mapOf("b" to full(m("phi"))))!!.gone)
        Jobs.use(st, ModelJob.Second, mapOf("b" to full(m("other"))))!!.let { assertEquals("phi", it.model); assertEquals("Studio does not list phi, so Ask another model shows the list.", ServerLogic.gone(st, ModelJob.Second, it)) }
        assertEquals("the server has nothing to do any more", listOf("first"), st.choose(ModelJob.Second, "", "b").inUse.map { it.id })
        assertEquals(listOf(ServerLogic.Move(ModelJob.Second, null)), ServerLogic.moves(st, "b", mapOf("first" to home))); assertNull(st.remove("b").second)
        assertNull("another server asks who", ServerLogic.modelOn(s, s.server("b")!!, full(m("a"), m("b")), ModelJob.Second))
    }
    @Test fun aSecondOpinionGoesWhereChatsGo() {
        val sv = s.main.at(ModelJob.Chat, "/own/chat"); assertEquals("/own/chat", sv.path(ModelJob.Second)); assertEquals(sv, sv.at(ModelJob.Second, "/own/chat"))
    }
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
    @Test fun anEmptyListGetsNoMadeUpNames() {
        val none = mapOf("first" to SavedList())
        listOf(ModelJob.Images, ModelJob.Stt, ModelJob.Tts, ModelJob.Decisions).forEach { assertNull(it.key, Jobs.use(s, it, none)) }
        Caps.of(s, none).let { assertFalse(it.image); assertFalse(it.tts); assertFalse(it.live); assertTrue("chat goes on", it.tools) }
        val named = s.choose(ModelJob.Images, "draw"); assertEquals("draw", Jobs.use(named, ModelJob.Images, none)!!.model); assertTrue(Caps.of(named, none).image)
        assertTrue("a name can be typed", SavedList().open(ModelJob.Images)); assertTrue(ServerLogic.shown(s, ModelJob.Images, none))
    }
    @Test fun aChatModelNobodyNamedIsAskedFor() {
        listOf(SavedList(), SavedList(state = ListState.None)).forEach { none ->
            val l = mapOf("first" to none)
            assertEquals("", Jobs.use(s, ModelJob.Chat, l)!!.model); assertEquals("Choose a chat model for Home.", ServerLogic.chatGone(s, l))
            assertNull("a name that was typed", ServerLogic.chatGone(s.put(s.main.type("auto", ModelJob.Chat)), l)); assertNull(ServerLogic.chatGone(s.choose(ModelJob.Chat, "mine"), l))
        }
        assertEquals("Choose a chat model for your server.", ServerLogic.chatGone(one("http://home"), mapOf("first" to SavedList())))
        assertNull("not loaded yet", ServerLogic.chatGone(s, emptyMap()))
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
        assertNull("chats never get a model nobody picked", on(s, full(m("x"), m("y")), ModelJob.Chat)); assertEquals("there is only one", "", on(s, full(m("x")), ModelJob.Chat))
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
        assertEquals(Caps.of(one("http://h"), mapOf("first" to l.getValue("b"))).tools, Caps.of(s.choose(ModelJob.Chat, "auto", "b"), l).tools)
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
    @Test fun liveDoesNotWaitForTheServerThatSpeaksWhenThePhoneCan() {
        val st = s.choose(ModelJob.Tts, "say", "b"); val down = mapOf("b" to LinkNote(Link.Down))
        assertEquals("", ServerLogic.liveNeeds(st, down, phone = true)); assertEquals("Live needs Studio. It is not answering.", ServerLogic.liveNeeds(st, down, phone = false))
    }
    @Test fun setupSaysWhoSpeaks() {
        fun said(stt: Boolean, server: Boolean, phone: Boolean) = ServerLogic.speech(Caps(stt = stt, tts = server || phone, clips = server), home)
        assertEquals("", said(true, true, true)); assertEquals("Your server listens. This phone speaks.", said(true, false, true)); assertEquals("It listens, but cannot speak.", said(true, false, false))
        assertEquals("This phone reads answers aloud. Your server cannot listen.", said(false, false, true)); assertEquals("It speaks, but cannot listen.", said(false, true, true)); assertEquals("Not from this server.", said(false, false, false))
    }
    @Test fun removingNamesTheNewPlaceOfEachJob() {
        val st = s.choose(ModelJob.Images, "draw", "b").choose(ModelJob.Decisions, "d", "b")
        val moves = ServerLogic.moves(st, "b", mapOf("first" to home, "b" to full(m("draw", "image_generation"), m("d", "decision", true))))
        assertEquals(listOf(ServerLogic.Move(ModelJob.Images, JobPick("first", "image")), ServerLogic.Move(ModelJob.Decisions, null)), moves)
    }
    /** A server without `auto` must not fail the first chat. */
    @Test fun aServerWithoutTheChatModelAsksForOne() {
        assertTrue(ServerLogic.asksChat("auto", null, full(m("local-large"), m("local-small")))); assertFalse("there is only one", ServerLogic.asksChat("auto", null, full(m("local-large")))); assertFalse(ServerLogic.asksChat("auto", null, home)); assertTrue(ServerLogic.asksChat("auto", null, SavedList(state = ListState.None)))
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

    @Test fun withoutAChoiceTheServersWordComesBeforeTheLastUsedBeforeTheOrder() {
        val ids = listOf("zeta", "alpha", "mid", "big-pro")
        assertEquals("the server's own word", "mid", Jobs.fallback(ids, stated = "mid", last = "alpha"))
        assertEquals("the one used last", "alpha", Jobs.fallback(ids, stated = null, last = "alpha"))
        assertEquals("a word the server does not list is no word", "alpha", Jobs.fallback(ids, stated = "gone", last = "alpha"))
        assertEquals("only now the order of the list", "zeta", Jobs.fallback(ids, stated = "gone", last = "gone"))
        assertNull(Jobs.fallback(emptyList(), stated = "x", last = "y"))
    }
    @Test fun aRemovedServersChatGoesToTheOneUsedLastNotTheFirstTyped() {
        val st = s.copy(lastAsked = JobPick("b", "two"))
        val to = ServerLogic.moves(st.put(st.server("b")!!.type("one", ModelJob.Chat).type("two", ModelJob.Chat)), "first", mapOf("b" to SavedList(state = ListState.None))).single { it.job == ModelJob.Chat }.to
        assertEquals(JobPick("b", "two"), to)
    }
}
