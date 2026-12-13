package app.caboose.surfaces

import org.junit.Assert.*
import org.junit.Test

class HandoffTest {
    @Test fun whatASharedFileIsMissingIsSaid() {
        assertNull(Handoff.missed(1, 1, 4)); assertNull(Handoff.missed(4, 4, 4))
        assertEquals("Up to 4 files go into one message. The others were left out.", Handoff.missed(6, 4, 4))
        assertEquals("The shared file could not be opened.", Handoff.missed(1, 0, 4)); assertEquals("The shared files could not be opened.", Handoff.missed(3, 0, 4))
        assertEquals("1 of the shared files could not be opened.", Handoff.missed(3, 2, 4)); assertEquals("1 of the shared files could not be opened.", Handoff.missed(6, 3, 4))
    }

    @Test fun aShareKeepsWhatWasBeingWrittenAndTheTitleOfAPage() {
        assertEquals("shared\n\n", Handoff.after("", "shared\n\n"))
        assertEquals("half a thought\n\nshared\n\n", Handoff.after("half a thought ", "shared\n\n"))
        assertEquals("half a thought", Handoff.after("half a thought", ""))
        assertEquals("Quiet boats\nhttps://a.example", Handoff.titled("Quiet boats", "https://a.example"))
        assertEquals("Quiet boats https://a.example", Handoff.titled("Quiet boats", "Quiet boats https://a.example"))
        assertEquals("https://a.example", Handoff.titled(" ", "https://a.example"))
        assertEquals("", Handoff.titled("photo.jpg", ""))
    }
}
