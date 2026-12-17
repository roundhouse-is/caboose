import Foundation

/// The last fault of one part item: a short code, when, and how often since. Never a request, an answer, a key or message text.
nonisolated struct FaultRecord: Codable, Equatable, Sendable {
    var code: String, at: Date, count: Int
}

/// A small on-phone store, one file outside the backup. Pure enough to test without a phone.
nonisolated final class FaultBook: @unchecked Sendable {
    private let file: URL?
    private let lock = NSLock()
    private var map: [String: FaultRecord]

    init(file: URL?) {
        self.file = file
        if let file, let data = try? Data(contentsOf: file), let m = try? JSONDecoder().decode([String: FaultRecord].self, from: data) { map = m } else { map = [:] }
    }

    private func key(_ part: String, _ item: String) -> String { "\(part):\(item)" }

    private func save() {
        guard let file else { return }
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(map) { try? data.write(to: file, options: .atomic) }
    }

    func record(_ part: String, _ item: String, _ code: String, now: Date = .now) -> FaultRecord {
        lock.lock(); defer { lock.unlock() }
        let k = key(part, item), prev = map[k]
        let trimmed = String(code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "fault" : code.prefix(160))
        let next = FaultRecord(code: trimmed, at: now, count: (prev?.count ?? 0) + 1)
        map[k] = next; save()
        return next
    }

    func clear(_ part: String, _ item: String) {
        lock.lock(); defer { lock.unlock() }
        if map.removeValue(forKey: key(part, item)) != nil { save() }
    }

    func get(_ part: String, _ item: String) -> FaultRecord? {
        lock.lock(); defer { lock.unlock() }
        return map[key(part, item)]
    }

    func all(_ part: String) -> [String: FaultRecord] {
        lock.lock(); defer { lock.unlock() }
        return map.filter { $0.key.hasPrefix("\(part):") }.mapValues(\.self).reduce(into: [:]) { $0[String($1.key.dropFirst(part.count + 1))] = $1.value }
    }

    func clearPart(_ part: String) {
        lock.lock(); defer { lock.unlock() }
        let before = map.count
        map = map.filter { !$0.key.hasPrefix("\(part):") }
        if map.count != before { save() }
    }
}

/// The app's one fault store, in the store folder that is excluded from backups.
nonisolated enum SelfHelpFaults {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var book: FaultBook?

    static func use(_ file: URL) {
        lock.lock(); defer { lock.unlock() }
        if book == nil { book = FaultBook(file: file) }
    }
    static var current: FaultBook {
        lock.lock(); defer { lock.unlock() }
        return book ?? FaultBook(file: nil)
    }
    static func record(_ part: String, _ item: String, _ code: String) { _ = current.record(part, item, code) }
    static func clear(_ part: String, _ item: String) { current.clear(part, item) }
}
