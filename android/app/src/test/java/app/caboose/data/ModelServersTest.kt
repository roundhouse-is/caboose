package app.caboose.data

import app.caboose.mail.LostBox
import app.caboose.mail.PlainBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModelServersTest {
    private val box = PlainBox()
    private fun old(vararg more: Pair<String, Any?>) = mapOf("url" to "https://rh.example.net/base", "key" to box.seal("rh_secret"), "chatModel" to "local-think", "imageModel" to "image",
        "sttModel" to "whisper", "ttsModel" to "tts", "ttsVoice" to "af_heart", "onboarded" to true) + more

    // ---- moving over ----
    @Test fun theOldAddressKeyAndChoicesBecomeTheFirstServer() {
        val s = Prefs(FakePrefs(old()), box).value
        val sv = s.servers.single()
        assertEquals(listOf(ModelServer.FIRST, "https://rh.example.net/base", "rh_secret", "rh.example.net"), listOf(sv.id, sv.url, sv.key, sv.name))
        assertFalse(sv.needsKey); assertTrue(s.onboarded); assertEquals("af_heart", s.ttsVoice)
        assertEquals("local-think", s.chatModel)
        assertEquals("whisper", s.pick(ModelJob.Stt).model)
        assertEquals("an old default is the usual one", "", s.pick(ModelJob.Images).model)
        assertEquals("rh_secret", s.key); assertEquals("https://rh.example.net/base", s.url)
    }

    @Test fun theMoveIsOneStepAndLeavesNoOldCopy() {
        val sp = FakePrefs(old()); Prefs(sp, box)
        assertEquals("one write", 2, sp.states.size)
        sp.states.forEach { st -> assertTrue("a state with an address and a key", (st["url"] != null && st["key"] != null) != (st["servers"] != null && st["jobs"] != null)) }
        listOf("url", "key", "chatModel", "imageModel", "sttModel", "ttsModel").forEach { assertFalse(it, sp.contains(it)) }
    }

    @Test fun aCrashDuringTheMoveLosesNothing() {
        val sp = FakePrefs(old()); sp.crash = true
        assertTrue(runCatching { Prefs(sp, box) }.isFailure)
        assertEquals(old(), sp.disk)
        sp.crash = false
        assertEquals("rh_secret", Prefs(sp, box).value.key)
    }

    @Test fun theMoveHappensOnce() {
        val sp = FakePrefs(old()); Prefs(sp, box).update { it.put(ModelServer("b", "http://b")) }
        assertEquals(listOf("first", "b"), Prefs(sp, box).value.servers.map { it.id })
    }

    @Test fun aNewInstallHasNoServer() {
        val sp = FakePrefs(); val s = Prefs(sp, box).value
        assertTrue(s.servers.isEmpty()); assertEquals("", s.url); assertEquals("auto", s.chatModel); assertEquals(1, sp.states.size)
    }

    /** A Keystore that fails once must not cost the key: the sealed text is moved and kept as it is. */
    @Test fun aKeyThatCannotBeOpenedIsKeptForLater() {
        val sp = FakePrefs(old()); val p = Prefs(sp, LostBox())
        assertTrue(p.value.servers.single().needsKey); assertEquals("", p.value.key)
        p.update { it.copy(theme = "dark") }
        val later = Prefs(sp, box).value
        assertEquals("rh_secret", later.key); assertFalse(later.servers.single().needsKey); assertEquals("dark", later.theme)
    }
    @Test fun aLostKeyLeavesTheOtherServersAlone() {
        val sp = FakePrefs(old()); Prefs(sp, box).update { it.put(ModelServer("b", "http://b", key = "k2")) }
        val broken = sp.disk["servers"].toString().replace(box.seal("rh_secret"), "garbled")
        sp.disk = sp.disk + ("servers" to broken)
        val s = Prefs(sp, box).value
        assertTrue(s.server("first")!!.needsKey); assertEquals("k2", s.server("b")!!.key); assertFalse(s.server("b")!!.needsKey)
    }

    // ---- writing ----
    @Test fun aKeyThatDidNotChangeIsNotSealedAgain() {
        var seals = 0
        val counting = object : SecretBox by box { override fun seal(plain: String): String { if (plain == "rh_secret") seals++; return box.seal(plain) } }
        val p = Prefs(FakePrefs(old()), counting)
        p.update { it.copy(theme = "dark") }; p.update { it.copy(theme = "light") }
        assertEquals(0, seals)
    }

    @Test(timeout = 20_000) fun twoWritersDoNotUndoEachOther() {
        val sp = FakePrefs(old()); val p = Prefs(sp, box)
        runBlocking(Dispatchers.Default) {
            launch { repeat(300) { i -> p.update { it.copy(lastBackupSize = i.toLong()) } } }
            launch { repeat(300) { i -> p.update { it.copy(toolOn = it.toolOn + ("t$i" to true)) } } }
            launch { p.update { it.at(it.url, "new_key") } }
        }
        val s = Prefs(sp, box).value
        assertEquals("new_key", s.key); assertEquals(300, s.toolOn.size); assertEquals(299L, s.lastBackupSize)
    }

    @Test fun removingAServerTakesItsKeyAndItsJobsInOneStep() {
        val sp = FakePrefs(old()); val p = Prefs(sp, box)
        p.update { it.put(ModelServer("b", "http://b", "Studio", "k2")).choose(ModelJob.Images, "draw", "b") }
        val before = sp.states.size
        p.update { it.remove("b", mapOf(ModelJob.Images to JobPick("first", "image"))) }
        assertEquals(before + 1, sp.states.size)
        assertFalse(sp.disk.values.any { it.toString().contains(box.seal("k2")) })
        assertEquals(JobPick("first", "image"), Prefs(sp, box).value.pick(ModelJob.Images))
    }
    @Test fun signingOutDeletesTheKeyAndKeepsTheAddress() {
        val sp = FakePrefs(old()); Prefs(sp, box).update { it.signedOut() }
        assertFalse(sp.disk.toString().contains(box.seal("rh_secret")))
        val s = Prefs(sp, box).value
        assertFalse(s.onboarded); assertEquals("https://rh.example.net/base", s.url); assertFalse(s.of(ModelJob.Chat).ready)
    }
    @Test fun aServerWithoutAKeyIsReady() = assertTrue(one("http://studio").of(ModelJob.Chat).ready)

    @Test fun noKeyOrAddressIsEverPrinted() {
        val s = one("https://private.example", "rh_secret").put(ModelServer("b", "http://other.example", "Studio", "k2_secret", sealed = "sealed_text"))
        listOf("rh_secret", "k2_secret", "sealed_text", "private.example", "other.example").forEach { assertFalse(it, s.toString().contains(it)) }
    }

    // ---- jobs ----
    @Test fun theModelForSecondOpinionsIsStoredLikeTheOtherJobs() {
        val sp = FakePrefs(old()); Prefs(sp, box).update { it.put(ModelServer("b", "http://b", key = "k2")).choose(ModelJob.Second, "phi", "b") }
        assertEquals(JobPick("b", "phi"), Prefs(sp, box).value.second)
        assertEquals(JobPick("b", "phi"), doc(Prefs(sp, box).value).jobs["second"])
    }
    @Test fun everyJobIsOnTheSameServerUntilItGetsItsOwn() {
        val s = one("http://home").put(ModelServer("b", "http://b", key = "k2")); ModelJob.entries.forEach { assertEquals("first", s.of(it).id) }
        ModelJob.entries.forEach { job ->
            val t = s.choose(job, "m", "b")
            val want = if (job == ModelJob.Chat) listOf(ModelJob.Chat, ModelJob.Live) else listOf(job)
            assertEquals(job.key, want, ModelJob.entries.filter { t.of(it).id == "b" })
        }
        val chats = s.choose(ModelJob.Chat, "m", "b"); assertEquals(listOf("http://b", "k2", "m"), listOf(chats.url, chats.key, chats.chatModel))
        assertEquals("back again", s.of(ModelJob.Chat), chats.choose(ModelJob.Chat, "auto", "first").of(ModelJob.Chat))
    }
    @Test fun theModelListFollowsTheServerOfTheChats() {
        val p = Prefs(FakePrefs(old()), box); p.update { it.put(ModelServer("b", "http://b")) }; assertEquals("first", app.caboose.agent.Catalog.chat.value)
        p.update { it.choose(ModelJob.Chat, "m", "b") }; assertEquals("b", app.caboose.agent.Catalog.chat.value)
        p.update { it.choose(ModelJob.Chat, "m", "first") }; assertEquals("first", app.caboose.agent.Catalog.chat.value)
    }
    @Test fun whenTheMainServerGoesTheNextOneTakesItsPlace() {
        val s = one("http://home").put(ModelServer("b", "http://b")).put(ModelServer("c", "http://c")).choose(ModelJob.Images, "draw").choose(ModelJob.Tts, "say", "c").choose(ModelJob.Stt, "hear", "b")
            .remove("first", mapOf(ModelJob.Chat to JobPick("b", "x"), ModelJob.Decisions to JobPick("c", "d")))
        assertEquals("b", s.main.id); assertEquals(JobPick("b", "x"), s.pick(ModelJob.Chat)); assertEquals(JobPick("c", "d"), s.pick(ModelJob.Decisions)); assertEquals(JobPick("c", "say"), s.pick(ModelJob.Tts)); assertEquals(JobPick("b", "hear"), s.pick(ModelJob.Stt))
        assertEquals("nobody has one", JobPick("b", ""), s.pick(ModelJob.Images))
    }

    // ---- paths ----
    @Test fun aPathIsTidiedOrRefused() {
        fun p(s: String) = Address.path(s, "http://studio:8080")
        assertEquals("/v1/draw", p(" v1/draw/ ")); assertEquals("/api/draw", p("http://studio:8080/api/draw"))
        listOf("", "/", "http://other/v1/draw", "/a?key=1", "/a#b", "/a b", "/a/../b", "/a//b", "\\a").forEach { assertNull(it, p(it)) }
    }
    @Test fun aPathIsKeptWithItsServerAndLeavesWithItsAddress() {
        val sp = FakePrefs(old()); Prefs(sp, box).update { it.put(it.main.at(ModelJob.Images, "/draw").at(ModelJob.Tts, "/v1/audio/speech")) }
        val s = Prefs(sp, box).value
        assertEquals(mapOf("images" to "/draw"), s.main.paths); assertEquals("/v1/audio/speech", s.main.path(ModelJob.Tts))
        assertEquals("/draw", s.at(s.url, "new").main.path(ModelJob.Images)); assertEquals("/v1/images/generations", s.at("http://moved").main.path(ModelJob.Images))
        assertTrue(s.main.at(ModelJob.Images, ModelJob.Images.path).paths.isEmpty())
    }
    @Test fun aBackupBringsPathsButOnlyGoodOnes() {
        val file = one("http://home.example").put(ModelServer("t", "http://third.example", "Third", paths = mapOf("images" to "/draw", "tts" to "http://evil.example/x", "dreams" to "/x"))).choose(ModelJob.Chat, "x", "t")
        val s = here.withServersFrom(doc(file)); assertEquals(mapOf("images" to "/draw"), s.server("t")!!.paths); assertEquals(JobPick("t", "x"), s.pick(ModelJob.Chat)); assertEquals("first", s.main.id)
    }
    @Test fun aNameIsShownOnlyWithSeveralServers() {
        val s = one("http://home.example")
        assertEquals("", s.label(ModelJob.Chat))
        assertEquals("home.example", s.put(ModelServer("b", "http://b")).label(ModelJob.Chat))
    }
    @Test fun onlyServersWithAJobAreInUse() {
        val s = one("http://home").put(ModelServer("b", "http://b")).put(ModelServer("c", "http://c")).choose(ModelJob.Stt, "x", "c")
        assertEquals(listOf("first", "c"), s.inUse.map { it.id })
    }

    // ---- addresses ----
    @Test fun addressesAreTidied() {
        fun c(s: String) = Address.clean(s)?.let { it.url to it.guessed }
        assertEquals("http://studio:8080" to false, c("  http://studio:8080/ "))
        assertEquals("http://studio:8080" to false, c("http://studio:8080/v1/"))
        assertEquals("https://host.example/openai" to false, c("https://host.example/openai/v1"))
        assertEquals("https://studio.example:8080" to true, c("studio.example:8080"))
        assertEquals("a login or a token in the address would travel in a backup", "https://host.example" to false, c("https://me:pw@host.example/?token=abc#x"))
        assertNull(c("  ")); assertNull(c("http://")); assertNull(c("ftp://host"))
    }
    @Test fun theSameAddressIsRecognised() { assertTrue(Address.same("http://Studio:80/v1", "http://studio/")); assertFalse(Address.same("http://studio", "https://studio")) }

    // ---- backup ----
    private fun doc(s: Settings?, chat: String = "auto", image: String = "image") = BackupDoc(createdAt = 1, conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(), servers = emptyList(),
        chatModel = chat, imageModel = image, sttModel = "transcribe", ttsModel = "tts", ttsVoice = "v", theme = "system", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap(),
        modelServers = s?.serverCopies().orEmpty(), jobs = s?.jobs?.mapKeys { it.key.key }.orEmpty())
    private val here = one("http://home.example", "k1").put(ModelServer("s", "http://studio.example", "Studio", "k2"))

    @Test fun aBackupHoldsNoKey() {
        val j = kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(BackupDoc.serializer(), doc(one("http://me:pw@home.example", "rh_secret")))
        assertFalse(j.contains("rh_secret")); assertFalse(j.contains("pw@")); assertTrue(j.contains("home.example"))
    }
    @Test fun aChatGptPlanFromABackupAsksForTheSignIn() {
        val plan = ModelServer("g", "https://api.openai.com", "ChatGPT plan", login = app.caboose.net.ChatGpt.LOGIN)
        val file = one("http://home.example", "k1").put(plan).choose(ModelJob.Chat, "x", "g")
        val fresh = here.withServersFrom(doc(file))
        assertEquals(app.caboose.net.ChatGpt.LOGIN, fresh.server("g")!!.login); assertTrue(fresh.server("g")!!.needsKey); assertEquals(JobPick("g", "x"), fresh.pick(ModelJob.Chat))
        // Signed in here already: the same row, and it stays signed in.
        val again = here.put(plan).withServersFrom(doc(file))
        assertEquals(1, again.servers.count { it.login.isNotEmpty() }); assertFalse(again.server("g")!!.needsKey)
        // A server with a key at the same address is another one.
        val keyed = here.put(ModelServer("o", "https://api.openai.com", "OpenAI", "sk")).withServersFrom(doc(file))
        assertEquals("", keyed.server("o")!!.login); assertEquals("sk", keyed.server("o")!!.key); assertTrue(keyed.server("g")!!.needsKey)
    }
    @Test fun whoCannotListenIsNamed() {
        val s = one("http://home.example").put(ModelServer("g", "https://api.openai.com", "ChatGPT plan", login = app.caboose.net.ChatGpt.LOGIN))
        assertEquals("home.example cannot listen.", app.caboose.ui.ServerLogic.deaf(s))
        assertTrue("OpenAI does not let other apps use its voice" in app.caboose.ui.ServerLogic.deaf(s.choose(ModelJob.Chat, "x", "g")))
    }
    @Test fun aPlanSaysOnceWhatItCannotDo() {
        val none = app.caboose.agent.Caps(image = false, tts = false, stt = false)
        val plan = one("http://home.example").put(ModelServer("g", "https://api.openai.com", "ChatGPT plan", login = app.caboose.net.ChatGpt.LOGIN))
        assertEquals("", app.caboose.ui.ServerLogic.missing(plan, none))
        val s = plan.choose(ModelJob.Chat, "x", "g")
        assertEquals("Pictures and voice need another service.", app.caboose.ui.ServerLogic.missing(s, none))
        assertEquals("Pictures need another service.", app.caboose.ui.ServerLogic.missing(s, none.copy(tts = true, stt = true)))
        assertEquals("", app.caboose.ui.ServerLogic.missing(s, app.caboose.agent.Caps()))
    }
    @Test fun anOldFileGoesToTheServerOfThisPhone() {
        val s = here.choose(ModelJob.Images, "draw", "s").withServersFrom(doc(null, chat = "sonnet", image = "image-fast"))
        assertEquals(here.servers, s.servers)
        assertEquals(JobPick("first", "sonnet"), s.pick(ModelJob.Chat)); assertEquals(JobPick("first", "image-fast"), s.pick(ModelJob.Images)); assertEquals(JobPick("first", ""), s.pick(ModelJob.Stt))
    }
    @Test fun anOldFileStillOpens() {
        val json = """{"createdAt":1,"conversations":[],"messages":[],"memories":[],"automations":[],"servers":[],"chatModel":"auto","imageModel":"image","sttModel":"t","ttsModel":"s","ttsVoice":"v","theme":"system","instructions":"","toolOn":{},"toolPerm":{}}"""
        assertTrue(kotlinx.serialization.json.Json.decodeFromString(BackupDoc.serializer(), json).modelServers.isEmpty())
    }
    @Test fun oneServerInTheFileBecomesTheOneHere() {
        val s = one("http://new.example", "k1").withServersFrom(doc(one("http://old.example", "gone", "local-think")))
        assertEquals("http://new.example", s.servers.single().url); assertEquals("k1", s.key); assertEquals("local-think", s.chatModel)
    }
    @Test fun theSameAddressKeepsItsKeyAndOthersAskForTheirs() {
        val file = one("http://home.example", "x").put(ModelServer("t", "http://studio.example/", "Studio", "y")).put(ModelServer("u", "http://third.example", "Third", "z")).put(ModelServer("v", "http://open.example", "Open"))
            .choose(ModelJob.Images, "draw", "t").choose(ModelJob.Tts, "say", "u")
        val s = here.withServersFrom(doc(file))
        assertEquals(listOf("first", "s", "u", "v"), s.servers.map { it.id })
        assertEquals("k2", s.server("s")!!.key); assertEquals(JobPick("s", "draw"), s.pick(ModelJob.Images))
        assertTrue(s.server("u")!!.needsKey); assertEquals(JobPick("u", "say"), s.pick(ModelJob.Tts))
        assertFalse("it never had one", s.server("v")!!.needsKey)
    }
    @Test fun theSameIdAtAnotherAddressGetsANewOne() {
        val file = one("http://home.example").put(ModelServer("s", "http://elsewhere.example", "Studio", "y")).choose(ModelJob.Images, "draw", "s")
        val s = here.withServersFrom(doc(file)) { "n" }
        assertEquals(listOf("first", "s", "n"), s.servers.map { it.id }); assertEquals("http://studio.example", s.server("s")!!.url)
        assertEquals(JobPick("n", "draw"), s.pick(ModelJob.Images)); assertEquals("Studio 2", s.server("n")!!.name)
    }
    @Test fun theMainServerOfAFileIsKeptWhenThisPhoneHasAnotherOfItsServers() {
        val file = one("http://home.example", "x", "sonnet").put(ModelServer("t", "http://studio.example", "Studio")).choose(ModelJob.Images, "draw", "t")
        // Setup was done with the second server of the file.
        val s = one("http://studio.example", "k2").withServersFrom(doc(file)) { "n" }
        assertEquals(listOf("http://home.example", "http://studio.example"), s.servers.map { it.url }); assertTrue(s.main.needsKey); assertEquals("k2", s.server("first")!!.key); assertEquals("Studio", s.server("first")!!.name)
        assertEquals(JobPick("n", "sonnet"), s.pick(ModelJob.Chat)); assertEquals(JobPick("first", "draw"), s.pick(ModelJob.Images)); assertEquals("n", s.of(ModelJob.Decisions).id)
        // The same when this phone has both, in the other order.
        val both = one("http://studio.example").put(ModelServer("h", "http://home.example", key = "k1")).withServersFrom(doc(file))
        assertEquals(listOf("h", "first"), both.servers.map { it.id }); assertEquals("k1", both.main.key); assertEquals(JobPick("h", "sonnet"), both.pick(ModelJob.Chat)); assertEquals(JobPick("first", "draw"), both.pick(ModelJob.Images))
    }
    @Test fun whatAFileSaysWronglyIsLeftOut() {
        val d = doc(one("http://home.example")).copy(modelServers = listOf(ServerCopy("first", "Home", "http://home.example"), ServerCopy("x", "Blank", "")), jobs = mapOf("chat" to JobPick("first", "auto"), "images" to JobPick("ghost", "draw"), "dreams" to JobPick("x", "y")))
        val s = here.withServersFrom(d)
        assertEquals(listOf("first", "s"), s.servers.map { it.id }); assertEquals(JobPick("first", "draw"), s.pick(ModelJob.Images)); assertEquals(2, s.jobs.size)
    }
    @Test fun theReportSaysWhichKeysAreMissing() {
        assertTrue(notRestored(0, true, false, needKeys = true).any { it == "Keys for model servers. They are never written to a backup. Enter them in Settings." })
        assertFalse(notRestored(0, true, false).any { it.contains("Enter them") })
    }
}
