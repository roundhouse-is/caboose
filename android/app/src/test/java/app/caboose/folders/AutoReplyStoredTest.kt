package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.TempChat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** The automatic replies of `auto-reply.json` in a folder of the database: read, settled and shown. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AutoReplyStoredTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/auto-reply.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private val today = LocalDate.of(2026, 12, 21)
    private val db = TempChat.memoryDb(ApplicationProvider.getApplicationContext())
    private val dao = db.folders()

    @After fun down() = db.close()

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()

    private suspend fun folder() = dao.insert(Folder(name = "First day", state = Folder.KEPT, createdAt = 1))
    private suspend fun put(folder: Long, m: JsonObject, read: Boolean) = dao.insertMail(FolderMail(folderId = folder, account = "1", box = "all", uid = m["id"]!!.jsonPrimitive.long, messageId = m.s("messageId"),
        sender = m.s("from"), senderName = m.s("name"), subject = m.s("subject"), refs = m.s("references"), at = ms(m.s("date")), text = m.s("text"), auto = m["auto"]!!.jsonPrimitive.boolean, own = m["mine"]?.jsonPrimitive?.boolean == true, byPerson = true, place = FolderMail.IN, readAt = if (read) ms(m.s("date")) else 0))

    /** The model answers a mail with the entries that the shared case gives for it. */
    private var calls = 0
    private fun work(vararg mails: JsonObject) = FolderWork(dao, { emptyList() }, {
        FolderModel(4_000) { _, user ->
            calls++
            val asked = mails.filter { it.s("text").lines().first { l -> l.isNotEmpty() && l !in setOf("Hello,", "Hallo,") } in user }
            buildJsonObject { put("entries", JsonArray(asked.flatMapIndexed { i, m -> m["entries"]!!.jsonArray.map { JsonObject(it.jsonObject + ("mail" to JsonPrimitive("${i + 1}"))) } })) }.toString()
        }
    }, clock = { ms("2026-12-21T09:00:00+01:00") }, zone = zone)

    private suspend fun page(folder: Long) = FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone, today)

    @Test fun anAutomaticReplyThatIsReadLeavesTheTurnWithThePerson() = runBlocking {
        val visit = doc["visit"]!!.jsonObject; val reply = doc["replies"]!!.jsonArray.first().jsonObject
        val id = folder(); put(id, visit, read = false); put(id, reply, read = false)
        work(visit, reply).read(id)
        val s = page(id)
        assertEquals(reply["open"]!!.jsonArray.map { it.jsonPrimitive.content }, s.stepCards.map { it.words })
        assertEquals(reply.s("own"), s.own())
    }

    @Test fun aStoredFolderWithAStepOfAnAutomaticReplyIsPutRightWhenALaterMailIsRead() = runBlocking {
        val old = doc["old"]!!.jsonObject; val later = old["later"]!!.jsonObject; val id = folder()
        val mails = listOf(put(id, doc["visit"]!!.jsonObject, read = true), put(id, doc["replies"]!!.jsonArray.first().jsonObject, read = true))
        val rows = old["entries"]!!.jsonArray.map { it.jsonObject }
        // The step of the automatic reply is stored first, since the visit holds its number.
        val reply = rows[1].let { x -> dao.insertEntries(listOf(entry(id, x, mails[1], null))).single() }
        val visit = dao.insertEntries(listOf(entry(id, rows[0], mails[0], reply))).single()
        put(id, later, read = false)

        work(later).read(id)

        val kept = dao.entriesOnce(id)
        assertNull("the visit is no longer replaced by the automatic reply", kept.single { it.id == visit }.replacedBy)
        assertTrue("the old step stays stored", kept.any { it.id == reply })
        val s = page(id)
        assertEquals("the person's first, the old one of the others below", listOf(visit, reply), s.stepCards.map { it.id })
        assertEquals(old.s("next"), s.next?.words); assertTrue(s.next?.yours == true)
        assertEquals(old.s("own"), s.own())
    }

    @Test fun aStoredFolderWithNoNewMailIsPutRightOnceWhenItIsRead() = runBlocking {
        val old = doc["old"]!!.jsonObject; val id = folder()
        val mails = listOf(put(id, doc["visit"]!!.jsonObject, read = true), put(id, doc["replies"]!!.jsonArray.first().jsonObject, read = true))
        val rows = old["entries"]!!.jsonArray.map { it.jsonObject }
        val reply = dao.insertEntries(listOf(entry(id, rows[1], mails[1], null))).single()
        val visit = dao.insertEntries(listOf(entry(id, rows[0], mails[0], reply))).single()
        dao.setSaid(id, "The others are next.")
        val w = work()

        w.read(id)

        assertNull("the visit is open again in the store", dao.entriesOnce(id).single { it.id == visit }.replacedBy)
        assertNotEquals("the old sentence is taken back", "The others are next.", dao.one(id)!!.said)
        assertEquals(listOf(visit, reply), page(id).stepCards.map { it.id }); assertTrue(page(id).next?.yours == true)
        // Nothing differs any more: no new sentence, no question to the model.
        val stored = dao.entriesOnce(id); val said = dao.one(id)!!.said; val before = calls
        w.read(id)
        assertEquals(before, calls); assertEquals(stored, dao.entriesOnce(id)); assertEquals(said, dao.one(id)!!.said)
    }

    @Test fun aLinkToAHiddenStepGoesWithoutANewSentence() = runBlocking {
        val old = doc["old"]!!.jsonObject; val id = folder()
        val mails = listOf(put(id, doc["visit"]!!.jsonObject, read = true), put(id, doc["replies"]!!.jsonArray.first().jsonObject, read = true))
        val rows = old["entries"]!!.jsonArray.map { it.jsonObject }
        val reply = dao.insertEntries(listOf(entry(id, rows[1], mails[1], null))).single()
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.AWAY, words = "HR is away", quote = "I am out of office until 4 January.", sourceId = mails[1], at = ms(rows[1].s("at")))))
        val visit = dao.insertEntries(listOf(entry(id, rows[0], mails[0], reply))).single()
        dao.setSaid(id, "Your first day is on 11 January.")
        assertEquals("the page has its step before that", listOf(visit), page(id).stepCards.map { it.id })
        work().read(id)
        assertNull(dao.entriesOnce(id).single { it.id == visit }.replacedBy)
        assertEquals("nothing that the person sees changed", "Your first day is on 11 January.", dao.one(id)!!.said); assertEquals(0, calls)
    }

    @Test fun aTicketWithoutADayIsRemindedOfAndAnAbsenceIsNot() = runBlocking {
        val c = doc["support"]!!.jsonObject; val asked = c["asked"]!!.jsonObject
        for (r in c["replies"]!!.jsonArray.map { it.jsonObject }) {
            val about = r.s("about"); val id = folder(); put(id, asked, read = false); val answer = put(id, r, read = false)
            work(asked, r).read(id)
            val s = page(id)
            assertEquals(about, r["open"]!!.jsonArray.map { it.jsonPrimitive.content }, s.stepCards.map { it.words })
            val remind = FolderRemind(s, FolderTold(), 0, OffsetDateTime.parse(c.s("now")).atZoneSameInstant(zone))
            assertEquals(about, r["silence"]!!.jsonPrimitive.boolean, remind.open(Nudge.Kind.Silence) != null)
            assertEquals(about, if (r["asks"]!!.jsonPrimitive.boolean) answer else null, FolderFollow.answered(dao.mailsOnce(id), dao.entriesOnce(id))?.id)
        }
    }

    @Test fun anInvoiceThatAProgramSentStaysABillToPay() = runBlocking {
        val m = doc["invoice"]!!.jsonObject; val w = work(m); val id = w.bills(boxes = setOf("1"))
        put(id, m, read = false)
        w.read(id)
        val case = BillCases.of(page(id), zone, today).single()
        assertTrue("nobody paid it: ${case.state}", case.open)
    }

    private fun entry(folder: Long, x: JsonObject, mail: Long, replacedBy: Long?) = FolderEntry(folderId = folder, kind = x.s("kind"), label = x.s("label"), words = x.s("words"), who = x.s("who"),
        due = x.s("due"), quote = x.s("quote"), sourceId = mail, at = ms(x.s("at")), replacedBy = replacedBy)
}
