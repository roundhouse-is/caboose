package app.caboose.surfaces

import org.junit.Assert.*
import org.junit.Test

class LinksTest {
    @Test fun aNotificationLeadsBackToItsChat() {
        for (id in listOf("auto-12-1797040877000", "0b6c0c9e-8a52-4a42-9f5e-3f0a3c1d2e4f")) assertEquals(Place.Chat(id), Links.place(Links.of(Place.Chat(id))))
        for (p in listOf(Place.Mail(), Place.Mail("2"), Place.Temporary, Place.Search, Place.Page("0b6c-1", "auto-12"), Place.Page("0b6c-1"))) assertEquals(p, Links.place(Links.of(p)))
    }

    @Test fun aReminderLeadsToItsPlaceInTheFolder() {
        for (p in listOf(Place.Folder(7), Place.Folder(7, "quiet"), Place.Folder(7, "e12"))) assertEquals(p, Links.place(Links.of(p)))
        assertEquals(Place.Folder(7), Links.place(Links.of(Place.Folder(7)) + "/a?b=c")); assertNull(Links.place(Links.of(Place.Folder(7)) + "/a/b"))
    }

    @Test fun otherLinksAreNotOurs() {
        for (u in listOf(null, "", "is.roundhouse.caboose://live", "is.roundhouse.caboose://chat/", "is.roundhouse.caboose://chat/a b", "is.roundhouse.caboose://chat/../x", "https://chat/1")) assertNull(u, Links.place(u))
    }

    @Test fun anApprovalIsOpenUntilItIsAnswered() {
        val book = ApprovalBook(); val (id, _) = book.open()
        assertTrue(book.waiting(id)); book.resolve(id, false); assertFalse(book.waiting(id))
    }
}
