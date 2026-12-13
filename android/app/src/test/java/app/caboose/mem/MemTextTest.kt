package app.caboose.mem

import org.junit.Assert.*
import org.junit.Test

class MemTextTest {
    private val a = "4bf92e1a-0c11-4d22-8e33-5f6677889900"
    private val b = "77c0de19-1a2b-4c3d-9e4f-001122334455"
    private fun id(u: String, label: String = u.take(8)) = "[$label](nowledgemem://memory/$u)"
    private fun same(want: String, text: String) = assertEquals(want, MemText.clean(text))

    @Test fun anIdGoesWithWhatHoldsIt() {
        same("The crane squeaks, the gate sticks.", "The crane squeaks (${id(a)}), the gate sticks (${id(b, b)}).")
        same("Two in a row.", "Two in a row (${id(a)}, ${id(b)}).")
        same("Three in a row", "Three in a row ${id(a)} ${id(b)}; ${id(a)}")
        same("A sentence, and more", "A sentence ${id(a)}, and more")
        same("Paint, oil", "Paint, ${id(a)}, oil")
        same("Short (June)", "Short (June, ${id(a)})"); same("Short (June)", "Short (${id(a)}, June)")
        same("Square", "Square [${id(a)}]"); same("Seen", "Seen (see ${id(a)})")
        same("Bold", "Bold **${id(a)}**"); same("Code", "Code ${id(a, "`4bf92e1a`")}")
        same("Cut", "Cut ${id(a, "4bf92e1a…")}"); same("Bare", "Bare <nowledgemem://memory/$a>")
        same("| Crane | |", "| Crane | ${id(a)} |")
    }

    @Test fun anIdAtTheStartOfAListItem() {
        same("- Oil the gate\n2. Paint", "- ${id(a)}: Oil the gate\n2. ${id(b)} Paint")
        same("1. Crane\n2. Gate", "1. Crane\n   - See: ${id(a)}, ${id(b)}\n2. Gate")
        same("- Crane", "- Crane\n- ${id(a)}")
    }

    @Test fun aNameStays() {
        for (s in listOf("See ${id(a, "Harbour plan")}.", "[facade](notes://house)", "[Plan [draft]](nowledgemem://memory/$a)", "[Pier 1842](nowledgemem://memory/$a)",
            "Commit 4bf92e1a, no link", "[2026](https://a.example/2026)", "a  b ,c (  ) kept as it was")) same(s, s)
        same("- See: ${id(b, "Harbour plan")}", "- See: ${id(a)}, ${id(b, "Harbour plan")}")
        assertEquals("See Harbour plan and [web](https://a.example).", MemText.forModel("See ${id(a, "Harbour plan")} and [web](https://a.example)."))
        assertEquals(a, MemText.memoryId("nowledgemem://memory/$a?x=1"))
    }

    @Test fun theCardShowsTheHeadlineOfEachArea() {
        val long = "## Focus Areas\n\n1. **Harbour Crane Repair**: Finish the paint. **Pending**: order rope (${id(a)}).\n   - See: ${id(b, "Rope list")}\n2. **Garden gate** oil it\n3. Tar the roof. Then rest.\n4. **Boat**: sand\n\n## Recent\n- Bread"
        assertEquals(listOf("Harbour Crane Repair", "Garden gate oil it", "Tar the roof"), MemText.headlines(long))
        assertEquals(listOf("Crane", "Gate"), MemText.headlines("## Focus Areas\n### Crane\n- paint\n- rope\n### Gate\nOil it.\n## Recent\n- Bread"))
        assertEquals(listOf("Crane", "Gate"), MemText.headlines("## Crane\nPaint it.\n\n## Gate\nOil it."))
        assertEquals(listOf("Paint it", "Oil it"), MemText.headlines("## Today\nPaint it.\nOil it."))
        assertEquals(listOf("Fix the hang"), MemText.headlines("- **Fix the hang:** root cause"))
        assertEquals(listOf("Focus: x", "Open: y"), MemText.headlines("# Today\n\n- Focus: x\n- Open: y\n"))
        assertEquals(listOf("Book the train"), MemText.headlines("Working Memory -- 2026-12-12\n\n## Focus Areas\n- Book the train"))
        assertEquals(listOf("Check the pilot", "Book"), MemText.headlines("1. **Check** the ${id(a, "pilot")}\n   See: ${id(a, "Pilot")}\n2. Book"))
        assertEquals(listOf("See: Pilot"), MemText.headlines("See: ${id(a, "Pilot")}"))
        assertEquals(listOf("Only a heading"), MemText.headlines("## Only a heading"))
        assertTrue(MemText.headlines(id(a)).isEmpty()); assertTrue(MemText.headlines("").isEmpty())
    }

    @Test fun aLineIsCutAtAWord() {
        assertEquals("Paint the…", MemText.cut("Paint the harbour crane", 12)); assertEquals("Paint", MemText.cut("Paint", 5))
        assertEquals("Harbourcrane", MemText.cut("Harbourcrane", 5))
        val h = MemText.headlines("- " + "harbour ".repeat(40)).single()
        assertTrue(h, h.length <= 90 && h.endsWith("harbour…"))
    }
}
