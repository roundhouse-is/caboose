import Foundation

/// What the phone remembers of one computer. Never print it: the state names files, folders and people. Times are seconds since 1970.
nonisolated struct KnownComputer: Sendable {
    enum Goodbye: String, Codable, Sendable { case closed, uninstalled }

    let id: String
    /// Of this pairing alone. What still comes over the line of an earlier one has another, see `ComputerStore.change`.
    let pairing: String
    /// Nil until somebody there gave it one.
    var name: String?
    /// What the computer said last about this phone.
    var access = ComputerStanding.in
    var state: ComputerState?
    /// The highest number of news that was shown or written down.
    var shown = 0
    /// The works whose end is not whole on this phone yet, by the number of that news.
    var ends: [Int: OpenEnd] = [:]
    /// The ends that were never found, by the same number. One stays until a page has said so and its news cannot come again.
    var gaveUp: [Int: GivenUp] = [:]
    /// The computer has confirmed `seen` up to here.
    var confirmed = 0
    /// When it was last heard.
    var contact = 0
    /// Set when its last word was a goodbye.
    var goodbye: Goodbye?
    /// Since when it could not be checked, see `ComputerNotVerified`. Nil when it was at the last look.
    var unchecked: Int?
    /// When it said its `state`. A greeting moves `contact` alone.
    var stateAt = 0
    /// Where it is found from now on, in its own words. Nil as long as it has not said it. Nothing dials them yet.
    var ways: [String]?
    /// The services to which the person said yes, by their ids. No question goes to another one that is not at home, see `WhoAnswers`.
    var services: Set<ComputerId> = []
    /// Those whose quiet line the person has had. That is no yes.
    var told: Set<ComputerId> = []
    /// What it said last that it can. Kept over a restart, because the tools of a chat depend on it before the computer has answered.
    var can: [String] = []
    /// The jobs that a service added there did when it said its `state` last. Nil when it has not since the app can keep that. See
    /// `PhoneLacks.shared`.
    var shares: Set<String>?
    /// Where the person signed in there, nil until it has said that since the app started.
    var sites: [ComputerSignIn]?

    /// The live line goes on after it, and it is the only number that the computer may get as `seen`: with it the computer forgets the files that
    /// did not work, so it stays before each end that is not whole here, until that is given up. It is sent at each connection until it is
    /// `confirmed`.
    var seen: Int { ends.keys.min().map { min(shown, $0 - 1) } ?? shown }

    mutating func tidy() { gaveUp = gaveUp.filter { !($0.value.told && $0.key <= shown) } }
}

/// Since when something is so, on a clock that may be wrong for a moment.
nonisolated struct Since: Codable, Equatable, Sendable {
    static let day = 24 * 60 * 60
    let at: Int
    /// Where the clock stood before it went back. When it is there again, it was right, and the time counts from here.
    var before: Int?
    /// The last look that found the time over, and how many did, each a day after the one before.
    var over: Int?
    var looks = 0

    /// Nil when `span` is over. Three looks on different days have to find that, so one jump of the clock ends nothing.
    func look(_ span: Int, now: Int) -> Since? {
        if at > now { return Since(at: now, before: max(at, before ?? at)) }
        let from = before.flatMap { $0 <= now ? $0 : nil } ?? at
        if now - from < span { return Since(at: at, before: before) }
        guard let over, over <= now else { return Since(at: at, before: before, over: now, looks: 1) }
        if now - over < Self.day { return self }
        return looks < 2 ? Since(at: at, before: before, over: now, looks: looks + 1) : nil
    }
}

/// The end of a work that is not whole on this phone.
nonisolated struct OpenEnd: Codable, Equatable, Sendable {
    let work: ComputerId
    /// Since the computer answered first that it has neither the work nor its list.
    var unknown: Since?
}

nonisolated struct GivenUp: Codable, Equatable, Sendable {
    let work: ComputerId
    /// A page has said so.
    var told = false
}

/// A computer that this phone has met and that is not connected yet. Nothing may be sent to it but the pairing.
nonisolated struct MetComputer: Equatable, Sendable {
    let id: String, pairing: String
    /// The person said on this phone that the words match, or the phone read the key from the screen.
    var yesHere: Bool
    var yesThere = false
    var name: String?
    /// This phone is connected to this computer already, under another key of the phone: each pairing brings a new one, and the entry stays one.
    /// A stranger under the same id never gets this far, see `ComputerStore.meets`.
    var replaces = false
}

/// The computers of this phone, and what each message of theirs changes. It keeps nothing by itself. The Android app has the same rules,
/// held by `computer/book.json`. The line that a message came over says which computer it is, never the message. A computer that is not in the
/// book was disconnected: a late message does not bring it back.
nonisolated struct ComputerBook: Sendable {
    private(set) var computers: [KnownComputer] = []
    private(set) var met: [MetComputer] = []

    init(_ computers: [KnownComputer] = []) { self.computers = computers }

    subscript(id: String) -> KnownComputer? { computers.first { $0.id == id } }

    /// The computer took the code. After a `typed` one the phone does not know whose key it got, so the person has to compare the words.
    mutating func meets(_ id: ComputerId, _ pairing: String, typed: Bool, sameKey: Bool = false) {
        guard RequestId.fits(id) else { return }
        unmet(id)
        met.append(MetComputer(id: id, pairing: pairing, yesHere: !typed, replaces: self[id] != nil && !sameKey))
    }

    /// "They match" on this phone. True when that connects it.
    @discardableResult mutating func theyMatch(_ id: ComputerId, _ pairing: String, now: Int) -> Bool { joined(id, pairing, now) { $0.yesHere = true } }

    /// The answer to the pairing. Anything but a yes or a wait there ends it. True when it is connected now.
    @discardableResult mutating func connected(_ line: ComputerId, _ pairing: String, _ hello: ComputerHello, now: Int) -> Bool {
        guard hello.computer == line, met.contains(where: { $0.id == line && $0.pairing == pairing }) else { return false }
        switch hello.standing {
        case .in: return joined(line, pairing, now) { $0.yesThere = true; $0.name = hello.name }
        case .waiting: return false
        case .removed, .visitOver, .unknown: unmet(line); return false
        }
    }

    /// The words do not match, or the person gave up. One that was connected before stays.
    mutating func unmet(_ id: ComputerId) { met.removeAll { $0.id == id } }

    /// Both sides have to say yes, in any order. Connected again means a new phone to the computer, so nothing of before counts.
    private mutating func joined(_ id: ComputerId, _ pairing: String, _ now: Int, _ f: (inout MetComputer) -> Void) -> Bool {
        guard let i = met.firstIndex(where: { $0.id == id && $0.pairing == pairing }) else { return false }
        f(&met[i])
        let new = met[i]
        guard new.yesHere, new.yesThere else { return false }
        remove(id)
        computers.append(KnownComputer(id: id, pairing: pairing, name: new.name, contact: now))
        return true
    }

    mutating func remove(_ id: String) { unmet(id); computers.removeAll { $0.id == id } }

    /// It answers, so it is not closed any more. One that calls itself something else than the computer of this line is not listened to.
    mutating func hears(_ line: ComputerId, _ hello: ComputerHello, now: Int) {
        guard hello.computer == line else { return }
        change(line) { $0.name = hello.name; $0.access = hello.standing; $0.contact = now; $0.goodbye = nil; $0.unchecked = nil }
    }

    /// The time of the first look stays, unless the clock went back behind it.
    mutating func notChecked(_ id: ComputerId, now: Int) { change(id) { $0.unchecked = min($0.unchecked ?? now, now) } }

    /// Returns the news that the person has not seen yet and that is still so, see `ContractRules.isStillNews`.
    mutating func hears(_ id: String, _ live: ComputerLive, now: Int) -> ComputerNumbered? {
        guard let known = self[id] else { return nil }
        change(id) { c in
            c.contact = now
            switch live {
            // Only a phone that is in gets a state, so this also puts it back.
            case .state(let s): c.name = s.computer.name; c.access = .in; c.state = s; c.can = s.can; c.shares = PhoneLacks.shared(s); c.stateAt = now; c.goodbye = nil; Self.sees(&c.ends, s.works); if let ways = s.ways { c.ways = ways.filter { w in Self.ways.contains { w.hasPrefix($0) } } }
            case .standing(let s): c.access = s
            case .goodbye(let g): c.goodbye = g.removed ? .uninstalled : .closed
            // A work that got further comes alone, without a new state.
            case .work(let w): Self.sees(&c.ends, [w]); c.state = c.state?.with(works: c.state?.works.map { $0.work == w.work ? w : $0 } ?? [])
            case .news(let n): if case .workEnded(let end) = n.news, Int(n.n) > known.shown, c.ends[Int(n.n)] == nil, c.gaveUp[Int(n.n)] == nil { c.ends[Int(n.n)] = OpenEnd(work: end.work) }
            case .turn: break
            }
        }
        guard case .news(let n) = live, Int(n.n) > known.shown || known.ends[Int(n.n)] != nil, ContractRules.isStillNews(n, known.state) else { return nil }
        return n
    }

    /// A work that began over a call. The live line changes only those that are there.
    mutating func has(_ id: String, _ work: ComputerWork) {
        change(id) { c in
            guard let s = c.state else { return }
            c.state = s.with(works: s.works.contains { $0.work == work.work } ? s.works.map { $0.work == work.work ? work : $0 } : [work] + s.works)
        }
    }

    mutating func signedIn(_ id: String, _ sites: [ComputerSignIn]) { change(id) { $0.sites = sites } }

    /// News up to this number were shown or written down. It never goes back, also when two come in the wrong order.
    mutating func shown(_ id: String, news: Int) { change(id) { $0.shown = max($0.shown, news); $0.tidy() } }

    private static let ways = ["direct:", "iroh://"]

    /// The name of this service was shown, and the person went on.
    mutating func sees(_ id: String, service: ComputerId) { change(id) { $0.services.insert(service) } }
    mutating func hasRead(_ id: String, service: ComputerId) { change(id) { $0.told.insert(service) } }

    /// The computer took this `seen`.
    mutating func confirmed(_ id: String, seen: Int) { change(id) { $0.confirmed = max($0.confirmed, seen) } }

    /// Everything that the computer has of the end of this work is on the phone, see `WorkEnds`.
    mutating func stored(_ id: String, work: ComputerId) { change(id) { $0.ends = $0.ends.filter { $0.value.work != work } } }

    /// The computer answered that it has neither the work nor its list. It keeps an end for 7 days, so from 8 days after the first such answer the
    /// phone gives up: the end holds back nothing any more, and a page says that it is not known.
    mutating func missing(_ id: String, work: ComputerId, now: Int) {
        change(id) { c in
            for (n, end) in c.ends where end.work == work {
                if let still = (end.unknown ?? Since(at: now)).look(8 * Since.day, now: now) { c.ends[n]?.unknown = still }
                else { c.ends[n] = nil; c.gaveUp[n] = GivenUp(work: work) }
            }
        }
    }

    /// A page has said that the end of this work is not known.
    mutating func told(_ id: String, work: ComputerId) {
        change(id) { c in
            for (n, g) in c.gaveUp where g.work == work { c.gaveUp[n]?.told = true }
            c.tidy()
        }
    }

    /// The computer took this folder away from the phone. Its next state says so too.
    mutating func removed(_ id: String, folder: ComputerId) { change(id) { c in c.state = c.state.map { s in s.with(folders: s.folders.filter { $0.folder != folder }) } } }

    private static func sees(_ ends: inout [Int: OpenEnd], _ works: [ComputerWork]) {
        for (n, end) in ends where works.contains(where: { $0.work == end.work }) { ends[n]?.unknown = nil }
    }

    private mutating func change(_ id: String, _ f: (inout KnownComputer) -> Void) {
        if let i = computers.firstIndex(where: { $0.id == id }) { f(&computers[i]) }
    }
}

nonisolated extension ComputerState {
    func with(works: [ComputerWork]? = nil, folders: [ComputerFolder]? = nil) -> ComputerState {
        let works = works ?? self.works, folders = folders ?? self.folders
        return .init(news: news, computer: computer, you: you, others: others, ai: ai, can: can, services: services, folders: folders, ownFolder: ownFolder, works: works, asks: asks, ways: ways)
    }
}
