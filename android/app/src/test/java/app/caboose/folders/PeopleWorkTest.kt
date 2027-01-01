package app.caboose.folders

import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Parsed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the person writes into Your people, and that nothing else of the app writes into it or asks a server about it. */
class PeopleWorkTest {
    private val zone = ZoneId.of("UTC"); private val today = LocalDate.parse("2026-12-26")
    private var now = Instant.parse("2026-12-26T10:00:00Z").toEpochMilli()
    private val dao = FakeFolders()
    private val work = FolderWork(dao, { error("no mailbox is asked") }, { error("no model is asked") }, clock = { now }, zone = zone)
    private val people = PeopleWork(work)
    private fun e(kind: String, value: String = "", words: String = "", label: String = "", about: Long = 0) = FolderEntry(kind = kind, value = value, words = words, label = label, about = about, quote = "")
    private suspend fun book(id: Long) = People.Book(dao.entriesOnce(id), today, zone)
    /** Sam, born on 10 January, with his son Tobi, 2. */
    private suspend fun sam(id: Long): People.Person {
        val p = people.save(id, add = listOf(e("person", "Sam Okafor", "a friend"), e("date", "--01-10", label = "birthday", about = PeopleWork.FIRST)))!!.added.first()
        people.save(id, add = listOf(e("person", "Tobi", "son", about = p), e("date", "age:2", label = "birthday", about = PeopleWork.FIRST)))
        people.save(id, add = listOf(e("next", words = "Ask about the move", about = p)))
        return book(id).person(p)!!
    }

    @Test fun `Your people is one kept folder with the built-in recipe, also when it is closed`() = runBlocking {
        val id = people.folder(); val f = dao.one(id)!!
        assertEquals("Your people" to Folder.PEOPLE, f.shown to f.kind); assertNotNull(Recipes.of(f.recipe)); assertEquals(id, people.folder())
        dao.setState(id, Folder.CLOSED); assertEquals(id, people.folder())
        assertNull("a closed folder takes nothing in", people.save(id, add = listOf(e("person", "Sam"))))
        dao.setState(id, Folder.REMOVED); assertNotEquals(id, people.folder())
    }

    @Test fun `a birthday goes with the person it was typed for`() = runBlocking {
        val id = people.folder(); val p = sam(id)
        assertEquals("--01-10", p.birthday?.value); assertEquals("Tobi" to "age:2", p.close.single().let { it.name to it.birthday?.value })
    }

    @Test fun `a person goes with all that is about them, and Undo brings all of it back`() = runBlocking {
        val id = people.folder(); val p = sam(id); val before = dao.entriesOnce(id).sortedBy { it.id }
        val was = people.save(id, drop = p.all.map { it.id }.toSet())!!
        assertTrue("nothing stays on the phone", dao.entriesOnce(id).isEmpty())
        people.undo(id, was); assertEquals(before, dao.entriesOnce(id).sortedBy { it.id })
    }

    @Test fun `a change and its Undo`() = runBlocking {
        val id = people.folder(); val p = sam(id); val before = dao.entriesOnce(id).toSet()
        val was = people.save(id, change = listOf(p.entry.copy(value = "Sam O.")), drop = setOf(p.birthday!!.id), add = listOf(e("like", words = "Tea", about = p.id)))!!
        assertEquals(Triple("Sam O.", null, "Tea"), book(id).person(p.id)!!.let { Triple(it.name, it.birthday, it.likes.single().words) })
        people.undo(id, was); assertEquals(before, dao.entriesOnce(id).toSet())
    }

    @Test fun `a tick keeps the line under Done, with Undo`() = runBlocking {
        val id = people.folder(); val p = sam(id); val step = p.next.single().id
        val was = people.tick(id, step, true)!!
        assertEquals("2026-12-26", book(id).person(p.id)!!.done.single().value); assertNull("it is ticked already", people.tick(id, step, true))
        people.undo(id, was); assertTrue(book(id).person(p.id)!!.done.isEmpty())
        people.tick(id, step, true); people.tick(id, step, false); assertEquals(1, book(id).person(p.id)!!.let { it.open(it.next) }.size)
    }

    @Test fun `no look for mails, no tidying, no joining and no moving`() = runBlocking {
        val id = people.folder(); sam(id); val other = dao.insert(Folder(name = "Boiler", state = Folder.KEPT, createdAt = 1))
        val line = dao.insertEntries(listOf(FolderEntry(folderId = other, kind = "event", words = "The boiler was repaired", quote = "q", at = 1))).single()
        assertFalse(work.due(id, now = true)); assertTrue(work.look(id).isEmpty())
        val before = dao.entriesOnce(id)
        assertNull(work.join(id, other)); assertNull(work.join(other, id)); assertNull(work.move(other, entries = listOf(line), to = id)); assertNull(work.move(id, entries = before.map { it.id }, to = other))
        assertEquals(before, dao.entriesOnce(id))
        work.say(id)
        val s = FolderState(emptyList(), dao.entriesOnce(id), zone, today); assertTrue(s.timeline.isEmpty()); assertTrue(s.openSteps.isEmpty())
    }

    @Test fun `no mail, no paper and no reading gets in`() = runBlocking {
        val id = people.folder(); sam(id); val before = dao.entriesOnce(id)
        val mail = Full(Header(7, "shop@orders.example", "Shop", "Your order", now, "<a@orders.example>"), "me@home.example", Parsed(emptyMap(), "On its way", emptyList(), emptyList()))
        assertEquals(People.ONLY, runCatching { work.addMail(id, "home", mail) }.exceptionOrNull()?.message); assertEquals(People.ONLY, runCatching { work.put(id, "home", mail) }.exceptionOrNull()?.message)
        work.add(id, listOf(e("person", "Shop"))); work.read(id); assertTrue(work.takeOut(id, before[0].id).isEmpty())
        assertNull(FolderTool.chatMoveOut(work, dao.one(id)!!, entryId = before[0].id).receipt); assertNull(FolderTool.chatMoveNew(work, dao.one(id)!!, entryId = before[0].id).receipt)
        assertEquals(before to emptyList<FolderMail>(), dao.entriesOnce(id) to dao.mailsOnce(id))
    }

    @Test fun `Undo of a person leaves nothing about them behind`() = runBlocking {
        val id = people.folder(); sam(id); val before = dao.entriesOnce(id).toSet()
        val was = people.save(id, add = listOf(e("person", "Ada")))!!; val ada = was.added.first()
        val son = people.save(id, add = listOf(e("person", "Tobi", about = ada)))!!.added.first(); people.save(id, add = listOf(e("date", "age:5", label = "birthday", about = son), e("like", words = "Tea", about = ada)))
        people.undo(id, was); assertEquals(before, dao.entriesOnce(id).toSet())
    }

    @Test fun `whom a question or a search names comes first`() = runBlocking {
        val id = people.folder(); repeat(60) { people.save(id, add = listOf(e("person", "Person number $it"))) }
        // Without his birthday, which brings Sam to the front by itself in the days before it.
        people.save(id, drop = setOf(sam(id).birthday!!.id)); val w = work.whole(id)!!
        assertFalse(FolderAsk.card(w, 1_200).contains("Sam Okafor"))
        for (s in listOf(FolderAsk.card(w, 1_200, asked = "What was it with Sam?"), FolderAsk.page(w, 1_200, "Tobi"), FolderAsk.page(w, 1_200, "about the move"))) assertTrue(s, s.contains("\nSam Okafor: a friend\n- Close to them: Tobi"))
        val own = FolderAsk.card(w, 1_200, dao.entriesOnce(id).first { it.value == "Person number 9" }.id, "And Sam?"); assertTrue(own, own.indexOf("number 9\n") in 0..<own.indexOf("Sam Okafor"))
    }

    @Test fun `a chat reads the page it was begun on first, and no more than fits`() = runBlocking {
        // The card counts the age of Tobi to the day of the phone.
        now = System.currentTimeMillis()
        val id = people.folder(); people.save(id, add = listOf(e("person", "Ada Lindner"))); val p = sam(id); val w = work.whole(id)!!
        val card = FolderTool.card(w.folder, person = p.id)
        assertTrue(FolderTool.of(card, w.folder)); assertEquals(p.id to id, FolderTool.person(card) to FolderTool.folder(card)); assertTrue(FolderTool.noted(card).isEmpty()); assertEquals(0L, FolderTool.person(FolderTool.card(w.folder, listOf(4))))
        val said = FolderAsk.card(w, 1_200, p.id)
        assertTrue(said, said.contains("The user asks from the page of Sam Okafor.\nSam Okafor: a friend\n- Close to them: Tobi, son, 2")); assertTrue(said.indexOf("Ada") > said.indexOf("Sam"))
        repeat(60) { people.save(id, add = listOf(e("person", "Person number $it"))) }
        FolderAsk.card(work.whole(id)!!, 1_200, p.id).let { assertTrue("${it.length}", it.length <= 1_200); assertTrue(it.contains("Tobi")); assertTrue(it.contains("more than this")) }
    }

    @Test fun `an allergy has its own section and survives backup and undo`() = runBlocking {
        val id = people.folder(); val p = sam(id)
        val was = people.save(id, add = listOf(e(People.ALLERGY, words = "Peanuts", about = p.id), e(People.LIKE, words = "Tea", about = p.id)))!!
        val saved = book(id).person(p.id)!!
        assertEquals(listOf("Peanuts"), saved.allergies.map { it.words })
        assertEquals(listOf("Tea"), saved.likes.map { it.words })
        assertEquals(listOf("Allergies", "Likes"), book(id).page(saved).parts.map { it.head }.filter { it in setOf("Allergies", "Likes") })
        assertTrue("- Allergies: Peanuts" in book(id).told())
        val raw = kotlinx.serialization.json.Json.encodeToString(FolderCopy.serializer(), dao.copy())
        val restored = kotlinx.serialization.json.Json.decodeFromString(FolderCopy.serializer(), raw)
        val restoredBook = People.Book(restored.entries.filter { it.folderId == id }, today, zone)
        assertEquals(listOf("Peanuts"), restoredBook.person(p.id)!!.allergies.map { it.words })
        people.undo(id, was)
        assertTrue(book(id).person(p.id)!!.allergies.isEmpty())
        assertTrue(book(id).person(p.id)!!.likes.isEmpty())
    }
}
