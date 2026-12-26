package app.caboose.mail

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases of mail-talk.json against a server that keeps to the rules, which the iPhone runs too. */
class MailTalkTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-talk.json")!!.readText()).jsonObject
    private val own = doc.getValue("own").jsonPrimitive.content
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun raw(name: String): String = doc.getValue("mails").jsonObject.getValue(name).jsonObject.let { m ->
        (listOf("From: ${m.s("from")}", "To: ${m.s("to")}", "Subject: ${m.s("subject")}", "Date: ${m.s("date")}", "Message-ID: ${m.s("id")}") +
            (if (m.s("refs").isEmpty()) emptyList() else listOf("In-Reply-To: ${m.s("refs").substringAfterLast(' ')}", "References: ${m.s("refs")}")) +
            (if (m.s("flags").isEmpty()) emptyList() else listOf("X-Flags: ${m.s("flags")}")) + listOf(m.s("head")).filter { it.isNotEmpty() } +
            listOf("Content-Type: text/plain; charset=utf-8", "", m.s("text"))).joinToString("\n").replace("\n", "\r\n")
    }
    private fun server(c: JsonObject) = StrictImap().apply {
        boxes = c.getValue("folders").jsonObject.mapValues { (_, l) -> l.jsonArray.map { raw(it.jsonPrimitive.content) } }
        folders = c.l("list").map { "* LIST $it" }; utf8 = c.s("plain") != "true"; noTerm = c.s("no")
    }
    private fun box(s: StrictImap, id: String = "1", address: String = own): Linked {
        val a = MailAccount(address = address, imapHost = "imap.example", smtpHost = "smtp.example", secret = "pw")
        return Linked(id, address, MailStore(MapKv())) { ImapBackend(address, { s.client(a) }) { a } }
    }
    /** [also] is the address of a second mailbox of the person. */
    private fun ops(s: StrictImap, also: String = "") = MailOps({ listOfNotNull(box(s), also.ifEmpty { null }?.let { box(s, "2", it) }) })
    private val fence = Regex("<email_data id=\"([^\"]+)\"[^>]*>")
    private fun marks(out: String) = fence.findAll(out).map { m -> m.groupValues[1] + (Regex(" wrote=\"(\\w+)\"").find(m.value)?.let { " " + it.groupValues[1] } ?: "") }.toList()

    @Test fun aMailBringsItsConversation() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in doc.getValue("cases").jsonArray.map { it.jsonObject }) {
            val server = server(c); val search = c["search"]?.jsonObject
            val out = if (search != null) ops(server).searchResult(search, 8_000).text else ops(server, c.s("also")).read(buildJsonObject { put("id", c.s("read")) }, 8_000)
            fun check(what: String, ok: Boolean) { if (!ok) wrong += "${c.s("about")}: $what" }
            check("mails ${marks(out)}, wanted ${c.l("want")}", marks(out) == c.l("want"))
            c.l("has").forEach { check("lacks \"$it\"", it in out) }; c.l("lacks").forEach { check("has \"$it\"", it !in out) }
            c.l("inorder").fold(0) { at, s -> out.indexOf(s, at).also { i -> check("\"$s\" not in order", i >= 0) }.coerceAtLeast(0) }
            check("${server.logins} sign-ins", server.logins == 1)
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** One connection, and few questions on it: the folders, and in each a search and at most a fetch for the hits and for their conversations. */
    @Test fun whatItAsksTheServer() = runBlocking {
        val cases = doc.getValue("cases").jsonArray.map { it.jsonObject }
        val read = server(cases.first { it.s("read") == "1-i1" && it.l("want").size == 3 }); ops(read).read(buildJsonObject { put("id", "1-i1") }, 8_000)
        assertTrue(read.asked.joinToString("\n"), read.asked.count { it != "LOGOUT" } <= 10)
        val search = server(cases[0]); ops(search).searchResult(buildJsonObject { put("from", "lindner") }, 8_000)
        assertTrue(search.asked.joinToString("\n"), search.asked.count { it != "LOGOUT" } <= 11)
    }

    /** The page of a sent mail can ask about it and keep it, by the number that the mail tools and its files are read by. */
    @Test fun aSentMailOpensWithANumberThatIsRight() {
        val cases = doc.getValue("cases").jsonArray.map { it.jsonObject }
        fun open(c: JsonObject) = MailFound.open("1-s1", listOf(box(server(c))))!!
        val sent = open(cases[0]); assertEquals("1-s1", sent.header.ref(sent.box)); assertEquals("<a1@other-app.example>", sent.header.messageId)
        val gmail = open(cases[1]); assertEquals("1-a3", gmail.header.ref(gmail.box)); assertFalse(gmail.header.sent)
        val work = app.caboose.folders.FolderWork(app.caboose.folders.FakeFolders(), { emptyList() }, { null!! })
        assertEquals("a number of the sent folder is none of all mail", 0L, work.row(box(StrictImap()), "all", sent.mail).uid); assertEquals(3L, work.row(box(StrictImap()), "all", gmail.mail).uid)
    }

    /** A folder gets what the person answered from another address of theirs, where Gmail says that it was sent. */
    @Test fun aFolderGetsAnAnswerFromAnotherAddress() {
        val c = doc.getValue("cases").jsonArray.map { it.jsonObject }.first { it.s("about") == "An answer from another address of the person at Gmail" }
        assertEquals(listOf("<a5@other-app.example>"), box(server(c)).open().answers(listOf("<o1@practice-lindner.example>"), emptyList()).map { it.mail.header.messageId })
    }

    /** In a small room the answer of the person comes before other mails, and what is left out is said. */
    @Test fun aSmallRoomKeepsTheOwnAnswer() = runBlocking {
        val c = doc.getValue("cases").jsonArray.map { it.jsonObject }.first { it.l("want").size == 3 }
        val out = ops(server(c)).read(buildJsonObject { put("id", "1-i1") }, 2_000)
        assertTrue("${out.length}", out.length <= 2_000); assertTrue(out, "I take Monday, Wednesday and Friday." in out)
        val found = ops(server(c)).searchResult(buildJsonObject { put("from", "lindner") }, 1_500).text
        assertTrue("${found.length}", found.length <= 1_500); assertTrue(found, "1 of them by the user" in found || "I take Monday" in found)
    }
}
