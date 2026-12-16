import Testing
@testable import Caboose

/// The speech engine of iOS itself, in the simulator too. On a busy GitHub Mac it stalled for minutes, which tests iOS and not Caboose, so a
/// push skips this suite, see docs/contribution/ci.md. A run by hand and one on a Mac have it. `WhoSpeaksTests` covers what Caboose does when
/// the engine stalls.
@MainActor @Suite struct PhoneEngineTests {
    @Test func iOSMakesSound() async throws {
        let p = PhoneVoice()
        await p.look()
        guard let voices = p.voices else { Issue.record("the iOS speech engine did not answer within \(Int(p.patience.list)) s"); return }
        guard !voices.isEmpty else { return }
        func heard(_ text: String) async throws -> Sound {
            do { return try await p.speak(text, language: "en", chosen: [:]) } catch where error.told("") == PhoneVoices.stalled.errorDescription {
                Issue.record("the iOS speech engine did not answer within \(Int(p.patience.quiet(text))) s")
                throw error
            }
        }
        let long = (1...30).map { "Sentence number \($0) is here." }.joined(separator: " ")
        let short = try await heard("Hello."), whole = try await heard(long)
        #expect(short.rate >= 8_000 && Wave.loudness(short.pcm) > 0.001 && whole.pcm.count > short.pcm.count * 5)
    }
}
