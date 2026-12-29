package app.caboose.computer

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Both phones say the same of what they lack, see `computer/lacks.json`. */
class PhoneLacksTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/computer/lacks.json")!!.readText()).jsonObject
    private fun words(a: JsonArray) = a.map { it.jsonPrimitive.content }

    @Test fun whatAPhoneLacks() {
        val cases = all["cases"]!!.jsonArray.map { it.jsonObject }; assertEquals(12, cases.size)
        for (c in cases) assertEquals("${c["case"]}", (c["lacks"] as? JsonArray)?.let(::words),
            PhoneLacks.of(c["services"]!!.jsonArray.map { s -> s.jsonObject.mapValues { it.value.jsonPrimitive.boolean } }, c["shared"]!!.jsonArray.map { (it as? JsonArray)?.let(::words)?.toSet() }))
    }

    @Test fun theLanguageIsThatOfThePerson() = all["languages"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        assertEquals("$c", c["tag"]!!.jsonPrimitive.contentOrNull, PhoneLacks.language(c["setting"]!!.jsonPrimitive.content, c["phone"]!!.jsonPrimitive.content))
    }

    // What each server of the settings does

    private fun home(id: String = "a", needsKey: Boolean = false) = ModelServer(id, "https://$id.example", needsKey = needsKey)
    private val chat = RhModel("m", "text", "m", false, vision = false)
    private fun lacks(s: Settings, vararg lists: Pair<String, SavedList>) = PhoneLacks.of(PhoneLacks.services(s, lists.toMap()), listOf(emptySet()))

    @Test fun nothingIsSetUp() = assertEquals(PhoneLacks.ALL, lacks(Settings()))

    @Test fun aHomeServerForChatsAlone() {
        val s = Settings(servers = listOf(home())).choose(ModelJob.Chat, "m")
        assertEquals(PhoneLacks.ALL - "chat", lacks(s, "a" to SavedList(listOf(chat))))
        assertEquals("not known is not lacking", PhoneLacks.ALL - "chat" - "photos", lacks(s, "a" to SavedList(listOf(chat.copy(vision = null)))))
        assertEquals("only names, so nobody was named for the rest", PhoneLacks.ALL - "chat" - "photos", lacks(s, "a" to SavedList(listOf(chat.copy(vision = null)), ListState.Names)))
    }

    @Test fun eachKindOfModelTakesItsWordAway() {
        val s = Settings(servers = listOf(home())).choose(ModelJob.Chat, "m")
        val more = mapOf("hearing" to RhModel("h", "audio", "h", false), "speaking" to RhModel("s", "speech", "s", false), "decisions" to RhModel("d", "decision", "d", false, decision = true), "search" to RhModel("e", "embedding", "e", false))
        for ((word, m) in more) assertEquals(word, PhoneLacks.ALL - "chat" - word, lacks(s, "a" to SavedList(listOf(chat, m))))
    }

    @Test fun aListThatHasNotLoadedSaysNothing() {
        val s = Settings(servers = listOf(home(), home("b"))).choose(ModelJob.Chat, "m")
        assertEquals(null, lacks(s))
        assertEquals("a server without a job is never asked, so nobody waits for it", PhoneLacks.ALL - "chat", lacks(s, "a" to SavedList(listOf(chat))))
        assertEquals("one that has a job is", null, lacks(s.choose(ModelJob.Tts, "", "b"), "a" to SavedList(listOf(chat))))
    }

    @Test fun aServerWhoseKeyWasRefusedIsStillThere() {
        val s = Settings(servers = listOf(home(needsKey = true))).choose(ModelJob.Chat, "m")
        assertEquals(listOf("photos", "hearing", "decisions", "search"), lacks(s, "a" to SavedList(listOf(chat, RhModel("s", "speech", "s", false)))))
    }

    @Test fun theComputerIsNoService() {
        val only = ComputerAsServer.chosen(Settings(), "c-1", "Studio")
        assertEquals("the chats run there, and the word stays", PhoneLacks.ALL, lacks(only, "computer-c-1" to SavedList(listOf(RhModel("answers", "text", "answers", false, vision = true)))))
        val also = ComputerAsServer.chosen(Settings(servers = listOf(home())).choose(ModelJob.Chat, "m"), "c-1", "Studio")
        assertEquals("the server of before is set up", PhoneLacks.ALL - "chat", lacks(also, "a" to SavedList(listOf(chat))))
    }

    // What a computer shares

    private val service = ComputerService("4", "Example AI", ComputerWhose.Yours, signedIn = false, used = true)
    private fun view(reach: ComputerDesk.Reach, state: ComputerState?, access: ComputerStanding = ComputerStanding.In) =
        ComputerDesk.View(KnownComputer("c-1", "p", access = access, state = state), KeyIs.There, reach)
    private fun state(services: List<ComputerService>, answers: ComputerDoer, aloud: ComputerDoer = ComputerDoer.Nobody): ComputerState = STATE.let {
        it.copy(services = services, ai = it.ai.copy(answers = answers, photos = ComputerDoer.Nobody, voice = ComputerDoer.Nobody, aloud = aloud, decisions = null, search = null))
    }

    @Test fun aServiceAddedThereCountsAndItsOwnAiDoesNot() {
        val by = ComputerDoer.Service(ComputerDoerServiceInner("4")); val here = ComputerDesk.Reach.Here
        assertEquals(setOf("chat"), PhoneLacks.shared(view(here, state(listOf(service), by))))
        assertEquals(emptySet<String>(), PhoneLacks.shared(view(here, state(emptyList(), ComputerDoer.Computer, ComputerDoer.Computer))))
        assertEquals("it does not answer now, and the computer steps in", setOf("chat"), PhoneLacks.shared(view(here, state(listOf(service.copy(ended = ComputerEnded.NoCredit)), ComputerDoer.Computer, ComputerDoer.Computer))))
        assertEquals("not said yet", null, PhoneLacks.shared(view(ComputerDesk.Reach.Asking, null)))
        assertEquals("one that is away is not waited for", emptySet<String>(), PhoneLacks.shared(view(ComputerDesk.Reach.NotHere, null)))
        assertEquals("one that let this phone out", emptySet<String>(), PhoneLacks.shared(view(here, state(listOf(service), by), ComputerStanding.VisitOver)))
    }

    private companion object {
        val STATE = ContractReading.read<ComputerState>(Json.parseToJsonElement(PhoneLacksTest::class.java.getResource("/computer/standing.json")!!.readText()).jsonObject["state"].toString())!!
    }
}
