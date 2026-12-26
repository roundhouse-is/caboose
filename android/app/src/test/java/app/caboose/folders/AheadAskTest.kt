package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the evening notice asks, what the card compares and what an answer changes, from ahead-ask.json, which the iPhone reads too. */
class AheadAskTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/ahead-ask.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone")); private val day = LocalDate.parse(doc.s("day"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray?.map { it.jsonPrimitive.content }

    private fun mails(c: JsonObject) = c.l("mails").map { m ->
        FolderMail(id = m.s("id").toLong(), folderId = 1, account = "1", box = "all", uid = m.s("id").toLong(), sender = "post@trip.example", senderName = m.s("name"), subject = m.s("subject"),
            at = Instant.parse(m.s("at")).toEpochMilli(), text = m.s("text"), place = FolderMail.IN, readAt = 1, paper = if (m.s("paper") == "true") FolderMail.ATTACHED else "")
    }
    private fun looked(c: JsonObject) = c["looked"]?.jsonObject.orEmpty().map { (k, v) -> k.toLong() to v.jsonPrimitive.long }.toMap()
    private fun evening(s: FolderState, c: JsonObject) = Ahead.eveningOf(Ahead.of(s, zone, hidden = c.s("hidden") == "true", looked = looked(c)), day, zone)

    @Test fun itAsksOnceAndTheAnswerStands() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in doc.l("cases")) {
            fun same(what: String, want: Any?, got: Any?) { if (want != got) wrong += "${c.s("id")}, $what: want $want, got $got" }
            val dao = FakeFolders(); dao.insert(Folder(id = 1, name = "March", state = Folder.KEPT, kind = Folder.TRIP, createdAt = 1, checkedAt = 1, said = Folder.NONE))
            val m = mails(c); dao.insertMails(m); dao.insertEntries(c.l("entries").map { r -> VectorEntries.of(r).let { e -> e.copy(at = m.first { it.id == e.sourceId }.at, fix = r.s("fix")) } })
            suspend fun now() = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone)
            val s = now(); val say = evening(s, c); val ask = say?.ask
            same("evening", c.s("evening"), listOf(say?.title, say?.text).joinToString("\n")); same("picks", c.all("picks").orEmpty(), ask?.picks.orEmpty().map { it.label }); same("typed", c.s("typed") == "true", ask?.typed == true)
            same("said once", emptyList<String>(), listOfNotNull(ask?.words).filter { it.isNotEmpty() && it in say!!.lockedText + say.locked })
            val note = say?.of?.firstNotNullOfOrNull { BookingCompare.card(it.card, s) }
            same("compare", c.all("compare"), note?.lines); same("choices", c.all("choices"), note?.choices?.map { it.label })
            if (c.s("answer").isEmpty()) continue
            val o = say?.asked; if (o == null) { wrong += "${c.s("id")}: nothing asked"; continue }; val pick = if (ask!!.typed) AheadAsk.typed(ask, o.card, AheadAsk.time(c.s("answer"))!!) else ask.picks.first { it.label == c.s("answer") }
            val old = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { 2L }, zone, "English").run {
                choose(1, ask.entry.id, pick).also { val t = evening(now(), c); same("then", c.s("then"), listOf(t?.title, t?.text).joinToString("\n")) }.also { undo(1, entries = it) }
            }
            assertTrue(old.isNotEmpty()); same("undo", c.s("evening"), evening(now(), c).let { listOf(it?.title, it?.text).joinToString("\n") })
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun aTypedTimeIsReadByCode() {
        for (r in doc["times"]!!.jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }) assertEquals(r[0], r[1], AheadAsk.time(r[0])?.toString().orEmpty())
    }
}
