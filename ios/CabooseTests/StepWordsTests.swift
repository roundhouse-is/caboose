import Foundation
import Testing
@testable import Caboose

@MainActor struct StepWordsTests {
    @Test func aStepReadsAsASentence() throws {
        let v = try vectors("step-words")
        let names = Dictionary(uniqueKeysWithValues: try #require(v["names"]?.fields).map { ($0.key, $0.value.text ?? "") })
        let cases = try #require(v["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let tool = try #require(c["tool"]?.text), args = try #require(c["args"]).encoded, say = c["say"]?.text ?? ""
            #expect(StepWords.say(tool, args, done: true, names: names, acted: c["acted"]?.flag != false) == c["done"]?.text, "\(say)")
            if let going = c["going"]?.text { #expect(StepWords.say(tool, args, done: false, names: names) == going, "\(say)") }
        }
    }

    @Test func everyBuiltInToolHasWordsOrNeedsNone() {
        let bare = Tools.all.map(\.name).filter { !StepWords.known($0) }
        #expect(bare.isEmpty, "no words for \(bare)")
    }

    /// It may have been done or not. Such a step of a folder had no words but its result.
    @Test func aStepSavedBeforeTheReceiptsKeepsItsWords() {
        let args = #"{"action":"note","words":"They call on Friday"}"#
        var s = Step(id: "1", tool: "folder", arguments: args, state: .done)
        #expect(s.about([:]) == "")
        s.acted = false
        #expect(s.about([:]) == "Asked to note \"They call on Friday\"")
    }

    @Test func aScriptStaysInSight() {
        let s = Step(id: "1", tool: CodeRun.name, arguments: #"{"code":"print(1)","file":"sums.csv"}"#, state: .done)
        #expect(s.about([:]) == "Ran a program on \"sums.csv\"\nprint(1)")
    }
}
