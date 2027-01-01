package app.caboose.folders

import app.caboose.mail.*
import app.caboose.ui.ManyWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** The cases of folder-fit.json, which the iPhone reads too, and a look at two folders with one sender. */
class FolderFitTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-fit.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]!!.jsonArray.map { it.jsonPrimitive.content }

    private fun mail(o: JsonObject) = FolderMail(id = 1, account = "1", box = "all", uid = 1, messageId = "<it@m.example>", refs = o.s("refs"), sender = o.s("from"), senderName = o.s("name"), subject = o.s("subject"), at = 1, text = o.s("text"), fits = o.s("fits"), number = o.s("number"))

    @Test fun eachMailGoesWhereTheCaseSays() {
        for (c in doc.l("place")) {
            val m = mail(c["mail"]!!.jsonObject); val here = FolderKey(setOf(FolderFit.sender(c.s("sender"))), setOf(doc.s("number")), setOf(doc.s("id")))
            val others = c.l("others").map { o ->
                val seed = m.copy(id = 9, messageId = "<seed@m.example>", sender = o.s("sender"), place = FolderMail.IN, byPerson = true, number = "")
                val has = o["has"]?.jsonObject?.let { h -> m.copy(place = h.s("place"), fits = h.s("fits"), why = h.s("why"), byPerson = h["byPerson"]!!.jsonPrimitive.boolean, number = "") }
                FolderKey.other(listOfNotNull(seed, has), o["matter"]?.jsonPrimitive?.boolean != false)
            }
            assertEquals(c.s("about"), c.s("place") to c.s("why"), FolderFit.place(m, here, others))
        }
    }

    @Test fun aPersonIsNoCompany() = doc.l("people").forEach { c ->
        assertEquals(c.s("about"), c["person"]!!.jsonPrimitive.boolean, FolderFit.person(mail(buildJsonObject { put("from", c.s("address")); put("name", c.s("name")) })))
    }

    @Test fun aRowWithoutWordsSaysSomethingUseful() = doc.l("rows").forEach { c ->
        val m = mail(buildJsonObject { put("from", "ada@gmail.com"); put("name", "Ada Brandt"); put("subject", c.s("subject")); put("text", c.s("text")); put("refs", "<t0@m.example>") }).copy(at = 9)
        val thread = c.words("thread").mapIndexed { i, s -> m.copy(id = 10L + i, messageId = "<t$i@m.example>", refs = "", subject = s, text = "Hello.", at = i.toLong()) }
        val papers = c.words("papers").mapIndexed { i, s -> m.copy(id = 20L + i, messageId = "", refs = "", subject = s, text = "", paper = FolderMail.ATTACHED, part = m.id) }
        assertEquals(c.s("about"), c.s("title"), Conversations.title(m, thread + m + papers))
        assertEquals(c.s("about"), c.s("opening"), ManyWords.opening(m, emptyList(), papers))
        if (thread.isNotEmpty() && c.s("subject").length < 4) assertEquals(c.s("about"), c.s("title"), Conversations.of(listOf(m) + thread).single().subject)
    }

    /** Two matters with Ada, and what the model says about a mail for each of them. */
    private class Two(val says: MutableMap<String, String>) {
        val zone: ZoneId = ZoneId.of("Europe/Berlin"); val dao = FakeFolders(); var time = 1_798_800_000_000L; val asked = ArrayList<String>(); var down = false; var number = ""; val doubts = setOf("Repair")
        val box = Box()
        class Box : MailBackend {
            override val own = "alex@post.example"; var items = listOf<Full>(); val searched = ArrayList<String>()
            override fun list(folder: String, criteria: String, limit: Int) = (if (criteria.startsWith("FROM")) items else emptyList()).also { searched += criteria }
            override fun get(folder: String, uid: Long) = items.firstOrNull { it.header.uid == uid }
            override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
            override fun saveDraft(raw: ByteArray) {}
            override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
            override fun replies(messageId: String): List<Header> = emptyList()
        }
        val work = FolderWork(dao, { listOf(Linked("1", "alex@post.example", MailStore(MapKv()), null) { box }) }, { FolderModel(5_000) { system, user ->
            assertEquals(FolderRead.SORT, system); if (down) throw java.io.IOException("down")
            assertTrue("it sees what the folder has", "What the folder has already" in user && "seed-" in user); val name = says.keys.first { "The matter: $it" in user }; asked += name
            """{"mails":[{"mail":"1","fits":"${says[name]}","number":"$number"}]}"""
        } }, { time }, zone, "English", could = { q, st -> assertEquals(FolderRead.COULD, q); st.getValue("folder").jsonObject.getValue("name").jsonPrimitive.content !in doubts })
        suspend fun folder(name: String, vararg mails: FolderMail): Long = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = time, checkedAt = time)).also { id ->
            dao.insertMails((listOf(row("seed-$name", FolderMail.IN).copy(byPerson = true, fits = "yes")) + mails).map { it.copy(folderId = id) })
        }
        fun row(id: String, place: String, why: String = "") = FolderMail(account = "1", box = "all", uid = id.hashCode().toLong(), messageId = "<$id@m.example>", sender = "ada@gmail.com", senderName = "Ada Brandt", subject = id, at = time, text = "Shall we?", place = place, why = why, foundAt = time, readAt = 1)
        suspend fun it(id: Long) = dao.mailsOnce(id).single { it.messageId == "<it@m.example>" }.let { it.place to it.why }
        suspend fun look(vararg ids: Long) { for (id in ids) { time += FolderWork.LOOK_MS; work.look(id) } }
        fun comes(subject: String = "The day", text: String = "Saturday?") { box.items = listOf(Full(Header(5, "ada@gmail.com", "Ada Brandt", subject, time, "<it@m.example>"), "alex@post.example", Parsed(emptyMap(), text, emptyList(), emptyList()))) }
    }

    @Test fun aMailOfBothIsAskedAboutOnceWhereItFitsBetter() = runBlocking {
        Two(mutableMapOf("Repair" to "unsure", "Trip" to "yes")).run {
            val repair = folder("Repair"); val trip = folder("Trip"); comes()
            look(repair, trip, repair)
            assertEquals("out" to "two", it(repair)); assertEquals("waits" to "two", it(trip)); assertEquals(listOf("Repair", "Trip"), asked)
            work.decide(trip, dao.mailsOnce(trip).single { m -> m.messageId == "<it@m.example>" }.id, false); look(repair)
            assertEquals("a no there brings the question here, and nothing is lost", "waits" to "unsure", it(repair))
        }
    }

    @Test fun aBillOfBothIsAskedAboutOnceToo() = runBlocking {
        Two(mutableMapOf("Repair" to "unsure", "Trip" to "yes")).run {
            number = "AB-991827"; val repair = folder("Repair"); val trip = folder("Trip"); comes("The bill", "My part of it is AB-991827.")
            look(repair, trip, repair)
            assertEquals("out" to "two", it(repair)); assertEquals("waits" to "number", it(trip))
            work.decide(trip, dao.mailsOnce(trip).single { m -> m.messageId == "<it@m.example>" }.id, false); look(repair)
            assertEquals("waits" to "number", it(repair))
        }
    }

    @Test fun aNoNeedsASecondOpinionWhenAnotherFolderHasTheSender() = runBlocking {
        Two(mutableMapOf("Repair" to "no", "Trip" to "no")).run {
            val repair = folder("Repair"); val trip = folder("Trip"); comes()
            look(repair, trip)
            assertEquals("both say no", "out" to "", it(repair)); assertEquals("the second says it could be", "waits" to "unsure", it(trip))
        }
        Two(mutableMapOf("Trip" to "no")).run { val trip = folder("Trip"); comes(); look(trip); assertTrue("one folder with the sender: as before", dao.mailsOnce(trip).none { it.place == "waits" }) }
    }

    @Test fun aNumberInTheMailOfAPersonNeedsASecondOpinionToo() = runBlocking {
        for ((name, place) in listOf("Trip" to "waits", "Repair" to "out")) Two(mutableMapOf(name to "no")).run {
            number = "AB-991827"; val id = folder(name); comes("The bill", "My part of it is AB-991827."); look(id)
            assertEquals("one folder with the sender: $name", place, it(id).first)
        }
    }

    @Test fun aMailWithNoWordsIsNotJudged() = runBlocking {
        Two(mutableMapOf("Trip" to "no")).run {
            val trip = folder("Trip"); comes("Re:", ""); look(trip)
            assertEquals("waits" to "unsure", it(trip)); assertTrue(asked.isEmpty())
        }
        Two(mutableMapOf("Repair" to "no", "Trip" to "no")).run {
            val repair = folder("Repair"); folder("Trip"); comes("Scan 4", ""); look(repair)
            assertEquals("a paper alone", "waits" to "two", it(repair))
        }
    }

    @Test fun aClosedFolderLeavesTheQuestionToTheOther() = runBlocking {
        Two(mutableMapOf("Repair" to "yes", "Trip" to "yes")).run {
            val repair = folder("Repair"); val trip = folder("Trip"); comes()
            look(repair, trip); assertEquals("waits" to "two", it(repair)); assertEquals("out" to "two", it(trip))
            dao.setState(repair, Folder.CLOSED); look(trip); assertEquals("in" to "", it(trip))
        }
    }

    @Test fun whatWaitsSinceAnEarlierVersionIsPlacedWithoutAWord() = runBlocking {
        Two(mutableMapOf("Repair" to "no", "Trip" to "yes")).run {
            val repair = folder("Repair", row("it", FolderMail.WAITS, FolderFit.TWO), row("kept", FolderMail.OUT).copy(byPerson = true)); val trip = folder("Trip", row("it", FolderMail.WAITS, FolderFit.TWO))
            down = true; look(repair); assertEquals("it waits on while the server does not answer", "waits" to "two", it(repair)); down = false
            look(repair, trip)
            assertEquals("out" to "", it(repair)); assertEquals("in" to "", it(trip))
            val m = dao.mailsOnce(trip).single { it.messageId == "<it@m.example>" }; assertEquals("no news", 0L, m.news)
            assertTrue("what the person decided stays", dao.mailsOnce(repair).single { it.messageId == "<kept@m.example>" }.let { it.byPerson && it.place == "out" })
            val n = asked.size; look(repair, trip); assertEquals("asked once", n, asked.size)
        }
    }

    @Test fun aSenderIsSearchedForAsTheAddressIsWrittenAndComparedWithoutTheDotsOfGmail() = doc.l("searched").forEach { c ->
        val l = c.words("senders").map { mail(buildJsonObject { put("from", it); put("name", "Lena Muster") }).copy(place = FolderMail.IN, fits = "yes") }; val k = FolderKey.of(l)
        assertEquals(c.s("about"), c.words("keys").toSet(), k.senders); assertEquals(c.s("about"), c.words("written").toSet(), k.written)
        assertTrue(c.s("about"), FolderFit.start(l)!!.let { it.written.isNotEmpty() && k.written.containsAll(it.written) })
    }

    @Test fun aLookAsksTheMailboxForTheAddressWithItsDots() = runBlocking {
        Two(mutableMapOf("Trip" to "yes")).run {
            val trip = folder("Trip"); dao.updateMails(dao.mailsOnce(trip).map { it.copy(sender = "ada.brandt@gmail.com") }); comes(); look(trip)
            assertTrue(box.searched.toString(), box.searched.any { "ada.brandt@gmail.com" in it } && box.searched.none { "adabrandt@gmail.com" in it })
        }
    }

    @Test fun aForwardedBillFromAKnownFamilyMemberIsNotDroppedAsStray() {
        val fwd = mail(buildJsonObject {
            put("from", "pat@gmail.com")
            put("name", "Pat Partner")
            put("subject", "Bill RE-9021")
            put("text", "Here is the bill.\n\n---------- Forwarded message ---------\nFrom: New Vendor <billing@new-vendor.example>\nSubject: Bill RE-9021\n\nPlease pay RE-9021.")
            put("fits", "no")
            put("number", "RE-9021")
        })
        val here = FolderKey(setOf("pat@gmail.com"), emptySet(), emptySet())
        assertFalse(FolderFit.stray(fwd, here))
        assertEquals(listOf("pat@gmail.com", "new-vendor.example"), FolderFit.senders(fwd))
        val kept = FolderKey.of(listOf(fwd.copy(place = FolderMail.IN)))
        assertTrue("pat@gmail.com" in kept.senders && "new-vendor.example" in kept.senders)
        assertTrue("pat@gmail.com" in kept.written && "new-vendor.example" in kept.written)
    }

    @Test fun aSingleFolderCompanySenderNoNeedsASecondLook() = runBlocking {
        val zone = ZoneId.of("Europe/Berlin")
        for ((second, want) in listOf(false to ("out" to ""), true to ("waits" to "unsure"), null to ("waits" to "unsure"))) {
            var time = 1_798_800_000_000L
            var couldCalls = 0
            val dao = FakeFolders()
            val box = Two.Box()
            val work = FolderWork(
                dao,
                { listOf(Linked("1", "alex@post.example", MailStore(MapKv()), null) { box }) },
                { FolderModel(5_000) { system, _ -> assertEquals(FolderRead.SORT, system); """{"mails":[{"mail":"1","fits":"no","number":""}]}""" } },
                { time },
                zone,
                "English",
                could = { q, _ -> couldCalls++; assertEquals(FolderRead.COULD, q); second },
            )
            val id = dao.insert(Folder(name = "Matter", state = Folder.KEPT, createdAt = time, checkedAt = time))
            dao.insertMails(listOf(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<seed@m.example>", sender = "counsel@hartmann-law.example", senderName = "Hartmann Law", subject = "Contract", at = time, text = "Terms.", place = FolderMail.IN, byPerson = true, fits = "yes", foundAt = time, readAt = 1)))
            time += FolderWork.LOOK_MS
            box.items = listOf(Full(Header(5, "counsel@hartmann-law.example", "Hartmann Law", "Garden party", time, "<party@m.example>"), "alex@post.example", Parsed(emptyMap(), "Come by on Saturday.", emptyList(), emptyList())))
            work.look(id)
            assertEquals("second=$second calls could", 1, couldCalls)
            assertEquals("second=$second place", want, dao.mailsOnce(id).single { it.messageId == "<party@m.example>" }.let { it.place to it.why })
        }
    }

    @Test fun aNumberedOrThreadedCompanyMailThroughSortAndPlaceWaits() = runBlocking {
        val zone = ZoneId.of("Europe/Berlin")
        for (second in listOf(false, true, null)) {
            val time = 1_798_800_000_000L
            var couldCalls = 0
            val dao = FakeFolders()
            val items = listOf(
                Full(Header(1, "counsel@hartmann-law.example", "Hartmann Law", "Contract", time + 1_000, "<seed@m.example>"), "alex@post.example", Parsed(emptyMap(), "Terms for KL-4471902.", emptyList(), emptyList())),
                Full(Header(2, "counsel@hartmann-law.example", "Hartmann Law", "Garden party", time + 2_000, "<num@m.example>"), "alex@post.example", Parsed(emptyMap(), "About the contract. Ref KL-4471902.", emptyList(), emptyList())),
                Full(Header(3, "counsel@hartmann-law.example", "Hartmann Law", "Garden party", time + 3_000, "<thr@m.example>", references = "<seed@m.example>"), "alex@post.example", Parsed(emptyMap(), "About the contract, bring a cake.", emptyList(), emptyList())),
            )
            val box = object : MailBackend {
                override val own = "alex@post.example"
                override fun list(folder: String, criteria: String, limit: Int) = if (criteria.contains("contract", ignoreCase = true)) items else emptyList()
                override fun get(folder: String, uid: Long) = items.firstOrNull { it.header.uid == uid }
                override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
                override fun saveDraft(raw: ByteArray) {}
                override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
                override fun replies(messageId: String): List<Header> = emptyList()
            }
            val otherId = dao.insert(Folder(name = "Other", state = Folder.KEPT, createdAt = time, checkedAt = time))
            dao.insertMails(listOf(FolderMail(folderId = otherId, account = "1", box = "all", uid = 9, messageId = "<other@m.example>", sender = "counsel@hartmann-law.example", senderName = "Hartmann Law", subject = "Old matter", at = time, text = "Old.", place = FolderMail.IN, byPerson = true, fits = "yes", foundAt = time, readAt = 1)))
            val work = FolderWork(
                dao,
                { listOf(Linked("1", "alex@post.example", MailStore(MapKv()), null) { box }) },
                { FolderModel(10_000) { system, _ ->
                    assertEquals(FolderRead.SORT, system)
                    """{"mails":[{"mail":"1","fits":"no","number":""},{"mail":"2","fits":"no","number":""},{"mail":"3","fits":"yes","number":"KL-4471902"}]}"""
                } },
                { time },
                zone,
                "English",
                could = { q, _ -> couldCalls++; assertEquals(FolderRead.COULD, q); second },
            )
            val foundId = work.find("Contract", listOf("contract"))!!
            assertNotEquals(otherId, foundId)
            assertEquals("second=$second calls could", 2, couldCalls)
            val wantFits = if (second == false) "no" else "unsure"
            val mails = dao.mailsOnce(foundId)
            for (mid in listOf("<num@m.example>", "<thr@m.example>")) {
                val got = mails.single { it.messageId == mid }
                assertEquals("second=$second $mid fits", wantFits, got.fits)
                assertEquals("second=$second $mid place", FolderMail.WAITS to FolderFit.UNSURE, got.place to got.why)
            }
        }
    }

    @Test fun aForwardedBillFromAKnownFamilyMemberIsSortedAndWaits() = runBlocking {
        Two(mutableMapOf("Matter" to "unsure")).run {
            number = "RE-9021"
            val id = folder("Matter")
            dao.updateMails(dao.mailsOnce(id).map { it.copy(sender = "pat@gmail.com", senderName = "Pat Partner") })
            box.items = listOf(
                Full(
                    Header(5, "pat@gmail.com", "Pat Partner", "Fwd: Bill RE-9021", time, "<fwd@m.example>"),
                    "alex@post.example",
                    Parsed(emptyMap(), "Here is the bill.\n\n---------- Forwarded message ---------\nFrom: New Vendor <billing@new-vendor.example>\nSubject: Bill RE-9021\n\nPlease pay RE-9021.", emptyList(), emptyList()),
                ),
            )
            look(id)
            assertEquals(listOf("Matter"), asked)
            val got = dao.mailsOnce(id).single { it.messageId == "<fwd@m.example>" }
            assertEquals("pat@gmail.com", got.sender)
            assertEquals("Bill RE-9021", got.subject)
            assertEquals(FolderMail.WAITS to FolderFit.NUMBER, got.place to got.why)
        }
    }
}
