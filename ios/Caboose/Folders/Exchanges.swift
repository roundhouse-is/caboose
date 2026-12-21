import Foundation

/// The questions asked from the box of a folder page, each a short chat of its own that folds into a row of Work. See
/// docs/design/folder-work.md. The rules are those of `Exchanges` in the Android app, shared through `folder-work.json`.
nonisolated enum Exchanges {
    /// A sheet left open this long with nothing new from the person starts a new exchange with the next message.
    static let quiet: TimeInterval = 30 * 60
    /// Finished work stays in Recent this long, at most `recentRows` rows.
    static let recentFor: TimeInterval = 3 * 86_400
    static let recentRows = 2
    private static let week: TimeInterval = 7 * 86_400
    static let noted = "Noted in the folder"
    /// Under Close while an answer is written: closing does not stop it.
    static let keepsGoing = "Keeps going if you close this."

    enum State: String, Sendable { case done, working, waiting, failed }
    /// One exchange as Work shows it. `at` is its newest moment; `unseen` has a dot until it is opened.
    struct Row: Equatable, Sendable, Identifiable {
        var id: String, title: String, line: String, state: State, at: Date, unseen = false
    }
    /// What the folder page shows. `summary` stands for the rest, behind Show all.
    struct Part: Equatable { var needs: [Row] = [], working: [Row] = [], recent: [Row] = [], summary: String? = nil, shown = false }

    private static func newest(_ rows: [Row]) -> [Row] { rows.sorted { $0.at > $1.at } }

    /// Work on the folder page. At the largest text the recent rows step behind Show all and are counted in the summary.
    static func part(_ rows: [Row], now: Date, big: Bool) -> Part {
        let needs = newest(rows.filter { $0.state == .waiting || $0.state == .failed })
        let working = newest(rows.filter { $0.state == .working })
        let done = newest(rows.filter { $0.state == .done })
        let recent = Array(done.filter { now.timeIntervalSince($0.at) < recentFor }.prefix(recentRows))
        let earlier = done.count - recent.count
        func q(_ n: Int) -> String { n == 1 ? "question" : "questions" }
        let summary: String? =
            if big && !recent.isEmpty && earlier > 0 { "\(recent.count) recent, \(earlier) earlier" }
            else if big && !recent.isEmpty { "\(recent.count) recent \(q(recent.count))" }
            else if earlier > 0 { "\(earlier) earlier \(q(earlier))" }
            else { nil }
        return Part(needs: needs, working: working, recent: big ? [] : recent, summary: summary, shown: !rows.isEmpty)
    }

    /// Show all: every exchange, newest first, under This week and Earlier. A group without rows is left out.
    static func groups(_ rows: [Row], now: Date) -> [(title: String, rows: [Row])] {
        let all = newest(rows)
        let week = all.filter { now.timeIntervalSince($0.at) < Self.week }, older = all.filter { now.timeIntervalSince($0.at) >= Self.week }
        return [("This week", week), ("Earlier", older)].filter { !$0.1.isEmpty }.map { (title: $0.0, rows: $0.1) }
    }

    /// The rows whose title or line holds every word of `q`, in any case.
    static func search(_ rows: [Row], _ q: String) -> [Row] {
        let words = q.lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
        return newest(rows).filter { r in let t = (r.title + " " + r.line).lowercased(); return words.allSatisfy(t.contains) }
    }

    /// True when a message now starts a new exchange: nothing came from the person for `quiet` since the sheet was opened or they last wrote.
    static func startsNew(opened: Date, said: Date?, now: Date) -> Bool { now.timeIntervalSince(max(opened, said ?? .distantPast)) >= quiet }

    private static func format(_ pattern: String, _ zone: TimeZone) -> DateFormatter {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = pattern
        return f
    }
    private static func calendar(_ zone: TimeZone) -> Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = zone; return c }
    private static func today(_ a: Date, _ now: Date, _ zone: TimeZone) -> Bool { calendar(zone).isDate(a, inSameDayAs: now) }
    private static func date(_ a: Date, _ now: Date, _ zone: TimeZone) -> String {
        let c = calendar(zone)
        return format(c.component(.year, from: a) == c.component(.year, from: now) ? "EEE d MMM" : "EEE d MMM yyyy", zone).string(from: a)
    }
    private static func time(_ a: Date, _ zone: TimeZone) -> String { format("HH:mm", zone).string(from: a) }
    private static func clock(_ a: Date, _ now: Date, _ zone: TimeZone) -> String { today(a, now, zone) ? time(a, zone) : date(a, now, zone) + ", " + time(a, zone) }

    /// When a row happened: "Today 09:44", else the day.
    static func stamp(_ a: Date, now: Date = .now, zone: TimeZone = .current) -> String { today(a, now, zone) ? "Today " + time(a, zone) : date(a, now, zone) }
    static func started(_ a: Date, now: Date = .now, zone: TimeZone = .current) -> String { "Started " + clock(a, now, zone) }
    /// The quiet line at the end of a closed exchange. Typing goes on with it, so there is no button.
    static func closed(_ a: Date, now: Date = .now, zone: TimeZone = .current) -> String {
        "Closed " + (today(a, now, zone) ? "today, " + time(a, zone) : clock(a, now, zone)) + ". A message goes on with it."
    }

    /// The line of a finished row: the first sentence of the last answer, cut as a notice is, and whether it noted something.
    static func line(_ answer: String, noted: Bool) -> String {
        let l = answer.isBlank ? "" : NoticeText.line(answer)
        guard noted else { return l }
        guard let last = l.last else { return Self.noted }
        return l + (".!?…".contains(last) ? " " : ". ") + Self.noted
    }

    /// The work line of the folder card: what runs now, newest first. Blank when nothing does.
    static func workLine(_ working: [Row], now: Date = .now, zone: TimeZone = .current) -> String {
        working.isEmpty ? "" : "Working: " + newest(working).map { "\($0.title), started \(clock($0.at, now, zone))" }.joined(separator: "; ")
    }

    /// The lines that go with the card, whole, in their order, in at most a third of its `room`.
    static func extras(_ lines: [String], room: Int) -> [String] {
        var left = room / 3
        return lines.filter { l in
            guard l.count + 1 <= left else { return false }
            left -= l.count + 1
            return true
        }
    }

    /// Where the New line stands: above the first answer after the `seen` items that the person had seen. Nil when nothing is new.
    static func newAt(_ answers: [Bool], seen: Int) -> Int? { answers.indices.first { $0 >= seen && answers[$0] } }
}

nonisolated extension NoticeText {
    /// The line of a notice that is not pulled open, as on Android: the first sentence of the first paragraph, list item or quote, without
    /// marks. A heading only when there is nothing else.
    static func line(_ md: String) -> String {
        let blocks = Markdown.blocks(md)
        func said(_ b: Block) -> String? {
            switch b { case .paragraph(let t), .quote(let t): t; case .item(_, let t, _): t; case .heading(_, let t): t; default: nil }
        }
        func heading(_ b: Block) -> Bool { if case .heading = b { true } else { false } }
        let first = blocks.first { !heading($0) && said($0) != nil } ?? blocks.first(where: heading)
        let words = plain(first.flatMap(said) ?? md, most: .max).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return cut(sentence(words), 160)
    }
    private static let end = Finder(#"[.!?…](?=\s+[\p{Lu}\d]|\s*$)"#)
    /// Up to the first end of a sentence: a stop before a capital or a digit. One within the first words, as after "Dr.", does not count.
    static func sentence(_ s: String) -> String {
        guard let r = end.places(s).first(where: { $0.location >= 20 }) else { return s }
        return (s as NSString).substring(to: r.location + r.length)
    }
}
