import Foundation

/// Safe summary of ordinary-chat memory shown behind the Privacy info sheet and Settings (#484).
/// Temporary chats ignore all items listed here.
nonisolated struct MemorySummary: Equatable, Sendable {
    var aboutMeOn: Bool
    /// Live (non-turned-down) saved facts in About me.
    var aboutMeCount: Int
    /// Total rows in About me including turned-down entries deleted by Reset memory.
    var totalAboutMeCount: Int
    var aboutMeLabel: String
    var nowledgeMemOn: Bool
    var nowledgeMemSyncOn: Bool
    var pastChatSearchOn: Bool

    static let tempChatIgnoresNote = "Temporary chats ignore all items below."
    static let doesNotDeleteNote = "This does not delete chats in Chats or Nowledge Mem."
    static let providerLimitNote = "Resetting here clears this phone only. Earlier ordinary chats sent to your AI provider may still exist there."

    var tempChatIgnoresLine: String { Self.tempChatIgnoresNote }
    var doesNotDeleteLine: String { Self.doesNotDeleteNote }
    var providerLimitLine: String { Self.providerLimitNote }

    var aboutMeStatusLine: String {
        guard aboutMeOn else { return "Nothing" }
        let noun = aboutMeCount == 1 ? "saved fact" : "saved facts"
        return "\(aboutMeLabel) · \(aboutMeCount) \(noun)"
    }

    var resetDescription: String {
        let noun = totalAboutMeCount == 1 ? "saved fact" : "saved facts"
        return "Sets About me to Nothing and deletes all \(totalAboutMeCount) \(noun) on this phone. \(Self.doesNotDeleteNote)"
    }

    static func build(
        aboutOff: Bool,
        aboutCount: Bool,
        liveFacts: Int,
        totalFacts: Int,
        nowledgeMemOn: Bool,
        nowledgeMemSyncOn: Bool,
        pastChatSearchOn: Bool
    ) -> MemorySummary {
        let label: String
        if aboutOff {
            label = "Nothing"
        } else if aboutCount {
            label = "Chats, trips and bills"
        } else {
            label = "Only what comes up in chats"
        }
        return MemorySummary(
            aboutMeOn: !aboutOff,
            aboutMeCount: liveFacts,
            totalAboutMeCount: totalFacts,
            aboutMeLabel: label,
            nowledgeMemOn: nowledgeMemOn,
            nowledgeMemSyncOn: nowledgeMemSyncOn,
            pastChatSearchOn: pastChatSearchOn
        )
    }
}

/// Counts and honest status returned after the single "Reset memory" action (#484).
nonisolated struct MemoryResetResult: Equatable, Sendable {
    var deletedFacts: Int
    var clearedMeaningRows: Int
    var aboutMeNowOff: Bool
    var chatsUntouched: Bool
    var nowledgeMemUntouched: Bool
    var temporaryChatsUntouched: Bool
    var providerLimitNote: String
    var summary: MemorySummary
}
