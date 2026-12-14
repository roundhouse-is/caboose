import ActivityKit
import AppIntents

/// What iOS shows of Live on the Lock Screen and in the Dynamic Island. It never holds a word that was said.
nonisolated struct LiveTalk: ActivityAttributes {
    struct ContentState: Codable, Hashable { var muted = false }
    var started: Date
}

/// End on the Lock Screen. iOS runs it in the app.
struct EndLive: LiveActivityIntent {
    static let title: LocalizedStringResource = "End Live"
    static let isDiscoverable = false
    /// What it does in the running app. The widget has none.
    @MainActor static var ended: () -> Void = {}
    @MainActor func perform() async throws -> some IntentResult { Self.ended(); return .result() }
}
