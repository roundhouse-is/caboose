package app.caboose.ui

import app.caboose.folders.FolderMail
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Previews of a mail in a list, from the shared cases in `mail-view.json`. */
class ManyWordsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject
    private val cases = doc.getValue("previews").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this.getValue(k).jsonPrimitive.content

    @Test fun cutsAtAWord() {
        for (c in cases) assertEquals(c.s("name"), c.s("preview"), ManyWords.preview(c.s("text")))
        val long = cases.map { ManyWords.preview(it.s("text")) }
        assertTrue(long.all { it.length <= 121 })
        assertTrue("one case is cut", long.any { it.endsWith("…") })
    }

    @Test fun skipsLongWords() {
        val p = ManyWords.preview("See https://rentacar.example/booking/manage?id=4400112233 for it")
        assertEquals("See for it", p)
    }

    @Test fun openingDoesNotRepeatTheSender() {
        fun mail(name: String, text: String) = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "stays@example", senderName = name, subject = "Stay", at = 1, text = text)
        assertEquals("Selvhaven. Check-in 2 May.", ManyWords.opening(mail("Hotel Brygga", "Hotel Brygga, Selvhaven. Check-in 2 May."), emptyList()))
        assertEquals("Check-in 2 May.", ManyWords.opening(mail("Tindvik Fjordhotell", "Tindvik Fjordhotell, Tindvik. Check-in 2 May."), emptyList()))
        assertEquals("Your stay at Hotel Brygga is confirmed.", ManyWords.opening(mail("Hotel Brygga", "Your stay at Hotel Brygga is confirmed."), emptyList()))
    }
}
