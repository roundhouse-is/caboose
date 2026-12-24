import Foundation

/// What the phone keeps of a work: how it ended, with every file that did not work, and which of its cards were answered. Never print it: it
/// names files. The computer forgets the list as soon as the phone says that it has seen the end.
nonisolated struct KeptWork: Codable, Equatable, Sendable {
    let computer: ComputerId, work: ComputerId
    /// When something of it was written last.
    var noted: Since
    /// Without its list, which is in `tried`. Nil when the computer did not show the work any more.
    var shown: ComputerWork?
    /// All pages so far. `more` is where the next one begins.
    var tried: ComputerTried?
    /// Everything that the computer has is here, see `restIsGone`.
    var whole = false
    var cards: [AnsweredCard] = []

    /// The work as it ended, with all pages.
    var end: ComputerWork? { shown?.with(tried) }
    /// The computer had no more of the list before all of it was here, so it is not a whole one.
    var restIsGone: Bool { whole && tried?.more != nil }
    /// How many more did not work than the list names, for "and 300 more".
    var unnamed: Int { tried.map { max(0, $0.failed - $0.files.count) } ?? 0 }
}

nonisolated extension ComputerWork {
    func with(_ tried: ComputerTried?) -> ComputerWork { .init(work: work, kind: kind, place: place, started: started, doing: doing, state: state, tried: tried) }
}

nonisolated extension URL {
    /// Writes a file anew. It is on the disk when the call comes back, and the old one stays until then. Its folder is in no backup.
    func replace(with data: Data) throws {
        var folder = deletingLastPathComponent(), out = URLResourceValues()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        out.isExcludedFromBackup = true
        try folder.setResourceValues(out)
        let next = appendingPathExtension("new")
        // iOS starts the app in the background only after the first unlock.
        try data.write(to: next, options: .completeFileProtectionUntilFirstUserAuthentication)
        let h = try FileHandle(forWritingTo: next)
        defer { try? h.close() }
        // `synchronize` alone may leave it in the memory of the disk.
        if fcntl(h.fileDescriptor, F_FULLFSYNC) == -1 { try h.synchronize() }
        guard rename(next.path, path) == 0 else { throw CocoaError(.fileWriteUnknown) }
    }
}

/// What is kept of the works of one computer.
nonisolated struct KeptWorks: Sendable {
    let get: @Sendable (ComputerId) throws -> KeptWork?
    let change: @Sendable (ComputerId, Int, (inout KeptWork) -> Void) throws -> KeptWork
    subscript(work: ComputerId) -> KeptWork? { get throws { try get(work) } }
}

/// One file, which has to lie outside of the backup. Every change is on the disk when the call comes back. `damaged` hears that the file could
/// not be understood, before it is written anew.
nonisolated final class ComputerKeep: @unchecked Sendable {
    /// As long as the computer keeps the end of a work.
    private static let week = 7 * Since.day
    private let file: URL, damaged: @Sendable () throws -> Void
    private let lock = NSLock()
    private var known: [KeptWork]?

    init(_ file: URL, damaged: @escaping @Sendable () throws -> Void = {}) { self.file = file; self.damaged = damaged }

    /// A file that is damaged counts as empty: the computer still has everything that was not seen. One that cannot be read is an error.
    private func all() throws -> [KeptWork] {
        if let known { return known }
        var read: [KeptWork] = []
        if FileManager.default.fileExists(atPath: file.path) {
            let data = try Data(contentsOf: file)
            if let all = try? JSONDecoder().decode([KeptWork].self, from: data) { read = all } else { try damaged(); try file.replace(with: Data("[]".utf8)) }
        }
        known = read
        return read
    }

    subscript(computer: ComputerId, work: ComputerId) -> KeptWork? {
        get throws { try lock.withLock { try all().first { $0.computer == computer && $0.work == work } } }
    }

    /// `f` gets what is there, or an empty one. Others go after a week, as long as the computer keeps the end of a work, but only when
    /// nothing is missing any more.
    @discardableResult func change(_ computer: ComputerId, _ work: ComputerId, now: Int, _ f: (inout KeptWork) -> Void) throws -> KeptWork {
        try lock.withLock {
            var all = try all()
            let i = all.firstIndex { $0.computer == computer && $0.work == work }
            let was = i.map { all.remove(at: $0) } ?? KeptWork(computer: computer, work: work, noted: Since(at: now))
            var it = was
            f(&it)
            if it == was { return was }
            it.noted = Since(at: now)
            try save(Self.fresh(all, now) + [it])
            return it
        }
    }

    private static func fresh(_ all: [KeptWork], _ now: Int) -> [KeptWork] {
        all.compactMap { o in
            guard o.whole else { return o }
            var o = o
            guard let still = o.noted.look(week, now: now) else { return nil }
            o.noted = still
            return o
        }
    }

    /// Takes away what is over also when nothing new is written.
    func tidy(now: Int) throws { try lock.withLock { try save(Self.fresh(all(), now)) } }

    /// Those of other computers go.
    func only(_ computers: Set<ComputerId>) throws { try lock.withLock { try save(all().filter { computers.contains($0.computer) }) } }

    func of(_ computer: ComputerId) -> KeptWorks {
        KeptWorks(get: { try self[computer, $0] }, change: { try self.change(computer, $0, now: $1, $2) })
    }

    /// Disconnected: nothing of it stays.
    func without(_ computer: ComputerId) throws { try lock.withLock { try save(all().filter { $0.computer != computer }) } }

    private func save(_ new: [KeptWork]) throws {
        if try new == all() { return }
        try file.replace(with: JSONEncoder().encode(new))
        known = new
    }
}
