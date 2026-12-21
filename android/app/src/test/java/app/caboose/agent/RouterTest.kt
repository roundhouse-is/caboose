package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.data.one
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RouterTest {
    @Before fun load() { Catalog.models = Fixtures.models() }
    @After fun unload() { Catalog.models = emptyList() }

    // ---- learned overrides ----
    private val t0 = 1_000_000L
    @Test fun nothingLearnedIsUnknown() = assertEquals(Tri.Unknown, LearnedRule.read(null, t0))
    @Test fun aStreamedCallProvesSupportForAWeek() {
        val raw = LearnedRule.write(true, t0)
        assertEquals(Tri.Yes, LearnedRule.read(raw, t0 + 7 * 86_400_000L))
        assertEquals(Tri.Unknown, LearnedRule.read(raw, t0 + 7 * 86_400_000L + 1))
    }
    @Test fun aRefusalRulesItOutForADay() {
        val raw = LearnedRule.write(false, t0)
        assertEquals(Tri.No, LearnedRule.read(raw, t0 + 86_400_000L))
        assertEquals(Tri.Unknown, LearnedRule.read(raw, t0 + 86_400_000L + 1))
    }
    @Test fun aGarbledEntryIsUnknown() = assertEquals(Tri.Unknown, LearnedRule.read("y", t0))

    // ---- tri-state tool support ----
    @Test fun learnedAnswerBeatsTheModelList() {
        assertEquals(Tri.No, Router.toolSupport(Tri.No, "local-think"))
        assertEquals(Tri.Yes, Router.toolSupport(Tri.Yes, "plain-notools"))
    }
    @Test fun listedParametersAnswerWhenNothingIsLearned() {
        assertEquals(Tri.Yes, Router.toolSupport(Tri.Unknown, "local-think"))
        assertEquals(Tri.No, Router.toolSupport(Tri.Unknown, "plain-notools"))
    }
    @Test fun poolAliasesFollowTheAllowlists() {
        assertEquals(Tri.Yes, Router.toolSupport(Tri.Unknown, "auto"))
        assertEquals(Tri.Yes, Router.toolSupport(Tri.Unknown, "fast"))
        assertEquals(Tri.No, Router.toolSupport(Tri.Unknown, "embed"))
        assertEquals(Tri.No, Router.toolSupport(Tri.Unknown, "vision"))
        assertEquals(Tri.Unknown, Router.toolSupport(Tri.Unknown, "mystery"))
    }
    @Test fun anUnlistedModelIsUnknown() = assertEquals(Tri.Unknown, Router.toolSupport(Tri.Unknown, "not-there"))

    // ---- vision ----
    @Test fun visionIsTriState() {
        assertEquals(Tri.Yes, Router.vision("cloud-see")); assertEquals(Tri.No, Router.vision("local-think"))
        assertEquals(Tri.Yes, Router.vision("vision")); assertEquals(Tri.Yes, Router.vision("auto"))
        assertEquals(Tri.Unknown, Router.vision("fast")); assertEquals(Tri.Unknown, Router.vision("mystery"))
        assertEquals(Tri.Unknown, Router.vision("not-there"))
    }
    @Test fun lookerKeepsVisionCapablePoolAlias() {
        assertEquals("auto", Router.looker(s, "auto"))
        assertEquals("vision", Router.looker(s, "fast"))
    }
    @Test fun aRefusedPhotoBeatsWhatAPoolAliasStates() {
        val list = Catalog.lists.value.getValue(Catalog.chat.value)
        val until = System.currentTimeMillis() + 60_000L
        assertEquals(Tri.Yes, Router.vision("auto", list))
        assertEquals(Tri.No, Router.vision("auto", list.copy(noPhotos = mapOf("auto" to until))))
    }

    // ---- per action ----
    private val s = one(chatModel = "auto")
    @Test fun mainUsesTheChatModelUnlessAFeatureNamesOne() {
        assertEquals("local-think", Router.pick(Action.Main, s, "local-think").model)
        assertEquals("auto", Router.pick(Action.Main, s, "").model)
        assertEquals("interactive", Router.pick(Action.Main, s, "").intent)
    }
    @Test fun aPhotoGoesToTheChatModelWhenItCanSeeOrIsUnknown() {
        assertEquals("cloud-see", Router.pick(Action.Vision, s, "cloud-see").model)
        assertEquals("auto", Router.pick(Action.Vision, s, "auto").model)
    }
    @Test fun aPhotoFallsBackToVisionForATextOnlyModel() {
        assertEquals("vision", Router.pick(Action.Vision, s, "local-think").model)
        Catalog.models = Catalog.models.filter { it.id != "vision" }
        assertEquals("local-think", Router.pick(Action.Vision, s, "local-think").model)
    }
    @Test fun liveStaysWithTheChatModelWhateverItIsCalled() {
        listOf("opus", "long", "research", "gemini-4-pro", "cloud-see").forEach { assertEquals(it, Router.pick(Action.Live, one(chatModel = it)).model) }
    }
    @Test fun shortJobsGoToTheAliasARoundhouseHasForThem() {
        val p = Router.pick(Action.Background, s, "local-think")
        assertEquals("fast", p.model); assertEquals("background", p.intent)
        Catalog.models = Catalog.models.filter { it.id != "fast" } + Catalog.models.first { it.id == "fast" }.copy(id = "background")
        assertEquals("background", Router.pick(Action.Background, s, "local-think").model)
        Catalog.models = emptyList()
        assertEquals("local-think", Router.pick(Action.Background, s, "local-think").model)
    }
    /** Any server may call a model "fast" or "mini". The name says nothing about it. */
    @Test fun aNameOnAnotherServerSwitchesNothing() {
        Catalog.models = listOf("fast", "haiku", "mini", "background", "vision", "opus").map { app.caboose.net.RhModel(it, "text", it, alias = false, vision = it == "vision") } + app.caboose.net.RhModel("mine", "text", "mine", alias = false, vision = false)
        val mine = one(chatModel = "mine")
        Action.entries.forEach { assertEquals(it.name, "mine", Router.pick(it, mine).model) }
        assertNull(Router.photos(mine)); assertNull(Catalog.helper())
        assertEquals("a name is no proof for tools either", Tri.Unknown, Router.toolSupport(Tri.Unknown, "opus"))
    }
    @Test fun scheduledUsesTheBackgroundAliasOnlyIfListed() {
        assertEquals("local-think", Router.pick(Action.Scheduled, s, "local-think").model)
        assertEquals("batch", Router.pick(Action.Scheduled, s, "local-think").intent)
        Catalog.models = Catalog.models + Catalog.models.first { it.id == "fast" }.copy(id = "background")
        assertEquals("background", Router.pick(Action.Scheduled, s, "local-think").model)
    }

    @Test fun aChangedChatModelStartsANewSession() {
        val new = app.caboose.data.Conversation("c", "t", 1, 1); val on = Router.follow(new, "auto")
        assertEquals("a new chat", 0 to "auto", on.epoch to on.model); assertSame("nothing changed", on, Router.follow(on, "auto"))
        assertEquals("an old chat with its own model", 4 to "auto", Router.follow(new.copy(model = "opus", epoch = 3), "auto").let { it.epoch to it.model })
    }
}
