package app.caboose.ui

import app.caboose.agent.SavedList
import app.caboose.net.RhModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tidy up is offered only with a decision model, and nothing is hidden before the model list is known. */
class TidyGateTest {
    private val chat = RhModel("auto", "text", "auto", alias = true, tools = true)
    private val decision = RhModel("decision", "text", "decision", false, decision = true)

    @Test fun shownBeforeTheListIsKnown() = assertTrue(tidyAvailable(null as SavedList?))
    @Test fun hiddenWithoutADecisionModel() = assertFalse(tidyAvailable(SavedList(listOf(chat))))
    @Test fun shownWithADecisionModel() = assertTrue(tidyAvailable(SavedList(listOf(chat, decision))))
}
