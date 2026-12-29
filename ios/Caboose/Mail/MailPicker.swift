import Foundation

/// The numbers of mails, each with the time it came. `inboxOnly` when the mailbox has no folder with all mails.
nonisolated struct MailsFound: Sendable { var mails: [(uid: Int, at: Date?)], inboxOnly = false }

/// One mail of the list, from the mailbox `box`. `mail` has its header and the names of its files, not its text.
struct PickRow: Identifiable, Hashable {
    let box: Int, mail: Mail
    var id: String { "\(box) \(mail.uid)" }
    static func == (a: PickRow, b: PickRow) -> Bool { a.id == b.id }
    func hash(into h: inout Hasher) { h.combine(id) }
    /// A sender without a name is known by the address.
    var who: String { [MailText.header(mail.name), mail.from].first { !$0.isBlank } ?? "Unknown sender" }
    var subject: String { let s = MailText.header(mail.subject); return s.isBlank ? "No subject" : s }
    var files: [Parsed.Attachment] { MailPick.files(mail.parsed.attachments) }
}

/// How a mailbox stands with the last question. A `slow` one still works on it, and its mails come when it answers.
enum PickBox { case asking, slow, done, down, offline, signIn, noSearch }

/// What a look that found nothing knows: the nearest `span` that has mails and how many, or no span when there are none at all.
struct PickMore: Equatable { var span: PickSpan?, count = 0 }

/// What the page to pick mails knows and does, apart from how it looks. Each mailbox has one connection while the page is open and answers for itself,
/// so that a slow one holds up nobody. What is ticked stays through a new search, a fault and a mailbox that is asked again.
@Observable final class MailPicker {
    private(set) var typed = ""
    private(set) var address = ""
    private(set) var inside = false
    private(set) var time = PickTime()
    /// Each mailbox by its number, in the order of the accounts.
    private(set) var boxes: [(id: Int, name: String, state: PickBox)] = []
    private(set) var rows: [PickRow] = []
    /// All that were found, of which `rows` are loaded.
    private(set) var total = 0
    private(set) var picked: [PickRow] = []
    private(set) var loadingMore = false
    private(set) var inboxOnly: Set<Int> = []
    /// Nil while it is not known.
    private(set) var more: PickMore?
    let purpose: PickFor

    var asked: Bool { !typed.isBlank || !address.isEmpty }
    /// Nothing is there yet and a mailbox is still asked.
    var waiting: Bool { rows.isEmpty && boxes.contains { $0.state == .asking } }
    var open: Bool { boxes.contains { $0.state == .asking || $0.state == .slow } }
    func name(_ box: Int) -> String { boxes.first { $0.id == box }?.name ?? "" }
    func state(_ box: Int) -> PickBox? { boxes.first { $0.id == box }?.state }

    /// One mailbox with its connection. One that hangs cannot be asked twice, so to try again is to begin a new one.
    private final class Line {
        typealias Work = @MainActor @Sendable (MailBackend) async -> Bool
        private let desk: MailDesk, box: Int
        private var waiting: [Work] = [], bell: CheckedContinuation<Void, Never>?, run: Task<Void, Never>?, shut = false
        /// Who is told when the connection ends before the answer came.
        private var asking: [Int: (Error) -> Void] = [:], number = 0
        init(_ desk: MailDesk, _ box: Int) { self.desk = desk; self.box = box }

        func ask<T: Sendable>(_ act: @escaping @MainActor @Sendable (MailBackend) async throws -> T) async throws -> T {
            let had = run != nil
            do { return try await once(act) } catch let e as MailFault where had && e.kind == .offline {
                // A server hangs up after a while of silence, as when somebody reads a mail. That says nothing about the mailbox, so it is asked once more.
                return try await once(act)
            }
        }
        private func once<T: Sendable>(_ act: @escaping @MainActor @Sendable (MailBackend) async throws -> T) async throws -> T {
            try await withCheckedThrowingContinuation { (c: CheckedContinuation<T, Error>) in
                guard !shut else { c.resume(throwing: CancellationError()); return }
                number += 1
                let mine = number
                asking[mine] = { c.resume(throwing: $0) }
                waiting.append { [weak self] s in
                    do { let r = try await act(s); if self?.asking.removeValue(forKey: mine) != nil { c.resume(returning: r) }; return true } catch {
                        if self?.asking.removeValue(forKey: mine) != nil { c.resume(throwing: error) }
                        // After words that a server does not know the connection is as good as before.
                        return (error as? MailFault)?.kind == .noSearch || error is ToolFault
                    }
                }
                bell?.resume(); bell = nil
                if run == nil { start() }
            }
        }
        private func start() {
            run = Task { [weak self, desk, box] in
                var end: Error = MailFault.offline
                do {
                    try await desk.session(box) { s in
                        while let work = await self?.next() { if !(await work(s)) { return } }
                    }
                } catch { end = error }
                guard let self else { return }
                run = nil
                tell(end)
            }
        }
        private func next() async -> Work? {
            while waiting.isEmpty, !shut { await withCheckedContinuation { bell = $0 } }
            return shut ? nil : waiting.removeFirst()
        }
        private func tell(_ e: Error) { let told = asking.values; asking = [:]; waiting = []; told.forEach { $0(e) } }
        func close() {
            shut = true; bell?.resume(); bell = nil; run?.cancel()
            tell(CancellationError())
        }
    }

    private let desk: MailDesk, calendar: Calendar, now: () -> Date, slowAfter: Duration, room: Int
    private var lines: [Int: Line] = [:]
    /// What each mailbox found and has not loaded.
    private var left: [Int: [(uid: Int, at: Date?)]] = [:]
    /// Every row that was loaded while the page is open: what fits by its words is found again also where a server knows whole words only.
    private var seen: [String: (row: PickRow, at: Date?)] = [:]
    private var whole: [String: Mail] = [:]
    private var turn = 0
    private var jobs: [Task<Void, Never>] = []

    /// `room` is how many more may be ticked.
    init(_ desk: MailDesk, _ purpose: PickFor, room: Int? = nil, calendar: Calendar = .current, now: @escaping () -> Date = { .now }, slowAfter: Duration = .seconds(6)) {
        self.desk = desk; self.purpose = purpose; self.calendar = calendar; self.now = now; self.slowAfter = slowAfter; self.room = room ?? purpose.most
        let all = desk.boxes().filter(\.read)
        boxes = all.map { b in (b.id, MailName.of(MailName.Box(address: b.address, provider: b.provider), all.map { MailName.Box(address: $0.address, provider: $0.provider) }), .asking) }
        for b in all { lines[b.id] = Line(desk, b.id) }
    }

    /// Looks with what is set. Called once for the newest mails, and by each change.
    func look() {
        turn += 1; jobs.forEach { $0.cancel() }; jobs = []; left = [:]
        for i in boxes.indices { boxes[i].state = .asking }
        rows = []; total = 0; more = nil; loadingMore = false; inboxOnly = []
        let range = MailPick.range(time, now: now(), calendar)
        for b in boxes { go(turn, b.id, range) }
    }
    func find(_ words: String, address: String = "") { typed = words.trimmingCharacters(in: .whitespacesAndNewlines); self.address = address; inside = false; look() }
    func set(_ t: PickTime) { time = t; look() }
    func lookInside() { inside = true; look() }
    /// Asks `box` again and leaves what the others gave.
    func again(_ box: Int) {
        guard lines[box] != nil else { return }
        lines[box]?.close(); lines[box] = Line(desk, box); mark(turn, box, .asking); go(turn, box, MailPick.range(time, now: now(), calendar))
    }

    private func mark(_ t: Int, _ box: Int, _ to: PickBox) { if t == turn, let i = boxes.firstIndex(where: { $0.id == box }) { boxes[i].state = to } }

    private func go(_ t: Int, _ box: Int, _ range: Range<Date>?) {
        guard let line = lines[box] else { return }
        guard desk.reads(box) else { mark(t, box, .signIn); settled(t); return }
        let words = typed, inside = inside
        jobs.append(Task { [slowAfter] in
            try? await Task.sleep(for: slowAfter)
            if !Task.isCancelled, state(box) == .asking, lines[box] === line { mark(t, box, .slow) }
        })
        jobs.append(Task {
            do {
                let f = try await found(line, range), first = Array(f.mails.prefix(MailPick.step)), heads = try await load(line, box, first)
                guard t == turn, lines[box] === line else { return }
                left[box] = Array(f.mails.dropFirst(MailPick.step))
                // Of those on the phone already, the ones that the mailbox did not name.
                let named = Set(f.mails.map { "\(box) \($0.uid)" })
                let also = inside || words.isEmpty ? [] : seen.values.filter { r, at in
                    r.box == box && !named.contains(r.id) && (range == nil || at.map { range!.contains($0) } == true) && MailPick.fits(words, name: r.mail.name, address: r.mail.from, subject: r.mail.subject)
                }.map(\.row)
                let came = Dictionary(first.map { ($0.uid, $0.at) }) { a, _ in a }
                for r in heads { seen[r.id] = (r, came[r.mail.uid].flatMap(\.self) ?? r.mail.date) }
                rows = sorted(rows.filter { $0.box != box } + heads + also); total += f.mails.count + also.count
                if f.inboxOnly { inboxOnly.insert(box) }
                mark(t, box, .done)
            } catch {
                guard !(error is CancellationError), t == turn, lines[box] === line else { return }
                mark(t, box, trouble(error))
            }
            settled(t)
        })
    }
    /// A mailbox that did not answer while the iPhone has a network is one that did not answer, and only an iPhone without one has no connection.
    private func trouble(_ e: Error) -> PickBox {
        guard let f = e as? MailFault else { return e is ToolFault ? .signIn : .down }
        return f.refused || f.kind == .notConnected ? .signIn : f.kind == .noSearch ? .noSearch : f.kind == .offline && !desk.network() ? .offline : .down
    }

    private func found(_ line: Line, _ range: Range<Date>?) async throws -> MailsFound {
        let typed = typed, address = address, inside = inside, calendar = calendar, dates = range != nil
        func words(_ plain: Bool) -> String { MailPick.criteria(typed, address: address, range, calendar, inside: inside, plain: plain) }
        var f: MailsFound
        do { let c = words(false); f = try await line.ask { try await $0.found(c, dates: dates) } } catch let e as MailFault where e.kind == .noSearch && address.isEmpty && MailPick.hasPlain(typed) {
            // This server does not know UTF-8. "Mueller" can still be looked for.
            let c = words(true); f = try await line.ask { try await $0.found(c, dates: dates) }
        }
        if let range { f.mails = f.mails.filter { $0.at.map(range.contains) ?? true } }
        return f
    }
    private func load(_ line: Line, _ box: Int, _ l: [(uid: Int, at: Date?)]) async throws -> [PickRow] {
        let uids = l.map(\.uid)
        return uids.isEmpty ? [] : try await line.ask { try await $0.rows(uids) }.map { PickRow(box: box, mail: $0) }
    }
    private func sorted(_ l: [PickRow]) -> [PickRow] { l.sorted { ($0.mail.date ?? .distantPast) > ($1.mail.date ?? .distantPast) } }

    /// Once every mailbox that works has said that it has nothing, the next times are tried until one has a mail.
    private func settled(_ t: Int) {
        let answered = boxes.filter { $0.state == .done }.map(\.id)
        guard t == turn, !open, rows.isEmpty, !answered.isEmpty, more == nil else { return }
        jobs.append(Task {
            for span in MailPick.wider(time) {
                let range = MailPick.range(PickTime(span: span), now: now(), calendar)
                var n = 0
                for b in answered {
                    guard let l = lines[b] else { return }
                    // One that gives no answer now is shown like one that never did, and the others are looked through without it.
                    do { n += try await found(l, range).mails.count } catch {
                        if !(error is CancellationError), t == turn, lines[b] === l { mark(t, b, trouble(error)); settled(t) }
                        return
                    }
                }
                guard t == turn else { return }
                if n > 0 { more = PickMore(span: span, count: n); return }
            }
            if t == turn { more = PickMore() }
        })
    }

    /// The next rows, when the end of the list comes into view.
    func next() {
        let todo = left.filter { !$0.value.isEmpty }, t = turn
        guard !loadingMore, !todo.isEmpty else { return }
        loadingMore = true
        jobs.append(Task {
            for (box, all) in todo {
                guard let line = lines[box] else { continue }
                let l = Array(all.prefix(MailPick.step))
                do {
                    let got = try await load(line, box, l)
                    guard t == turn else { return }
                    left[box] = Array((left[box] ?? []).dropFirst(l.count))
                    for r in got { seen[r.id] = (r, r.mail.date) }
                    let had = Set(rows.map(\.id))
                    rows = sorted(rows + got.filter { !had.contains($0.id) })
                } catch {
                    guard t == turn, !(error is CancellationError) else { return }
                    mark(t, box, trouble(error)); left[box] = []
                }
            }
            if t == turn { loadingMore = false }
        })
    }

    /// False when no more go at once.
    @discardableResult func tick(_ r: PickRow) -> Bool {
        if picked.contains(r) { picked.removeAll { $0 == r }; return true }
        guard picked.count < room else { return false }
        picked.append(r); return true
    }

    /// True when more than `r` is ticked, so that it goes in together with the others.
    func others(_ r: PickRow) -> Bool { picked.contains { $0 != r } }
    /// Ticks `r` if it is not. False when no more go at once.
    func hold(_ r: PickRow) -> Bool { picked.contains(r) || tick(r) }

    /// All of one mail, fetched once.
    func read(_ r: PickRow) async throws -> Mail {
        if let m = whole[r.id] { return m }
        guard let line = lines[r.box] else { throw CancellationError() }
        guard desk.reads(r.box) else { throw MailFault(.signInAgain, "\(name(r.box)) needs you to sign in again.") }
        let uid = r.mail.uid
        guard let m = try await line.ask({ try await $0.get(all: true, uid) }) else { throw MailFault(.other, "\"\(r.subject)\" is not in the mailbox any more.") }
        whole[r.id] = m
        return m
    }
    /// All of what is ticked, in the order of the ticks. Nothing is ticked off when it fails, and what was fetched is not fetched again.
    func readPicked() async throws -> [(box: Int, mail: Mail)] {
        var out: [(Int, Mail)] = []
        for r in picked { out.append((r.box, try await read(r))) }
        return out
    }
    func close() { turn += 1; jobs.forEach { $0.cancel() }; jobs = []; lines.values.forEach { $0.close() } }
}
