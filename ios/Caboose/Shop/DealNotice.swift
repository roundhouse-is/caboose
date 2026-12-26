import Foundation

/// When the one notice of a day about cheaper prices goes out. Its words are in `WatchRules.notice`. Matches `shopping.json["notices"]`.
nonisolated enum DealNotice {
    static let lockedTitle = "A deal from your watches"
    static let lockedBody = "Unlock to see it"

    /// The time for the notice: `now`, or 7:00 when it is night. Nil when that day had one.
    static func at(lastNoticeDay: Day?, now: Moment) -> Moment? {
        let at = now.minute >= 22 * 60 ? Moment(now.day.plus(days: 1), 7 * 60) : now.minute < 7 * 60 ? Moment(now.day, 7 * 60) : now
        return at.day == lastNoticeDay ? nil : at
    }
}
