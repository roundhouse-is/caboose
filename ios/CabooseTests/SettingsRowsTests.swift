import Foundation
import Testing
@testable import Caboose

struct SettingsRowsTests {
    private struct Doc: Decodable {
        struct Expect: Decodable {
            struct Top: Decodable { let id: String; let title: String; let value: String; let amber: Bool }
            let top: [Top]
            let more: [String]
            let moreValue: String
            let moreAmber: Bool
        }
        struct Case: Decodable { let id: String; let input: SettingsRows.Input; let expect: Expect }
        let cases: [Case]
    }

    @Test func settingsRowsFollowTheSharedCases() throws {
        final class Here {}
        let url = try #require(Bundle(for: Here.self).url(forResource: "settings-rows", withExtension: "json"))
        let doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: url))
        for c in doc.cases {
            let got = SettingsRows.result(c.input)
            #expect(got.top.map(\.id) == c.expect.top.map(\.id), "\(c.id): top ids")
            #expect(got.top.map(\.title) == c.expect.top.map(\.title), "\(c.id): top titles")
            #expect(got.top.map(\.value) == c.expect.top.map(\.value), "\(c.id): top values")
            #expect(got.top.map(\.amber) == c.expect.top.map(\.amber), "\(c.id): top amber")
            #expect(got.more.map(\.title) == c.expect.more, "\(c.id): more rows")
            #expect(got.moreValue == c.expect.moreValue, "\(c.id): more value")
            #expect(got.moreAmber == c.expect.moreAmber, "\(c.id): more amber")
        }
    }
}
