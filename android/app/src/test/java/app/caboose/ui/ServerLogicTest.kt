package app.caboose.ui

import app.caboose.agent.Caps
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.Settings
import app.caboose.net.Checked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLogicTest {
    private fun names(vararg ids: String) = SavedList(models = ids.map { app.caboose.net.RhModel(it, "text", it, alias = false) }, state = ListState.Names)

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
