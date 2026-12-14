package app.caboose.mail

import org.junit.Assert.*
import org.junit.Test

class OpenMailTest {
    private class Box(val inbox: List<Full>, val all: List<Full>) : MailBackend {
        override val own = "me@example.com"
        override fun list(folder: String, criteria: String, limit: Int) = (if (folder == "all") all else inbox).filter { criteria == "HEADER Message-ID \"${it.header.messageId}\"" }.take(limit)
        override fun get(folder: String, uid: Long) = inbox.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) {}
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String) = emptyList<Header>()
    }
    private fun mail(uid: Long, id: String) = Full(Header(uid, "a@example.com", subject = "Hi", dateMs = 1, messageId = id), "", Parsed(emptyMap(), "text", emptyList(), emptyList()))

    @Test fun theMailIsFoundByItsIdEvenAfterItWasArchived() {
        val here = mail(1, "<1@x>"); val filed = mail(9, "<9@x>"); val b = Box(listOf(here), listOf(here, filed))
        assertSame(here, OpenMail.find(b, MailRef("<1@x>"))); assertSame(filed, OpenMail.find(b, MailRef("<9@x>", uid = 1)))
        assertNull("another mail never stands in for it", OpenMail.find(b, MailRef("<gone@x>", uid = 1)))
        assertSame(here, OpenMail.find(b, MailRef("", uid = 1)))
    }
}
