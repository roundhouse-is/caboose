package app.caboose.agent

import app.caboose.data.ChatFiles
import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

class MadeRowsTest {
    @Test fun aPictureBecomesARowThatLibraryLists() {
        val m = MadeRows.row(AgentEvent.Image("/m/img_1.png", "A red caboose", "flux", """{"seed":7}"""), "live", 5)!!
        assertEquals(Message(conversationId = "live", role = "assistant", content = "A red caboose", createdAt = 5, kind = "image", mediaPath = "/m/img_1.png", model = "flux", made = """{"seed":7}"""), m)
        assertEquals("and goes with its chat", listOf("/m/img_1.png"), ChatFiles.of(m))
    }

    @Test fun aSavedMemoryLeavesItsNote() {
        val m = MadeRows.row(AgentEvent.Remembered("Likes tea"), "live", 5)!!
        assertEquals("memory", m.kind); assertEquals("system", m.role); assertEquals("Likes tea", m.content)
    }

    @Test fun wordsAndStepsAreStoredElsewhere() { assertNull(MadeRows.row(AgentEvent.Text("hi"), "live", 5)); assertNull(MadeRows.row(AgentEvent.Steps(emptyList()), "live", 5)) }
}
