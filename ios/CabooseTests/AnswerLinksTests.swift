import Foundation
import Testing
@testable import Caboose

/// The cases of `answer-links.json`, which the Android app reads too.
@MainActor struct AnswerLinksTests {
    private struct Case { let name: String, text: String, expect: String }
    private func file() throws -> (cases: [Case], known: FoundLinks.Known) {
        let v = try vectors("answer-links")
        func known(_ k: String, _ from: FoundLinks.From) throws -> [FoundLinks.Found] { try #require(v[k]?.items).compactMap(\.text).map { .init(url: $0, from: from) } }
        let cases = try #require(v["cases"]?.items).map { c in Case(name: c["name"]?.text ?? "", text: c["text"]?.text ?? "", expect: c["expect"]?.text ?? c["text"]?.text ?? "") }
        #expect(!cases.isEmpty)
        return (cases, FoundLinks.Known(try known("found", .page) + known("server", .tool)))
    }

    @Test func onlyWhatASourceGaveStaysALink() async throws {
        let (cases, known) = try file()
        for c in cases { let got = await AnswerLinks.of(c.text) { known }; #expect(got == c.expect, "\(c.name)") }
    }
    @Test func aWebPageKeepsOnlyTheLinksThatASourceGave() async throws {
        let known = try file().known
        for c in try #require(vectors("answer-links")["pages"]?.items) { let got = await AnswerLinks.ofPage(c["html"]?.text ?? "") { known }; #expect(got == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    /// Sign by sign, and in pieces as a server sends them. What is out stays out, so the pieces are the whole.
    @Test func anAnswerThatIsWrittenEndsTheSame() async throws {
        let (cases, known) = try file()
        for n in [1, 2, 3, 7, 40] { for c in cases {
            let l = AnswerLinks { known }
            var shown = "", rest = Substring(c.text)
            while !rest.isEmpty { shown += await l.add(String(rest.prefix(n))); rest = rest.dropFirst(n) }
            shown += await l.end()
            #expect(shown == c.expect, "\(c.name), \(n) at a time")
        } }
    }
    /// Words are not held longer than it takes to know that they are no link.
    @Test func plainWordsDoNotWait() async {
        let l = AnswerLinks { Issue.record("nothing to look up"); return .init([]) }
        let text = "Two of them (see [1]) are here: 3 * 4, which is https or so.\n\n- [x] Milk\n"
        var shown = ""
        for c in text { shown += await l.add(String(c)) }
        #expect(shown == text)
        #expect(await l.end() == "")
    }
    @Test func whereTheCheckCannotTellTheAddressCanBeRead() async throws {
        let gaps = FoundLinks.Known([], before: try file().known, unsure: true)
        for c in try #require(vectors("answer-links")["unsure"]?.items) { let got = await AnswerLinks.of(c["text"]?.text ?? "") { gaps }; #expect(got == c["expect"]?.text) }
    }
    /// A bracket that never closes, or a mark of code, holds back a line at most.
    @Test func anOpenBracketDoesNotWaitForLong() async throws {
        let known = try file().known, l = AnswerLinks { known }, long = await l.add("See [" + String(repeating: "word ", count: 80)), words = await AnswerLinks { known }.add("(see [1](the notes of it ")
        #expect(long.count > 300 && words == "(see [1](the notes of it ")
    }
    /// What was taken back does not come again.
    @Test func wordsTakenBackAreGone() async {
        let l = AnswerLinks { .init([]) }
        _ = await l.add("See [Alma](https://teeh"); l.drop()
        let fine = await l.add("Fine."), end = await l.end()
        #expect(fine + end == "Fine.")
    }
    /// The screen makes no link of what was left.
    @Test func nothingLeftBecomesALink() async throws {
        for c in try file().cases where !c.text.contains("`") && !c.text.contains("chat:") {
            let left = await AnswerLinks.of(c.text) { .init([]) }
            #expect(left.components(separatedBy: "\n").flatMap { Markdown.spans($0) }.compactMap(\.url) == [], "\(c.name)")
        }
    }
}
