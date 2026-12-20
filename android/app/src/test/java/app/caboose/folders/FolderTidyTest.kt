package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Tidy up proposals follow the shared cases in folder-tidy.json, the same ones the iPhone reads. */
class FolderTidyTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-tidy.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.arr(k: String) = this[k]?.jsonArray?.map { it.jsonObject }.orEmpty()
    private fun JsonObject.optBool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    @Test fun followsTheSharedCases() = runBlocking {
        for (c in doc["tidy"]!!.jsonArray.map { it.jsonObject }) {
            val about = c.s("id")
            val folders = ArrayList<Folder>()
            val byKey = LinkedHashMap<String, Folder>()
            var fid = 1L
            fun addFolder(key: String, name: String): Folder {
                val f = Folder(id = fid++, name = name, state = Folder.KEPT, createdAt = 1000L + fid, checkedAt = 2000, said = Folder.NONE)
                folders += f; byKey[key] = f; return f
            }
            if (c["folders"] is JsonArray) for (f in c.arr("folders")) addFolder(f.s("id"), f.s("name"))
            else if (c["trip"] is JsonObject) addFolder("trip", c["trip"]!!.jsonObject.s("name"))
            val entries = HashMap<Long, MutableList<FolderEntry>>()
            val mails = HashMap<Long, MutableList<FolderMail>>()
            entries[c["trip"]?.let { byKey["trip"]?.id } ?: -1] = ArrayList()
            var eid = 200L
            if (c["trip"] is JsonObject) {
                val t = c["trip"]!!.jsonObject; val days = t["days"]!!.jsonArray.map { it.jsonPrimitive.content }
                val place = t["places"]!!.jsonArray.first().jsonPrimitive.content
                val f = byKey.getValue("trip")
                val out = FolderEntry(id = eid++, folderId = f.id, kind = Leg.KIND, words = "Train to $place", value = "${days.first()}T09:00", quote = "Train to $place",
                    source = FolderEntry.ADDED, at = 1000L, plan = Leg(type = Leg.TRAIN, number = "T1", from = Spot("Paris", "PAR"), to = Spot(place, place), end = "${days.first()}T13:00").text)
                val back = FolderEntry(id = eid++, folderId = f.id, kind = Leg.KIND, words = "Train home", value = "${days.last()}T18:00", quote = "Train home",
                    source = FolderEntry.ADDED, at = 1000L, plan = Leg(type = Leg.TRAIN, number = "T2", from = Spot(place, place), to = Spot("Paris", "PAR"), end = "${days.last()}T22:00").text)
                entries.getOrPut(f.id) { ArrayList() } += listOf(out, back)
            }
            val rawMails = if (c["mails"] is JsonArray) c.arr("mails") else if (c["mail"] is JsonObject) listOf(c["mail"]!!.jsonObject) else emptyList()
            var mid = 100L
            val extToId = HashMap<String, Long>()
            val idToExt = HashMap<Long, String>()
            for (jm in rawMails) {
                val f = byKey[jm.s("folder").ifEmpty { "trip" }] ?: error("no folder for $about")
                val id = mid++; val ext = jm.s("id"); extToId[ext] = id; idToExt[id] = ext
                val at = OffsetDateTime.parse(jm.s("date")).toInstant().toEpochMilli()
                val placed = jm.s("placed").ifEmpty { c.s("placed").ifEmpty { "in" } }
                val m = FolderMail(id = id, folderId = f.id, account = "1", box = "all", uid = id, messageId = jm.s("messageId"), refs = jm.s("references"),
                    sender = jm.s("from"), senderName = jm.s("name"), subject = jm.s("subject"), at = at, text = jm.s("text"), number = jm.s("number"),
                    fits = "yes", place = if (placed == "in") FolderMail.IN else FolderMail.WAITS, readAt = at, byPerson = false)
                mails.getOrPut(f.id) { ArrayList() } += m
            }
            val belongs = HashMap<String, Boolean>()
            (c["belongs"] as? JsonObject)?.forEach { (k, v) -> belongs[k] = v.jsonPrimitive.boolean }
            val receiptAns = c.optBool("receipt")
            val sameMatterAns = c.optBool("sameMatter")
            val asks = TidyAsks(
                belongs = { f, m -> belongs["${f.folder.shown}|${idToExt[m.id]}"] },
                receipt = { _, _ -> receiptAns },
                sameMatter = { _, _ -> sameMatterAns },
                sameMatterGroups = { _, _, _ -> sameMatterAns },
            )
            val today = LocalDate.parse(c.s("today").ifEmpty { "2026-12-16" })
            val tfs = folders.map { TidyFolder(it, mails[it.id].orEmpty(), entries[it.id].orEmpty()) }
            val got = FolderTidy.propose(tfs, focus = null, today = today, nowMs = today.atStartOfDay(zone).toInstant().toEpochMilli(), zone = zone, asks = asks)
            val want = c.arr("expect")
            assertEquals("$about: $got", want.size, got.size)
            for (e in want) {
                val verb = when (e.s("verb")) { "move" -> TidyVerb.MOVE; "take_out" -> TidyVerb.TAKE_OUT; "put_together" -> TidyVerb.PUT_TOGETHER; "split" -> TidyVerb.SPLIT; "close" -> TidyVerb.CLOSE; else -> error("verb") }
                val hit = got.firstOrNull { p ->
                    p.verb == verb && (e.s("folder").isEmpty() || p.folderName == e.s("folder")) &&
                        (e.s("mail").isEmpty() || idToExt[p.mailId] == e.s("mail")) &&
                        (e.s("to").isEmpty() || p.toName == e.s("to")) &&
                        (e.s("other").isEmpty() || p.otherName == e.s("other"))
                }
                assertNotNull("$about: no row for $e in $got", hit)
                assertEquals("$about reason", e.s("reason"), hit!!.reason)
            }
        }
    }

    @Test fun receiptDateReasonUsesTenseYearAndSemicolon() {
        val past = FolderTidy.receiptDateReason(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 20))
        assertEquals("Dated 2 November; the trip was 12 to 16 December", past)
        val futureCrossYear = FolderTidy.receiptDateReason(LocalDate.of(2026, 11, 2), LocalDate.of(2027, 3, 12), LocalDate.of(2027, 3, 16), LocalDate.of(2026, 12, 20))
        assertEquals("Dated 2 November 2026; the trip is 12 to 16 March 2027", futureCrossYear)
    }

    @Test fun doneLineAndSummaryMatchSingularAndPlural() {
        assertEquals("1 change made.", FolderTidy.doneLine(1, 0))
        assertEquals("2 changes made.", FolderTidy.doneLine(2, 0))
        assertEquals("1 change made. 1 was left: its folder changed.", FolderTidy.doneLine(1, 1))
        assertEquals("1 moved, 1 taken out.", FolderTidy.doneSummary(listOf(TidyVerb.MOVE, TidyVerb.TAKE_OUT)))
        assertEquals("2 moved, 1 closed.", FolderTidy.doneSummary(listOf(TidyVerb.MOVE, TidyVerb.MOVE, TidyVerb.CLOSE)))
    }
}
