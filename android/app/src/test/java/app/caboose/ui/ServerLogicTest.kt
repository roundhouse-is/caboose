package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.Settings
import app.caboose.net.Checked
import app.caboose.net.RhModel
import app.caboose.speech.EarCan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLogicTest {
    private fun names(vararg ids: String) = SavedList(models = ids.map { RhModel(it, "text", it, alias = false) }, state = ListState.Names)
    private fun full(vararg models: RhModel) = SavedList(models = models.toList())
    private fun model(id: String, kind: String = "text", decision: Boolean = false) = RhModel(id, kind, id, alias = false, decision = decision)

    @Test fun offersSaysWhichSpeechJobsThePhoneCovers() {
        val chatOnly = full(model("llama"))
        assertEquals(
            "Lists: chat.\nDoes not list: images, speech to text, text to speech, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = false, ear = EarCan.No, system = false),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone speaks.\nDoes not list: images, speech to text, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = true, ear = EarCan.No, system = false),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens.\nDoes not list: images, text to speech, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = false, ear = EarCan.Hear, system = false),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens after a download.\nDoes not list: images, text to speech, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = false, ear = EarCan.Load, system = false),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens.\nDoes not list: images, text to speech, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = false, ear = EarCan.No, system = true),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens after a download.\nDoes not list: images, text to speech, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = false, ear = EarCan.Load, system = true),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = true, ear = EarCan.Hear, system = false),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = true, ear = EarCan.No, system = true),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone speaks, and listens after a download.\nDoes not list: images, decisions.",
            ServerLogic.offers(chatOnly, phoneSpeaks = true, ear = EarCan.Load, system = false),
        )
        assertEquals(
            "Lists: chat, speech to text.\nSpeech: this phone speaks.\nDoes not list: images, decisions.",
            ServerLogic.offers(full(model("llama"), model("hear", "audio")), phoneSpeaks = true, ear = EarCan.Hear, system = false),
        )
        assertEquals(
            "Lists: chat, text to speech.\nSpeech: this phone listens.\nDoes not list: images, decisions.",
            ServerLogic.offers(full(model("llama"), model("say", "speech")), phoneSpeaks = true, ear = EarCan.Hear, system = false),
        )
        assertEquals(
            "Lists: chat, speech to text, text to speech.\nDoes not list: images, decisions.",
            ServerLogic.offers(full(model("llama"), model("hear", "audio"), model("say", "speech")), phoneSpeaks = true, ear = EarCan.Hear, system = false),
        )
        assertEquals(
            "Lists: chat, images, speech to text, text to speech, decisions.",
            ServerLogic.offers(
                full(model("llama"), model("img", "image_generation"), model("hear", "audio"), model("say", "speech"), model("dec", "decision", decision = true)),
                phoneSpeaks = true,
                ear = EarCan.Hear,
                system = false,
            ),
        )
        assertEquals(
            "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images, decisions.",
            ServerLogic.card(Checked.Listed(chatOnly), phoneSpeaks = true, ear = EarCan.Hear, system = false).body,
        )
    }

    @Test fun noCardAsksToPickAModelForEachJob() {
        val list = names("a", "b")
        val cards = listOf(ServerLogic.card(Checked.Listed(list)), ServerLogic.card(Checked.Listed(list), chat = "a"), ServerLogic.probing("a", 1, 2), ServerLogic.noAnswer(2, "a"), ServerLogic.noAnswer(1, "a"))
        assertTrue(cards.none { "Pick a model for each job" in it.title || "Pick a model for each job" in it.body })
    }

    @Test fun aNamesOnlyListShowsTheTryingAndFoundCards() {
        val list = names("a", "b")
        assertEquals("Trying each model", ServerLogic.card(Checked.Listed(list)).title)
        val found = ServerLogic.card(Checked.Listed(list), chat = "b")
        assertEquals("Connected, 2 models", found.title)
        assertEquals("Chats now use b.", found.body)
        assertEquals(LampTone.Green, found.tone)
        assertEquals("Trying each model, 2\u00A0of\u00A02", ServerLogic.probing("b", 2, 2).title)
        assertEquals("b", ServerLogic.probing("b", 2, 2).body)
        assertEquals("No model answered", ServerLogic.noAnswer(2, "b").title)
        assertTrue(ServerLogic.noAnswer(2, "b").body.startsWith("None of the 2 models answered."))
        assertTrue(ServerLogic.noAnswer(1, "solo").body.startsWith("The model solo did not answer."))
    }

    @Test fun whatWorksNamesAPictureOrSpeechModelOnANamesOnlyServer() {
        val list = names("a", "b")
        assertEquals("Your server does not say which model does this. Name one in Settings, Server, if it has one.", ServerLogic.none(list, app.caboose.data.ModelJob.Images))
        assertEquals("Your server does not say which model does this. Name one in Settings, Server, if it has one.", ServerLogic.none(list, app.caboose.data.ModelJob.Tts))
    }
}
