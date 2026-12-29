import Foundation

/// Where the keys of computers are, each under the mark of its pairing. A test has its own.
nonisolated struct ComputerKeys: Sendable {
    var save: @Sendable (String, String) throws -> Void = { try Keychain.save($0, for: $1, in: .computer) }
    var look: @Sendable (String) -> Keychain.Found = { Keychain.look($0, in: .computer) }
    /// The marks of all that are there. Nil when that cannot be read.
    var all: @Sendable () -> [String]? = { Keychain.accounts(in: .computer) }
    var remove: @Sendable (String) -> Void = { Keychain.remove($0, in: .computer) }
    /// Takes away each `PickKey` but those of these computers.
    var picks: @Sendable (Set<ComputerId>) -> Void = { PhonePickKey.keepOnly($0) }
}

/// Disconnected, or connected anew: what still comes over the line of before changes nothing.
nonisolated struct PairingIsOver: Error {}
nonisolated struct CodeIsOnlyScanned: Error {}
/// It goes by the id of a computer that this phone has, and its key is another one.
nonisolated struct AnotherComputer: Error {}

/// The computers of this phone over a restart: the `book`, the key of each one and what is kept of its works. What was shown and which ends
/// are open lie in one file, so none is ever without the other. A state is not kept, because it is old by then, but for what it says of the
/// services there, see `KnownComputer.shares`. Every change is on the disk
/// before the book has it: a `seen` of the book is never ahead of the disk.
nonisolated final class ComputerStore: @unchecked Sendable {
    private struct Saved: Codable, Equatable {
        let id: ComputerId, pairing: String, name: String?, access: ComputerStanding, shown: Int, ends: [Int: OpenEnd], gaveUp: [Int: GivenUp], confirmed: Int
        let goodbye: KnownComputer.Goodbye?
        var contact: Int, unchecked: Int?
        /// The computer's own public key, see `ComputerMet.Met`.
        var computerKey: String?
        var ways: [String]?
        /// Always in the same order.
        var services: [ComputerId]?, told: [ComputerId]?, can: [String]?
        /// See `KnownComputer.shares`. In the same order too.
        var shares: [String]?
    }
    private struct Known: Codable {
        /// One that is damaged is nil, and costs only itself.
        struct Entry: Codable {
            let saved: Saved?
            init(_ saved: Saved) { self.saved = saved }
            init(from d: Decoder) throws { saved = try? Saved(from: d) }
            func encode(to e: Encoder) throws { try saved?.encode(to: e) }
        }
        let computers: [Entry], lost: Bool, lostWorks: Bool
    }

    static let shared = ComputerStore(Store.place.appending(path: "computer"))

    private let file: URL, keys: ComputerKeys, lock = NSRecursiveLock()
    /// Set once, in `init`: it tells this store when its file was damaged.
    private var keep: ComputerKeep!
    private var saved: [Saved] = [], lost = false, worksLost = false, open: ComputerBook?
    /// Of those that are not connected yet. They are never written down, so a pairing that broke off begins anew.
    private var met: [ComputerId: (own: String, computer: String?)] = [:]
    /// The codes that led to a computer since the app started. Each works once, and the camera may still see it.
    private var used: Set<String> = []

    init(_ folder: URL, keys: ComputerKeys = ComputerKeys()) {
        file = folder.appending(path: "known.json"); self.keys = keys
        keep = ComputerKeep(folder.appending(path: "works.json")) { [unowned self] in try write(saved, lost: lost, lostWorks: true) }
    }

    /// Whether a computer was connected since the app was installed, also when the file cannot be read now.
    var written: Bool { FileManager.default.fileExists(atPath: file.path) }

    /// A file that cannot be read is an error: written over, every connection would be lost, and no key is removed.
    var book: ComputerBook {
        get throws {
            try lock.withLock {
                if let open { return open }
                let book = try read()
                open = book
                return book
            }
        }
    }

    /// A damaged entry costs only itself. Keys and works that belong to none are left from a pairing or a `disconnect` that broke off.
    private func read() throws -> ComputerBook {
        var known: Known? = Known(computers: [], lost: false, lostWorks: false)
        if FileManager.default.fileExists(atPath: file.path) {
            let data = try Data(contentsOf: file)
            known = try? JSONDecoder().decode(Known.self, from: data)
        }
        let read = (known?.computers ?? []).compactMap(\.saved)
        worksLost = known?.lostWorks == true
        if let known, read.count == known.computers.count { saved = read; lost = known.lost } else { try write(read, lost: true) }
        let ids = Set(read.map(\.id))
        try? keep.only(ids); keys.picks(ids)
        let pairings = Set(read.map(\.pairing))
        for pairing in keys.all() ?? [] where !pairings.contains(pairing) { keys.remove(pairing) }
        return ComputerBook(read.map {
            KnownComputer(id: $0.id, pairing: $0.pairing, name: $0.name, access: $0.access, shown: $0.shown, ends: $0.ends, gaveUp: $0.gaveUp, confirmed: $0.confirmed,
                          contact: $0.contact, goodbye: $0.goodbye, unchecked: $0.unchecked, ways: $0.ways, services: Set($0.services ?? []), told: Set($0.told ?? []), can: $0.can ?? [], shares: $0.shares.map(Set.init))
        })
    }

    /// What was known of a computer was damaged and is gone. A page says so once, and then `toldLost`.
    var lostOne: Bool { get throws { try lock.withLock { _ = try book; return lost } } }
    func toldLost() throws { try lock.withLock { _ = try book; if lost { try write(saved, lost: false) } } }

    /// What was kept of the works was damaged and is gone. A page says so once too, and then `toldLostWorks`.
    var lostWorks: Bool { get throws { try lock.withLock { _ = try book; return worksLost } } }
    func toldLostWorks() throws { try lock.withLock { _ = try book; if worksLost { try write(saved, lost: lost, lostWorks: false) } } }

    /// At each start. A file that cannot be read now waits for the next one.
    func tidy(now: Int) throws { try lock.withLock { _ = try book; try? keep.tidy(now: now) } }

    /// The line said that the connection has ended for good, see `ComputerRevoked`. Only that and a `disconnect` take the key: a phone that was
    /// removed can be put back, and the clock here can be wrong about until when.
    func revoked(_ id: ComputerId, _ pairing: String, now: Int) throws {
        try change(id, pairing) { _ = $0.hears(id, .standing(.unknown), now: now) }
        keys.remove(pairing)
    }

    /// The key of a connected computer, and only of one: so nothing but the pairing can go to another.
    func key(_ id: ComputerId) throws -> Keychain.Found { try lock.withLock { try book[id].map { keys.look($0.pairing) } ?? .gone } }
    func keyIs(_ id: ComputerId) throws -> KeyIs { switch try key(id) { case .text: .there; case .gone: .gone; case .notNow: .notNow } }

    /// What came over the line of this pairing, see `ComputerBook`. `PairingIsOver` when it is not the one of now.
    @discardableResult func change<T>(_ id: ComputerId, _ pairing: String, _ f: (inout ComputerBook) -> T) throws -> T {
        try lock.withLock {
            try check(id, pairing)
            var new = try book
            let said = f(&new)
            try save(new)
            return said
        }
    }

    /// What is kept of its works, as long as this is the pairing of now.
    func works(_ id: ComputerId, _ pairing: String) -> KeptWorks {
        let all = keep.of(id)
        return KeptWorks(get: { work in try self.lock.withLock { try self.check(id, pairing); return try all[work] } },
                         change: { work, now, f in try self.lock.withLock { try self.check(id, pairing); return try all.change(work, now, f) } })
    }

    private func check(_ id: ComputerId, _ pairing: String) throws { if try book[id]?.pairing != pairing { throw PairingIsOver() } }

    /// The mark of this pairing. Each has its own, so that an answer to an earlier one counts for nothing. No page takes a `typed` code, so a
    /// release refuses one. `key` is that of this phone. Connecting never puts one computer in the place of another, so it throws
    /// `AnotherComputer` when the id is known under another `computerKey`. Only a `disconnect` takes a computer away.
    func meets(_ id: ComputerId, key: String, typed: Bool, computerKey: String? = nil) throws -> String {
        guard !typed || ComputerBuild.typedCodes else { throw CodeIsOnlyScanned() }
        return try lock.withLock {
            var new = try book
            if saved.contains(where: { $0.id == id && $0.computerKey != computerKey }) { throw AnotherComputer() }
            let pairing = RequestId.new()
            new.meets(id, pairing, typed: typed, sameKey: try self.key(id) == .text(key))
            if new.met.contains(where: { $0.pairing == pairing }) { met[id] = (key, computerKey) }
            open = new
            return pairing
        }
    }
    func theyMatch(_ id: ComputerId, _ pairing: String, now: Int) throws { try pairs(id) { $0.theyMatch(id, pairing, now: now) } }
    func connected(_ line: ComputerId, _ pairing: String, _ hello: ComputerHello, now: Int) throws { try pairs(line) { $0.connected(line, pairing, hello, now: now) } }
    func unmet(_ id: ComputerId) throws { try pairs(id) { $0.unmet(id); return false } }

    func isUsed(_ code: String) -> Bool { lock.withLock { used.contains(code) } }
    func uses(_ code: String) { lock.withLock { _ = used.insert(code) } }

    /// `f` says whether that connects it. Then nothing of an earlier connection stays.
    private func pairs(_ id: ComputerId, _ f: (inout ComputerBook) -> Bool) throws {
        try lock.withLock {
            var new = try book
            if f(&new) {
                guard let key = met[id], let pairing = new[id]?.pairing else { return }
                let old = try book[id]?.pairing
                try keep.without(id)
                // The file decides which key counts, so an app that ends in between leaves the pairing of before with its own.
                try keys.save(key.own, pairing)
                try save(new)
                if let old { keys.remove(old) }
            } else { open = new }
            if !new.met.contains(where: { $0.id == id }) { met[id] = nil }
        }
    }

    /// Nothing of it stays on this phone. When it breaks off, the next start takes away what is left.
    func disconnect(_ id: ComputerId) throws {
        try lock.withLock {
            met[id] = nil
            var new = try book
            let old = new[id]?.pairing
            new.remove(id)
            try save(new)
            if let old { keys.remove(old) }
            keys.picks(Set(new.computers.map(\.id)))
            try keep.without(id)
        }
    }

    private func save(_ new: ComputerBook) throws {
        let next = new.computers.map { c in
            var s = Saved(id: c.id, pairing: c.pairing, name: c.name, access: c.access, shown: c.shown, ends: c.ends, gaveUp: c.gaveUp, confirmed: c.confirmed, goodbye: c.goodbye, contact: c.contact, unchecked: c.unchecked, ways: c.ways, services: c.services.isEmpty ? nil : c.services.sorted(), told: c.told.isEmpty ? nil : c.told.sorted(), can: c.can.isEmpty ? nil : c.can, shares: c.shares?.sorted())
            // Every message moves the time of the last one, and that alone is written now and then.
            let was = saved.first { $0.id == c.id && $0.pairing == c.pairing }
            if let was, (0..<600).contains(c.contact - was.contact) { s.contact = was.contact }
            s.computerKey = was == nil ? met[c.id]?.computer : was?.computerKey
            return s
        }
        if next != saved { try write(next, lost: lost) }
        open = new
    }

    private func write(_ new: [Saved], lost: Bool, lostWorks: Bool? = nil) throws {
        let lostWorks = lostWorks ?? worksLost
        try file.replace(with: JSONEncoder().encode(Known(computers: new.map(Known.Entry.init), lost: lost, lostWorks: lostWorks)))
        saved = new; self.lost = lost; worksLost = lostWorks
    }
}
