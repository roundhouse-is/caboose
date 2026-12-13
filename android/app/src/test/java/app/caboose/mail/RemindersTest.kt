package app.caboose.mail

import org.junit.Assert.*
import org.junit.Test

/** The reminder pass against a scripted server: what it asks, and what it says. */
class RemindersTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val said = ArrayList<String>()

    private fun core(vararg r: Reminder) = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv())).also { c -> c.store.update { it.copy(reminders = r.toList()) } }
    private fun due(ref: String, at: Long = now - 1000) = Reminder("m1", ref, "dana@work.example", at, "No reply from dana yet")
    private fun fetched(tag: String, head: String) = "* 1 FETCH (UID 9 FLAGS () INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[HEADER] {${head.length + 2}}\r\n$head\r\n)\r\n$tag OK done\r\n"
    private fun pass(core: MailCore, script: String, sameBox: Boolean = true, at: Long = now): String {
        val w = ScriptedWire(script)
        MailWatch.reminders(core, ImapClient(w), "me@example.test", sameBox, at) { said += it.label }
        return w.text
    }

    @Test fun aReplyEndsTheReminder() {
        val c = core(due("<a@x.example>"))
        pass(c, "* SEARCH 9\r\nA1 OK done\r\n" + fetched("A2", "From: dana@work.example\r\n"))
        assertTrue(said.isEmpty()); assertTrue(c.store.value.reminders.isEmpty())
    }

    @Test fun silenceIsToldAndTheReminderMovesADayOn() {
        val c = core(due("<a@x.example>"))
        pass(c, "* SEARCH\r\nA1 OK done\r\n")
        assertEquals(listOf("No reply from dana yet"), said); assertEquals(now + day, c.store.value.reminders.single().due)
    }

    @Test fun aFailedSearchSaysNothingAndIsTriedAgain() {
        val c = core(due("<a@x.example>"))
        pass(c, "A1 NO busy\r\n")
        assertTrue("$said", said.isEmpty()); assertEquals(now - 1000, c.store.value.reminders.single().due)
    }

    @Test fun aSearchThatKeepsFailingIsToldAsThat() {
        val c = core(due("<a@x.example>", now - day))
        pass(c, "A1 NO busy\r\n")
        assertEquals(listOf("Could not check for a reply from dana"), said)
    }

    @Test fun aShortIdStoredByAnEarlierVersionIsReplacedBeforeItIsDue() {
        val c = core(due("i123", now + day))
        val sent = pass(c, fetched("A1", "Message-ID: <offer@x.example>\r\n"))
        assertTrue(sent, "UID FETCH 123" in sent)
        assertEquals("<offer@x.example>", c.store.value.reminders.single().threadRef); assertTrue(said.isEmpty())
    }

    @Test fun aShortIdFromAllMailIsReadThereAndTheInboxIsSelectedAgain() {
        val c = core(due("a123"))
        val sent = pass(c, "* LIST (\\All) \"/\" \"All\"\r\nA1 OK done\r\nA2 OK done\r\n" + fetched("A3", "Message-ID: <offer@x.example>\r\n") + "A4 OK done\r\n* SEARCH\r\nA5 OK done\r\n")
        assertTrue(sent, "A2 EXAMINE \"All\"" in sent && "A4 EXAMINE \"INBOX\"" in sent && "In-Reply-To \"<offer@x.example>\"" in sent)
        assertEquals(listOf("No reply from dana yet"), said)
    }

    @Test fun aShortIdFromARenumberedInboxIsNotGuessed() {
        val c = core(due("i123"))
        assertEquals("", pass(c, "", sameBox = false))
        assertTrue(said.isEmpty()); assertEquals("i123", c.store.value.reminders.single().threadRef)
    }
}
