import Foundation

/// How often and how late scheduled work begins, against the time it was planned for. iOS chooses when it starts an app in the background,
/// and may not start it at all, so this shows what a run on time from elsewhere would be worth. The rules are the Android app's too, in
/// `run-times.json`.
nonisolated enum RunTimes {
    enum Kind: String, Codable, CaseIterable, Sendable {
        /// A run of the timetable, a look of the folders into the mailboxes, the daily check of the price watches, or standing watches.
        case timetable, mail, watch, watching
    }
    /// What began it: iOS in the background, the app while it was in use or once it was opened, a tapped notice, or Shortcuts.
    enum Way: String, Codable, Sendable { case background, app, notice, shortcut }
    /// `cut`: iOS ended it before it was finished. `waiting`: it needs a person's OK.
    enum End: String, Codable, Sendable { case done, cut, failed, waiting }

    /// One planned time. Numbers only: no name, no text and no id of what ran.
    struct Run: Codable, Equatable, Sendable {
        var n = 0
        var kind: Kind
        var planned: Date
        /// Nil when it never began.
        var started: Date?
        var way: Way?
        var end: End?
    }

    struct Line: Equatable, Sendable {
        let kind: Kind
        var onTime = 0, late = 0, opened = 0, missed = 0, cut = 0, failed = 0
        /// In whole minutes, of all that began after the time for on time.
        var medianLate: Int?, worstLate: Int?
    }

    /// A start within this is on time. The folders look every 15 minutes, and iOS starts an app for a refresh no sooner than that.
    static let onTime: TimeInterval = 15 * 60
    static let kept: TimeInterval = 30 * 86_400
    /// Folders that look every 15 minutes for 30 days stay below it.
    static let most = 4_000

    static func pruned(_ runs: [Run], now: Date) -> [Run] { Array(runs.filter { $0.planned >= now - kept }.suffix(most)) }

    /// Per kind of the last 30 days. Late: it began later in the background or by Shortcuts. Opened: it began later only because the app was
    /// opened or its notice tapped.
    static func summary(_ runs: [Run], now: Date) -> [Line] {
        let kept = pruned(runs, now: now)
        return Kind.allCases.compactMap { kind in
            let of = kept.filter { $0.kind == kind }
            guard !of.isEmpty else { return nil }
            var l = Line(kind: kind), lates: [Int] = []
            for r in of {
                if r.end == .cut { l.cut += 1 } else if r.end == .failed { l.failed += 1 }
                guard let s = r.started else { l.missed += 1; continue }
                let wait = s.timeIntervalSince(r.planned)
                if wait <= onTime { l.onTime += 1; continue }
                lates.append(Int(wait / 60))
                if r.way == .app || r.way == .notice { l.opened += 1 } else { l.late += 1 }
            }
            lates.sort()
            l.medianLate = lates.isEmpty ? nil : lates[(lates.count - 1) / 2]
            l.worstLate = lates.last
            return l
        }
    }
}

/// The record of [RunTimes], on this iPhone only: a file that is in no backup and is never sent.
@Observable final class RunLog {
    static let shared = RunLog(file: {
        #if DEBUG
        if Debug.hostsTests { return nil }
        #endif
        return Store.place.appending(path: "run-times.json")
    }())

    private(set) var runs: [RunTimes.Run] = []
    /// The time iOS was asked to start the app for work of a kind, and whether that time has begun.
    @ObservationIgnored private var asked: [RunTimes.Kind: Asked] = [:]
    @ObservationIgnored private var next = 1
    @ObservationIgnored private let file: URL?
    private struct Asked: Codable { var at: Date, taken = false }
    private struct Saved: Codable { var runs: [RunTimes.Run], asked: [String: Asked], next: Int }

    /// Without a file it keeps all in memory.
    init(file: URL?) {
        self.file = file
        guard let file, let data = try? Data(contentsOf: file), let s = try? JSONDecoder().decode(Saved.self, from: data) else { return }
        runs = s.runs; next = s.next
        asked = Dictionary(uniqueKeysWithValues: s.asked.compactMap { k, v in RunTimes.Kind(rawValue: k).map { ($0, v) } })
    }

    func summary(now: Date = .now) -> [RunTimes.Line] { RunTimes.summary(runs, now: now) }

    /// A run began for its planned time. Its number is for [end].
    @discardableResult func begin(_ kind: RunTimes.Kind, planned: Date, way: RunTimes.Way, now: Date) -> Int {
        let n = next
        next += 1
        runs.append(.init(n: n, kind: kind, planned: planned, started: now, way: way))
        save(now)
        return n
    }
    func end(_ n: Int, _ end: RunTimes.End, now: Date = .now) {
        guard let i = runs.lastIndex(where: { $0.n == n }) else { return }
        runs[i].end = end
        save(now)
    }
    /// A planned time passed and nothing ran for it.
    func missed(_ kind: RunTimes.Kind, planned: Date, now: Date) {
        runs.append(.init(n: next, kind: kind, planned: planned))
        next += 1
        save(now)
    }

    /// iOS was asked to start the app at this time or later. A time asked before that passed without a start did not run, since the new wish
    /// takes its place.
    func ask(_ kind: RunTimes.Kind, at: Date, now: Date = .now) {
        if let old = asked[kind], !old.taken, old.at != at, old.at + RunTimes.onTime < now { missed(kind, planned: old.at, now: now) }
        if asked[kind]?.at != at { asked[kind] = Asked(at: at) }
        save(now)
    }
    /// Nothing of the kind is planned any more.
    func forget(_ kind: RunTimes.Kind, now: Date = .now) {
        guard asked.removeValue(forKey: kind) != nil else { return }
        save(now)
    }
    /// The asked work begins, in the background or in the open app. Nil when its time has not come or it began already.
    func took(_ kind: RunTimes.Kind, way: RunTimes.Way, now: Date = .now) -> Int? {
        guard let a = asked[kind], !a.taken, a.at <= now else { return nil }
        asked[kind]?.taken = true
        return begin(kind, planned: a.at, way: way, now: now)
    }

    #if DEBUG
    /// In place of what is kept, for screenshots.
    func seed(_ new: [RunTimes.Run]) {
        runs = new.enumerated().map { i, r in var r = r; r.n = i + 1; return r }
        next = runs.count + 1; asked = [:]
        save(.now)
    }
    #endif

    private func save(_ now: Date) {
        runs = RunTimes.pruned(runs, now: now)
        guard let file else { return }
        let s = Saved(runs: runs, asked: Dictionary(uniqueKeysWithValues: asked.map { ($0.key.rawValue, $0.value) }), next: next)
        guard let data = try? JSONEncoder().encode(s) else { return }
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        // iOS starts the app in the background only after the first unlock.
        try? data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var no = URLResourceValues()
        no.isExcludedFromBackup = true
        var at = file
        try? at.setResourceValues(no)
    }
}
