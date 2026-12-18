import Foundation

/// Pure scheduling rules for the one-per-day deal notice. Matches `shopping.json["notices"]`.
nonisolated enum DealNotice {
    struct Item: Equatable, Sendable {
        var title: String
        var foundAt: Moment
    }

    enum SendKind: String, Equatable, Sendable {
        case now
        case at
        case none
    }

    struct Plan: Equatable, Sendable {
        var send: SendKind
        var at: Moment?
        var title: String
        var body: String
        var lockedTitle: String
        var lockedBody: String
    }

    static let lockedTitle = "A deal from your watches"
    static let lockedBody = "Unlock to see it"

    static func plan(deals: [Item], lastNoticeDay: Day?, now: Moment) -> Plan {
        guard !deals.isEmpty else {
            return Plan(send: .none, at: nil, title: "", body: "", lockedTitle: lockedTitle, lockedBody: lockedBody)
        }
        let sendKind: SendKind
        let at: Moment
        if now.minute >= 22 * 60 {
            sendKind = .at
            at = Moment(now.day.plus(days: 1), 7 * 60)
        } else if now.minute < 7 * 60 {
            sendKind = .at
            at = Moment(now.day, 7 * 60)
        } else {
            sendKind = .now
            at = now
        }
        guard lastNoticeDay != at.day else {
            return Plan(send: .none, at: nil, title: "", body: "", lockedTitle: lockedTitle, lockedBody: lockedBody)
        }
        let first = deals.min { $0.foundAt < $1.foundAt }!
        let title = deals.count == 1 ? lockedTitle : "\(deals.count) deals from your watches"
        return Plan(send: sendKind, at: at, title: title, body: first.title, lockedTitle: lockedTitle, lockedBody: lockedBody)
    }
}
