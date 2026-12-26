import Foundation

/// Around a turn that the app started by itself, because a voice model owed a look-up, see `RealtimeOwes`. The question of that turn is the
/// model's, so it is no word of the person: what changes something then needs their own words in `said`, or their tap, also with auto mode on
/// and for a tool that is always allowed. `said` is blank where nobody wrote the words down.
nonisolated struct Unasked: Sendable {
    let said: String
    @TaskLocal static var now: Unasked?
    static let sure = 0.5
    private static let saves: Set = ["memory_save", DocWrite.name, NotForMeTool.name]

    /// Whether `tool` with `args` changes something here or at a service. The browser asks for each step by itself.
    @MainActor static func changes(_ tool: Tool, _ guardTool: Tool?, _ args: Arguments) -> Bool {
        let action = args.text("action").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return switch tool.name {
        case BrowserTools.openName: false
        case FolderTool.tool.name: action != "read"
        case ShopTool.name: action == "track"
        default: saves.contains(tool.name) || tool.usual == .ask && tool.reads != true || guardTool?.usual == .ask
        }
    }

    /// Whether the person's own words asked for this action, or agreed to it after the answer `before`. Only a clear yes counts: without one
    /// they are asked.
    func asked(before: String, tool: String, summary: String, decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> Bool {
        guard !said.isBlank else { return false }
        let state = AskCheck.state(message: said, previous: before, tool: tool, summary: summary)
        let got = await decide([AskCheck.question], state, AskCheck.seconds)
        return switch got {
        case .of: (got.chance(AskCheck.name) ?? 0) >= Self.sure
        case .silent: false
        case .missing, .unread: await word(AskCheck.question.words, state.encoded, AskCheck.wordSeconds) == .yes
        }
    }
}
