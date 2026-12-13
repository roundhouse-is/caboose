import Foundation
import Testing
@testable import Caboose

/// The cases of `AnswerPartsTest` on Android.
@MainActor @Suite struct QuoteTests {
    private func parts(_ t: String) -> Parts { Parts.of(Markdown.blocks(t)) }

    @Test func aTextIsReadWithItsMarksAndEachPartHasAPlace() {
        #expect(parts("First **one**.\n\nSecond one.").words == "First one.\n\nSecond one.")
        let list = parts("- milk\n- eggs\n  - brown\n\nDone")
        #expect(list.words == "• milk\n• eggs\n  • brown\n\nDone" && (0..<4).map(list.part) == ["milk", "eggs", "brown", "Done"])
        #expect(parts("1. one\n2. two").words == "1. one\n2. two" && parts("- [x] packed").part(0) == "packed")
        #expect(parts("| Day | Rain |\n|---|---|\n| Mon | |\n| Tue | 4 mm |").part(0) == "Day | Rain\nMon | \nTue | 4 mm")
        let code = parts("See [the page](https://example.org/a)\n\n---\n\n```\na  b\n\nc\n```")
        #expect(code.part(0) == "See the page" && code.part(1) == "" && code.part(2) == "a  b\n\nc" && code.at.count == 3)
        let smile = parts("A 👩‍👩‍👧 here\n\nNow")
        #expect(smile.part(0) == "A 👩‍👩‍👧 here" && smile.part(1) == "Now" && smile.part(2) == "")
        let lines = Parts.of(lines: ["a", "", "b"])
        #expect(lines.words == "a\n\nb" && (0..<3).map(lines.part) == ["a", "", "b"])
    }
    @Test func aPartGoesInFrontOfTheWords() {
        #expect(Quote.join("line one\n\nline > two", "why?") == "About this part of the answer:\n> line one\n> \n> line > two\n\nwhy?" && Quote.join("", "hello") == "hello")
        let long = Quote.clip(String(repeating: "word ", count: 400))
        #expect(long.count <= Quote.most + 1 && long.hasSuffix("word…") && Quote.clip(" short\n") == "short" && Quote.clip(String(repeating: "x", count: 1_200)).count == 1_001)
    }
    @Test func aQuestionAboutAPartIsSentTheSameLater() async throws {
        let s = try StandIn(.words("In May."), .words("Because of the frost."), .words("Yes.")), (a, c) = try saved(s)
        c.submit("When do beans go in?"); await c.wait()
        c.mode = .image; c.ask(about: " In May. ")
        #expect(c.part == "In May." && c.mode == .text && !c.canSend, "it needs a question")
        c.draft = "Why then?"; c.send(); await c.wait()
        let said = "About this part of the answer:\\n> In May.\\n\\nWhy then?"
        #expect(c.part.isEmpty && c.entries[2].text == "Why then?" && c.entries[2].part == "In May." && s.chats[1].body.contains(said))
        c.submit("Sure?"); await c.wait()
        #expect(s.chats[2].body.contains(said) && ChatModel(a, chat: c.chat).entries[2].part == "In May.")
    }
    @Test func aPartWaitsWithItsQuestion() async throws {
        let s = try StandIn(), (a, c) = try saved(s)
        s.sleep(true); c.part = "In May."; c.draft = "Why then?"; c.send(); await c.wait()
        #expect(c.queue.first?.part == "In May." && c.entries.isEmpty)
        s.sleep(false); await a.refresh(); c.sendNext(); await c.wait()
        #expect(c.entries.first?.part == "In May." && s.chats.last?.body.contains("> In May.") == true)
    }
}
