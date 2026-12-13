package app.caboose.automation

import app.caboose.agent.Modes
import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

class ScreenLaneTest {
    @Test fun theStoreBuildAddsNothing() {
        assertTrue(ScreenLane.intents.isEmpty()); assertTrue(ScreenLane.phoneTools.isEmpty()); assertEquals(0, ScreenLane.rounds("screen", 128_000, 12_000))
        val m = Message(conversationId = "c", role = "user", content = "x", createdAt = 0, mediaPath = Modes.ref(Modes.PHONE))
        assertEquals(Modes.phoneTools.toSet(), Modes.extra(listOf(m)))
    }
}
