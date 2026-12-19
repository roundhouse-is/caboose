import Foundation
import SwiftData

/// What a mailbox has done for one folder: its window, UIDs still to fetch, the oldest UID done, the cause and the time of the next try.
@Model final class MailCursor {
    var id = UUID()
    var folderId = UUID()
    var boxId = 0
    var since = ""
    var uidValidity = 0
    /// UIDs left to fetch, newest first, with a comma between them.
    var pending = ""
    var oldestDone = 0
    var cause = ""
    var nextAt: Date?
    var failures = 0

    init(folderId: UUID, boxId: Int, since: String = "", uidValidity: Int = 0, pending: String = "", oldestDone: Int = 0, cause: String = "", nextAt: Date? = nil, failures: Int = 0) {
        self.folderId = folderId; self.boxId = boxId; self.since = since; self.uidValidity = uidValidity; self.pending = pending
        self.oldestDone = oldestDone; self.cause = cause; self.nextAt = nextAt; self.failures = failures
    }

    func pendingUids() -> [Int] { pending.split(separator: ",").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) } }
    func planCursor() -> ReadPlan.Cursor { .init(since: since, uidValidity: uidValidity, pending: pendingUids(), oldestDone: oldestDone) }
    func causeOrNil() -> ReadCause? { cause.isEmpty ? nil : ReadCause(rawValue: cause) }

    func apply(_ cursor: ReadPlan.Cursor, cause: ReadCause? = nil, nextAt: Date? = nil, failures: Int = 0) {
        since = cursor.since; uidValidity = cursor.uidValidity; pending = cursor.pending.map(String.init).joined(separator: ",")
        oldestDone = cursor.oldestDone; self.cause = cause?.rawValue ?? ""; self.nextAt = nextAt; self.failures = failures
    }
}
