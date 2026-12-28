package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Word
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ImageChangeTest {
    private fun image(id: Long, path: String, prompt: String = "p$id", made: Made? = Made(id * 10)) = Message(id, "c", "assistant", prompt, id, "image", path, model = "m", made = made?.let { ImageChange.encode(it) })
    private fun takes(id: Long, vararg t: Tile) = Message(id, "c", "assistant", "p$id", id, "image", model = "m", tiles = Tiles.encode(t.toList()))
    private fun user(id: Long, text: String, tag: String? = null, at: Long = id) = Message(id, "c", "user", text, at, mediaPath = tag)
    private fun photo(id: Long, at: Long = id) = Message(id, "c", "user", "", at, "image", "/up$id.jpg")
    private val chat = listOf(user(1, "a cat", Tiles.ref(1)), image(2, "/2.png"), user(3, "two dogs", Tiles.ref(2)), takes(4, Tile(Tile.FAILED), Tile(Tile.READY, "/4b.png", seed = 77), Tile(Tile.READY, "/4c.png", seed = 78)), user(5, "thanks"))

    @Test fun aFollowUpMeansTheNewestPicture() { assertEquals(Source(4, 1, "/4b.png", "p4", 77, "m"), ImageChange.chip(chat, null, null)); assertEquals(Source(2, null, "/2.png", "p2", 20, "m"), ImageChange.chip(chat.take(2), null, null)) }
    @Test fun aTappedPictureWins() = assertEquals(2L, ImageChange.chip(chat, "/2.png", null)!!.message)
    @Test fun aPictureTakenAwayStaysAwayUntilANewerOne() { assertNull(ImageChange.chip(chat, null, "/4b.png")); assertEquals("/6.png", ImageChange.chip(chat + image(6, "/6.png"), null, "/4b.png")!!.path) }
    @Test fun aPictureDrawnBeforeSeedsWereKeptCanBeChanged() = assertNull(ImageChange.latest(listOf(image(2, "/2.png", made = null)))!!.seed)
    @Test fun aPhotoIsNotAnImageToChange() = assertNull(ImageChange.latest(listOf(photo(1), user(2, "hello"))))

    @Test fun tryAgainAsksForTheSame() {
        val src = ImageChange.chip(chat, "/4c.png", null)
        val all = chat + user(6, "in red", ImageChange.ref(3, src, true)) + user(7, "in red", ImageChange.ref(1, ImageChange.chip(chat, "/2.png", null), false)) + user(8, "new", ImageChange.ref(1, null, false))
        assertEquals(ImageAsk("in red", 3, src, true), ImageChange.asked(all, 5)); assertEquals(ImageAsk("in red", 1, ImageChange.latest(chat.take(2)), false), ImageChange.asked(all, 6))
        assertEquals(ImageAsk("new"), ImageChange.asked(all, 7)); assertEquals(ImageAsk("two dogs", 2), ImageChange.asked(all, 2)); assertNull(ImageChange.asked(all, 4))
        assertNull(Modes.of(all[5].mediaPath))
    }
    @Test fun aPhotoSentWithTheWordsIsWhatTheyAreAbout() {
        val all = listOf(photo(1, 1), photo(2, 9), photo(3, 9), user(4, "as a cartoon", Tiles.ref(1), 9))
        assertEquals(ImageAsk("as a cartoon", 1, Source(2, null, "/up2.jpg"), true, with = listOf(Source(3, null, "/up3.jpg"))), ImageChange.asked(all, 3))
        assertNull("one sent earlier is not part of it", ImageChange.asked(all.filter { it.id == 1L || it.id == 4L }, 1)!!.source)
    }
    @Test fun theDrawToolStaysOnceThereIsAnImage() { assertTrue("image_generate" in Modes.extra(chat)); assertFalse("image_generate" in Modes.extra(listOf(photo(1), user(2, "hi")))) }

    @Test fun onlyAClearAnswerSkipsTheOffer() { assertEquals(listOf(Word.Yes, Word.Unsure, Word.Unsure, Word.No), listOf(0.9, 0.4, 0.3, 0.2).map { ImageChange.verdict(it) }); assertEquals(Word.Unsure, ImageChange.verdict(null)) }
    @Test fun wrappersAroundAPromptAreDropped() {
        assertEquals("a red hat", ImageChange.rewritten("x", "y", "\"a red hat\"\n")); assertEquals("a sign that says \"Open\"", ImageChange.clean("a sign that says \"Open\"")); assertEquals("\"Hi\" and \"Bye\"", ImageChange.clean("\"Hi\" and \"Bye\""))
        assertEquals("a hat. make it red", ImageChange.rewritten("a hat.", "make it red ", " "))
    }
    @Test fun aRedrawnPictureIsNeverCalledAnEdit() {
        assertEquals("Drawn again from the new description", ImageChange.label(Made(how = Made.REDRAWN, take = 1))); assertEquals("Edited from image 2", ImageChange.label(Made(how = Made.EDITED, take = 1)))
        assertEquals("Edited from the earlier image", ImageChange.label(Made(how = Made.EDITED))); assertEquals("Edited from your photo", ImageChange.label(Made(how = Made.EDITED, photo = true)))
        assertEquals("Show your photo", ImageChange.label(Made(how = Made.DESCRIBED, photo = true))); assertNull("a frame of Live is not kept", ImageChange.label(Made(how = Made.DESCRIBED))); assertNull(ImageChange.label(Made())); assertNull(ImageChange.label(null))
        assertFalse("edit" in ImageChange.said(Made(how = Made.REDRAWN)))
    }
    @Test fun aPhotoIsNeverIgnoredInSilence() {
        assertNull(ImageChange.photoNote(0, false, true)); assertNull(ImageChange.photoNote(1, null, true)); assertEquals("Your photo is changed as you ask.", ImageChange.photoNote(1, true, true))
        assertEquals(ImageChange.NO_PHOTO_EDITS, ImageChange.photoNote(1, false, true)); assertTrue("Only the first photo" in ImageChange.photoNote(2, false, true)!!); assertEquals(ImageChange.WORDS_ONLY, ImageChange.photoNote(1, false, false))
    }
    @Test fun aPictureDrawnFromWordsSaysSoAndAnEditDoesNot() {
        assertEquals(ImageChange.NO_PHOTO_EDITS, ImageChange.note(Made(how = Made.DESCRIBED, photo = true))); assertEquals(ImageChange.WORDS_ONLY, ImageChange.note(Made(photo = true)))
        for (m in listOf(null, Made(), Made(how = Made.REDRAWN), Made(how = Made.EDITED, photo = true))) assertNull(ImageChange.note(m))
    }
    @Test fun theChatModelIsToldThatThePhotoWasNotEdited() {
        for (m in listOf(Made(how = Made.DESCRIBED, photo = true), Made(photo = true))) assertTrue("cannot edit photos" in ImageChange.said(m) && "Never say that the photo was edited" in ImageChange.said(m))
        assertEquals("Image created and shown to the user.", ImageChange.said(Made()))
    }
    @Test fun theSourceIsFoundAgain() {
        assertEquals("/4c.png", ImageChange.source(chat, Made(how = Made.EDITED, from = 4, take = 2))!!.path); assertNull(ImageChange.source(chat, Made(from = 99))); assertNull(ImageChange.source(chat, Made()))
        assertTrue(ImageChange.source(listOf(photo(1)), Made(from = 1))!!.photo)
    }
    @Test fun anOldTakeWithoutASeedStillReads() = assertNull(Tiles.decode("""[{"state":"ready","path":"/a"}]""").single().seed)
    @Test fun drawingAgainTakesANewSeedAndKeepsTheOrigin() {
        val m = image(6, "/6.png", made = Made(5, Made.REDRAWN, 2, null, "in red", true))
        assertEquals(Made(null, Made.REDRAWN, 2, null, "in red", false), Tiles.again(m, emptyList(), "m")!!.made)
    }
}
