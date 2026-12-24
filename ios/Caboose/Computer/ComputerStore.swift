import Foundation

/// Where the keys of computers are. A test has its own.
nonisolated struct ComputerKeys: Sendable {
    var save: @Sendable (String, ComputerId) throws -> Void = { try Keychain.save($0, for: $1, in: .computer) }
    var look: @Sendable (ComputerId) -> Keychain.Found = { Keychain.look($0, in: .computer) }
    /// Whose keys are there. Nil when that cannot be read.
    var all: @Sendable () -> [ComputerId]? = { Keychain.accounts(in: .computer) }
    var remove: @Sendable (ComputerId) -> Void = { Keychain.remove($0, in: .computer) }
}

/// Disconnected, or connected anew: what still comes over the line of before changes nothing.
nonisolated struct PairingIsOver: Error {}

/// The computers of this phone over a restart: the `book`, the key of each one and what is kept of its works. What was shown and which ends
/// are open lie in one file, so none is ever without the other. A state is not kept, because it is old by then. Every change is on the disk
/// before the book has it: a `seen` of the book is never ahead of the disk.
nonisolated final class ComputerStore: @unchecked Sendable {
    private struct Saved: Codable, Equatable {
        let id: ComputerId, pairing: String, name: String?, access: ComputerStanding, shown: Int, ends: [Int: OpenEnd], gaveUp: [Int: GivenUp], confirmed: Int
        let goodbye: KnownComputer.Goodbye?
        var contact: Int
    }
    private struct Known: Codable {
        /// One that is damaged is nil, and costs only itself.
        struct Entry: Codable {
            let saved: Saved?
            init(_ saved: Saved) { self.saved = saved }
            init(from d: Decoder) throws { saved = try? Saved(from: d) }
            func encode(to e: Encoder) throws { try saved?.encode(to: e) }
        }
        let computers: [Entry], lost: Bool
    }

    static let shared = ComputerStore(Store.place.appending(path: "computer"))

    private let keep: ComputerKeep, file: URL, keys: ComputerKeys, lock = NSRecursiveLock()
    private var saved: [Saved] = [], lost = false, open: ComputerBook?
    /// Of those that are not connected yet. They are never written down, so a pairing that broke off begins anew.
    private var met: [ComputerId: String] = [:]

    init(_ folder: URL, keys: ComputerKeys = ComputerKeys()) {
        file = folder.appending(path: "known.json"); keep = ComputerKeep(folder.appending(path: "works.json")); self.keys = keys
    }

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

    /// A damaged entry costs only itself. Keys and works of a computer that is not there are left from a `disconnect` that broke off.
    private func read() throws -> ComputerBook {
        var known: Known? = Known(computers: [], lost: false)
        if FileManager.default.fileExists(atPath: file.path) {
            let data = try Data(contentsOf: file)
            known = try? JSONDecoder().decode(Known.self, from: data)
        }
        let read = (known?.computers ?? []).compactMap(\.saved)
        if let known, read.count == known.computers.count { saved = read; lost = known.lost } else { try write(read, lost: true) }
        let ids = Set(read.map(\.id))
        try? keep.only(ids)
        for id in keys.all() ?? [] where !ids.contains(id) { keys.remove(id) }
        return ComputerBook(read.map {
            KnownComputer(id: $0.id, pairing: $0.pairing, name: $0.name, access: $0.access, shown: $0.shown, ends: $0.ends, gaveUp: $0.gaveUp, confirmed: $0.confirmed,
                          contact: $0.contact, goodbye: $0.goodbye)
        })
    }

    /// What was known of a computer was damaged and is gone. A page says so once, and then `toldLost`.
    var lostOne: Bool { get throws { try lock.withLock { _ = try book; return lost } } }
    func toldLost() throws { try lock.withLock { _ = try book; if lost { try write(saved, lost: false) } } }

    /// The key of a connected computer, and only of one: so nothing but the pairing can go to another.
    func key(_ id: ComputerId) throws -> Keychain.Found { try lock.withLock { try book[id] == nil ? .gone : keys.look(id) } }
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

    /// The mark of this pairing. Each has its own, so that an answer to an earlier one counts for nothing.
    func meets(_ id: ComputerId, key: String, typed: Bool) throws -> String {
        try lock.withLock {
            var new = try book
            let pairing = RequestId.new()
            new.meets(id, pairing, typed: typed, sameKey: try self.key(id) == .text(key))
            if new.met.contains(where: { $0.pairing == pairing }) { met[id] = key }
            open = new
            return pairing
        }
    }
    func theyMatch(_ id: ComputerId, _ pairing: String, now: Int) throws { try pairs(id) { $0.theyMatch(id, pairing, now: now) } }
    func connected(_ line: ComputerId, _ pairing: String, _ hello: ComputerHello, now: Int) throws { try pairs(line) { $0.connected(line, pairing, hello, now: now) } }
    func unmet(_ id: ComputerId) throws { try pairs(id) { $0.unmet(id); return false } }

    /// `f` says whether that connects it. Then nothing of an earlier connection stays.
    private func pairs(_ id: ComputerId, _ f: (inout ComputerBook) -> Bool) throws {
        try lock.withLock {
            var new = try book
            if f(&new) {
                guard let key = met[id] else { return }
                try keep.without(id)
                try keys.save(key, id)
                try save(new)
            } else { open = new }
            if !new.met.contains(where: { $0.id == id }) { met[id] = nil }
        }
    }

    /// Nothing of it stays on this phone. When it breaks off, the next start takes away what is left.
    func disconnect(_ id: ComputerId) throws {
        try lock.withLock {
            met[id] = nil
            var new = try book
            new.remove(id)
            try save(new)
            keys.remove(id)
            try keep.without(id)
        }
    }

    private func save(_ new: ComputerBook) throws {
        let next = new.computers.map { c in
            var s = Saved(id: c.id, pairing: c.pairing, name: c.name, access: c.access, shown: c.shown, ends: c.ends, gaveUp: c.gaveUp, confirmed: c.confirmed, goodbye: c.goodbye, contact: c.contact)
            // Every message moves the time of the last one, and that alone is written now and then.
            if let was = saved.first(where: { $0.id == c.id && $0.pairing == c.pairing }), (0..<600).contains(c.contact - was.contact) { s.contact = was.contact }
            return s
        }
        if next != saved { try write(next, lost: lost) }
        open = new
    }

    private func write(_ new: [Saved], lost: Bool) throws {
        try file.replace(with: JSONEncoder().encode(Known(computers: new.map(Known.Entry.init), lost: lost)))
        saved = new; self.lost = lost
    }
}
