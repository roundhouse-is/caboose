import AppIntents

/// What Siri, Shortcuts, Spotlight and the Action button can start. Each one opens the app, so the answer and every approval are on the screen.
nonisolated enum Wish: Equatable, Sendable { case ask(String), temporary, live }

struct IntentFault: Error, CustomLocalizedStringResourceConvertible {
    let localizedStringResource: LocalizedStringResource
    static let notSetUp = IntentFault(localizedStringResource: "Open Caboose and connect it to your server first.")
    static let noLive = IntentFault(localizedStringResource: "Your server has no models for Live.")
}

struct AskCaboose: AppIntent {
    static let title: LocalizedStringResource = "Ask Caboose"
    static let description = IntentDescription("Asks in a new chat and shows the answer.")
    static let supportedModes: IntentModes = .foreground
    @Parameter(title: "Question", requestValueDialog: "What do you want to ask?") var question: String
    static var parameterSummary: some ParameterSummary { Summary("Ask Caboose \(\.$question)") }
    @MainActor func perform() async throws -> some IntentResult { try Router.grant(.ask(question)); return .result() }
}

struct NewTemporaryChat: AppIntent {
    static let title: LocalizedStringResource = "New temporary chat"
    static let description = IntentDescription("Opens a chat that is not saved.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Router.grant(.temporary); return .result() }
}

struct StartLive: AppIntent {
    static let title: LocalizedStringResource = "Start Live"
    static let description = IntentDescription("Opens Live, where you talk and Caboose answers aloud.")
    static let supportedModes: IntentModes = .foreground
    @MainActor func perform() async throws -> some IntentResult { try Router.grant(.live); return .result() }
}

struct CabooseShortcuts: AppShortcutsProvider {
    static let shortcutTileColor = ShortcutTileColor.red
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AskCaboose(), phrases: ["Ask \(.applicationName)", "Ask \(.applicationName) a question"], shortTitle: "Ask Caboose", systemImageName: "text.bubble")
        AppShortcut(intent: StartLive(), phrases: ["Start Live in \(.applicationName)", "Talk to \(.applicationName)"], shortTitle: "Start Live", systemImageName: "waveform")
        AppShortcut(intent: NewTemporaryChat(), phrases: ["New temporary chat in \(.applicationName)"], shortTitle: "Temporary chat", systemImageName: "eye.slash")
    }
}
