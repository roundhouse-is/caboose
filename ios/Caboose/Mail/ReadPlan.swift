import Foundation

/// Reading a folder's mail in small kept steps. Pure: the shared bank of cases holds the batches and kept cursors to the same numbers as the
/// Android app.
nonisolated enum ReadPlan {
    static let maxBatch = 25, minBatch = 3, bodyBatch = 10, stepMs = 30_000

    struct Batcher: Equatable, Sendable {
        private(set) var batch: Int
        private var good = 0

        init(_ initial: Int = ReadPlan.maxBatch) {
            batch = min(max(initial, ReadPlan.minBatch), ReadPlan.maxBatch)
        }

        /// A step that got no answer in time: smaller steps follow.
        @discardableResult mutating func onSlow() -> Int {
            batch = max(ReadPlan.minBatch, batch / 2)
            good = 0
            return batch
        }

        /// A step that worked: after two of them in a row the batch doubles, up to the cap.
        @discardableResult mutating func onGood() -> Int {
            good += 1
            if good >= 2 {
                batch = min(ReadPlan.maxBatch, batch * 2)
                good = 0
            }
            return batch
        }

        func next(_ remaining: [Int]) -> [Int] { Array(remaining.prefix(batch)) }
    }

    struct Cursor: Codable, Equatable, Sendable {
        var since: String
        var uidValidity: Int
        /// UIDs left to fetch, newest first.
        var pending: [Int]
        var oldestDone: Int

        init(since: String = "", uidValidity: Int = 0, pending: [Int] = [], oldestDone: Int = 0) {
            self.since = since; self.uidValidity = uidValidity; self.pending = pending; self.oldestDone = oldestDone
        }
    }

    struct Resume: Equatable, Sendable {
        let startsOver: Bool, cursor: Cursor, skipped: [Int]
    }

    static func start(since: String, uidValidity: Int, uids: [Int]) -> Cursor {
        Cursor(since: since, uidValidity: uidValidity, pending: Array(Set(uids)).sorted(by: >), oldestDone: 0)
    }

    /// After `fetched` finished, they leave the pending list. `oldestDone` is the lowest UID that is done.
    static func done(_ cursor: Cursor, fetched: [Int]) -> Cursor {
        guard !fetched.isEmpty else { return cursor }
        let set = Set(fetched), low = fetched.min() ?? 0
        return Cursor(since: cursor.since, uidValidity: cursor.uidValidity, pending: cursor.pending.filter { !set.contains($0) },
                      oldestDone: cursor.oldestDone == 0 ? low : min(cursor.oldestDone, low))
    }

    /// Where the next pass starts. Same UIDVALIDITY resumes the kept UIDs. A changed UIDVALIDITY starts over and skips mails already in the
    /// folder by Message-ID.
    static func resume(_ cursor: Cursor?, uidValidity: Int, uids: [Int], known: [Int: String] = [:], already: Set<String> = []) -> Resume {
        if let cursor, cursor.uidValidity == uidValidity { return Resume(startsOver: false, cursor: cursor, skipped: []) }
        let all = Set(uids).sorted(by: >)
        let skipped = all.filter { uid in known[uid].map(already.contains) == true }
        let skip = Set(skipped)
        return Resume(startsOver: true, cursor: Cursor(since: cursor?.since ?? "", uidValidity: uidValidity, pending: all.filter { !skip.contains($0) }, oldestDone: 0), skipped: skipped)
    }
}
