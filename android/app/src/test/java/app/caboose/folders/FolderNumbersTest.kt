package app.caboose.folders

import app.caboose.docs.PdfRows
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

/** The cases of folder-numbers.json: how a two-column paper is read, how a sentence is found in it, and which numbers a folder keeps. The iPhone reads the same cases. */
class FolderNumbersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-numbers.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun `a page is read in the order of its columns`() = doc.getValue("columns").jsonArray.map { it.jsonObject }.forEach { c ->
        val runs = c.getValue("runs").jsonArray.map { it.jsonObject }.map { r ->
            val b = r.getValue("box").jsonArray.map { it.jsonPrimitive.float }
            PdfRows.Run(r.s("text"), listOf(PdfRows.Box(b[0], b[1], b[2], b[3])))
        }
        assertEquals(c.s("about"), c.s("text"), PdfRows.text(runs))
    }

    @Test fun `a sentence is found whatever the reading did to its lines`() = doc.getValue("quotes").jsonArray.map { it.jsonObject }.forEach { c ->
        assertEquals(c.s("about"), c.getValue("found").jsonPrimitive.boolean, FolderCheck.find(c.s("text"), c.s("quote")) != null)
        assertEquals(c.s("about"), c.getValue("scattered").jsonPrimitive.boolean, FolderCheck.scattered(c.s("text"), c.s("quote")))
    }

    @Test fun `a folder keeps only the numbers of the person's own matter`() = runBlocking {
        val r = doc.getValue("reading").jsonObject
        val pieces = r.getValue("mails").jsonArray.map { it.jsonObject }.mapIndexed { i, m ->
            val paper = m.getValue("paper").jsonPrimitive.boolean
            FolderMail(id = i + 1L, folderId = 1, account = "", box = "", uid = 0, sender = "bookings@larkspur.example", subject = m.s("subject"), at = 1_800_000_000_000L, text = m.s("text"),
                place = FolderMail.IN, paper = if (paper) FolderMail.ATTACHED else "", part = if (paper) 1 else 0).let { FolderRead.Piece(it, it.text) }
        }
        val parsed = FolderRead.parsed(r.getValue("answer").toString(), pieces, ZoneOffset.UTC)!!.filter { it.kind == "number" }
        assertEquals(r.getValue("parsed").jsonArray.map { it.jsonPrimitive.content }, parsed.map { it.value })
        val generic = r.getValue("generic").jsonObject; val personal = r.getValue("personal").jsonObject
        val kept = FolderRead.own(parsed, pieces, { m -> generic[m.subject]?.jsonPrimitive?.boolean }, { e -> personal[e.value]?.jsonPrimitive?.boolean ?: true })
        assertEquals(r.getValue("kept").jsonArray.map { it.jsonObject.let { k -> k.s("value") to k.s("label") } }, kept.map { it.value to it.label })
        // The question names the matter and the number, and the sentence that the number stands in.
        val asked = FolderRead.personal(r.s("matter"), parsed.first())
        assertEquals(listOf("matter", "label", "number", "words", "sentence"), asked.keys.toList())
    }
}
