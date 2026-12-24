package app.caboose.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pass over one mailbox keeps one connection and one sign-in for its search, headers and bodies. */
class MailHubTest {
    private class FakeImapWire(private val count: Int, private val listIds: Set<Int> = emptySet()) : Wire {
        private val queue = ArrayDeque<Any>()
        val commands = ArrayList<String>()
        private var n = 0

        private fun enqueueLine(s: String) { queue.addLast(s) }
        private fun enqueueBytes(b: ByteArray) { queue.addLast(b) }

        private fun raw(uid: Int, headerOnly: Boolean): ByteArray {
            val list = if (uid in listIds) "List-Id: <offers.example>\r\n" else ""
            val head = "From: shop@mail.example\r\nTo: me@example.test\r\nSubject: Order $uid\r\n$list" + "Date: Fr, 18 Dec 2026 10:00:00 +0000\r\nMessage-ID: <$uid@mail.example>\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n"
            return (if (headerOnly) head else head + "Your order $uid is on its way.\r\n").toByteArray(Charsets.ISO_8859_1)
        }

        private fun handle(line: String) {
            commands += line
            val tag = line.substringBefore(' ')
            val cmd = line.substringAfter(' ')
            when {
                cmd.startsWith("LIST ") -> { enqueueLine("* LIST (\\HasNoChildren) \"/\" \"INBOX\""); enqueueLine("$tag OK done") }
                cmd.startsWith("EXAMINE ") -> { enqueueLine("* $count EXISTS"); enqueueLine("* OK [UIDVALIDITY 44] x"); enqueueLine("* OK [UIDNEXT ${count + 1}] y"); enqueueLine("$tag OK [READ-ONLY] done") }
                cmd.startsWith("UID SEARCH ") -> { enqueueLine("* SEARCH " + (1..count).joinToString(" ")); enqueueLine("$tag OK done") }
                cmd.startsWith("UID FETCH ") -> {
                    val ids = cmd.substringAfter("UID FETCH ").substringBefore(' ').split(',').mapNotNull { it.trim().toIntOrNull() }
                    val headerOnly = "HEADER.FIELDS" in cmd
                    ids.forEachIndexed { i, uid ->
                        val data = raw(uid, headerOnly)
                        enqueueLine("* ${i + 1} FETCH (UID $uid FLAGS () INTERNALDATE \"18-Dec-2026 10:00:00 +0000\" BODY[] {${data.size}}")
                        enqueueBytes(data)
                        enqueueLine(")")
                    }
                    enqueueLine("$tag OK done")
                }
                else -> enqueueLine("$tag OK done")
            }
        }

        /** What breaks the rules of a command never gets to [handle]. */
        private val strict = StrictLines(::enqueueLine) { _, _ -> }
        override fun write(b: ByteArray) {
            strict.write(b)
            String(b, Charsets.ISO_8859_1).split("\r\n").filter { it.isNotBlank() }.forEach(::handle)
        }
        override fun readLine(): String = queue.removeFirst() as String
        override fun readBytes(n: Int): ByteArray {
            val all = queue.removeFirst() as ByteArray
            check(all.size == n) { "wanted $n bytes, had ${all.size}" }
            return all
        }
        override fun close() {}
    }

    @Test fun oneSignInPerPass() {
        var opens = 0
        val wires = ArrayList<FakeImapWire>()
        val backend = ImapBackend("me@example.test", fakeOpen = {
            opens++
            FakeImapWire(12).also { wires += it }.let { ImapClient(it) }
        }, account = { error("no real account") })
        val steps = ArrayList<Int>()
        val got = backend.runPass(listOf("TEXT \"order\" SINCE 01-Nov-2026", "TEXT \"shipping\" SINCE 01-Nov-2026"), 50, null, "", ReadPlan()) { mails, _ -> steps += mails.size }
        assertEquals("one connection for search, headers and bodies", 1, opens)
        assertEquals(12, got.mails.size)
        assertEquals("bodies come in steps of ten", listOf(10, 2), steps)
        val search = wires.single().commands.filter { it.contains("UID SEARCH") }
        assertEquals(1, search.size)
        assertTrue(search.single().contains("OR (TEXT \"order\") (TEXT \"shipping\")") && search.single().contains("SINCE 01-Nov-2026"))
    }

    @Test fun aSharedPassLeavesMailsWithAListHeaderOutUntilTheOrderSearchAsksForThem() {
        val backend = ImapBackend("me@example.test", fakeOpen = { ImapClient(FakeImapWire(3, listIds = setOf(2))) }, account = { error("no real account") })
        val shared = backend.runPass(listOf("TEXT \"order\" SINCE 01-Nov-2026"), 20, null, "", ReadPlan()) { _, _ -> }
        assertEquals("a shared folder look leaves the list header mail out", 2, shared.mails.size)
        assertTrue(shared.mails.none { it.header.listHeader })
        val order = backend.runPass(listOf("TEXT \"order\" SINCE 01-Nov-2026"), 20, null, "", ReadPlan(), readListHeaders = true) { _, _ -> }
        assertEquals("the order search reads the list header mail too", 3, order.mails.size)
        assertTrue(order.mails.any { it.header.listHeader })
    }
}
