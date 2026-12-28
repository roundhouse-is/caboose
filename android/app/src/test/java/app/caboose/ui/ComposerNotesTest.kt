package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

class ComposerNotesTest {
    @Test fun aPickSaysWhatItDoes() { listOf("Search", "Phone", "Image", "Research", "Audio").forEach { assertNotNull(pickedLine(it)) }; assertNull(pickedLine("Text")); assertEquals("Changes a picture", pickedLine("Image", changes = true)) }
    @Test fun aModeThatDropsAttachmentsSaysSoBeforeSending() {
        assertEquals("Research does not use attachments. Remove them, or take back the pick.", attachNote("Research", 1))
        assertNotNull(attachNote("Audio", 2))
        assertNull(attachNote("Audio", 0)); assertNull(attachNote("Text", 4)); assertNull(attachNote("Search", 1)); assertNull(attachNote("Phone", 1))
    }
    @Test fun oneUnreadablePhotoHoldsTheWholeMessage() {
        val undone = mutableListOf<String>()
        val (paths, bad) = allOrBad(listOf("a", "broken", "c"), { if (it == "broken") null else "/$it.jpg" }) { undone += it }
        assertEquals(emptyList<String>(), paths); assertEquals(listOf("broken"), bad); assertEquals(listOf("/a.jpg", "/c.jpg"), undone)
        assertEquals(listOf("/a", "/b") to emptyList<String>(), allOrBad(listOf("a", "b"), { "/$it" }) { undone += it })
    }
}
