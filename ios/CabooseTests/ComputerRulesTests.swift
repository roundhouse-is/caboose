import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// What a computer says, to what the phone remembers, how it stands and which words it has. The Android app reads the same cases.
@MainActor struct ComputerRulesTests {
    private let id = "c-7f3a"

    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }

    private func laid(_ under: JSON, _ over: JSON?) -> JSON {
        guard let over else { return under }
        guard case .object(let u) = under, case .object(let o) = over else { return over }
        return .object(u.map { f in .init(f.key, laid(f.value, over[f.key])) } + o.filter { under[$0.key] == nil })
    }

    private func decoded<T: Decodable>(_ type: T.Type, _ j: JSON) throws -> T { try JSONDecoder().decode(type, from: Data(j.encoded.utf8)) }

    private func hello(_ base: JSON, _ over: JSON?) throws -> ComputerHello { try decoded(ComputerHello.self, laid(#require(base["hello"]), over)) }

    /// A state is written as its kind alone and gets the contents of the case.
    private func live(_ base: JSON, _ j: JSON, _ state: JSON?) throws -> ComputerLive {
        try decoded(ComputerLive.self, j["type"]?.text == "state" ? .obj(("type", .string("state")), ("content", laid(#require(base["state"]), state))) : j)
    }

    /// The phone read the code from the screen, and somebody there said yes.
    private func paired(_ book: inout ComputerBook, _ hello: ComputerHello, _ now: Int) {
        book.meets(hello.computer, "p-1", typed: false)
        let joined = book.connected(hello.computer, "p-1", hello, now: now)
        #expect(joined)
    }

    private func standing(_ j: JSON?) throws -> Standing {
        let until = j?["until"]?.count, seconds = j?["seconds"]?.count
        switch j?["type"]?.text {
        case "noNetwork": return .noNetwork
        case "removed": return .removed(until: until)
        case "visitOver": return .visitOver
        case "waiting": return .waiting
        case "connectAgain": return .connectAgain
        case "keyShut": return .keyShut
        case "off": return try .off(uninstalled: #require(j?["uninstalled"]?.flag))
        case "paused": return .paused(until: until)
        case "away": return try .away(since: #require(j?["since"]?.count))
        case "noAi": return .noAi
        case "gettingReady": return .gettingReady(seconds: seconds)
        case "noRoom": return .noRoom
        case "switchedOff": return .switchedOff
        case "busy": return try .busy(before: #require(j?["before"]?.count), seconds: seconds)
        default: return try #require(j?["type"]?.text == "ready" ? .ready : nil)
        }
    }

    @Test func whatTheComputerSaidDecidesHowItStands() throws {
        let base = try vector("standing"), now = try #require(base["now"]?.count), cases = try #require(base["cases"]?.items)
        #expect(cases.count == 53)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            var book = ComputerBook()
            try paired(&book, hello(base, nil), now)
            let heard = (c["noState"] == nil ? [JSON.obj(("type", .string("state")))] : []) + (c["heard"]?.items ?? [])
            for h in heard { _ = try book.hears(id, live(base, h, c["state"]), now: now) }
            let known = try #require(book[id])
            let stands = try Standing.of(known, network: c["network"]?.flag ?? true, connected: c["connected"]?.flag ?? true,
                                         turn: c["turn"].map { try decoded(ComputerTurn.self, $0) }, key: c["key"]?.text.map { $0 == "gone" ? .gone : .notNow } ?? .there, now: now)
            #expect(try stands == standing(c["standing"]), name)
            #expect(stands.question.rawValue == c["question"]?.text, name)
            #expect(stands.kept.rawValue == c["kept"]?.text, name)
            let line = ComputerWords.line(stands, name: known.name, ownAi: c["ownAi"]?.flag ?? true, now: now, zone: .gmt)
            #expect(line.map { [$0.title, $0.rest] } == c["line"]?.items?.compactMap(\.text), name)
            #expect(ComputerWords.setting([stands]) == .init(value: c["setting"]?.text ?? "none", amber: c["amber"] != nil), name)
        }
    }

    @Test func thatAnAiIsOffIsNewsOnlyAsLongAsItIsOff() throws {
        let base = try vector("standing"), cases = try #require(base["news"]?.items), usual = try #require(base["state"])
        #expect(cases.count == 20)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            let said = JSON.obj(("n", c["n"] ?? .int(12)), ("at", .int(1)), ("news", c["news"] ?? .null))
            let news = try #require(ContractReading.read(ComputerNumbered.self, said.encoded), name)
            let state = c["noState"] == nil ? ContractReading.read(ComputerState.self, laid(usual, c["state"]).encoded) : nil
            #expect((state == nil) == (c["noState"] != nil), name)
            #expect(ContractRules.isStillNews(news, state) == c["still"]?.flag, name)
        }
    }

    /// It must not count as an AI that is ready, and the rest of the state is still read.
    @Test func anAiInAWordOfALaterContractIsNobody() throws {
        let base = try #require(vector("standing")["state"])
        func ai(_ type: String) -> ComputerState? {
            ContractReading.read(ComputerState.self, laid(base, .obj(("ai", .obj(("state", .obj(("type", .string(type)))))))).encoded)
        }
        #expect(ai("switchedOff")?.ai.state == .switchedOff)
        #expect(ai("later")?.ai.state == .nobody)
    }

    @Test func aQuestionIsSentAgainOnlyWhenItNeverCame() throws {
        let doc = try vector("refusals"), cases = try #require(doc["refusals"]?.items), ids = try #require(doc["ids"]?.items)
        #expect(cases.count == 27 && ids.count == 10)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? ""), got = try Refusal.read(#require(c["body"]?.text))
            #expect(got?.why.rawValue == c["refusal"]?["why"]?.text, name)
            #expect(got?.seconds == c["refusal"]?["seconds"]?.count && got?.until == c["refusal"]?["until"]?.count, name)
            #expect(got?.repeat?.rawValue == c["repeat"]?.text && got?.code?.rawValue == c["code"]?.text, name)
            #expect(got.flatMap { ComputerWords.notAnswered($0.why, name: nil) } == c["says"]?.text, name)
        }
        for c in ids { #expect(try RequestId.fits(#require(c["id"]?.text)) == c["fits"]?.flag, "\(c)") }
        #expect(RequestId.fits(RequestId.new()))
    }

    @Test func theRowInSettingsCountsTheComputers() {
        #expect(ComputerWords.setting([]) == .init(value: "Not connected"))
        #expect(ComputerWords.setting([.ready, .removed(until: nil)]) == .init(value: "2 computers"))
    }

    @Test func theBookKeepsWhatEachMessageChanges() throws {
        let base = try vector("standing"), cases = try #require(vector("book")["cases"]?.items)
        #expect(cases.count == 32)
        for c in cases {
            var book = ComputerBook()
            for (i, s) in (c["steps"]?.items ?? []).enumerated() {
                let name = Comment(rawValue: "\(c["name"]?.text ?? ""), step \(i + 1)"), at = s["at"]?.count ?? 0
                var news: Int?
                let line = s["line"]?.text ?? id, pairing = s["pairing"]?.text ?? "p-1"
                if let h = s["in"] { try paired(&book, hello(base, h), at) }
                else if let how = s["meets"]?.text { book.meets(line, pairing, typed: how == "typed") }
                else if s["theyMatch"] != nil { book.theyMatch(id, pairing, now: at) }
                else if s["unmet"] != nil { book.unmet(id) }
                else if let h = s["connected"] { try book.connected(line, pairing, hello(base, h), now: at) }
                else if let h = s["hello"] { let h = try hello(base, h); book.hears(s["line"]?.text ?? h.computer, h, now: at) }
                else if let l = s["live"] { news = try book.hears(id, live(base, l, s["state"]), now: at).map { Int($0.n) } }
                else if let n = s["shown"]?.count { book.shown(id, news: n) }
                else if let w = s["sees"]?.text { book.sees(id, service: w) }
                else if let w = s["missing"]?.text { book.missing(id, work: w, now: at) }
                else if let w = s["told"]?.text { book.told(id, work: w) }
                else if let w = s["stored"]?.text { book.stored(id, work: w) }
                else { #expect(s["without"] != nil, name); book.remove(id) }
                if let want = s["news"] { #expect(news == want.count, name) }
                if let want = s["computers"]?.count { #expect(book.computers.count == want, name) }
                if let want = s["replaces"]?.flag { #expect(book.met.first?.replaces == want, name) }
                if let want = s["met"]?.count { #expect(book.met.count == want, name) }
                for f in s["computer"]?.fields ?? [] {
                    let known = try #require(book[s["of"]?.text ?? id], name)
                    let got: String? = switch f.key {
                    case "name": known.name
                    case "seen": "\(known.seen)"
                    case "open": known.ends.sorted { $0.key < $1.key }.map { "\($0.key) \($0.value.work)" }.joined(separator: ", ")
                    case "gaveUp": known.gaveUp.sorted { $0.key < $1.key }.map { "\($0.key) \($0.value.work)" + ($0.value.told ? " told" : "") }.joined(separator: ", ")
                    case "contact": "\(known.contact)"
                    case "access": switch known.access { case .in: "in"; case .waiting: "waiting"; case .removed: "removed"; case .visitOver: "visitOver"; case .unknown: "unknown" }
                    case "goodbye": known.goodbye?.rawValue
                    case "ways": known.ways?.joined(separator: " ")
                    case "services": known.services.sorted().joined(separator: " ")
                    case "state": "\(known.state != nil)"
                    case "works": known.state?.works.map { w in "\(w.work) \(w.state == .going ? "going" : "failed")" }.joined(separator: ", ")
                    default: "no such field"
                    }
                    #expect(got == f.value.word, name)
                }
            }
        }
    }

    // MARK: The switch

    @Test func itIsOffUntilAnAddressIsGiven() {
        #expect(!ComputerSwitch.on)
        #expect(ComputerBuild.address(nil) == nil && ComputerBuild.address(" / ") == nil)
        #expect(ComputerBuild.address(" http://127.0.0.1:5185/ ") == "http://127.0.0.1:5185")
    }

    /// The unit tests run on debug builds, so what a release build leaves out is checked in its sources.
    @Test func aReleaseBuildCannotSwitchItOn() throws {
        let app = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../Caboose").standardizedFileURL
        let files = try #require(FileManager.default.enumerator(at: app, includingPropertiesForKeys: nil)).compactMap { $0 as? URL }.filter { $0.pathExtension == "swift" }
        #expect(files.count > 100)
        var asks: [String] = [], debug = 0
        for f in files {
            let all = try String(contentsOf: f, encoding: .utf8), shipped = Self.release(all)
            for word in ["CABOOSE_COMPUTER_DOOR", "PlainLine", "plain/connect", "127.0.0.1:5185"] {
                #expect(!shipped.contains(word), "\(f.lastPathComponent) names \(word)")
                if all.contains(word) { debug += 1 }
            }
            if shipped.contains("ComputerBuild.door") { asks.append(f.lastPathComponent) }
        }
        #expect(debug >= 3)
        #expect(asks == ["ComputerSwitch.swift"])
        #expect(try Self.release(String(contentsOf: app.appending(path: "Computer/ComputerSwitch.swift"), encoding: .utf8)).contains("static let door: String? = nil"))
    }

    /// The lines that a release build compiles, without comments.
    private static func release(_ source: String) -> String {
        var open: [Bool?] = [], kept: [Substring] = []
        for line in source.split(separator: "\n") {
            let l = line.trimmingCharacters(in: .whitespaces)
            if l.hasPrefix("#if") { open.append(l == "#if DEBUG" ? false : l == "#if !DEBUG" ? true : nil) }
            else if l.hasPrefix("#else"), let last = open.popLast() { open.append(last.map { !$0 }) }
            else if l.hasPrefix("#endif") { _ = open.popLast() }
            else if !open.contains(false), !l.hasPrefix("//") { kept.append(line) }
        }
        return kept.joined(separator: "\n")
    }
}
