package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveWhereTest {
    @Test fun `the first line says which chat the words go to`() {
        assertEquals("New chat", liveWhere(open = false))
        assertEquals("In the chat: Trip to Oslo", liveWhere(open = true, title = "Trip to Oslo"))
        assertEquals("In this chat", liveWhere(open = true))
    }

    @Test fun `a temporary chat is named by its kind and not by its title`() {
        assertEquals("In your temporary chat", liveWhere(open = true, temporary = true, title = "Something private"))
    }
}
