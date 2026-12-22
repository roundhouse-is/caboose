import Foundation
import Testing
@testable import Caboose

/// A stop in any step of the read never becomes a saved rest for the free readers.
@MainActor struct ReadCancelTests {
    private final class Host: PageReadingHost {
        let settings: Settings
        let phase: String
        let original: String
        var saved: [[String: SearchRest]] = []

        init(_ phase: String, original: String) {
            self.phase = phase
            self.original = original
            var s = Settings()
            s.searchRests = ["exa": SearchRest(until: Date(timeIntervalSince1970: 9_999_999_999), reason: "fault")]
            settings = s
        }
        var now: Date { Date(timeIntervalSince1970: 1_000) }
        func saveRests(_ rests: [String: SearchRest], _ last: [String: Date]) { saved.append(rests) }
        func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String { "" }
        func image(_ url: String) async -> Data? { nil }
        func phone(_ url: String) async throws -> Web.Page {
            if phase == "phone" || (phase == "clean" && url != original) { throw CancellationError() }
            return Web.Page(url: url, text: "")
        }
        func browser(_ url: String) async throws -> BrowserOutcome {
            if phase == "browser" { throw CancellationError() }
            return .nothing(why: "")
        }
        func freeRead(_ kind: SearchKind, _ url: String) async throws -> String? {
            if phase == "free" { throw CancellationError() }
            return nil
        }
        func isPublic(_ url: String) -> Bool { true }
        func article(_ url: String, _ title: String, _ text: String) async -> Bool { true }
    }

    @Test func aStopDuringEachReadStepLeavesTheSavedRestsAsTheyWere() async {
        let plain = "https://example.org/page"
        let token = "https://example.org/a?token=12345678901234567890123456789012"
        for (phase, url) in [("phone", plain), ("browser", plain), ("free", plain), ("clean", token)] {
            let host = Host(phase, original: url)
            do {
                _ = try await PageReading.read(url, host)
                Issue.record("\(phase) did not stop")
            } catch is CancellationError {
            } catch {
                Issue.record("\(phase) threw \(error)")
            }
            #expect(host.saved.isEmpty, "\(phase) saved rests: \(host.saved)")
        }
    }
}
