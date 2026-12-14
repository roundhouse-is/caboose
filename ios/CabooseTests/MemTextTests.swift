import Testing
@testable import Caboose

/// The cases of `MemTextTest` of the Android app.
struct MemTextTests {
    private let a = "4bf92e1a-0c11-4d22-8e33-5f6677889900", b = "77c0de19-1a2b-4c3d-9e4f-001122334455"
    private func id(_ u: String, _ label: String? = nil) -> String { "[\(label ?? String(u.prefix(8)))](nowledgemem://memory/\(u))" }
    private func same(_ want: String, _ text: String, _ at: SourceLocation = #_sourceLocation) { #expect(MemText.clean(text) == want, sourceLocation: at) }

    @Test func anIdGoesWithWhatHoldsIt() {
        same("The crane squeaks, the gate sticks.", "The crane squeaks (\(id(a))), the gate sticks (\(id(b, b))).")
        same("Two in a row.", "Two in a row (\(id(a)), \(id(b))).")
        same("Three in a row", "Three in a row \(id(a)) \(id(b)); \(id(a))")
        same("A sentence, and more", "A sentence \(id(a)), and more")
        same("Paint, oil", "Paint, \(id(a)), oil")
        same("Short (June)", "Short (June, \(id(a)))"); same("Short (June)", "Short (\(id(a)), June)")
        same("Square", "Square [\(id(a))]"); same("Seen", "Seen (see \(id(a)))")
        same("Bold", "Bold **\(id(a))**"); same("Code", "Code \(id(a, "`4bf92e1a`"))")
        same("Cut", "Cut \(id(a, "4bf92e1a\u{2026}"))"); same("Bare", "Bare <nowledgemem://memory/\(a)>")
        same("| Crane | |", "| Crane | \(id(a)) |")
    }
    @Test func anIdAtTheStartOfAListItem() {
        same("- Oil the gate\n2. Paint", "- \(id(a)): Oil the gate\n2. \(id(b)) Paint")
        same("1. Crane\n2. Gate", "1. Crane\n   - See: \(id(a)), \(id(b))\n2. Gate")
        same("- Crane", "- Crane\n- \(id(a))")
    }
    @Test func aNameStays() {
        for s in ["See \(id(a, "Harbour plan")).", "[facade](notes://house)", "[Plan [draft]](nowledgemem://memory/\(a))", "[Pier 1842](nowledgemem://memory/\(a))", "Commit 4bf92e1a, no link", "[2026](https://a.example/2026)", "a  b ,c (  ) kept as it was"] { same(s, s) }
        same("- See: \(id(b, "Harbour plan"))", "- See: \(id(a)), \(id(b, "Harbour plan"))")
        #expect(MemText.forModel("See \(id(a, "Harbour plan")) and [web](https://a.example).") == "See Harbour plan and [web](https://a.example).")
    }
    @Test func theCardShowsTheHeadlineOfEachArea() {
        let long = "## Focus Areas\n\n1. **Harbour Crane Repair**: Finish the paint. **Pending**: order rope (\(id(a))).\n   - See: \(id(b, "Rope list"))\n2. **Garden gate** oil it\n3. Tar the roof. Then rest.\n4. **Boat**: sand\n\n## Recent\n- Bread"
        #expect(MemText.headlines(long) == ["Harbour Crane Repair", "Garden gate oil it", "Tar the roof"])
        #expect(MemText.headlines("## Focus Areas\n### Crane\n- paint\n- rope\n### Gate\nOil it.\n## Recent\n- Bread") == ["Crane", "Gate"])
        #expect(MemText.headlines("## Crane\nPaint it.\n\n## Gate\nOil it.") == ["Crane", "Gate"])
        #expect(MemText.headlines("## Today\nPaint it.\nOil it.") == ["Paint it", "Oil it"])
        #expect(MemText.headlines("- **Fix the hang:** root cause") == ["Fix the hang"])
        #expect(MemText.headlines("# Today\n\n- Focus: x\n- Open: y\n") == ["Focus: x", "Open: y"])
        #expect(MemText.headlines("Working Memory -- 2026-12-12\n\n## Focus Areas\n- Book the train") == ["Book the train"])
        #expect(MemText.headlines("1. **Check** the \(id(a, "pilot"))\n   See: \(id(a, "Pilot"))\n2. Book") == ["Check the pilot", "Book"])
        #expect(MemText.headlines("See: \(id(a, "Pilot"))") == ["See: Pilot"] && MemText.headlines("## Only a heading") == ["Only a heading"])
        #expect(MemText.headlines(id(a)).isEmpty && MemText.headlines("").isEmpty)
    }
    @Test func aLineIsCutAtAWord() {
        #expect(MemText.cut("Paint the harbour crane", 12) == "Paint the\u{2026}" && MemText.cut("Paint", 5) == "Paint" && MemText.cut("Harbourcrane", 5) == "Harbourcrane")
        let h = MemText.headlines("- " + String(repeating: "harbour ", count: 40))
        #expect(h.count == 1 && h[0].count <= 90 && h[0].hasSuffix("harbour\u{2026}"))
    }
    @Test func parsing() {
        #expect(MemParse.working(#"{"content":"Focus"}"#) == "Focus" && MemParse.working(#"{"data":{"briefing":"Deep"}}"#) == "Deep")
        #expect(MemParse.working(#"{"n":1}"#) == nil && MemParse.working("not json") == nil)
        #expect(MemParse.title("Keep tokens on the phone. Because of risk.") == "Keep tokens on the phone." && MemParse.title(String(repeating: "a", count: 200)).count == 80)
        #expect(MemParse.spaces("<html>") == nil && MemParse.spaces(#"{"detail":"x"}"#) == nil)
    }
}
