package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownBlocksTest {
    @Test fun checklistsNotesPicturesAndCodeAreRead() = assertEquals(
        listOf(Block.Bullet("•", "Milk", 0, true), Block.Bullet("1.", "Eggs", 0, false), Block.Bullet("•", "[link](x)"), Block.Picture("The pots", "picture:2"), Block.Code("a", "chart"), Block.Para("See.[^1]"), Block.Note("¹", "From a book")),
        parseBlocks("- [x] Milk\n1. [ ] Eggs\n- [link](x)\n\n![The pots](picture:2)\n```chart\na\n```\nSee.[^1]\n\n[^1]: From a book"))
    @Test fun aFootnoteMarkIsRaised() { assertEquals("See.¹²", parseInline("See.[^12]").single().text); assertEquals("a[b]", parseInline("a[^b]").single().text) }
    @Test fun aCopiedListKeepsItsTicks() = assertEquals("To buy\n\n[x] a\n[ ] b", rejoin("To buyab", pieces(parseBlocks("To buy\n\n- [x] a\n- [ ] b"))))
}
