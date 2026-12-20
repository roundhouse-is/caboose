package app.caboose.folders

import app.caboose.mail.Fault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** The state and cause lines in mail-reading.json, shared with the iPhone app. */
class ReadLineTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-reading.json")!!.readText()).jsonObject

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L
    private fun JsonObject.o(k: String) = this[k]!!.jsonObject

    @Test fun causesFollowTheSharedCases() {
        for (c in doc.getValue("causes").jsonArray.map { it.jsonObject }) {
            val f = c.s("fault")
            val cause = when (f) {
                "timeout" -> ReadLine.causeOf(null, timedOut = true)
                "server" -> ReadLine.causeOf(null, server = true)
                else -> ReadLine.causeOf(Fault.entries.first { it.name.equals(f, true) }, noNetwork = c.b("noNetwork"))
            }
            assertEquals(f, c.s("expect"), cause.wire)
        }
    }

    @Test fun linesFollowTheSharedCases() {
        for (c in doc.getValue("lines").jsonArray.map { it.jsonObject }) {
            val state = ReadState.from(c.s("state"))
            val cause = c.s("cause").takeIf { it.isNotEmpty() }?.let { ReadCause.fromWire(it) }
            val got = ReadLine.of(state, cause = cause, name = c.s("name").ifEmpty { "Gmail" }, time = c.s("time"),
                count = c.i("count"), of = c.i("of"), others = c.s("others"), more = c.i("more"))
            val want = c.o("expect")
            assertEquals(c.s("state"), want.s("line"), got.line)
            assertEquals(c.s("state"), want.s("second"), got.second)
            assertEquals(c.s("state"), want.s("button"), got.button)
            assertEquals(c.s("state"), want.s("lamp"), got.lamp)
        }
    }

    @Test fun folderMailFollowsTheSharedCases() {
        for (c in doc.getValue("folderMail").jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val want = c.o("expect")
            val bar = ReadLine.folderBar(
                hasMail = c.b("hasMail"),
                mailLoaded = c.b("mailLoaded"),
                readsMail = c.b("readsMail"),
                hasBoxIds = c.b("hasBoxIds"),
                checkedAt = c.l("checkedAt"),
                isClosed = c.b("isClosed"),
                isShopping = c.b("isShopping"),
                isHealth = c.b("isHealth"),
                isTrip = c.b("isTrip"),
                hasBill = c.b("hasBill"),
                hasThreads = c.b("hasThreads"),
                hasWaiting = c.b("hasWaiting"),
            )
            val showFault = ReadLine.showFault(
                mailLoaded = c.b("mailLoaded"),
                hasMail = c.b("hasMail"),
                busyMail = c.b("busyMail"),
                busyFault = c.s("busyFault"),
            )
            val lookRuns = ReadLine.lookRuns(c.b("hasMail"))
            assertEquals("$name bar", want.s("bar"), bar.wire)
            assertEquals("$name showFault", want.b("showFault"), showFault)
            assertEquals("$name lookRuns", want.b("lookRuns"), lookRuns)
        }
    }

    @Test fun folderStandsFollowTheSharedCases() {
        for (c in doc.getValue("folderStands").jsonArray.map { it.jsonObject }) {
            val name = c.s("name")
            val want = c.o("expect")
            val now = Instant.parse(c.s("now"))
            val paperCount = c.i("papers")
            val mails = (1..paperCount).map { i ->
                FolderMail(id = i.toLong(), folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Ticket $i.pdf", at = now.toEpochMilli(), text = "Ticket", place = FolderMail.IN, byPerson = true, paper = FolderMail.SHARED, readAt = now.toEpochMilli(), filesAt = now.toEpochMilli())
            }
            val entries = c.getValue("entries").jsonArray.mapIndexed { i, raw ->
                val e = raw.jsonObject
                val kind = e.s("kind")
                val plan = if (kind == Leg.KIND) Leg(
                    type = e.s("type"),
                    number = e.s("number"),
                    from = Spot(e.s("from"), zone = e.s("zone")),
                    to = Spot(e.s("to"), zone = e.s("zone")),
                    end = e.s("end"),
                ).text else ""
                FolderEntry(
                    id = i + 1L,
                    folderId = 1,
                    kind = kind,
                    label = e.s("label"),
                    words = e.s("words"),
                    value = e.s("value"),
                    quote = e.s("words"),
                    source = FolderEntry.MAIL,
                    sourceId = 1L,
                    at = now.toEpochMilli(),
                    plan = plan,
                )
            }
            val state = FolderState(mails, entries, ZoneOffset.UTC)
            val hasMail = c.b("hasMail")
            assertEquals("$name own", want.s("own"), state.own(now, hasMail = hasMail))
            assertEquals("$name facts", want.s("facts"), app.caboose.ui.ManyWords.facts(emptyList(), paperCount, now.toEpochMilli(), hasMail = hasMail))
        }
    }
}
