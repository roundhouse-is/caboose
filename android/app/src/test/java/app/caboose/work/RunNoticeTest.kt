package app.caboose.work

import app.caboose.data.Message
import app.caboose.surfaces.Shade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunNoticeTest {
    private val result = "**Garden check** - the tomatoes need water.\n\n- Bed 2 is dry\n- Rain is not due until *Friday*\n\n" + "More notes follow here. ".repeat(80)

    @Test fun scheduledRunShowsFormattedTextAndOffersReply() {
        val s = Notif.shown(result, scheduled = true, reply = true)
        assertEquals("Garden check - the tomatoes need water.", s.line)
        assertTrue(s.body.text.startsWith("Garden check - the tomatoes need water.\n• Bed 2 is dry\n• Rain is not due until Friday\n"))
        assertTrue(s.body.text.length <= 1200 && s.body.text.endsWith("…"))
        assertTrue(s.body.text.dropLast(1).split(' ', '\n').last() in setOf("More", "notes", "follow", "here."))
        assertEquals(listOf("Reply", "Snooze 1h"), s.actions)
    }

    @Test fun noReplyWithoutAServer() = assertEquals(listOf("Snooze 1h"), Notif.shown(result, scheduled = true, reply = false).actions)

    @Test fun aNoticeOfNoRunHasNoButtons() = assertEquals(emptyList<String>(), Notif.shown("Open Settings, Backup, to try again.", scheduled = false, reply = true).actions)

    @Test fun aChatWithoutAnswerGetsTheResult() {
        val made = RunReply.holding("auto-1-5", new = true, has = emptyList(), prompt = "Check the garden", result = "Water bed 2.", at = 5)
        assertEquals(listOf("user" to "Check the garden", "assistant" to "Water bed 2."), made.map { it.role to it.content })
        assertTrue(made.all { it.conversationId == "auto-1-5" } && made[0].createdAt < made[1].createdAt)
    }

    @Test fun aChatThatAskedGetsOnlyTheAnswer() {
        val asked = listOf(Message(conversationId = "c", role = "user", content = "Check the garden", createdAt = 1))
        assertEquals(listOf("assistant"), RunReply.holding("c", new = false, has = asked, prompt = "Check the garden", result = "It did not run.", at = 1).map { it.role })
    }

    @Test fun aChatWithItsAnswerStaysAsItIs() {
        val had = listOf(Message(conversationId = "c", role = "user", content = "Q", createdAt = 1), Message(conversationId = "c", role = "assistant", content = "A", createdAt = 2))
        assertEquals(emptyList<Message>(), RunReply.holding("c", new = false, has = had, prompt = "Q", result = "A", at = 1))
    }

    @Test fun foldedRowListsEachNoticeNewestFirst() {
        val said = (1..7).map { "Run $it" to "Line $it" }.reversed()
        assertEquals(listOf("Run 7: Line 7", "Run 6: Line 6", "Run 5: Line 5", "Run 4: Line 4", "Run 3: Line 3"), Shade.summary(said))
        assertEquals(listOf("Mail"), Shade.summary(listOf("Mail" to "")))
    }
}
