import Foundation

/// Where the keys of computers are. A test has its own.
nonisolated struct ComputerKeys: Sendable {
    var save: @Sendable (String, ComputerId) throws -> Void = { try Keychain.save($0, for: $1, in: .computer) }
    var look: @Sendable (ComputerId) -> Keychain.Found = { Keychain.look($0, in: .computer) }
    var remove: @Sendable (ComputerId) -> Void = { Keychain.remove($0, in: .computer) }
}

/// The computers of this phone over a restart: the `book`, the key of each one and what is kept of its works. What was shown and which ends
/// are open lie in one file, so none is ever without the other. A state is not kept, because it is old by then. Every change is on the disk
/// before the book has it: a `seen` of the book is never ahead of the disk.
nonisolated final class ComputerStore: @unchecked Sendable {
    private struct Saved: Codable, Equatable {
        let id: ComputerId, name: String?, access: ComputerStanding, shown: Int, ends: [Int: ComputerId], goodbye: KnownComputer.Goodbye?
        var contact: Int
    }

    static let shared = ComputerStore(Store.place.appending(path: "computer"))

    let keep: ComputerKeep
    private let file: URL, keys: ComputerKeys, lock = NSRecursiveLock()
    private var saved: [Saved] = [], open: ComputerBook?
    /// Of those that are not connected yet. They are never written down, so a pairing that broke off begins anew.
    private var met: [ComputerId: String] = [:]

    init(_ folder: URL, keys: ComputerKeys = ComputerKeys()) {
        file = folder.appending(path: "known.json"); keep = ComputerKeep(folder.appending(path: "works.json")); self.keys = keys
    }

    /// One that cannot be read is an error: written over, every connection would be lost. A damaged one has lost them already.
    var book: ComputerBook {
        get throws {
            try lock.withLock {
                if let open { return open }
                if FileManager.default.fileExists(atPath: file.path) {
                    let data = try Data(contentsOf: file)
                    saved = (try? JSONDecoder().decode([Saved].self, from: data)) ?? []
                }
                let book = ComputerBook(saved.map { KnownComputer(id: $0.id, name: $0.name, access: $0.access, shown: $0.shown, ends: $0.ends, contact: $0.contact, goodbye: $0.goodbye) })
                open = book
                return book
            }
        }
    }

    /// The key of a connected computer, and only of one: so nothing but the pairing can go to another.
    func key(_ id: ComputerId) throws -> Keychain.Found { try lock.withLock { try book[id] == nil ? .gone : keys.look(id) } }

    /// What a computer said, see `ComputerBook`.
    @discardableResult func change<T>(_ f: (inout ComputerBook) -> T) throws -> T {
        try lock.withLock {
            var new = try book
            let said = f(&new)
            try save(new)
            return said
        }
    }

    func meets(_ id: ComputerId, key: String, typed: Bool) throws {
        try lock.withLock {
            var new = try book
            new.meets(id, typed: typed)
            open = new
            if new.met.contains(where: { $0.id == id }) { met[id] = key }
        }
    }
    func theyMatch(_ id: ComputerId, now: Int) throws { try pairs(id) { $0.theyMatch(id, now: now) } }
    func connected(_ line: ComputerId, _ hello: ComputerHello, now: Int) throws { try pairs(line) { $0.connected(line, hello, now: now) } }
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

    /// Nothing of it stays on this phone. Asked again after a fault, it takes away what is left.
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
            var s = Saved(id: c.id, name: c.name, access: c.access, shown: c.shown, ends: c.ends, goodbye: c.goodbye, contact: c.contact)
            // Every message moves the time of the last one, and that alone is written now and then.
            if let was = saved.first(where: { $0.id == c.id }), (0..<600).contains(c.contact - was.contact) { s.contact = was.contact }
            return s
        }
        if next != saved { try file.replace(with: JSONEncoder().encode(next)); saved = next }
        open = new
    }
}
