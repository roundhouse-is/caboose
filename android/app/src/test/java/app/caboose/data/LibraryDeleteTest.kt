package app.caboose.data

import app.caboose.agent.IMAGE_PLACEHOLDER
import app.caboose.agent.ImageChange
import app.caboose.agent.KeptCall
import app.caboose.agent.KeptRound
import app.caboose.agent.KeptTurn
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.Wishes
import app.caboose.agent.replayMessages
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.documents.DocCard
import app.caboose.ui.LibraryWords
import app.caboose.ui.Place
import app.caboose.ui.splitDocs
import org.junit.Assert.*
import org.junit.Test

class LibraryDeleteTest {
    private fun m(id: Long, text: String = "", kind: String = "text", role: String = "user", path: String? = null, tiles: String? = null) =
        Message(id = id, conversationId = "c", role = role, content = text, createdAt = id, kind = kind, mediaPath = path, tiles = tiles)
    private val lease = DocText(DocText.PAGE, listOf("The rent is 900."))
    private val plan = DocText(DocText.PAGE, listOf("Water the fern."))
    private val sent = "Is it fair?" + DocMessage.compose(listOf(Triple("Lease.pdf", "doc-a1.txt", lease), Triple("Plan.pdf", "doc-b2.txt", plan)), 32_000)

    @Test fun aPictureGoesAndItsMessageStays() {
        val was = m(1, "What is this?", "image", path = "/old/place/media/up_1.jpg")
        val now = ChatFiles.without(was, "/data/media/up_1.jpg")
        assertEquals(ChatFiles.DELETED, now.mediaPath); assertEquals("What is this?", now.content)
        assertEquals(emptyList<String>(), ChatFiles.of(now)); assertEquals(emptyList<MediaItem>(), mediaItems(listOf(now), emptyList()))
        assertEquals(was, ChatFiles.without(was, "/data/media/up_2.jpg"))
    }
    @Test fun theModelIsNotSentIt() {
        var asked = 0
        val out = replayMessages(listOf(ChatFiles.without(m(1, "", "image", path = "/m/up_1.jpg"), "/m/up_1.jpg")), true) { p -> if (p.startsWith("/")) asked++; null }
        assertEquals(0, asked); assertTrue(out.toString(), IMAGE_PLACEHOLDER in out.toString())
    }
    @Test fun oneOfSeveralTakesGoes() {
        val was = m(1, "A train", "image", "assistant", tiles = Tiles.encode(listOf(Tile(Tile.READY, "/m/a.png"), Tile(Tile.READY, "/m/b.png"))))
        val now = ChatFiles.without(was, "/m/a.png")
        assertEquals(listOf(Tile.DELETED, Tile.READY), Tiles.decode(now.tiles).map { it.state }); assertEquals(listOf("/m/b.png"), Tiles.paths(now.tiles))
        assertEquals("it is no fault", listOf(Tile.DELETED, Tile.READY), Tiles.settle(Tiles.decode(now.tiles)).map { it.state })
    }
    @Test fun aDeletedPictureCannotBeChanged() {
        assertNull(ImageChange.latest(listOf(m(1, "A train", "image", "assistant", path = ChatFiles.DELETED))))
    }
    @Test fun aDeletedPhotoIsNotInTheChatAnyMore() = assertEquals(emptyList<String>(), Wishes.seen(listOf(m(1, "", "image", path = ChatFiles.DELETED), m(2, "And now?"))))
    @Test fun theWordsOfAFileGoAndItsNameStays() {
        val now = ChatFiles.without(m(1, sent), "/m/doc-a1.txt").content
        assertFalse(now, "900" in now); assertTrue(now, "Water the fern" in now)
        assertEquals(listOf("doc-b2.txt"), DocMessage.refs(now).map { it.id })
        val (typed, files) = splitDocs(now)
        assertEquals("Is it fair?", typed); assertEquals(listOf("Lease.pdf" to "File deleted", "Plan.pdf" to plan.status), files)
        assertEquals("the words stay with the right file", listOf("Plan.pdf"), DocMessage.sent(now).map { it.first }); assertTrue("Water the fern" in DocMessage.sent(now)[0].second)
        val none = ChatFiles.without(m(1, now), "doc-b2.txt").content
        assertEquals(2, splitDocs(none).second.size); assertEquals(emptyList<MediaItem>(), mediaItems(listOf(m(1, none)), emptyList()))
    }
    @Test fun whatAToolReadOfItGoesToo() {
        fun call(name: String, args: String, result: String) = KeptCall("1", name, args, result)
        val rounds = KeptTurn(rounds = listOf(KeptRound("", listOf(call("document_read", """{"file":"Lease.pdf"}""", "Lease.pdf, page 1 of 1:\nThe rent is 900."), call("document_read", """{"file":"Plan.pdf"}""", "Plan.pdf, page 1 of 1:\nSee Lease.pdf"), call("web_search", "{}", "Lease.pdf"))),
            KeptRound("", listOf(call("document_write", """{"name":"Letter","text":"Dear landlord"}""", "Written."))))).encode()
        val log = TurnLog(1, "c", "Now: 9.\n<attached_file name=\"Lease.pdf\" pages=\"1\">\n900", rounds)
        val now = KeptTurn.without(log, "Lease.pdf")!!
        val calls = KeptTurn.decode(now.rounds)!!.rounds.flatMap { it.calls }
        assertEquals(KeptTurn.DELETED, calls[0].result); assertTrue("another file", "See Lease.pdf" in calls[1].result); assertEquals("Lease.pdf", calls[2].result); assertEquals("", now.tail)
        val letter = KeptTurn.without(log, "Letter")!!
        assertFalse(letter.rounds, "Dear landlord" in letter.rounds); assertTrue("Letter" in letter.rounds); assertEquals(log.tail, letter.tail)
        assertNull(KeptTurn.without(log, "Other"))
    }
    @Test fun everythingInAChatIsListedWithItsPlace() {
        val all = mediaItems(listOf(m(1, sent), m(2, "Read this", "audio", path = "/a/clip_1.wav"), m(3, "Read this", "audio", path = "making"), m(4, "A train", "image", "assistant", "/m/a.png")), listOf(StoredFile(7, "/m/x.bin", "x.bin", "", 3, createdAt = 0)), "/m")
        assertEquals(listOf("m4", "m2", "d1.doc-a1.txt", "d1.doc-b2.txt", "f7"), all.map { it.key }); assertEquals(listOf(4L, 2L, 1L, 1L, 0L), all.map { it.message })
        assertEquals("/m/doc-a1.txt", all[2].path); assertTrue(all[2].isText && all[1].isClip); assertEquals("", all.last().chat)
    }
    @Test fun monthsOnlyWhenThereAreMany() {
        val day = 86_400_000L; val start = 1_767_348_000_000L   // 2 January 2026
        assertEquals(listOf(""), byMonth(List(12) { start - it * day }) { it }.map { it.first })
        val l = byMonth(List(13) { start - it * day }) { it }
        assertEquals(listOf("January 2026", "December 2025"), l.map { it.first }); assertEquals(start, l[0].second.first())
        assertEquals(emptyList<Any>(), byMonth(emptyList<Long>()) { it })
    }
    @Test fun aPlaceIsFoundOnlyInItsChat() {
        val all = listOf(m(1), DocCard(9, "Plan").row("c", 5).copy(id = 2), m(3))
        assertEquals(2, Place("c", 3).index(all)); assertEquals(1, Place("c", doc = 9).index(all))
        assertNull(Place("other", 3).index(all)); assertNull(Place("c", 8).index(all)); assertNull(Place("c", 3).index(emptyList()))
    }
    @Test fun aDocumentThatShowsThePictureIsNamed() {
        assertEquals("This picture is shown in the document “Plan”. It will be missing there.", LibraryWords.shown(1, listOf("Plan")))
        assertEquals("Some of these pictures are shown in 2 documents. It will be missing there.".replace("It", "They"), LibraryWords.shown(3, listOf("Plan", "List")))
    }
}
