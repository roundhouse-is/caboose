import Foundation
import Testing
@testable import Caboose

/// The forms of `link-forms.json`, which the Android app reads too: every way to write an address in a source with every way in an answer.
@MainActor struct LinkFormsTests {
    private let v: JSON, addresses: [[String]]
    init() throws {
        v = try vectors("link-forms")
        let long = String(repeating: "x1y2", count: (v["long"]?.count ?? 0) / 4)
        addresses = try #require(v["addresses"]?.items).map { a in ([a["url"]] + (a["same"]?.items ?? [])).compactMap { $0?.text?.replacingOccurrences(of: "{long}", with: long) } }
        #expect(!long.isEmpty && !addresses.isEmpty)
    }
    private func list(_ k: String) throws -> [String] { let l = try #require(v[k]?.items).compactMap(\.text); #expect(!l.isEmpty); return l }

    private func form(_ f: String, _ url: String) -> String {
        let page = url.replacingOccurrences(of: "&amp;", with: "&").replacingOccurrences(of: "&", with: "&amp;"), json = url.replacingOccurrences(of: "/", with: "\\/").replacingOccurrences(of: "&", with: "\\u0026")
        let bare = url.range(of: "://").map { String(url[$0.upperBound...]) } ?? url
        return f.replacingOccurrences(of: "{json}", with: json).replacingOccurrences(of: "{html}", with: page).replacingOccurrences(of: "{bare}", with: bare).replacingOccurrences(of: "{}", with: url)
    }
    /// What the screen makes a link.
    private func links(_ text: String) -> [String] {
        Markdown.blocks(text).flatMap { b -> [String] in
            switch b {
            case .paragraph(let t), .item(_, let t, _), .quote(let t): [t]
            case .table(let cols, let rows, _): cols + rows.flatMap(\.self)
            case .picture(let alt, let src): ["[\(alt)](\(src))"]
            default: []
            }
        }.flatMap { Markdown.spans($0) }.compactMap(\.url).reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }
    private func known(_ text: String, _ from: FoundLinks.From) -> FoundLinks.Known { FoundLinks.Known(FoundLinks.said(text, from)) }

    /// The answer `f` with each spelling of an address, by a source that has its first one.
    private func wrong(_ known: FoundLinks.Known, _ all: [String], _ f: String) async -> [String] {
        var out: [String] = []
        for url in all {
            let got = links(await AnswerLinks.of(form(f, url)) { known })
            if got.isEmpty || !got.allSatisfy({ FoundLinks.key($0) == FoundLinks.key(all[0]) }) { out.append("\(f), \(url.prefix(80)): \(got.map { String($0.prefix(80)) })") }
        }
        return out
    }

    @Test func whatASourceGaveCountsInEveryForm() async throws {
        var bad: [String] = []
        for all in addresses { for f in try list("sources") { for said in all {
            let k = known(form(f, said), .page)
            for a in try list("answers") { bad += await wrong(k, all, a).map { "source \(f), \($0)" } }
        } } }
        #expect(bad.isEmpty, "\(bad.count) of them\n\(bad.prefix(40).joined(separator: "\n"))")
    }
    @Test func whatAPersonWritesWithoutItsSchemeCountsToo() async throws {
        var bad: [String] = []
        for all in addresses where !all[0].prefix(9).contains("[") { for f in try list("bare") {
            let k = known(form(f, all[0]), .person)
            for a in try list("answers") { bad += await wrong(k, all, a).map { "person \(f), \($0)" } }
        } }
        #expect(bad.isEmpty, "\(bad.count) of them\n\(bad.prefix(40).joined(separator: "\n"))")
    }
    /// An answer that leaves the scheme out still means the address of a source.
    @Test func anAnswerWithoutTheSchemeIsALinkToo() async throws {
        var bad: [String] = []
        for all in addresses where !all[0].prefix(9).contains("[") {
            let k = known("See \(all[0]).", .page)
            for a in try list("short") { bad += await wrong(k, all, a) }
        }
        #expect(bad.isEmpty, "\(bad.count) of them\n\(bad.prefix(40).joined(separator: "\n"))")
        let k = known(addresses.map { $0[0] }.joined(separator: "\n"), .page)
        for f in try list("short") { for url in try list("invented") { #expect(links(await AnswerLinks.of(form(f, url)) { k }) == [], "\(f), \(url)") } }
    }
    @Test func whatNothingGaveIsNoLinkInAnyForm() async throws {
        let k = FoundLinks.Known(addresses.flatMap { FoundLinks.said("See \($0[0]).", .person) })
        for url in try list("invented") { for f in try list("answers") {
            let t = await AnswerLinks.of(form(f, url)) { k }
            #expect(links(t) == [], "\(f), \(url): \(t)")
        } }
    }
    /// In pieces as a server sends them, and nothing that is out is taken back.
    @Test func writtenPieceByPieceItIsTheSame() async throws {
        for all in addresses {
            let k = known("See \(all[0]).", .page)
            for f in try list("answers") + list("short") { for url in all + ["https://teehaus.example/invented"] {
                let text = form(f, url) + " Then more.", whole = await AnswerLinks.of(text) { k }
                for n in url.count > 500 ? [97, 700] : [1, 3, 11] {
                    let l = AnswerLinks { k }
                    var shown = "", rest = Substring(text)
                    while !rest.isEmpty { shown += await l.add(String(rest.prefix(n))); rest = rest.dropFirst(n) }
                    shown += await l.end()
                    #expect(shown == whole, "\(f), \(n) at a time")
                }
            } }
        }
    }
    @Test func anAdvertisementIsNoSource() throws {
        for u in try list("ads") { #expect(PageKinds.isAd(u) && known("See \(u)", .page).pick(u) == nil, "\(u)") }
        for a in addresses { #expect(!PageKinds.isAd(a[0]), "\(a[0])") }
    }
    /// A long chat with many pages. Its rows are read once for a turn, and what the turn adds costs only its own part.
    @Test func aLongChatIsReadOnce() async throws {
        let kept = try (1...250).map { n in
            let page = "URL: https://shop\(n).example/all\n" + (1...200).map { "- Tea \($0) for 4.50 EUR, black, 100 g: https://shop\(n).example/tea/\($0)?size=100&x=caf%C3%A9 and some more words about it, so that the page is long." }.joined(separator: "\n")
            return try JSONEncoder().encode(KeptTurn(rounds: [KeptRound("", [KeptCall(id: "c\(n)", name: "web_fetch", arguments: "{}", result: page)])]))
        }
        let clock = ContinuousClock(), person = (1...125).map { "Message \($0), see shop\($0).example/tea" }
        var before: FoundLinks.Before?, known: FoundLinks.Known?
        let first = await clock.measure { before = await FoundLinks.Raw(steps: [], kept: kept, person: person, papers: [], research: []).read() }
        let again = await clock.measure { known = await before?.with([], [KeptCall(id: "n", name: "web_fetch", arguments: "{}", result: "URL: https://new.example/a\n\n- https://new.example/b")]) }
        print("Links of a long chat: \(first), with a new call \(again)")
        for u in ["https://shop250.example/tea/200?size=100&x=caf%c3%a9", "https://shop1.example/tea", "https://new.example/b"] { #expect(known?.pick(u) != nil, "\(u)") }
        #expect(known?.pick("https://shop1.example/tea/201?size=100") == nil)
        #expect(again < .milliseconds(200) + first / 4, "\(again) after \(first)")
    }
}
