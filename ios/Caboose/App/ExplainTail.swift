import Foundation

/// Builds the one-time tail attached to the first user message of an Explain this report chat.
nonisolated enum ExplainTail {
    /// Returns `explain.guide` separated from the background and the person-language line by `\n\n`, matching Android.
    static func firstMessageTail(language: String) -> String {
        "\n\n" + HealthWords.explainGuide + "\n\n" + PersonLanguage.line(language)
    }
}

/// Tracks Explain chats whose next outgoing message should carry `ExplainTail`. Consumed once per chat.
@MainActor final class ExplainTailStore {
    static let shared = ExplainTailStore()
    private var armed: Set<String> = []

    init() {}

    func arm(_ chatId: String) {
        guard !chatId.isEmpty else { return }
        armed.insert(chatId)
    }

    func take(_ chatId: String, language: String) -> String {
        guard armed.remove(chatId) != nil else { return "" }
        return ExplainTail.firstMessageTail(language: language)
    }
}
