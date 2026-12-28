package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Whether the others still owe something, and Not needed, see folder-owed.json. */
class FolderOwedTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-owed.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Zurich")
    private fun JsonObject.t(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.yes(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.all(k: String) = getValue(k).jsonArray.map { it.jsonObject }
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone)
    private fun ms(s: String) = at(s).toInstant().toEpochMilli()
    private fun mail(id: Long, at: Long, text: String, own: Boolean = false, subject: String = "Rental") =
        FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, messageId = "<$id@cars.example>", sender = if (own) "me@post.example" else "desk@cars.example", senderName = if (own) "" else "Quill Cars", subject = subject, at = at, text = text, own = own, place = FolderMail.IN, readAt = at)

    @Test fun `the odds say whether something is owed`() = doc.all("yes").forEach { c ->
        assertEquals(c.yes("yes"), FolderOwed.yes((c["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }))
    }

    @Test fun `what the person asks of the others is no step of the person`() = runBlocking {
        for (c in doc.all("handed")) {
            val e = FolderEntry(kind = "step", who = "person", words = "Send the quote", quote = "Could you send me a quote?", sourceId = 1, at = 1)
            val got = FolderOwed.handed(listOf(e), listOf(mail(1, 1, "", own = c.yes("own")!!))) { c.yes("asks") }.single()
            assertEquals(c.t("about"), if (c.yes("yours")!!) "person" else "them", got.who)
        }
    }

    private fun JsonObject.owed() = this["owed"]?.let { o -> o.jsonObject.let { Owed(it.t("mail").toLong(), it.yes("yes"), it.t("from"), it.t("since").ifEmpty { null }?.let(::ms) ?: 0) } }
    private fun read(c: JsonObject): Pair<List<FolderMail>, List<FolderEntry>> {
        val mails = c.all("mails").map { mail(it.t("id").toLong(), ms(it.t("at")), it.t("text"), it.yes("own")!!) }
        val entries = c.all("entries").mapIndexed { i, e ->
            val said = e.yes("said") == true; val from = e.t("mail").toLongOrNull()
            FolderEntry(id = i + 1L, folderId = 1, kind = e.t("kind"), who = e.t("who"), label = e.t("label"), due = e.t("due"), words = e.t("words"), quote = e.t("quote"), source = if (said) FolderEntry.SAID else FolderEntry.MAIL,
                sourceId = from ?: -1, at = if (from != null) mails.first { it.id == from }.at else ms(e.t("at")))
        }
        return mails to entries
    }

    @Test fun `news are asked for only while something is owed`() = doc.all("silence").forEach { c ->
        val (mails, entries) = read(c); val owed = c.owed()
        val r = FolderRemind(FolderState(mails, entries, zone), FolderTold(owed = owed, unneeded = c.t("unneeded").ifEmpty { null }?.let(::ms) ?: 0), 0, at(c.t("now")))
        assertEquals(c.t("about"), c.yes("asks"), r.open(Nudge.Kind.Silence) != null)
        if ("quiet" in c) assertEquals(c.t("about"), c.t("quiet"), r.quiet())
    }

    @Test fun `the page waits for nobody who owes nothing`() = doc.all("turn").forEach { c ->
        val (mails, entries) = read(c)
        val s = FolderState(mails, entries, zone, at(c.t("now")).toLocalDate(), owed = c.owed())
        assertEquals(c.t("about"), c.t("next"), s.next?.words.orEmpty()); if ("own" in c) assertEquals(c.t("about"), c.t("own"), s.own(at(c.t("now")).toInstant()))
    }

    @Test fun `an answer names the adverts, and old folders ask one a day`() {
        doc.all("said").forEach { c ->
            val a = buildJsonObject { (c["odds"] as? JsonObject)?.let { put("answer", buildJsonObject { put("probabilities", it) }) }; c.getValue("mails").jsonObject.forEach { (k, v) -> put(k, buildJsonObject { put("noul", v) }) } }
            assertEquals(c.t("about"), c.yes("yes")?.let { y -> FolderOwed.Said(y, c.getValue("adverts").jsonArray.map { it.jsonPrimitive.int }.toSet()) }, FolderOwed.said(app.caboose.net.Scored.Of(a)))
        }
        doc.all("free").forEach { c -> assertEquals(c.t("day"), "${FolderOwed.free(LocalDate.parse(c.t("today")), c.getValue("taken").jsonArray.map { it.jsonPrimitive.content }.toSet())}") }
    }

    @Test fun `a mail names only what looks like a number`() = doc.all("numbers").forEach { c ->
        val l = c.getValue("entries").jsonArray.mapIndexed { i, e -> e.jsonArray.map { it.jsonPrimitive.content }.let { (label, v) -> FolderEntry(id = i + 1L, kind = "number", label = label, words = "Number", value = v, quote = v, sourceId = 1, at = 1, fix = if (c.yes("mine") == true) FolderEntry.MINE else "") } }
        assertEquals(c.t("about"), c.t("case"), FolderFollow.case(FolderState(listOf(mail(1, 1, "", subject = c.t("subject"))), l, zone)).orEmpty())
    }

    @Test fun `the question holds the mails and the day`() {
        val c = doc.getValue("state").jsonObject; val day = ms("${c.t("day")}T10:00")
        val l = listOf(mail(1, day, "We will release your deposit of 300 EUR.", subject = "Thank you"), mail(2, day + 1, "Thanks. When?", own = true, subject = "Re: Thank you"))
        assertEquals(c["want"], FolderOwed.state(c.t("matter"), LocalDate.parse(c.t("today")), l, listOf(FolderEntry(kind = "event", words = "Done: Bring the car back", quote = "Done", at = day))) { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() })
    }

    // ---- with a folder ----

    private val dao = FakeFolders(); private var time = ms("2026-12-20T12:00"); private var says: Boolean? = false; private var adverts = emptySet<Int>(); private val asked = ArrayList<JsonObject>()
    private val work = FolderWork(dao, { emptyList() }, { FolderModel(5_000) { _, _ -> "{\"entries\":[]}" } }, { time }, zone, "English", owes = { asked += it; says?.let { y -> FolderOwed.Said(y, adverts) } })
    private suspend fun folder() = dao.insert(Folder(name = "Rental car", state = Folder.KEPT, createdAt = 1, said = Folder.NONE))
    private suspend fun came(f: Long, id: Long, at: String, text: String, read: Boolean = false) = dao.insertMail(mail(id, ms(at), text).copy(folderId = f, readAt = if (read) 1 else 0))
    private suspend fun asks(f: Long) = FolderRemind(FolderState(dao.mailsOnce(f), dao.entriesOnce(f), zone), FolderTold.of(dao.one(f)!!), 0, java.time.Instant.ofEpochMilli(time).atZone(zone)).open(Nudge.Kind.Silence) != null

    @Test fun `each newest mail is asked about once`() = runBlocking {
        val f = folder(); came(f, 2, "2026-12-19T10:00", "We will release your deposit."); says = null
        work.read(f); assertEquals(1, asked.size); says = true
        work.read(f); assertEquals("without an answer it waits", 2, asked.size)
        work.read(f); assertEquals(2, asked.size)
        time = ms("2026-12-28T10:00"); assertEquals(true, asks(f))
    }

    @Test fun `not needed holds until they owe something new, and Undo brings it back`() = runBlocking {
        val f = folder(); val care = FolderCare(work); came(f, 1, "2026-12-19T10:00", "We will release your deposit."); says = true
        work.read(f); time = ms("2026-12-28T10:00"); assertEquals(true, asks(f))
        val was = care.notNeeded(f)!!; assertEquals(false, asks(f)); care.neededAgain(f, was); assertEquals(true, asks(f)); care.notNeeded(f)
        came(f, 2, "2026-12-28T09:00", "Six new cars. Book now."); says = false; work.read(f)
        assertEquals("only what came since is looked at", 1, asked.last().getValue("mails").jsonArray.size)
        time = ms("2027-01-08T10:00"); assertEquals(false, asks(f))
        came(f, 3, "2027-01-08T09:00", "We found a scratch and will let you know."); says = true; work.read(f)
        time = ms("2027-01-16T10:00"); assertEquals(true, asks(f))
    }

    @Test fun `folders of before that wait ask one a day, and one silent for over a year never`() = runBlocking {
        says = true; val l = listOf("2026-10-01T10:00", "2026-10-02T10:00", "2026-10-03T10:00", "2025-10-01T10:00").mapIndexed { i, at -> folder().also { came(it, 10L + i, at, "We will let you know.", read = true); work.read(it) } }
        fun on(day: String) = runBlocking { time = ms("${day}T10:00"); l.map { asks(it) } }
        assertEquals(3, asked.size); assertEquals(listOf(true, false, false, false), on("2026-12-20")); assertEquals(listOf(true, true, false, false), on("2026-12-21")); assertEquals(listOf(true, true, true, false), on("2026-12-22"))
        l.forEach { work.read(it) }; assertEquals("once", 3, asked.size)
    }

    @Test fun `what the person did is asked about once more, and an advert keeps the wait`() = runBlocking {
        val f = folder(); came(f, 1, "2026-12-10T10:00", "Send us photos. Then we decide."); says = false; work.read(f)
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "event", label = FolderEntry.DONE, words = "Done: Send the photos", quote = "Done", source = FolderEntry.SAID, sourceId = -1, at = ms("2026-12-11T10:00"), fix = FolderEntry.MINE)))
        says = true; work.read(f); work.read(f); assertEquals(2, asked.size); assertEquals("Done: Send the photos", asked.last().getValue("the person said").jsonArray.single().jsonObject.t("words"))
        came(f, 2, "2026-12-19T10:00", "Six new cars. Book now."); adverts = setOf(2); work.read(f)
        assertEquals(ms("2026-12-10T10:00"), FolderTold.of(dao.one(f)!!).owed!!.since); assertEquals(true, asks(f))
    }
}
