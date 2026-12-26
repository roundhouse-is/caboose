import Foundation
import Testing
@testable import Caboose

/// The timing record of scheduled work, summed up by the shared vectors of `run-times.json`, which the Android app runs too.
@MainActor struct RunTimesTests {
    private func at(_ s: String?) -> Date? { s.flatMap { ISO8601DateFormatter().date(from: $0) } }

    @Test func theSummaryIsTheOneOfAndroid() throws {
        let doc = try vectors("run-times"), cases = try #require(doc["cases"]?.items)
        #expect(doc["onTimeMinutes"]?.count == Int(RunTimes.onTime / 60) && doc["keptDays"]?.count == Int(RunTimes.kept / 86_400))
        #expect(cases.count >= 4)
        for c in cases {
            let name = c["name"]?.text ?? "", now = try #require(at(c["now"]?.text))
            let runs = try (c["runs"]?.items ?? []).map { r in
                RunTimes.Run(kind: try #require(RunTimes.Kind(rawValue: r["kind"]?.text ?? "")), planned: try #require(at(r["planned"]?.text)), started: at(r["started"]?.text),
                             way: r["way"]?.text.flatMap(RunTimes.Way.init), end: r["end"]?.text.flatMap(RunTimes.End.init))
            }
            let want = (c["expect"]?.items ?? []).map { e in
                RunTimes.Line(kind: RunTimes.Kind(rawValue: e["kind"]?.text ?? "") ?? .timetable, onTime: e["onTime"]?.count ?? -1, late: e["late"]?.count ?? -1, opened: e["opened"]?.count ?? -1,
                              missed: e["missed"]?.count ?? -1, cut: e["cut"]?.count ?? -1, failed: e["failed"]?.count ?? -1, medianLate: e["medianLate"]?.count, worstLate: e["worstLate"]?.count)
            }
            #expect(RunTimes.summary(runs.shuffled(), now: now) == want, Comment(rawValue: name))
        }
    }

    @Test func lateIsSaidInMinutesHoursAndDays() {
        #expect([0, 40, 60, 95, 1_440, 1_440 + 180 + 5].map(RunTimesPage.span) == ["0 min", "40 min", "1 h", "1 h 35 min", "1 d", "1 d 3 h"])
    }

    @Test func aTimeThatPassedWithoutAStartIsMissedWhenTheNextIsAsked() {
        let log = RunLog(file: nil), t0 = at("2026-12-19T08:00:00Z")!
        log.ask(.watch, at: t0, now: t0 - 3_600)
        #expect(log.took(.watch, way: .app, now: t0 - 60) == nil, "its time has not come")
        log.ask(.watch, at: t0 + 86_400, now: t0 + 3_600)
        #expect(log.runs.map(\.planned) == [t0] && log.runs[0].started == nil)
        let n = log.took(.watch, way: .background, now: t0 + 86_400 + 600)
        #expect(n != nil && log.took(.watch, way: .app, now: t0 + 86_400 + 900) == nil, "one time is taken once")
        log.end(n!, .done, now: t0 + 86_400 + 620)
        log.ask(.watch, at: t0 + 2 * 86_400, now: t0 + 86_400 + 700)
        #expect(log.runs.count == 2 && log.runs[1].way == .background && log.runs[1].end == .done && log.runs[1].started == t0 + 86_400 + 600)
    }

    @Test func aTimeAskedAgainBeforeItCameIsNoMiss() {
        let log = RunLog(file: nil), t0 = at("2026-12-19T08:00:00Z")!
        log.ask(.mail, at: t0, now: t0 - 900)
        log.ask(.mail, at: t0 + 900, now: t0 + 60)
        #expect(log.runs.isEmpty, "within the grace it may still begin")
    }

    @Test func itKeepsThirtyDaysAndComesBackFromItsFile() throws {
        let file = URL.temporaryDirectory.appending(path: UUID().uuidString), t0 = at("2026-12-20T07:00:00Z")!
        let log = RunLog(file: file)
        log.missed(.timetable, planned: t0 - 31 * 86_400, now: t0)
        let n = log.begin(.timetable, planned: t0, way: .background, now: t0 + 120)
        log.end(n, .cut, now: t0 + 180)
        let back = RunLog(file: file)
        #expect(back.runs == [RunTimes.Run(n: n, kind: .timetable, planned: t0, started: t0 + 120, way: .background, end: .cut)])
        #expect(back.begin(.timetable, planned: t0 + 86_400, way: .app, now: t0 + 86_400) != n, "numbers go on after a restart")
        try? FileManager.default.removeItem(at: file)
    }
}
