package app.caboose.folders

import app.caboose.agent.ContextEngine
import app.caboose.agent.Research
import app.caboose.agent.RunDraft
import app.caboose.agent.Tier
import app.caboose.data.PersonLanguage
import app.caboose.letters.LetterCheck
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The cases of person-language.json, which the iPhone app runs too: one language for the person, whatever language a mail is in. */
class PersonLanguageTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/person-language.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun list(k: String) = doc["prompts"]!!.jsonObject[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private val zone = ZoneId.of("Europe/Berlin")

    /** Every system prompt that makes text for the person, by the id that both apps use. */
    private val built: Map<String, (String) -> String> = mapOf(
        "folder.entries" to FolderRead::entries, "folder.heard" to FolderRead::heard, "folder.name" to FolderRead::nameAsk,
        "folder.matter" to FolderRead::matterAsk, "folder.say" to FolderRead::say, "letter.check" to LetterCheck::ask,
        "timetable.plan" to { l -> RunDraft.system("web_search, weather", LocalDate.of(2027, 1, 4), l) }, "timetable.describe" to { l -> RunDraft.describe("weather", l) },
        "chat.full" to { l -> ContextEngine.head(Tier.Full, language = l) }, "chat.minimal" to { l -> ContextEngine.head(Tier.Minimal, language = l) },
        "chat.temporary" to { l -> ContextEngine.head(Tier.Full, temporary = true, language = l) }, "research.write" to Research::write,
    )

    @Test fun theNameComesFromTheSettingElseThePhone() {
        doc["names"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
            assertEquals(c.toString(), c.s("name"), PersonLanguage.name(c.s("setting"), Locale.forLanguageTag(c.s("phone"))))
        }
    }

    @Test fun thePhoneLanguagesComeFirstThenTheOthersByName() {
        assertEquals(listOf("ml", "en", "fr", "de"), PersonLanguage.choices(listOf(Locale.forLanguageTag("ml-IN"), Locale.forLanguageTag("en-GB")), listOf("de-DE", "en-US", "fr", "de-AT", "ml-IN", "xx")))
    }

    @Test fun theLinesAreThoseOfBothApps() {
        assertEquals(doc.s("line").replace("{name}", "Malayalam"), PersonLanguage.line("Malayalam"))
        assertEquals(doc.s("chat").replace("{name}", "Malayalam"), PersonLanguage.chat("Malayalam"))
    }

    @Test fun everyPromptHoldsTheLineOnceAndKeepsItsBytes() {
        val lines = list("line").map { it to PersonLanguage::line } + (list("chat") + list("answer")).map { it to PersonLanguage::chat }
        assertEquals("every id of the cases is built here", lines.map { it.first }.toSet(), built.keys)
        for ((id, line) in lines) for (l in listOf("English", "German", "Malayalam")) {
            val p = built.getValue(id)(l)
            assertEquals("$id holds the line for $l once", 1, p.windowed(line(l).length).count { it == line(l) })
            assertEquals("$id is the same bytes when built again", p, built.getValue(id)(l))
            doc["never"]!!.jsonArray.forEach { assertFalse("$id asks for another language", it.jsonPrimitive.content in p) }
            assertEquals("$id differs only in the name of the language", built.getValue(id)("English").replace("English", l), p)
        }
        // A chat holds it on a line of its own, before the date that the frozen prompt adds.
        list("chat").forEach { id -> assertTrue(id, built.getValue(id)("English").endsWith("\n" + PersonLanguage.chat("English"))) }
    }

    @Test fun mailInAnotherLanguageIsReadForThePersonInTheirs() = runBlocking {
        doc["runs"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
            val person = c.s("person"); val mail = c["mail"]!!.jsonObject; val asked = ArrayList<Pair<String, String>>()
            val dao = FakeFolders()
            val work = FolderWork(dao, { emptyList() }, {
                FolderModel(8_000) { system, user -> asked += system to user; if (system.startsWith("You read mails")) c["reply"].toString() else "" }
            }, { 1_000 }, zone, person)
            val id = dao.insert(Folder(name = mail.s("subject"), state = Folder.KEPT, createdAt = 1_000, checkedAt = 1_000))
            dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<1@mail.example>", sender = mail.s("from"), senderName = mail.s("name"),
                subject = mail.s("subject"), at = 1_000, text = mail.s("text"), fits = "yes", place = FolderMail.IN))
            work.read(id)

            val (system, user) = asked.first { it.first.startsWith("You read mails") }
            val name = c.s("name")
            assertTrue("$name: the request asks for ${person}", system.endsWith(PersonLanguage.line(person)))
            assertTrue("$name: the mail goes in with its own words", mail.s("text") in user)
            listOf("English", "German", "French", "Malayalam").filter { it != person }.forEach { assertFalse("$name: the request names $it", PersonLanguage.line(it) in system) }
            assertTrue("$name: the sentences on top are asked for in $person", asked.filter { it.first.startsWith("You tell") }.all { it.first.endsWith(PersonLanguage.line(person)) })
            assertEquals(name, listOf(c.s("words")), dao.entriesOnce(id).filter { it.kind == "step" && it.quote.isNotEmpty() }.map { it.words })
        }
    }

    @Test fun anotherLanguageHasTheSentencesOnTopWrittenAgain() = runBlocking {
        val dao = FakeFolders()
        val work = FolderWork(dao, { emptyList() }, { error("no model is asked") }, { 1_000 }, zone, "English")
        val kept = dao.insert(Folder(name = "Reparatur", state = Folder.KEPT, createdAt = 1, checkedAt = 1, said = "Die Reparatur ist fertig."))
        val offered = dao.insert(Folder(name = "Antrag", createdAt = 1, said = ""))
        // The app's own sentence is in no language: it is not asked of a model again.
        val own = dao.insert(Folder(name = "Abrechnungsstelle Nord GmbH", state = Folder.KEPT, createdAt = 1, checkedAt = 1, said = Folder.NONE))
        work.unsay()
        assertEquals(Folder.NONE, dao.one(own)!!.said)
        assertEquals("", dao.one(kept)!!.said)
        assertEquals("Reparatur", dao.one(kept)!!.name)
        assertEquals("", dao.one(offered)!!.said)
    }
}
