package app.caboose.folders

import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

/** Which picture of a chat a folder gets when the person wants it in there. */
class ChatPicturesTest {
    private var id = 0L
    private fun said(at: Long, path: String? = null, role: String = "user") = Message(id = ++id, conversationId = "c", role = role, content = "", kind = if (path == null) "text" else "image", mediaPath = path, createdAt = at)
    private fun paths(l: List<Message>) = l.map { it.mediaPath }

    @Test fun `a boarding pass is the picture that was just sent`() {
        val chat = listOf(said(1, "old.jpg"), said(2, role = "assistant"), said(3, "a.jpg"), said(3, "b.jpg"), said(4, role = "assistant"))
        for (n in listOf("boarding pass", "picture", "Tom's flight", "photo.jpg")) assertEquals(n, listOf("a.jpg", "b.jpg"), paths(ChatPictures.meant(n, chat)))
        assertEquals(listOf("a.jpg", "b.jpg"), paths(ChatPictures.newest(chat)))
    }

    @Test fun `it is found from the message after it and not from long ago`() {
        val chat = listOf(said(1, "a.jpg"), said(2, role = "assistant"), said(3))
        assertEquals(listOf("a.jpg"), paths(ChatPictures.meant("boarding pass", chat))); assertTrue(ChatPictures.newest(chat).isEmpty())
        assertTrue(ChatPictures.meant("boarding pass", chat + said(4) + said(5)).isEmpty())
    }

    @Test fun `the name of a document is no picture and a drawn or deleted one is none`() {
        assertTrue(ChatPictures.meant("terms.pdf", listOf(said(1, "a.jpg"))).isEmpty())
        assertTrue(ChatPictures.meant("picture", listOf(said(1, "drawn.png", "assistant"), said(2, app.caboose.data.ChatFiles.DELETED))).isEmpty())
    }

    @Test fun `the paper has the name of the call unless that says nothing`() {
        assertEquals("Boarding pass", ChatPictures.title(" Boarding pass ")); assertEquals("", ChatPictures.title("Picture"))
    }
}
