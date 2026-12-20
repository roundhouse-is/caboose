import Foundation
import Testing
@testable import Caboose

/// The row kinds, their fields and what a folder shows of them, as recipes.json says. The same as `RowKindsTest` of the Android app.
@MainActor struct RowKindsTests {
    private func numbers(_ a: [JSON]) -> [FolderEntry] {
        a.enumerated().map { i, o in
            var e = FolderEntry(kind: .number, label: o["label"]?.text ?? "", words: "", quote: "", mail: 1, at: Date(milliseconds: o["at"]?.count ?? 0))
            e.id = i + 1; e.value = o["value"]?.text ?? ""; e.doubt = FolderEntry.Doubt(rawValue: o["doubt"]?.text ?? ""); e.confirmed = o["confirmed"]?.flag ?? false
            return e
        }
    }

    @Test func everyRowKindHasTheFieldsAndVisibilityOfTheSharedTable() throws {
        let kinds = try #require(try vectors("recipes")["kinds"])
        let want = try #require(kinds.fields).map { k in "\(k.key): " + (k.value.fields ?? []).map { "\($0.key)=\($0.value.text ?? "")" }.joined(separator: " ") }
        #expect(RowKinds.all.map { k in "\(k.kind): " + k.fields.map { "\($0.key)=\($0.value.rawValue)" }.joined(separator: " ") } == want)
    }

    @Test func aRecipeMovesAFieldOnlyTowardsLess() throws {
        for c in try #require(try vectors("recipes")["lower"]?.items) {
            let to = try #require(Seen(rawValue: c["to"]?.text ?? ""))
            #expect(RowKinds.lower(c["kind"]?.text ?? "", c["field"]?.text ?? "", to: to) == c["ok"]?.flag, "\(c["why"]?.text ?? "")")
        }
    }

    @Test func onlyRowFieldsAreNumbersOnTop() throws {
        for c in try #require(try vectors("recipes")["keys"]?.items) {
            #expect(RowKinds.key(numbers(c["numbers"]?.items ?? [])).map(\.value) == (c["key"]?.items ?? []).compactMap(\.text), "\(c["id"]?.text ?? "")")
        }
    }

    @Test func aWarningFieldSpeaksInTheRowOnlyWhenItIsWrong() throws {
        for c in try #require(try vectors("recipes")["warnings"]?.items) {
            #expect(RowKinds.warnings(numbers(c["numbers"]?.items ?? [])) == (c["warnings"]?.items ?? []).compactMap(\.text), "\(c["id"]?.text ?? "")")
        }
    }
}
