import Foundation
import Testing
@testable import Caboose

/// Both phones say the same of what they lack, see `computer/lacks.json`.
struct PhoneLacksTests {
    private func file(_ name: String) throws -> JSON {
        let url = try #require(Bundle(for: Marker.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }
    private final class Marker {}
    private func words(_ j: JSON?) -> [String]? { j?.items?.compactMap(\.text) }

    @Test func whatAPhoneLacks() throws {
        let lacks = try file("lacks"), cases = try #require(lacks["cases"]?.items)
        #expect(cases.count == 12)
        for c in cases {
            let services = (c["services"]?.items ?? []).map { s in Dictionary(uniqueKeysWithValues: PhoneLacks.all.compactMap { job in s[job]?.flag.map { (job, $0) } }) }
            #expect(PhoneLacks.of(services, shared: (c["shared"]?.items ?? []).map { words($0).map(Set.init) }) == words(c["lacks"]), "\(c["case"]?.text ?? "")")
        }
    }
    /// What a computer shared counts also while it is off, so that a phone whose other computer sleeps does not have a model fetched for nothing.
    @Test func aComputerThatIsAway() throws {
        let lacks = try file("lacks"), cases = try #require(lacks["away"]?.items), now = 1_000_000_000
        #expect(cases.count == 9)
        for c in cases {
            let reach: ComputerDesk.Reach = switch c["reach"]?.text { case "asking": .asking; case "here": .here; default: .notHere }
            let days = try #require(c["days"]?.encoded), heard = try #require(Int(days))
            #expect(PhoneLacks.counts(said: words(c["said"]).map(Set.init), kept: words(c["kept"]).map(Set.init), reach, contact: now - heard * Since.day, now: now) == words(c["counts"]).map(Set.init), "\(c["case"]?.text ?? "")")
        }
    }
    @Test func whatTheListOfAServerSays() throws {
        let file = try file("lacks")
        for c in try #require(file["lists"]?.items) {
            let a = try app([home])
            switch c["list"]?.text {
            case "empty": a.states.set(url, list: ModelList(models: [], url: url))
            case "none": a.states.set(url, list: list([], kinds: false))
            case "chat": a.states.set(url, list: list([chat()]))
            default: break
            }
            #expect(lacks(a) == words(c["lacks"]), "\(c["case"]?.text ?? "")")
        }
    }
    @Test func theLanguageIsThatOfThePerson() throws {
        let lacks = try file("lacks")
        for c in try #require(lacks["languages"]?.items) { #expect(PhoneLacks.language(c["setting"]?.text ?? "", phone: c["phone"]?.text ?? "") == c["tag"]?.text) }
    }

    // MARK: What each server of the settings does

    private let url = "https://a.example"
    private func app(_ servers: [ModelServer]) throws -> AppModel {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        a.settings.servers = servers
        if !servers.isEmpty { a.settings = a.settings.choosing(.chat, "m", on: servers[0].id) }
        return a
    }
    private var home: ModelServer { ModelServer(id: "a", url: url) }
    private func chat(_ vision: Bool? = false) -> ServerModel { ServerModel(id: "m", vision: vision) }
    private func list(_ models: [ServerModel], kinds: Bool = true) -> ModelList { ModelList(models: models, kinds: kinds, roundhouse: false, url: url) }
    private func lacks(_ a: AppModel) -> [String]? { PhoneLacks.of(a.services, shared: [[]]) }
    private func all(but: String...) -> [String] { PhoneLacks.all.filter { !but.contains($0) } }

    @Test func nothingIsSetUp() throws { #expect(lacks(try app([])) == PhoneLacks.all) }

    @Test func aHomeServerForChatsAlone() throws {
        let a = try app([home])
        #expect(lacks(a) == nil, "the list has not loaded")
        a.states.set(url, list: list([chat()])); #expect(lacks(a) == all(but: "chat"))
        a.states.set(url, list: list([chat(nil)])); #expect(lacks(a) == all(but: "chat", "photos"), "not known is not lacking")
        a.states.set(url, list: list([chat(nil)], kinds: false)); #expect(lacks(a) == all(but: "chat", "photos"), "only names, so nobody was named for the rest")
    }

    @Test func eachKindOfModelTakesItsWordAway() throws {
        let a = try app([home])
        for (word, m) in [("hearing", ServerModel(id: "h", kind: "audio")), ("speaking", ServerModel(id: "s", kind: "speech")), ("decisions", ServerModel(id: "d", kind: "decision", decision: true)), ("search", ServerModel(id: "e", kind: "embedding"))] {
            a.states.set(url, list: list([chat(), m])); #expect(lacks(a) == all(but: "chat", word), "\(word)")
        }
    }

    @Test func aServerWithAJobIsWaitedFor() throws {
        let a = try app([home, ModelServer(id: "b", url: "https://b.example")])
        a.states.set(url, list: list([chat()])); #expect(lacks(a) == all(but: "chat"), "a server without a job is never asked")
        a.settings = a.settings.choosing(.speak, "", on: "b"); #expect(lacks(a) == nil)
    }

    @Test func aServerWhoseKeyWasRefusedIsStillThere() throws {
        var s = home; s.needsKey = true
        let a = try app([s])
        a.states.set(url, list: list([chat(), ServerModel(id: "s", kind: "speech")])); a.states.set(url, link: .refused)
        #expect(lacks(a) == all(but: "chat", "speaking"))
    }

    @Test func theComputerIsNoService() throws {
        let only = try app([]); only.settings = ComputerAsServer.chosen(only.settings, "c-1", "Studio")
        #expect(lacks(only) == PhoneLacks.all, "the chats run there, and the word stays")
        let also = try app([home]); also.states.set(url, list: list([chat()])); also.settings = ComputerAsServer.chosen(also.settings, "c-1", "Studio")
        #expect(lacks(also) == all(but: "chat"), "the server of before is set up")
    }

    // MARK: What a computer shares

    /// A state as the computer sends it, with these services, and who does the chats and reads aloud.
    private func state(_ services: String, _ by: String, aloud: String = #"{"type":"nobody"}"#) throws -> ComputerState {
        let standing = try file("standing"), text = try #require(standing["state"]).encoded
        var all = try #require(JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any]), ai = try #require(all["ai"] as? [String: Any])
        func read(_ t: String) throws -> Any { try JSONSerialization.jsonObject(with: Data(t.utf8)) }
        for k in ["photos", "voice"] { ai[k] = ["type": "nobody"] }
        ai["decisions"] = nil; ai["search"] = nil; ai["answers"] = try read(by); ai["aloud"] = try read(aloud)
        all["ai"] = ai; all["services"] = try read(services)
        let said = String(decoding: try JSONSerialization.data(withJSONObject: all), as: UTF8.self)
        return try #require(ContractReading.read(ComputerState.self, said))
    }

    @Test func aServiceAddedThereCountsAndItsOwnAiDoesNot() throws {
        func view(_ reach: ComputerDesk.Reach, _ state: ComputerState?, access: ComputerStanding = .in) -> ComputerDesk.View {
            var known = KnownComputer(id: "c-1", pairing: "p-1"); known.access = access; known.state = state
            return ComputerDesk.View(computer: known, key: .there, reach: reach)
        }
        let row = #"{"service":"4","name":"Example AI","whose":{"type":"yours"},"signedIn":false,"used":true}"#, by = #"{"type":"service","content":{"service":"4"}}"#, own = #"{"type":"computer"}"#
        let service = try state("[\(row)]", by), itself = try state("[]", own, aloud: own)
        let ended = try state("[\(row.dropLast()),\"ended\":\"noCredit\"}]", own, aloud: own)
        #expect(PhoneLacks.shared(view(.here, service)) == ["chat"])
        #expect(PhoneLacks.shared(view(.here, itself)) == [])
        #expect(PhoneLacks.shared(view(.here, ended)) == ["chat"], "it does not answer now, and the computer steps in")
        #expect(PhoneLacks.shared(view(.asking, nil)) == nil, "not said yet")
        let now = 100 * Since.day
        func off(_ shares: Set<String>?, _ contact: Int) -> Set<String>? {
            var known = KnownComputer(id: "c-1", pairing: "p-1"); known.shares = shares; known.contact = contact
            return PhoneLacks.shared(ComputerDesk.View(computer: known, key: .there, reach: .notHere), now: now)
        }
        #expect(off(["chat"], 0) == ["chat"], "one that is off counts as it was")
        #expect(off(nil, now) == nil, "connected a moment ago")
        #expect(off(nil, 0) == [], "not seen for long")
        #expect(PhoneLacks.shared(view(.here, service, access: .visitOver)) == [], "one that let this phone out")
    }
}
