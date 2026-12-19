import Foundation
import Testing
@testable import Caboose

/// The batches and kept cursors in mail-reading.json, shared with the Android app.
@MainActor struct ReadPlanTests {
    private func doc() throws -> JSON { try vectors("mail-reading") }
    private func n(_ m: JSON, _ k: String) -> Int { m[k]?.count ?? 0 }
    private func s(_ m: JSON, _ k: String) -> String { m[k]?.text ?? "" }

    @Test func slowHalvesTheBatch() throws {
        for c in try doc()["plan"]?["slow"]?.items ?? [] {
            var read = ReadPlan.Batcher(n(c, "before"))
            #expect(read.onSlow() == n(c, "expect"), "\(n(c, "before"))")
        }
    }

    @Test func twoGoodStepsDouble() throws {
        for c in try doc()["plan"]?["good"]?.items ?? [] {
            var read = ReadPlan.Batcher(n(c, "before"))
            #expect(read.onGood() == n(c, "afterFirst"), "\(n(c, "before"))")
            #expect(read.onGood() == n(c, "afterSecond"), "\(n(c, "before"))")
        }
    }

    @Test func aHangOnStepThreeResumesAtStepThree() throws {
        let c = try #require((try doc()["resume"]?.items ?? []).first { s($0, "name") == "hang on step three" })
        let uids = (c["uids"]?.items ?? []).compactMap(\.count), validity = n(c, "uidValidity")
        var cursor = ReadPlan.start(since: s(c, "since"), uidValidity: validity, uids: uids)
        var read = ReadPlan.Batcher(n(c, "batch"))
        for _ in 0..<n(c, "completedSteps") {
            let batch = read.next(cursor.pending)
            cursor = ReadPlan.done(cursor, fetched: batch)
        }
        // The third step hangs: its fetched mails are not counted, it resumes exactly there.
        let restarted = ReadPlan.resume(cursor, uidValidity: validity, uids: uids)
        let e = try #require(c["expect"])
        #expect(!restarted.startsOver)
        #expect(restarted.cursor.pending.first == n(e, "pendingStart"))
        #expect(restarted.cursor.pending.count == n(e, "pendingCount"))
        #expect(restarted.cursor.oldestDone == n(e, "oldestDone"))
        #expect(Array(read.next(restarted.cursor.pending)) == Array(restarted.cursor.pending.prefix(25)))
    }

    @Test func newUidValidityStartsOverWithoutDoubles() throws {
        let c = try #require((try doc()["resume"]?.items ?? []).first { s($0, "name") == "new validity starts over without doubles" })
        let old = try #require(c["cursor"])
        let cursor = ReadPlan.Cursor(since: s(old, "since"), uidValidity: n(old, "uidValidity"), pending: (old["pending"]?.items ?? []).compactMap(\.count), oldestDone: n(old, "oldestDone"))
        let uids = (c["uids"]?.items ?? []).compactMap(\.count)
        var known: [Int: String] = [:]
        for f in c["known"]?.fields ?? [] { if let k = Int(f.key) { known[k] = f.value.text ?? "" } }
        let already = Set((c["already"]?.items ?? []).compactMap(\.text))
        let got = ReadPlan.resume(cursor, uidValidity: n(c, "uidValidity"), uids: uids, known: known, already: already)
        let e = try #require(c["expect"])
        #expect(got.startsOver)
        #expect(got.cursor.pending.first == n(e, "pendingStart"))
        #expect(got.cursor.pending.count == n(e, "pendingCount"))
        #expect(got.cursor.pending.last == n(e, "pendingLast"))
        #expect(got.skipped == (e["skipped"]?.items ?? []).compactMap(\.count))
    }
}
