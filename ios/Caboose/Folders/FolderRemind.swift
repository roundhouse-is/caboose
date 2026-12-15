import Foundation

/// The follow-up mail that the server wrote. `about` is the silence it is for, `facts` a mark of the entries it was written from, and `mail`
/// the one of the folder that it answers.
nonisolated struct FolderDraft: Codable, Equatable, Sendable { var about: String, facts: Int, mail: Int, to: String, subject: String, body: String }

/// What a folder knows about its reminders, with the names that Android keeps it under. Days are as 2027-01-04.
nonisolated struct FolderTold: Codable, Equatable, Sendable {
    /// The person switched the reminders of this folder off.
    var off = false
    /// The day of the last notice. There is one a day.
    var day = ""
    /// What was said, or seen on the page, and on which day.
    var said: [String: String] = [:]
    /// What the person moved with Later, and to which day.
    var moved: [String: String] = [:]
    var draft: FolderDraft?

    private static let most = 40
    private static func newest(_ d: [String: String]) -> [String: String] {
        d.count <= most ? d : Dictionary(uniqueKeysWithValues: d.sorted { ($0.value, $0.key) < ($1.value, $1.key) }.suffix(most).map { ($0.key, $0.value) })
    }
    mutating func say(_ keys: [String], _ on: Day) { said = Self.newest(said.merging(keys.map { ($0, on.iso) }) { was, _ in was }) }
    mutating func move(_ about: String, to: Day) { moved[about] = to.iso; moved = Self.newest(moved) }

    init() {}
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        off = try c.get(.off, false); day = try c.get(.day, ""); said = try c.get(.said, [:]); moved = try c.get(.moved, [:]); draft = try c.decodeIfPresent(FolderDraft.self, forKey: .draft)
    }
    init(_ text: String) { self = (try? JSONDecoder().decode(Self.self, from: Data(text.utf8))) ?? Self() }
    var text: String { self == Self() ? "" : (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }

    /// With the numbers that the entries and mails have elsewhere. What is about one without a number there is left out.
    func renumbered(_ entries: [Int: Int], _ mails: [Int: Int]) -> FolderTold {
        func key(_ k: String) -> String? {
            var p = k.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            guard p[0] != "silence" else { return k }
            guard p.count > 1, let n = Int(p[1]).flatMap({ entries[$0] }) else { return nil }
            p[1] = "\(n)"
            return p.joined(separator: ":")
        }
        func keys(_ d: [String: String]) -> [String: String] { Dictionary(d.compactMap { k, v in key(k).map { ($0, v) } }) { a, _ in a } }
        var t = self
        t.said = keys(said); t.moved = keys(moved)
        if let d = draft { t.draft = mails[d.mail].map { var d = d; d.mail = $0; return d } }
        return t
    }
}

/// One thing that is worth a notice from `at` on, until `end`. `about` is what it is about, which is also what Later moves, and `key` is this
/// one notice of it.
nonisolated struct Nudge: Equatable, Identifiable, Sendable {
    /// In the order in which a notice leads with them.
    enum Kind: Int { case turn, silence, appointment, change }
    let kind: Kind, about: String, key: String, at: Moment, end: Moment?, entry: FolderEntry?, told: Bool
    var id: String { key }
    func due(_ now: Moment) -> Bool { at <= now && (end.map { now < $0 } ?? true) }
    /// The step of the person that it speaks of.
    var step: Int? { kind == .turn || entry?.kind == .step ? entry?.id : nil }
}

/// When a folder has something to say, and in which words. Pure: the same entries, memory and time give the same reminders. The rules are those
/// of the Android app. What is about bookings is not here, since there are no trips on the iPhone.
nonisolated struct FolderRemind: Sendable {
    private let s: FolderState, told: FolderTold, seen: Date?, now: Moment
    /// Days that the card of a letter takes care of, as `day` writes them.
    private let cards: Set<String>
    /// The day of the last word from the others, and of the last one from anybody. What they said on the phone counts too.
    private let theirs: Day?, last: Day?
    /// Everything that is or will be worth a notice, also what was said already.
    private(set) var all: [Nudge] = []

    init(_ s: FolderState, _ told: FolderTold, seen: Date?, now: Moment, cards: Set<String> = []) {
        self.s = s; self.told = told; self.seen = seen; self.now = now; self.cards = cards
        let spoken = s.timeline.filter { $0.said || $0.label == FolderEntry.done }
        theirs = (s.inside.filter { !$0.own }.map(\.at) + spoken.filter { $0.label != FolderEntry.done }.map(\.at)).max().map(s.day)
        last = (s.inside.map(\.at) + spoken.map(\.at)).max().map(s.day)
        if !told.off { all = (turn + silence + appointments + changes).sorted { ($0.kind.rawValue, $0.at) < ($1.kind.rawValue, $1.at) } }
    }

    /// What has to be said now.
    var due: [Nudge] { all.filter { !$0.told && $0.due(now) } }
    /// What a notice of now says: what is due, with what would come later today, since there is only one a day. A silence is never said ahead,
    /// because the answer can still come.
    var notice: [Nudge] {
        let due = due
        if due.isEmpty { return [] }
        return all.filter { n in due.contains(n) || !n.told && n.kind != .silence && n.at > now && n.at.day == now.day }.grouped(by: \.about).map { $0.all[0] }
    }
    /// What stands open on the page, said or not.
    func open(_ kind: Nudge.Kind) -> Nudge? { all.filter { $0.kind == kind && $0.due(now) && (told.moved[$0.about] ?? "") <= now.day.iso }.max { $0.at < $1.at } }
    /// When the next notice can come, or nil when nothing is ahead.
    var next: Moment? {
        all.filter { !$0.told && ($0.end.map { now < $0 } ?? true) }.compactMap { n in
            var t = max(n.at, now)
            if told.day == t.day.iso { t = Moment(t.day.plus(days: 1), Self.quietEnd) }
            t = Self.awake(t)
            // What is due now waits for a look at the mailbox or for the permission, and no clock helps with that.
            return t > now && (n.end.map { t < $0 } ?? true) ? t : nil
        }.min()
    }

    /// One notice of a later day.
    struct Planned: Equatable, Sendable { let at: Moment, nudges: [Nudge], lines: [String], plain: [String], moves: Bool }
    /// The notices from now on, if nothing changes, at most `most`. iOS shows them without Caboose, so each is made with the words of its day.
    func ahead(_ most: Int) -> [Planned] {
        var out: [Planned] = [], told = told, at = now
        // A day can also have nothing left to say.
        for _ in 0..<most * 2 where out.count < most {
            guard let t = FolderRemind(s, told, seen: seen, now: at, cards: cards).next else { break }
            let r = FolderRemind(s, told, seen: seen, now: t, cards: cards), l = r.notice
            at = t
            if l.isEmpty { continue }
            out.append(Planned(at: t, nudges: l, lines: r.lines(l, looked: false), plain: r.plain(l), moves: l.contains(where: r.canMove)))
            told.say(l.map(\.key), t.day); told.day = t.day.iso
        }
        return out
    }

    // MARK: What is worth a notice

    private struct Stage { let name: String, at: Moment, end: Moment? }
    /// `stages` as reminders. One that was moved comes on that day, and what lay before it is over.
    private func nudges(_ kind: Nudge.Kind, _ about: String, _ e: FolderEntry?, _ stages: [Stage], then: (Day) -> Stage = { Stage(name: $0.iso, at: Moment($0, Self.morning), end: nil) }) -> [Nudge] {
        let d = told.moved[about].flatMap { Day($0) }
        return (d.map { d in [then(d)] + stages.filter { $0.at.day > d } } ?? stages).map { x in
            let key = "\(about):\(x.name)"
            return Nudge(kind: kind, about: about, key: key, at: x.at, end: x.end, entry: e, told: told.said[key] != nil)
        }
    }

    private var turn: [Nudge] {
        guard let n = s.next, n.yours, let e = n.entry, let by = n.by, !cards.contains(Self.day(.step, by.iso)) else { return [] }
        // A day that has passed is said only when the person moved it there.
        return nudges(.turn, "turn:\(e.id):\(by.iso)", e, [Stage(name: "before", at: Moment(by.plus(days: -1), Self.morning), end: Moment(by, 0)), Stage(name: "last", at: Moment(by, Self.morning), end: Moment(by.plus(days: 1), 0))])
    }

    private var promise: Day? { s.promised.flatMap { FolderCheck.date($0.value) } }
    /// The day that the others promised has passed without a word from them.
    var late: Bool { if let p = promise, let last { p < now.day && p > last } else { false } }

    private var silence: [Nudge] {
        let n = s.next, promise = n?.by ?? promise
        guard n?.yours != true, let since = last, n != nil || promise != nil else { return [] }
        // It may be the answer. The page shows it, and nobody can say that there is none.
        let known = FolderKey(s.mails).senders
        if s.waiting.contains(where: { !$0.failed && known.contains(FolderFit.sender($0.sender)) && s.day($0.at) > since }) { return [] }
        let promised = promise.flatMap { $0 > since ? $0 : nil }, about = "silence:\(since.iso):\(promised?.iso ?? "")"
        let said = told.said.filter { $0.key.hasPrefix("\(about):") }.values.min().flatMap { Day($0) }
        return nudges(.silence, about, nil, [Stage(name: "1", at: Moment(promised?.plus(days: 1) ?? since.plus(days: 7), Self.morning), end: nil)] + (said.map { [Stage(name: "2", at: Moment($0.plus(days: 7), Self.morning), end: nil)] } ?? []))
    }

    private var appointments: [Nudge] {
        s.timeline.filter { $0.current && $0.kind == .appointment && !cards.contains(Self.day(.appointment, $0.value)) }.flatMap { e -> [Nudge] in
            guard let d = FolderCheck.date(e.value) else { return [] }
            let end = FolderCheck.time(e.value).map { Moment(d, 60 * $0.hour + $0.minute) } ?? Moment(d.plus(days: 1), 0)
            return nudges(.appointment, "appointment:\(e.id):\(e.value)", e, [Stage(name: "before", at: Moment(d.plus(days: -1), Self.evening), end: end)]) { x in
                Stage(name: x.iso, at: max(Moment(x, Self.quietEnd), min(Moment(x, Self.morning), end.earlier(Self.ahead))), end: end)
            }
        }
    }

    /// What a later mail changed and the person has not seen on the page. The next thing the others do is not one of them.
    private var changes: [Nudge] {
        let came = Dictionary(s.inside.filter { $0.found != nil && !$0.own && $0.readAt ?? .distantPast > seen ?? .distantPast }.map { ($0.id, $0) }) { a, _ in a }
        let step = s.next.flatMap { $0.yours ? $0.entry?.id : nil }
        return s.timeline.filter { $0.current && !$0.said && !$0.posted }.flatMap { e -> [Nudge] in
            guard let m = came[e.mail], let read = m.readAt else { return [] }
            var day: Day?
            switch e.kind {
            case .step:
                guard e.id == step else { return [] }
                day = FolderCheck.date(e.due)
            // Said once more is no change.
            case .deadline, .appointment:
                guard let d = FolderCheck.date(e.value), s.timeline.first(where: { $0.kind == e.kind && $0.sure && $0.at < e.at })?.value != e.value else { return [] }
                day = d
            case .money: if s.timeline.contains(where: { $0.kind == .money && $0.at < e.at && FolderCheck.amount($0.value) == FolderCheck.amount(e.value) }) { return [] }
            case .event, .number, .person, .plan: return []
            }
            return nudges(.change, "change:\(e.id)", e, [Stage(name: "", at: Self.awake(Moment(read, s.zone)), end: day.map { Moment($0.plus(days: 1), 0) })])
        }
    }

    // MARK: Words

    /// Whether Later can still move `n` to tomorrow.
    func canMove(_ n: Nudge) -> Bool { n.kind != .appointment || n.end.map { $0.earlier(Self.ahead) >= Moment(now.day.plus(days: 1), Self.quietEnd) } ?? true }
    /// The mail that ends the silence `n` is written.
    func ready(_ n: Nudge) -> Bool { told.draft?.about == n.about }

    /// A step, a day and its change are one thing.
    private func things(_ l: [Nudge]) -> [Nudge] { l.grouped { n in n.entry.map { "\($0.id)" } ?? n.about }.map { $0.all[0] } }
    /// What a notice says about `l`, one line for each thing. `looked`: the mailbox was asked just now.
    func lines(_ l: [Nudge], looked: Bool) -> [String] { things(l).map { words($0, looked: looked) } }
    func words(_ n: Nudge, looked: Bool = true) -> String {
        let e = n.entry, what = MailText.header(e?.words ?? "")
        func named(_ other: String) -> String { what.isBlank ? other : what }
        switch n.kind {
        case .turn:
            guard let by = last(e) else { return what }
            return by == now.day ? "Today is the last day: \(what)" : by == now.day.plus(days: 1) ? "\(what), by tomorrow" : by < now.day ? "\(what). It was due by \(by.full)" : "\(what), by \(by.full)"
        case .silence: return looked ? quiet + (ready(n) ? " A mail is ready" : "") : blind(n)
        case .appointment: return "\(named("An appointment")) \(when(e))"
        case .change:
            switch e?.kind {
            case .step: return "Your turn: \(what)" + (last(e).map { ", by \($0.full)" } ?? "")
            case .money: return "New amount: \(e?.value ?? "")" + (what.isBlank ? "" : ", \(what)")
            default: return "New date: \(e.map(FolderState.shown) ?? "")" + (what.isBlank ? "" : ", \(what)")
            }
        }
    }
    /// The same without the folder and what it is about, for an iPhone that shows notices while it is locked.
    func plain(_ l: [Nudge]) -> [String] {
        things(l).map { n in
            switch n.kind {
            case .turn: let by = last(n.entry); return by == now.day ? "Last day today: something in a folder." : by == now.day.plus(days: 1) ? "Something in a folder has its last day tomorrow." : "Something in a folder waits for you."
            case .silence: return blind(n)
            case .appointment: return "An appointment from a folder is \(when(n.entry))."
            case .change: return "Something in a folder has changed."
            }
        }.grouped { $0 }.map(\.key)
    }
    /// A notice that was planned ahead cannot say that no answer came, because nobody has looked.
    private func blind(_ n: Nudge) -> String { n.key.hasSuffix(":1") && !n.about.hasSuffix(":") ? "An answer was due yesterday. Open to see if it came." : "No news when Caboose last looked. Open to see if something came." }
    private func last(_ e: FolderEntry?) -> Day? { e.flatMap { FolderCheck.date($0.due) } }
    private func when(_ e: FolderEntry?) -> String {
        guard let e, let d = FolderCheck.date(e.value) else { return "" }
        return (d == now.day ? "today" : d == now.day.plus(days: 1) ? "tomorrow" : "on \(d.full)") + (FolderCheck.time(e.value).map { String(format: " at %02d:%02d", $0.hour, $0.minute) } ?? "")
    }
    /// How long nothing has come, or only that when no mail of theirs is in the folder.
    var quiet: String { theirs.map { "No news since \($0.year == now.day.year || $0 > now.day.plus(months: -6) ? $0.short : $0.long)." } ?? "No answer yet." }

    static func day(_ kind: FolderEntry.Kind, _ value: String) -> String { "\(kind.rawValue):\(value)" }
    private static let morning = 9 * 60, evening = 18 * 60
    /// Minutes before an appointment after which a reminder of it is too late.
    private static let ahead = 120
    private static let quietStart = 22 * 60, quietEnd = 7 * 60
    static func asleep(_ t: Moment) -> Bool { t.minute >= quietStart || t.minute < quietEnd }
    /// `t`, or the end of the quiet hours that it falls in.
    static func awake(_ t: Moment) -> Moment { asleep(t) ? Moment(t.minute < quietEnd ? t.day : t.day.plus(days: 1), quietEnd) : t }
}

private nonisolated extension Moment {
    func earlier(_ minutes: Int) -> Moment { minutes <= minute ? Moment(day, minute - minutes) : Moment(day.plus(days: -1), minute - minutes + 1_440) }
}
