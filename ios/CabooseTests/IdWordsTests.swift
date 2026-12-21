import Foundation
import Testing
@testable import Caboose

/// Ids in words, from the cases in `id_words.json`, which the Android app runs too.
struct IdWordsTests {
    @Test func idsReadAsNames() throws {
        let doc = try vectors("id_words")
        let names = Dictionary(uniqueKeysWithValues: (doc["names"]?.fields ?? []).map { ($0.key, $0.value.text ?? "") })
        for c in doc["cases"]?.items ?? [] { #expect(IdWords.plain(c["text"]!.text!, names) == c["shown"]!.text!, "\(c["about"]!.text!)") }
        for c in doc["values"]?.items ?? [] { #expect(IdWords.plain(c["text"]!.text!, names, values: true) == c["shown"]!.text!, "\(c["about"]!.text!)") }
    }

    @Test func aMailInAResultGivesItsSubject() throws {
        let f = try #require(try vectors("id_words")["fence"])
        #expect(IdWords.subjects([f["result"]!.text!, "No mail found."]) == [f["id"]!.text!: f["subject"]!.text!])
    }

    @Test func onlyValuesWithSomethingInThemAreShown() {
        let a = JSON.parse(#"{"action":"add","name":"","words":" ","mail":"1-i12345","all":false,"ids":[],"more":{},"none":null,"count":0}"#)!
        #expect(ToolWords.values(a) == "Action: add\nMail: 1-i12345\nCount: 0")
    }
}
