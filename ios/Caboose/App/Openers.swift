import AppIntents

/// What Siri, Shortcuts, Spotlight, the Action button, the widget and Control Center can start. Each one opens the app, so the answer and every
/// approval are on the screen. The widget has this file too, but iOS runs the actions in the app.
nonisolated enum Wish: Equatable, Sendable {
    case ask(String), new, last, temporary, live, yourTurn
    /// What the running app does with one. The widget has none.
    @MainActor static var grant: (Wish) throws -> Void = { _ in throw IntentFault.notSetUp }
}

struct IntentFault: Error, CustomLocalizedStringResourceConvertible {
    let localizedStringResource: LocalizedStringResource
    static let notSetUp = IntentFault(localizedStringResource: "Open Caboose and connect it to your server first.")
    static let noRun = IntentFault(localizedStringResource: "This run is not in the timetable any more.")
    static let away = IntentFault(localizedStringResource: "Your server is not answering. The run waits in the timetable.")
    static let noLive = IntentFault(localizedStringResource: "Your server has no models for Live.")
}

struct NewChat: AppIntent {
    static let title: LocalizedStringResource = "New chat"
    static let description = IntentDescription("Opens a new chat with the keyboard up.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Wish.grant(.new); return .result() }
}

struct OpenLastChat: AppIntent {
    static let title: LocalizedStringResource = "Open the last chat"
    static let description = IntentDescription("Opens the chat you used last.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Wish.grant(.last); return .result() }
}

struct StartLive: AppIntent {
    static let title: LocalizedStringResource = "Start Live"
    static let description = IntentDescription("Opens Live, where you talk and Caboose answers aloud.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Wish.grant(.live); return .result() }
}

struct OpenYourTurn: AppIntent {
    static let title: LocalizedStringResource = "Your turn"
    static let description = IntentDescription("Opens Your turn in Caboose.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Wish.grant(.yourTurn); return .result() }
}
