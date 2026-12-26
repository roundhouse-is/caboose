package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared cases of `folder-add.json`, which the iPhone reads too. */
class FolderAddTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-add.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private val cases = doc["cases"]!!.jsonArray.map { it.jsonObject }.filter { it.text("only").ifEmpty { "android" } == "android" }
    private fun rows(c: JsonObject) = FolderAdd.rows(c.text("kind"), c.text("page").ifEmpty { null }, c.text("state").ifEmpty { Folder.KEPT },
        c["locked"]?.jsonPrimitive?.boolean == true, c["mail"]?.jsonPrimitive?.boolean == true, c["pack"]?.jsonPrimitive?.boolean == true)

    @Test fun eachKindOfFolderOffersItsRows() = cases.forEach { c ->
        val l = rows(c).flatMapIndexed { i, g -> (if (i > 0) listOf("|") else emptyList()) + g.map { it.name.lowercase() } }
        assertEquals(c.text("name"), c["rows"]!!.jsonArray.map { it.jsonPrimitive.content }, l)
    }

    @Test fun noWayToAddIsLost() = cases.forEach { c ->
        val l = rows(c).flatten().map { it.name.lowercase() }
        c["was"]!!.jsonObject.forEach { (way, row) -> assertTrue("${c.text("name")}: $way", row.jsonPrimitive.content in l) }
    }

    @Test fun theWordsAreThoseOfTheOtherPhone() {
        val words = doc["words"]!!.jsonObject.mapValues { (_, w) -> w.jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(words, FolderAdd.entries.associate { it.name.lowercase() to listOf(it.label, it.note) })
    }
}
