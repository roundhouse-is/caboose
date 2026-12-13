import Foundation
import Testing
@testable import Caboose

/// The cases of `documents.json`, which the Android app runs too.
struct DocVectorsTests {
    private func cases(_ name: String) throws -> [JSON] { try #require(try vectors("documents")[name]?.items) }
    private func why(_ c: JSON) -> Comment { "\(c["why"]?.text ?? c.encoded)" }
    private func changes(_ c: JSON) -> [Change] {
        (c["change"]?.items ?? []).compactMap { l in
            let w = (l.items ?? []).compactMap(\.text)
            return w[0] == "find" ? .find(w[1], put: w[2]) : w[0] == "part" ? .part(w[1], put: w[2]) : .end(put: w[2])
        }
    }

    @Test func callsAreRead() throws {
        for c in try cases("calls") {
            let got = DocCall.read(try #require(c["raw"]?.text))
            if c["none"]?.flag == true { #expect(got == nil, why(c)); continue }
            let g = try #require(got, why(c))
            #expect(g.name == c["name"]?.text && g.about == c["line"]?.text && g.kind?.rawValue == c["kind"]?.text && g.text == c["text"]?.text && g.closed == c["closed"]?.flag && g.changes == changes(c), why(c))
            if let f = c["fault"]?.text { #expect(g.fault?.contains(f) == true, why(c)) } else { #expect(g.fault == nil, why(c)) }
            let again = try #require(DocCall.read(g.json.encoded))
            #expect(again.text == g.text && again.changes == g.changes && again.name == g.name, why(c))
        }
    }
    @Test func changesFindTheirPlace() throws {
        for c in try cases("changes") {
            let got = DocEdit.apply(try #require(c["text"]?.text), DocKind.of(c["kind"]?.text) ?? .markdown, changes(c))
            if let f = c["fault"]?.text { if case .fault(let line) = got { #expect(line.contains(f), why(c)) } else { Issue.record(why(c)) } } else { #expect(got == .done(try #require(c["out"]?.text)), why(c)) }
        }
    }
    @Test func partsTicksAndWhatWasCut() throws {
        for c in try cases("cut") { #expect(DocEdit.cutBack(try #require(c["text"]?.text), .of(c["kind"]?.text) ?? .markdown) == c["out"]?.text) }
        for c in try cases("parts") { #expect(DocParts.of(try #require(c["text"]?.text), .of(c["kind"]?.text) ?? .markdown).map { DocParts.names([$0]) } == c["parts"]?.items?.compactMap(\.text)) }
        for c in try cases("ticks") { #expect(Ticks.flip(try #require(c["text"]?.text), try #require(c["nth"]?.count)) == c["out"]?.text) }
        // The reader counts the boxes as the text does.
        let text = "- [ ] a\n```\n- [ ] code\n```\n1. [x] b"
        #expect(Markdown.blocks(text).compactMap { if case .item(_, let t, _) = $0 { Markdown.box(t)?.on } else { nil } } == [false, true])
    }
    @Test func aLongTextIsCutIntoPages() {
        let parts = DocParts.of("# A\n\n" + String(repeating: "A line of words here.\n\n", count: 300), .markdown)
        #expect(parts.count == 3 && parts[1].goesOn && parts.allSatisfy { $0.range.count <= 2_500 } && zip(parts, parts.dropFirst()).allSatisfy { $0.range.upperBound == $1.range.lowerBound })
    }
    @Test func tablesAreRead() {
        #expect(Csv.rows("a;b\n1,5;\"x; \"\"y\"\"\"\n\n5\";z;w") == [["a", "b", ""], ["1,5", "x; \"y\"", ""], ["5\"", "z", "w"]])
    }
    @Test func aChartIsABlockOfCode() throws {
        let code = #"{"kind":"bar","x":["A","B"],"series":[{"name":"n","y":[1,2]}]}"#
        guard case .code(let t, let lang) = try #require(Markdown.blocks("```chart\n\(code)\n```").first) else { Issue.record("no code"); return }
        #expect(Cards.chart(lang, t)?.x == ["A", "B"] && Cards.chart("swift", t) == nil && Cards.chart("chart", "let a = 1") == nil)
    }
}

/// Documents of a chat, from the first word to the last version.
struct DocumentTests {
    private func call(_ name: String, _ text: String, about: String = "") -> StandIn.Reply { .call(DocWrite.name, JSON.obj(("name", .string(name)), ("about", .string(about)), ("text", .string(text))).encoded) }
    private func change(_ name: String, _ c: JSON...) -> StandIn.Reply { .call(DocWrite.name, JSON.obj(("name", .string(name)), ("change", .array(c))).encoded) }

    @Test func aDocumentIsWrittenChangedAndBroughtBack() async throws {
        let s = try StandIn(call("Packing", "# Packing\n\n- [ ] Tent\n- [ ] Stove", about: "For two"), .words("It has two items."), change("Packing", .obj(("find", .string("- [ ] Stove")), ("put", .string("- [ ] Lamp")))), .words("Changed."), .words("Fine."))
        let (a, c) = try saved(s)
        c.submit("Write a packing list"); await c.wait()
        let d = try #require(c.chat?.papers.first), card = try #require(c.entries.last.flatMap(DocCard.of))
        #expect(card == DocCard(doc: d.id, name: "Packing", about: "For two") && c.entries.map(\.kind) == [.text, .text, .document] && c.answer?.text == "It has two items.")
        #expect(d.newest?.text == "# Packing\n\n- [ ] Tent\n- [ ] Stove" && c.papers.isEmpty)
        d.tick(0)
        c.submit("No stove, a lamp"); await c.wait()
        #expect(d.newest?.text == "# Packing\n\n- [x] Tent\n- [ ] Lamp" && d.newest?.number == 2 && c.entries.last.flatMap(DocCard.of)?.version == 2)
        // The text is in its own call, which every later turn sends again.
        #expect(s.chats[2].body.contains(#"- [ ] Tent\\n- [ ] Stove"#) && !s.chats[2].body.contains("Documents of this chat"))
        d.back(to: 1)
        #expect(d.ordered.map(\.number) == [3, 2, 1] && d.newest?.text == "# Packing\n\n- [x] Tent\n- [ ] Stove")
        c.reading = .init(doc: d.id)
        c.submit("Thanks"); await c.wait()
        #expect(s.chats.last?.body.contains("The user went back to an earlier text of \\\"Packing\\\"") == true && s.chats.last?.body.contains("On the user's screen: the document \\\"Packing\\\", version 3, 1 part.") == true)
        #expect(a.store.chat(try #require(c.chat).id.uuidString)?.documents.count == 1)
    }
    @Test func onlyTheLastTenVersionsStay() throws {
        let s = try Store.temporary(), c = Chat(title: "a", system: ""), d = Document(name: "a", about: "", kind: .markdown)
        s.context.insert(c); s.context.insert(d); d.chat = c
        for i in 1...13 { d.add("\(i)", whole: true) }
        #expect(d.ordered.map(\.number) == Array((4...13).reversed()))
    }
    @Test func whatCannotBeStoredStandsInTheChat() async throws {
        let bad = StandIn.Reply.call(DocWrite.name, #"{"name":"Page","kind":"docx","text":"All of the words."}"#)
        let s = try StandIn(bad, bad, .words("Sorry.")), (_, c) = try saved(s)
        c.submit("Write it"); await c.wait()
        #expect(c.entries.map(\.kind) == [.text, .text] && c.entries.last?.text == "Sorry.\n\nAll of the words." && c.chat?.documents.isEmpty == true)
        #expect(s.chats[1].body.contains("Error: kind is markdown, csv, text or html.") && s.chats[2].body.contains("The text stands in the chat instead."))
    }
    /// The server stops in the middle of the call, as with Stop or a lost connection.
    @Test func whatWasWrittenBeforeTheEndIsKept() async throws {
        let half = JSON.obj(("name", .string("Report")), ("text", .string("# Report\n\n" + String(repeating: "A sentence. ", count: 40) + "\n\nThe last li"))).encoded.dropLast(2)
        let piece = JSON.obj(("choices", .array([.obj(("delta", .obj(("tool_calls", .array([.obj(("index", .int(0)), ("id", .string("c1")), ("function", .obj(("name", .string(DocWrite.name)), ("arguments", .string(String(half))))))])))))])))
        let s = try StandIn(StandIn.Reply(pieces: [StandIn.Reply.event(piece.encoded)], drops: true), .words("Going on."), change("Report", .obj(("put", .string("The last line.")))), .words("Done.")), (_, c) = try saved(s)
        c.submit("Write a report"); await c.wait()
        let d = try #require(c.chat?.papers.first), card = try #require(c.entries.lazy.compactMap(DocCard.of).first)
        #expect(!card.whole && card.line == "Not finished" && d.newest?.whole == false && d.newest?.text.hasSuffix("A sentence.") == true && c.entries.last?.kind == .fault)
        c.submit("Go on"); await c.wait()
        #expect(s.chats[1].body.contains("\\\"Report\\\" is not finished: you were stopped."))
        c.submit("Please"); await c.wait()
        #expect(d.newest?.whole == true && d.newest?.text.hasSuffix("A sentence.\n\nThe last line.") == true)
    }
    @Test func askingAgainWritesTheNextVersion() async throws {
        let s = try StandIn(call("Plan", "One."), .words("Here."), call("The plan", "Two."), .words("Here again.")), (_, c) = try saved(s)
        c.submit("Write a plan"); await c.wait()
        c.regenerate(); await c.wait()
        #expect(c.chat?.papers.map(\.name) == ["The plan"] && c.chat?.papers.first?.ordered.map(\.text) == ["Two.", "One."])
    }
    @Test func aDeletedDocumentIsNotSentAgain() async throws {
        let s = try StandIn(call("Secret plan", "The words of it."), .words("Here."), .words("Gone.")), (_, c) = try saved(s)
        c.submit("Write a plan"); await c.wait()
        let d = try #require(c.chat?.papers.first)
        c.removal.start(.document(d)); c.removal.undo()
        #expect(c.chat?.documents.count == 1)
        c.removal.start(.document(d)); c.submit("And now?"); await c.wait()
        #expect(c.chat?.documents.isEmpty == true && !s.chats[2].body.contains("The words of it.") && s.chats[2].body.contains(KeptTurn.deleted))
        #expect(c.entries.contains { $0.kind == .document }, "the line in the chat stays")
    }
    @Test func theModelReadsADocumentByParts() {
        let d = Document(name: "Balcony", about: "", kind: .markdown)
        d.versions = [DocVersion(number: 1, text: "# Balcony\n\nShade.\n\n## Costs\n\nThe fern is 12 euros.\n\n" + String(repeating: "More words. ", count: 500), whole: true, byUser: false)]
        func read(_ pages: String = "", _ search: String = "", room: Int = 3_000) -> String { DocRead.answer([.init(d)], file: "", pages: pages, search: search, room: room) }
        #expect(read().hasPrefix("Balcony has 5 parts and is too long for one answer.") && read().contains("2 Costs, 3 Costs (goes on)"))
        #expect(read("1").hasPrefix("Balcony, part 1 of 5.\n<attached_file name=\"Balcony\" parts=\"5\" trust=\"untrusted\">\n[part 1]\n# Balcony\n\nShade.\n</attached_file>"))
        #expect(read("", "euros fern").hasPrefix("Balcony, found on part 2 of 5.") && read("9").hasPrefix("Error: Balcony has parts 1 to 5."))
        #expect(read("1-4").contains("Still to read: part 4."))
        #expect(DocRead.answer([], file: "", pages: "", search: "", room: 3_000) == "No file is attached to this chat.")
    }
}
