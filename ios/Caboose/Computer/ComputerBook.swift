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
    /// The highest number of news that was shown or written down. The live line goes on after it.
    var seen = 0
    /// When it was last heard.
    var contact = 0
    /// Set when its last word was a goodbye.
    var goodbye: Goodbye?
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
            case .news, .turn, .work: break
            }
        }
        guard case .news(let n) = live, Int(n.n) > known.seen else { return nil }
        return n
    }

    /// News up to this number were shown or written down. It never goes back, also when two come in the wrong order.
    mutating func shown(_ id: String, news: Int) { change(id) { $0.seen = max($0.seen, news) } }

    private mutating func change(_ id: String, _ f: (inout KnownComputer) -> Void) {
        if let i = computers.firstIndex(where: { $0.id == id }) { f(&computers[i]) }
    }
}
