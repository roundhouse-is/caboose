import CryptoKit
import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// The contract with a computer against the vectors of the desktop project, which the Android app reads too.
@MainActor struct ContractTests {
    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }

    /// A missing field means the same as null, and the order of fields means nothing.
    private func meaning(_ j: JSON) -> JSON {
        switch j {
        case .object(let f): .object(f.filter { $0.value != .null }.map { .init($0.key, meaning($0.value)) }.sorted { $0.key < $1.key })
        case .array(let a): .array(a.map(meaning))
        default: j
        }
    }

    private func withMore(_ j: JSON) -> JSON {
        switch j {
        case .object(let f): .object(f.map { .init($0.key, withMore($0.value)) } + [.init("notKnownYet", .obj(("a", .int(1))))])
        case .array(let a): .array(a.map(withMore))
        default: j
        }
    }

    private func written<T: Codable>(_ type: T.Type, _ j: JSON) throws -> JSON {
        let data = try JSONEncoder().encode(JSONDecoder().decode(type, from: Data(j.encoded.utf8)))
        return try #require(JSON.parse(String(decoding: data, as: UTF8.self)))
    }

    private let types: [String: any Codable.Type] = [
        "Answered": ComputerAnswered.self, "Called": ComputerCalled.self, "Fault": ComputerFault.self, "Hello": ComputerHello.self,
        "Live": ComputerLive.self, "Numbered": ComputerNumbered.self, "State": ComputerState.self, "TerminalPiece": ComputerTerminalPiece.self, "ScreenPiece": ComputerScreenPiece.self,
    ]

    @Test func everyExampleIsReadAndWrittenWithTheSameMeaning() throws {
        let all = try #require(vector("wire").fields)
        #expect(Set(all.map(\.key)) == Set(types.keys))
        #expect(all.reduce(0) { $0 + ($1.value.items?.count ?? 0) } >= 174)
        for f in all {
            let type = try #require(types[f.key])
            for (i, e) in (f.value.items ?? []).enumerated() { #expect(try meaning(written(type, e)) == meaning(e), "\(f.key) \(i)") }
        }
    }

    @Test func aFieldThatIsNotKnownYetIsIgnored() throws {
        for f in try #require(vector("wire").fields) {
            let type = try #require(types[f.key])
            for (i, e) in (f.value.items ?? []).enumerated() { #expect(try meaning(written(type, withMore(e))) == meaning(e), "\(f.key) \(i)") }
        }
    }

    private func read<T: Codable>(_ type: T.Type, _ j: JSON) throws -> JSON {
        let it = try #require(ContractReading.read(type, j.encoded)), data = try JSONEncoder().encode(it)
        return try #require(JSON.parse(String(decoding: data, as: UTF8.self)))
    }

    @Test func numbersAndNamesAreMadeFitWhenTheyAreRead() throws {
        let doc = try vector("reading"), texts = try #require(doc["texts"]?.items), messages = try #require(doc["messages"]?.items)
        #expect(texts.count == 11 && messages.count == 12)
        for c in texts {
            #expect(ComputerText.clean(c["given"]?.text ?? "", c["most"]?.text == "name" ? ComputerText.name : ComputerText.file) == c["clean"]?.text, "\(c.encoded)")
        }
        for c in messages {
            let type = try #require(types[c["type"]?.text ?? ""]), given = try #require(c["given"]), want = try #require(c["want"])
            #expect(try meaning(read(type, given)) == meaning(want), "\(c["name"]?.text ?? "")")
        }
        // What the computer says in earnest stays as it is.
        for f in try #require(vector("wire").fields) where f.key != "Called" {
            let type = try #require(types[f.key])
            for (i, e) in (f.value.items ?? []).enumerated() { #expect(try meaning(read(type, e)) == meaning(e), "\(f.key) \(i)") }
        }
        #expect(ComputerPick(folder: "f-1", path: "a\u{202E}\n.jpg").shown == "a .jpg")
    }

    @Test func anIdOfAnotherFormGoesNowhere() {
        #expect(ContractRules.answerPath("q-1") == "answer/q-1" && ContractRules.parcelPath("p-1") == "parcel/p-1")
        for id in ["../state", "q-1?from=0", "q|1", ""] {
            #expect(ContractRules.answerPath(id) == nil && ContractRules.parcelPath(id) == nil, "\(id)")
            #expect(ContractRules.pickText(computer: id, list: "a-1", file: "a-1") == nil && ContractRules.pickText(computer: "a-1", list: id, file: "a-1") == nil)
            #expect(ContractRules.pickText(computer: "a-1", list: "a-1", file: id) == nil)
        }
    }

    /// The computer leaves out what a later contract added, so such a message is an error and not something to guess at.
    @Test func aCaseThatIsNotKnownYetIsRefused() {
        for e in [#"{"type":"later"}"#, #"{"type":"news","content":{"n":1,"at":1,"news":{"type":"later"}}}"#] {
            #expect(throws: DecodingError.self) { try JSONDecoder().decode(ComputerLive.self, from: Data(e.utf8)) }
        }
        #expect(throws: DecodingError.self) { try JSONDecoder().decode(ComputerFault.self, from: Data(#"{"why":"later"}"#.utf8)) }
        // The whole answer is lost with it, also its id.
        #expect(throws: DecodingError.self) {
            try JSONDecoder().decode(ComputerAnswered.self, from: Data(#"{"id":"k-1","result":{"type":"fault","content":{"why":"later"}}}"#.utf8))
        }
    }

    /// The live line is read away from the screen, so nothing here may belong to the main actor.
    @Test func itIsReadAwayFromTheMainActor() async throws {
        let e = try #require(vector("wire")["Live"]?.items?.first).encoded
        let same = try await Self.readsTwice(e)
        #expect(same)
    }

    @concurrent private nonisolated static func readsTwice(_ e: String) async throws -> Bool {
        let first = try JSONDecoder().decode(ComputerLive.self, from: Data(e.utf8))
        return try Set([first, JSONDecoder().decode(ComputerLive.self, from: JSONEncoder().encode(first))]).count == 1
    }

    /// So no call is overlooked that has to be asked about first. Swift cannot name them all, so the examples do.
    @Test func ofEachCallItIsSaidWhetherItChangesSomething() throws {
        let doc = try vector("changes"), said = ["changes", "changesNothing"].flatMap { doc[$0]?.items ?? [] }.compactMap(\.text)
        let calls = Set(try #require(vector("wire")["Called"]?.items).compactMap { $0["call"]?["type"]?.text })
        #expect(calls.count > 20 && calls.isSubset(of: said) && Set(said).count == said.count)
    }

    /// A size over 4 GB must come back whole.
    @Test func aLargeFileKeepsItsSize() throws {
        func sizes(_ j: JSON) -> [Int] {
            (j.fields ?? []).flatMap { ($0.key == "bytes" ? [$0.value.count].compactMap(\.self) : []) + sizes($0.value) } + (j.items ?? []).flatMap(sizes)
        }
        let largest = try #require(sizes(vector("wire")).max())
        #expect(largest > Int(UInt32.max))
        let item = ComputerItem(name: "Film.mov", path: "Film.mov", files: nil, bytes: Int64(largest), changed: 1_798_000_000)
        #expect(try JSONDecoder().decode(ComputerItem.self, from: JSONEncoder().encode(item)) == item)
    }

    /// What the computer promises to keep to. The phone asks for no more, and the examples have no more.
    @Test func noListIsLongerThanItsLimit() throws {
        let doc = try vector("limits")
        #expect(doc["calls"]?.items?.map { "\($0["call"]?.text ?? "") \($0["files"]?.count ?? 0) \($0["why"]?.text ?? "null")" }
            == ["deleteOwn 500 null", "deleteOwn 501 tooMany", "start 500 null", "start 501 tooMany", "lookInto 500 null", "lookInto 501 tooMany"])
        #expect(doc["lists"]?.fields?.count == 10)
        let works = try #require(vector("wire")["State"]?.items).map { try JSONDecoder().decode(ComputerState.self, from: Data($0.encoded.utf8)).works.count }
        #expect(try (1...(#require(doc["lists"]?["State.works"]?.count))).contains(works.max() ?? 0))
    }

    @Test func aTypedCodeIsReadInEverySpelling() throws {
        let cases = try #require(vector("code").items)
        #expect(cases.count == 10)
        for c in cases { #expect(ContractRules.typedCode(c["typed"]?.text ?? "none") == c["code"]?.text, "\(c)") }
        #expect(ContractRules.typedCode("4F9K 22XQ 8Nß") == nil)
    }

    @Test func bothSidesUseTheHighestCommonContract() throws {
        let cases = try #require(vector("versions").items)
        #expect(cases.count == 5)
        for c in cases {
            func side(_ name: String) throws -> ComputerVersions { try JSONDecoder().decode(ComputerVersions.self, from: Data(#require(c[name]).encoded.utf8)) }
            let want: CommonContract = if let n = c["contract"]?.count { .use(n) } else { try .update(#require(ComputerWhy(rawValue: c["update"]?.text ?? ""))) }
            #expect(try ContractRules.common(phone: side("phone"), computer: side("computer")) == want, "\(c)")
        }
    }

    @Test func aSignedPickFitsOnlyItsOwnFile() throws {
        let doc = try vector("pick"), cases = try #require(doc["cases"]?.items)
        let der = try #require(Data(base64Encoded: doc["public"]?.text ?? "")), key = try P256.Signing.PublicKey(derRepresentation: der)
        #expect(cases.map { $0["fits"]?.flag } == [true, false, false, false, false])
        for c in cases {
            let text = try #require(ContractRules.pickText(computer: c["computer"]?.text ?? "", list: c["list"]?.text ?? "", file: c["file"]?.text ?? ""))
            #expect(text == c["text"]?.text)
            let proof = try P256.Signing.ECDSASignature(derRepresentation: #require(Data(base64Encoded: c["proof"]?.text ?? "")))
            #expect(key.isValidSignature(proof, for: Data(text.utf8)) == c["fits"]?.flag, "\(c)")
        }
        // A key made here has the same form as the invented one: the same first bytes, then 64 of its own.
        let own = P256.Signing.PrivateKey().publicKey.derRepresentation
        #expect(own.count == 91 && own.prefix(27) == der.prefix(27))
    }
}
