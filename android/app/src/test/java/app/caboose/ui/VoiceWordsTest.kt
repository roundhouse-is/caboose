package app.caboose.ui

import app.caboose.agent.Jobs
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.RhModel
import app.caboose.speech.Who
import app.caboose.speech.WhoSpeaks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the Voice page says of Live and of the servers. The same cases as `VoiceWordsTests` on iPhone. */
class VoiceWordsTest {
    private val chat = SavedList(listOf(RhModel("chat-a", "text", "chat-a", false)))
    private val speech = SavedList(listOf(RhModel("say-1", "speech", "say-1", false)))
    private val hears = SavedList(listOf(RhModel("hear-1", "audio", "hear-1", false)))
    private val one = Settings(servers = listOf(ModelServer("first", "http://a.example", "Harbor")), onboarded = true)
    private val two = one.put(ModelServer("home", "http://b.example", "Home"))

    @Test fun liveSaysWhatItTalksWith() {
        assertEquals(VoiceWords.ANYTIME, VoiceWords.live(true, LiveWay.Anytime, hears = true))
        assertEquals("one model hears and speaks", VoiceWords.ANYTIME, VoiceWords.live(true, LiveWay.Anytime, hears = false))
        assertEquals(VoiceWords.CHOSE_TURNS, VoiceWords.live(true, LiveWay.Turns, hears = true))
        assertEquals(VoiceWords.TURNS, VoiceWords.live(false, LiveWay.Anytime, hears = true))
        for (talks in listOf(true, false)) assertEquals("Live cannot hear you yet. Choose who listens below.", VoiceWords.live(talks, LiveWay.Turns, hears = false))
    }
    private fun list(vararg m: RhModel) = SavedList(m.toList(), roundhouse = false, probed = m.filter { it.probed }.map { it.id })
    private fun talk(id: String) = RhModel(id, "text", id, false, realtime = true, probed = true, voices = listOf("female", "male"))
    private fun who(s: Settings, l: Map<String, SavedList>) = WhoSpeaks.now(s, l, phone = true, down = false).first()

    /** As 0.20.0 left it: one llama.cpp server for chats, its model found by the probe, nothing chosen but a voice of the phone. */
    @Test fun aModelThatTalksDoesNotTakeReadingAloudOver() {
        val s = one.copy(phoneVoices = mapOf("de" to "de-a")); val l = mapOf("first" to list(talk("talk-2b")))
        assertEquals(Who.Phone, who(s, l)); assertNull(Jobs.use(s, ModelJob.Tts, l))
        assertEquals("offered on the server of the job", listOf("first" to "talk-2b"), VoiceWords.others(s, l).map { (o, m) -> o.id to m })
        assertEquals(listOf("talk-2b"), ServerLogic.options(s.main, l["first"], ModelJob.Tts)); assertNull("a person has to pick it", ServerLogic.modelOn(s, s.main, l["first"], ModelJob.Tts))
        val picked = s.choose(ModelJob.Tts, "talk-2b")
        assertEquals(Who.Server, who(picked, l)); assertEquals("talk-2b", Jobs.use(picked, ModelJob.Tts, l)!!.model)
        assertEquals(emptyList<Any>(), VoiceWords.others(picked, l))
        assertEquals("gone again, and nobody else took its place", Who.Phone, who(picked, mapOf("first" to list(RhModel("other", "text", "other", false)))))
    }
    @Test fun aSpeechModelStaysWhereAModelThatTalksStandsBefore() {
        val l = mapOf("first" to list(talk("a-talk"), RhModel("kokoro", "speech", "kokoro", false)))
        assertEquals("kokoro", Jobs.use(one, ModelJob.Tts, l)!!.model); assertEquals("kokoro", Jobs.usual(ModelJob.Tts, l["first"]!!))
        assertEquals(listOf("first" to "a-talk"), VoiceWords.others(one, l).map { (o, m) -> o.id to m })
        assertEquals("", ServerLogic.modelOn(one, one.main, l["first"], ModelJob.Tts))
        val picked = one.choose(ModelJob.Tts, "a-talk")
        assertEquals("a-talk", Jobs.use(picked, ModelJob.Tts, l)!!.model); assertEquals("the way back", listOf("kokoro"), VoiceWords.others(picked, l).map { it.second })
        assertEquals("another server is offered its speech model first", listOf("kokoro"), VoiceWords.others(two, mapOf("first" to chat, "home" to l["first"]!!)).map { it.second })
    }
    @Test fun aMissingVoiceIsAboutReadingAloudAndAboutEveryServer() {
        assertEquals("Reads your answers aloud. Harbor has no voice for that.", VoiceWords.mute(one))
        assertEquals("Reads your answers aloud. None of your servers has a voice for that.", VoiceWords.mute(two))
        assertEquals(emptyList<String>(), VoiceWords.others(two, mapOf("first" to chat, "home" to chat)).map { it.second })
        assertEquals(listOf("say-1"), VoiceWords.others(two, mapOf("first" to chat, "home" to speech)).map { it.second })
        assertEquals("Harbor does not write down speech.", VoiceWords.deaf(one, mapOf("first" to chat)))
        assertEquals("None of your servers writes down speech.", VoiceWords.deaf(two, mapOf("first" to chat, "home" to chat)))
        assertEquals("", VoiceWords.deaf(two, mapOf("first" to chat, "home" to hears)))
    }
}
