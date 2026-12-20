package app.caboose.folders

import app.caboose.ui.ManyWords
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** A folder that holds a bill, as the cases under `folders` in bills.json say. The iPhone reads the same cases. */
class FolderBillTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun entry(o: JsonObject, paper: Long, i: Int) = FolderEntry(id = 100L + i, folderId = 1, kind = o.str("kind")!!, label = o.str("label")!!, who = o.str("who")!!, words = o.str("words")!!,
        value = o.str("value")!!, due = o.str("due")!!, quote = o.str("quote")!!, source = FolderEntry.MAIL, sourceId = paper, at = 1_000)
    private fun shown(e: FolderEntry) = listOf(e.kind, e.label, e.who, e.words, e.value, e.due, e.quote)

    @Test fun `a folder that holds a bill is drawn for a bill`() {
        val wrong = all.getValue("folders").jsonArray.mapNotNull { c ->
            val o = c.jsonObject; val id = o.str("id"); val today = LocalDate.parse(o.str("today")); val x = o.getValue("expect").jsonObject
            val f = o.getValue("folder").jsonObject.let { Folder(id = 1, name = it.str("name")!!, given = it.str("given")!!, said = it.str("said") ?: "", state = Folder.KEPT, createdAt = 0, boxes = if (o.getValue("boxes").jsonPrimitive.boolean) "a" else "") }
            val papers = o.getValue("papers").jsonArray.mapIndexed { i, p -> p.jsonObject.let { q ->
                FolderMail(id = i + 1L, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = "Scan", at = 1_000, text = q.getValue("lines").jsonArray.joinToString("\n") { it.jsonPrimitive.content },
                    place = FolderMail.IN, paper = if (q.getValue("added").jsonPrimitive.boolean) FolderMail.CAMERA else FolderMail.ATTACHED, readAt = 2_000)
            } }
            val mails = (1..o.getValue("mails").jsonPrimitive.int).map { FolderMail(id = 50L + it, folderId = 1, account = "a", box = "INBOX", uid = it.toLong(), sender = "office@example.org", subject = "Repair", at = 500, text = "Hello", place = FolderMail.IN, readAt = 600) }
            val model = o.getValue("model").jsonArray.mapIndexed { i, e -> entry(e.jsonObject, 1, i) }
            val kept = FolderBill.merge(papers[0], model, FolderBill.read(papers[0].text, today)).mapIndexed { i, e -> e.copy(id = 200L + i) }
            val state = FolderState(papers + mails, kept)
            val got = mapOf(
                "entries" to kept.map(::shown), "name" to FolderBill.name(f, papers + mails, kept), "line" to FolderBill.line(f, state, today), "page" to FolderBill.page(f, state, today),
                "mailLine" to FolderBill.readsMail(f, papers + mails), "key" to ManyWords.key(state.numbers).map { it.value },
            )
            val want = mapOf(
                "entries" to x.getValue("entries").jsonArray.mapIndexed { i, e -> shown(entry(e.jsonObject, 1, i)) }, "name" to x.str("name"), "line" to x.str("line"), "page" to x.str("page"),
                "mailLine" to x.getValue("mailLine").jsonPrimitive.boolean, "key" to x.getValue("key").jsonArray.map { it.jsonPrimitive.content },
            )
            want.keys.filter { got[it] != want[it] }.ifEmpty { null }?.let { k -> "$id: " + k.joinToString("; ") { "$it was ${got[it]}, not ${want[it]}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
