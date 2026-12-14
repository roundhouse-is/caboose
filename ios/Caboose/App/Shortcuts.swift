import AppIntents

/// What Siri, Shortcuts, Spotlight and the Action button can start. Each one opens the app, so the answer and every approval are on the screen.
nonisolated enum Wish: Equatable, Sendable { case ask(String), temporary, live }

struct IntentFault: Error, CustomLocalizedStringResourceConvertible {
    let localizedStringResource: LocalizedStringResource
    static let notSetUp = IntentFault(localizedStringResource: "Open Caboose and connect it to your server first.")
    static let noRun = IntentFault(localizedStringResource: "This run is not in the timetable any more.")
    static let away = IntentFault(localizedStringResource: "Your server is not answering. The run waits in the timetable.")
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

/// An entry of the timetable, as Shortcuts lists it.
struct ScheduledRun: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Scheduled run"
    static let defaultQuery = ScheduledRuns()
    // One for each line, or the build cannot list the action for Shortcuts.
    let id: Int
    let name: String
    let when: String
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)", subtitle: "\(when)") }
}
struct ScheduledRuns: EntityQuery {
    @MainActor func suggestedEntities() async throws -> [ScheduledRun] { Router.timetable?.all.map { ScheduledRun(id: $0.number, name: $0.name, when: $0.rhythm) } ?? [] }
    func entities(for ids: [Int]) async throws -> [ScheduledRun] { try await suggestedEntities().filter { ids.contains($0.id) } }
}

/// The one way to an exact start without a tap, because Shortcuts can run it at a time of day.
struct RunFromTimetable: AppIntent {
    static let title: LocalizedStringResource = "Run from the timetable"
    static let description = IntentDescription("Starts a scheduled run without opening Caboose. The result comes as a notification.")
    static let supportedModes: IntentModes = .background
    @Parameter(title: "Scheduled run") var run: ScheduledRun
    static var parameterSummary: some ParameterSummary { Summary("Run \(\.$run) from the timetable") }
    @MainActor func perform() async throws -> some IntentResult {
        guard let t = Router.timetable else { throw IntentFault.notSetUp }
        try await t.exact(run.id)
        return .result()
    }
}

struct CabooseShortcuts: AppShortcutsProvider {
    static let shortcutTileColor = ShortcutTileColor.red
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AskCaboose(), phrases: ["Ask \(.applicationName)", "Ask \(.applicationName) a question"], shortTitle: "Ask Caboose", systemImageName: "text.bubble")
        AppShortcut(intent: StartLive(), phrases: ["Start Live in \(.applicationName)", "Talk to \(.applicationName)"], shortTitle: "Start Live", systemImageName: "waveform")
        AppShortcut(intent: NewTemporaryChat(), phrases: ["New temporary chat in \(.applicationName)"], shortTitle: "Temporary chat", systemImageName: "eye.slash")
    }
}
