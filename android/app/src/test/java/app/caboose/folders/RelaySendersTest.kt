package app.caboose.folders

import app.caboose.mail.*
import app.caboose.shop.ShopGate
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The shared cases of relay-senders.json, read exactly as the iPhone app reads them: who a mail is from when a relay sent it on. */
class RelaySendersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/relay-senders.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun list(k: String) = doc.getValue(k).jsonArray.map { it.jsonObject }
    private val work = FolderWork(FakeFolders(), { emptyList() }, { error("no model") })

    /** The mail [raw] as a folder keeps it, in the mailbox of [c]. */
    private fun row(c: JsonObject, raw: String): FolderMail {
        val box = Linked("1", c.s("address"), MailStore(MapKv())) { error("no server") }.also { it.provider = c.s("provider") }
        return work.row(box, "all", MailParse.full(Fetched(1, "", 0, raw.replace("\n", "\r\n").toByteArray())))
    }

    @Test fun aRelayIsBelievedOnlyWhenTheMailCameFromIt() {
        val wrong = list("cases").mapNotNull { c ->
            val e = c.getValue("expect").jsonObject; val m = row(c, c.s("raw"))
            if (m.sender == e.s("sender") && m.senderName == e.s("name")) null else "${c.s("name")}: ${m.senderName} <${m.sender}>"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun aMailThroughAMaskIsReadLikeTheDirectOneInEveryFolder() {
        for (c in list("folders")) {
            val e = c.getValue("expect").jsonObject; val kind = c.s("kind"); val direct = row(c, c.s("direct")); val m = row(c, c.s("mask"))
            assertEquals(kind, e.s("sender"), m.sender); assertEquals(kind, e.s("name"), m.senderName)
            assertTrue("$kind ${m.text}", m.text.contains(e.s("textHas")))
            // A direct mail without a name has none, and a relay gives the name of the domain.
            assertEquals(kind, direct.copy(senderName = m.senderName, look = ""), m.copy(look = ""))
            if ("picture" in e) assertEquals(kind, listOf(e.s("picture")), Mime.parse(c.s("mask").replace("\n", "\r\n").toByteArray()).attachments.map { "${it.size}" })
            val key = FolderKey(setOf(FolderFit.sender(e.s("sender"))), setOf(c.s("number")), emptySet())
            assertEquals(kind, FolderMail.IN to "", FolderFit.place(m, key))
            if ("seller" in e) assertEquals(kind, e.s("seller") to e.s("sender"), ShopGate.view(m.subject, m.sender, m.senderName, m.text).let { it.seller to it.sender })
            if ("booking" in e) assertEquals(kind, listOf(e.s("booking")), Bookings.of(m.data, m.text).map { it.leg.booking })
        }
    }

    @Test fun copiedWordsAreFromTheirRealSenderInEveryFolder() {
        for (c in list("folders")) {
            val e = c.getValue("expect").jsonObject; val m = row(c, c.s("copied")); val kind = c.s("kind")
            assertEquals(kind, "jo@stranger.example", m.sender)
            assertEquals(kind, "jo@stranger.example", ShopGate.view(m.subject, m.sender, m.senderName, m.text).sender)
            assertFalse("$kind is a mail like any other", m.failed)
            assertEquals(kind, FolderMail.WAITS to FolderFit.SENDER, FolderFit.place(m, FolderKey(setOf(FolderFit.sender(e.s("sender"))), setOf(c.s("number")), emptySet())))
        }
    }
}
