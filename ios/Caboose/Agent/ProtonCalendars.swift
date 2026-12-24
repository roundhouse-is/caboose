import Foundation

/// One calendar shared from Proton by a link. The link itself is sealed in the Keychain; this record holds only what the screen needs.
nonisolated struct ProtonLink: Codable, Identifiable, Equatable, Hashable, Sendable {
    /// The plain words shown with every Proton link, since its name can be the same as another calendar's.
    static let label = "Proton calendar · read only, by its link"
    var id = UUID()
    var name: String
    var addedAt = Date.now
    var checkedAt: Date?
    /// A line shown when the link stops working. Empty while it works.
    var fault = ""
}

/// Proton share links, kept with the app's other private files (which are in no backup). A link can read the whole calendar, so it is in the
/// Keychain for this iPhone only, like an app password.
@Observable final class ProtonCalendars {
    private struct Saved: Codable { var all: [ProtonLink] = [] }
    private(set) var all: [ProtonLink] = []
    private let file: URL
    private let saved: Bool
    private var memory: [UUID: String] = [:]
    private let look: (String) -> Keychain.Found

    init(folder: URL, saved: Bool = true, keychain: @escaping (String) -> Keychain.Found = { Keychain.look($0, in: .calendar) }) {
        look = keychain
        self.file = folder.appending(path: "calendar_links.json")
        self.saved = saved
        all = (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Saved.self, from: $0) }?.all ?? []
    }

    private func write() {
        try? JSONEncoder().encode(Saved(all: all)).write(to: file, options: .atomic)
    }
    func secret(_ id: UUID) -> String {
        if let s = memory[id] { return s }
        guard saved, case .text(let s) = look(id.uuidString) else { return "" }
        memory[id] = s
        return s
    }
    @discardableResult func add(name: String, url: String, now: Date = .now) throws -> ProtonLink {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let title = String((trimmed.isEmpty ? "Proton calendar" : trimmed).prefix(80))
        let link = ProtonLink(name: title, addedAt: now, checkedAt: now)
        if saved { try Keychain.save(url.trimmingCharacters(in: .whitespacesAndNewlines), for: link.id.uuidString, in: .calendar) }
        memory[link.id] = url.trimmingCharacters(in: .whitespacesAndNewlines)
        all.append(link)
        write()
        return link
    }
    func replace(_ id: UUID, url: String, now: Date = .now) throws {
        guard let i = all.firstIndex(where: { $0.id == id }) else { return }
        let u = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if saved { try Keychain.save(u, for: id.uuidString, in: .calendar) }
        memory[id] = u
        all[i].fault = ""; all[i].checkedAt = now
        write()
    }
    func update(_ id: UUID, _ f: (inout ProtonLink) -> Void) {
        guard let i = all.firstIndex(where: { $0.id == id }) else { return }
        f(&all[i]); write()
    }
    func remove(_ id: UUID) {
        all.removeAll { $0.id == id }
        memory[id] = nil
        if saved { Keychain.remove(id.uuidString, in: .calendar) }
        write()
    }
}
