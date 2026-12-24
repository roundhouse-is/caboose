import Foundation

/// What the phone remembers of one computer. Never print it: the state names files, folders and people. Times are seconds since 1970.
nonisolated struct KnownComputer: Sendable {
    enum Goodbye: String, Sendable { case closed, uninstalled }

    let id: String
    /// Nil until somebody there gave it one.
    var name: String?
    /// What the computer said last about this phone.
    var access = ComputerStanding.in
    var state: ComputerState?
    /// The highest number of news that was shown or written down.
    var shown = 0
    /// The works whose end is not whole on this phone yet, by the number of that news.
    var ends: [Int: ComputerId] = [:]
    /// When it was last heard.
    var contact = 0
    /// Set when its last word was a goodbye.
    var goodbye: Goodbye?

    /// The live line goes on after it, and it is the only number that the computer may get as `seen`: with it the computer forgets the files that
    /// did not work, so it stays before each end that is not whole here.
    var seen: Int { ends.keys.min().map { min(shown, $0 - 1) } ?? shown }
}

/// The computers of this phone, and what each message of theirs changes. It keeps nothing by itself. The Android app has the same rules,
/// held by `computer/book.json`. A computer that is not in the book was disconnected: a late message does not bring it back.
nonisolated struct ComputerBook: Sendable {
    private(set) var computers: [KnownComputer] = []

    subscript(id: String) -> KnownComputer? { computers.first { $0.id == id } }

    /// After the yes at the computer, and only then. Connected again means a new phone to the computer, so nothing of before counts.
    mutating func connected(_ hello: ComputerHello, now: Int) {
        guard case .in = hello.standing else { return }
        remove(hello.computer)
        computers.append(KnownComputer(id: hello.computer, name: hello.name, contact: now))
    }

    mutating func remove(_ id: String) { computers.removeAll { $0.id == id } }

    /// It answers, so it is not closed any more.
    mutating func hears(_ hello: ComputerHello, now: Int) {
        change(hello.computer) { $0.name = hello.name; $0.access = hello.standing; $0.contact = now; $0.goodbye = nil }
    }

    /// Returns the news that the person has not seen yet.
    mutating func hears(_ id: String, _ live: ComputerLive, now: Int) -> ComputerNumbered? {
        guard let known = self[id] else { return nil }
        change(id) { c in
            c.contact = now
            switch live {
            // Only a phone that is in gets a state, so this also puts it back.
            case .state(let s): c.name = s.computer.name; c.access = .in; c.state = s; c.goodbye = nil
            case .standing(let s): c.access = s
            case .goodbye(let g): c.goodbye = g.removed ? .uninstalled : .closed
            // A work that got further comes alone, without a new state.
            case .work(let w): c.state = c.state?.with(works: c.state?.works.map { $0.work == w.work ? w : $0 } ?? [])
            case .news(let n): if case .workEnded(let end) = n.news, Int(n.n) > known.shown { c.ends[Int(n.n)] = end.work }
            case .turn: break
            }
        }
        guard case .news(let n) = live, Int(n.n) > known.shown || known.ends[Int(n.n)] != nil else { return nil }
        return n
    }

    /// News up to this number were shown or written down. It never goes back, also when two come in the wrong order.
    mutating func shown(_ id: String, news: Int) { change(id) { $0.shown = max($0.shown, news) } }

    /// Everything that the computer has of the end of this work is on the phone, see `WorkEnds`.
    mutating func stored(_ id: String, work: ComputerId) { change(id) { $0.ends = $0.ends.filter { $0.value != work } } }

    private mutating func change(_ id: String, _ f: (inout KnownComputer) -> Void) {
        if let i = computers.firstIndex(where: { $0.id == id }) { f(&computers[i]) }
    }
}

nonisolated extension ComputerState {
    func with(works: [ComputerWork]) -> ComputerState {
        .init(news: news, computer: computer, you: you, others: others, ai: ai, can: can, services: services, folders: folders, ownFolder: ownFolder, works: works, asks: asks)
    }
}
