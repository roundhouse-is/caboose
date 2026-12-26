@testable import Caboose
import Foundation
import Testing

/// The words of a half hour against the time of a call. Shared with the Android app.
struct ClockWordsTests {
    private final class Here {}
    private func vectors(_ name: String) throws -> JSON {
        let url = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json"))
        return try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }
    private func minutes(_ s: String) -> Int { let p = s.split(separator: ":").compactMap { Int($0) }; return p[0] * 60 + p[1] }

    @Test func aHalfHourInWordsIsHeldAgainstTheCall() throws {
        let v = try vectors("clock-words")
        for c in try #require(v["cases"]?.items) {
            let got = ClockWords.doubt(c["say"]?.text ?? "", minutes(c["at"]?.text ?? ""))
            if let w = c["words"]?.text { #expect(got?.hasPrefix("Not set yet: the user wrote \"\(w)\". On a clock that is \(c["time"]?.text ?? ""), and this call") == true, "\(c.encoded): \(got ?? "nothing")") }
            else { #expect(got == nil, "\(c.encoded)") }
        }
        #expect(ClockWords.doubt("Um halb acht abends", minutes("20:30")) == v["told"]?.text)
    }
    @Test func theTimeOfACallIsFoundInItsArguments() throws {
        let v = try vectors("clock-words")
        for c in try #require(v["calls"]?.items) {
            let at = c["at"]?.text ?? ""
            #expect(ClockWords.at(c["args"]!) == (at.isEmpty ? nil : minutes(at)), "\(c.encoded)")
        }
    }
}
