import Foundation

nonisolated enum SuggestionKind: String, Codable, CaseIterable, Sendable {
    case search
    case mail
    case notices
    case backup
    case second
    case folder
    case voice
    case gifts
}

nonisolated enum SuggestionStatus: String, Codable, Sendable {
    case shown
    case accepted
    case declined
}

nonisolated enum SuggestionSurface: String, Codable, Sendable {
    case chat
    case live
    case scheduledRun = "scheduled_run"
    case notice
    case widget
}

nonisolated struct SuggestionRecord: Codable, Equatable, Sendable {
    var kind: String
    var offeredAt: Int64
    var chatId: String
    var messageId: String
    var status: String

    init(kind: String, offeredAt: Int64, chatId: String = "", messageId: String = "", status: String = SuggestionStatus.shown.rawValue) {
        self.kind = kind
        self.offeredAt = offeredAt
        self.chatId = chatId
        self.messageId = messageId
        self.status = status
    }
}

/// Single ledger of every suggestion kind offered on this iPhone.
/// Rules match shared test vectors in `offers.json`.
nonisolated struct SuggestionLedger: Codable, Equatable, Sendable {
    var records: [SuggestionRecord]

    init(records: [SuggestionRecord] = []) {
        self.records = records
    }

    func record(kind: String) -> SuggestionRecord? {
        records.first { $0.kind == kind }
    }

    func hasKind(_ kind: String) -> Bool {
        records.contains { $0.kind == kind }
    }

    func consecutiveDeclines() -> Int {
        var streak = 0
        for r in records.sorted(by: { $0.offeredAt < $1.offeredAt }).reversed() {
            if r.status == SuggestionStatus.declined.rawValue {
                streak += 1
            } else if r.status == SuggestionStatus.accepted.rawValue {
                break
            }
        }
        return streak
    }

    func weeklyLimit() -> Int {
        consecutiveDeclines() >= 2 ? SuggestionRules.reducedWeeklyLimit : SuggestionRules.weeklyLimit
    }

    func offeredToday(nowMs: Int64, timeZone: TimeZone = .current) -> Bool {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let today = Date(timeIntervalSince1970: Double(nowMs) / 1_000.0)
        return records.contains {
            let d = Date(timeIntervalSince1970: Double($0.offeredAt) / 1_000.0)
            return cal.isDate(d, inSameDayAs: today)
        }
    }

    func offeredInLastSevenDays(nowMs: Int64) -> Int {
        records.count { $0.offeredAt <= nowMs && nowMs - $0.offeredAt < SuggestionRules.sevenDaysMs }
    }

    func recordShown(kind: String, offeredAt: Int64, chatId: String, messageId: String) -> SuggestionLedger {
        guard !hasKind(kind) else { return self }
        var next = records
        next.append(SuggestionRecord(kind: kind, offeredAt: offeredAt, chatId: chatId, messageId: messageId, status: SuggestionStatus.shown.rawValue))
        return SuggestionLedger(records: next)
    }

    func decline(kind: String, nowMs: Int64, chatId: String = "", messageId: String = "") -> SuggestionLedger {
        updatingStatus(kind: kind, status: SuggestionStatus.declined.rawValue, nowMs: nowMs, chatId: chatId, messageId: messageId)
    }

    func accept(kind: String, nowMs: Int64, chatId: String = "", messageId: String = "") -> SuggestionLedger {
        updatingStatus(kind: kind, status: SuggestionStatus.accepted.rawValue, nowMs: nowMs, chatId: chatId, messageId: messageId)
    }

    private func updatingStatus(kind: String, status: String, nowMs: Int64, chatId: String, messageId: String) -> SuggestionLedger {
        if let idx = records.firstIndex(where: { $0.kind == kind }) {
            var next = records
            next[idx].status = status
            return SuggestionLedger(records: next)
        }
        var next = records
        next.append(SuggestionRecord(kind: kind, offeredAt: nowMs, chatId: chatId, messageId: messageId, status: status))
        return SuggestionLedger(records: next)
    }
}

nonisolated struct SuggestionContext: Equatable, Sendable {
    var suggestionsEnabled: Bool = true
    var relevant: Bool
    var alreadySetUp: Bool
    var canWork: Bool
    var isNewestAnswer: Bool
    var hasCompletedFirstAnswer: Bool
    var temporary: Bool
    var surface: SuggestionSurface = .chat
    var answering: Bool = false
    var approvalWaiting: Bool = false
    var researchRunning: Bool = false
    var runGoing: Bool = false
    var composerTextNotEmpty: Bool = false
    var composerFocused: Bool = false
    var chatId: String = ""
    var messageId: String = ""
    var alreadyHasCardOnAnswer: Bool = false
}

nonisolated struct SuggestionDecision: Equatable, Sendable {
    let shown: Bool
    let countsAsNewOffer: Bool
}

nonisolated enum SuggestionRules {
    static let dailyLimit = 1
    static let weeklyLimit = 2
    static let reducedWeeklyLimit = 1
    static let sevenDaysMs: Int64 = 7 * 86_400_000

    static func isCounted(_ itemKind: String) -> Bool {
        SuggestionKind(rawValue: itemKind) != nil
    }

    static func mayConsider(
        ledger: SuggestionLedger,
        kind: SuggestionKind,
        suggestionsEnabled: Bool,
        nowMs: Int64,
        timeZone: TimeZone = .current
    ) -> Bool {
        guard suggestionsEnabled else { return false }
        guard !ledger.hasKind(kind.rawValue) else { return false }
        guard !ledger.offeredToday(nowMs: nowMs, timeZone: timeZone) else { return false }
        return ledger.offeredInLastSevenDays(nowMs: nowMs) < ledger.weeklyLimit()
    }

    static func evaluate(
        ledger: SuggestionLedger,
        kind: SuggestionKind,
        context: SuggestionContext,
        nowMs: Int64,
        timeZone: TimeZone = .current
    ) -> SuggestionDecision {
        guard context.suggestionsEnabled, context.relevant, !context.alreadySetUp, context.canWork else {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        guard context.isNewestAnswer, context.hasCompletedFirstAnswer, !context.temporary, context.surface == .chat else {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        guard !context.answering, !context.approvalWaiting, !context.researchRunning, !context.runGoing,
              !context.composerTextNotEmpty, !context.composerFocused else {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        if let existing = ledger.record(kind: kind.rawValue) {
            let keepUnderAnswer = existing.status == SuggestionStatus.shown.rawValue
                && existing.chatId == context.chatId
                && existing.messageId == context.messageId
                && !context.alreadyHasCardOnAnswer
            return SuggestionDecision(shown: keepUnderAnswer, countsAsNewOffer: false)
        }
        if context.alreadyHasCardOnAnswer {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        if !context.chatId.isEmpty, !context.messageId.isEmpty,
           ledger.records.contains(where: {
               $0.chatId == context.chatId && $0.messageId == context.messageId && $0.status == SuggestionStatus.shown.rawValue
           }) {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        if ledger.offeredToday(nowMs: nowMs, timeZone: timeZone) {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        if ledger.offeredInLastSevenDays(nowMs: nowMs) >= ledger.weeklyLimit() {
            return SuggestionDecision(shown: false, countsAsNewOffer: false)
        }
        return SuggestionDecision(shown: true, countsAsNewOffer: true)
    }
}
