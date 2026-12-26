@testable import Caboose
import Foundation
import Testing

/// The shared cases of `folder-add.json`, which the Android app runs too.
@MainActor struct FolderAddTests {
    private struct Doc: Decodable { let words: [String: [String]], cases: [Case] }
    private struct Case: Decodable {
        let name: String, kind: String, only: String?, page: String?, state: String?, mail: Bool?, locked: Bool?, pack: Bool?, was: [String: String], rows: [String]
        var groups: [[FolderAdd]] {
            FolderAdd.rows(kind: kind, page: page.map { $0 == "order" ? .order : $0 == "person" ? .person : .shopping }, state: state.flatMap(Folder.State.init) ?? .kept, locked: locked == true, mail: mail == true, pack: pack == true)
        }
    }
    private final class Here {}
    private func cases() throws -> [Case] { try doc().cases.filter { $0.only ?? "iphone" == "iphone" } }
    private func doc() throws -> Doc {
        try JSONDecoder().decode(Doc.self, from: Data(contentsOf: #require(Bundle(for: Here.self).url(forResource: "folder-add", withExtension: "json"))))
    }

    @Test func eachKindOfFolderOffersItsRows() throws {
        for c in try cases() { #expect(c.groups.map { $0.map(\.rawValue) }.joined(separator: ["|"]).map { $0 } == c.rows, "\(c.name)") }
    }
    @Test func noWayToAddIsLost() throws {
        for c in try cases() { for (way, row) in c.was { #expect(c.groups.joined().contains { $0.rawValue == row }, "\(c.name): \(way)") } }
    }
    @Test func theWordsAreThoseOfTheOtherPhone() throws {
        #expect(try doc().words == Dictionary(uniqueKeysWithValues: FolderAdd.allCases.map { ($0.rawValue, [$0.label, $0.note]) }))
    }
}
